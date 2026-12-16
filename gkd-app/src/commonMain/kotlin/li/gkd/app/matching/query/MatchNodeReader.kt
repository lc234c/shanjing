package li.gkd.app.matching.query

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import li.gkd.app.matching.diagnostics.MatchDiagnostics
import li.gkd.app.matching.diagnostics.MatchNodeExecutorSnapshot
import li.gkd.app.matching.diagnostics.MatchNodeObservation
import li.gkd.app.matching.diagnostics.MatchNodeThreadSnapshot
import li.gkd.app.matching.diagnostics.MatchOperation
import li.gkd.app.matching.diagnostics.MatchRecordedValue
import li.gkd.app.matching.diagnostics.NODE_READ_OPERATION_NAME

private const val NODE_READ_CAPACITY = 4
private const val DEFAULT_NODE_READ_TIMEOUT_MILLIS = 500L

/** 读取线程名。整段查询在这个线程上跑，段内读取不再跨线程 */
private const val READER_THREAD_NAME = "match-node-read"

/** 一整段规则求值的上限（上游是每次读取 500ms） */
private const val QUERY_TIMEOUT_MILLIS = 3_000L

/** 连续超时多少次就换线程池；以及统计窗口与冷却时间 */
private const val RECYCLE_THRESHOLD = 3
private const val TIMEOUT_WINDOW_NANOS = 60_000_000_000L
private const val RECYCLE_COOLDOWN_NANOS = 60_000_000_000L

private fun Thread.isMatchReaderThread(): Boolean = name.startsWith(READER_THREAD_NAME)

enum class MatchNodeReadFailure(val wireValue: String) {
    ReaderClosed("node_reader_closed"),
    CapacityExceeded("node_read_capacity"),
    Timeout("node_read_timeout"),
}

class MatchNodeReadUnavailable(val reason: MatchNodeReadFailure, cause: Throwable? = null) :
    CancellationException(reason.wireValue) {
    init {
        if (cause != null) initCause(cause)
    }
}

/** Only platform reads outlive cancellation, never selector evaluation or cache updates. */
class MatchNodeReader(private val diagnostics: MatchDiagnostics? = null) : AutoCloseable {
    // Keep identities even when workers were created before diagnostic recording began.
    private val threads = CopyOnWriteArrayList<Thread>()
    // Queued and running reads share the same admission limit.
    @Volatile private var readSlots = Semaphore(NODE_READ_CAPACITY)
    // Android retains an AccessibilityInteractionClient per thread ID. Keep these
    // threads for the reader's lifetime rather than leaving clients behind on idle expiry.
    @Volatile private var executor = newExecutor()
    private val recycleLock = Any()
    private var timeoutCount = 0
    private var firstTimeoutAt = 0L
    private var lastRecycleAt = 0L

    private fun newExecutor() =
        ThreadPoolExecutor(
            NODE_READ_CAPACITY,
            NODE_READ_CAPACITY,
            0,
            TimeUnit.SECONDS,
            // Avoid SynchronousQueue handoffs. On Android, submissions kept failing while all
            // workers waited in take() (discussion #1530, similar symptoms in issue #1516).
            ArrayBlockingQueue(NODE_READ_CAPACITY),
            { task ->
                Thread(task, READER_THREAD_NAME).apply {
                    isDaemon = true
                    threads.add(this)
                }
            },
        )

    /**
     * 读取线程可能被卡死的 Binder 永久占住 —— 系统调用不会因为 future.get 超时就把线程放回来。
     * 占满 4 个之后所有查询都只会报 CapacityExceeded，匹配就彻底停了。
     * 所以：一小段时间内连续超时达到阈值，就换一个新线程池（旧池 shutdownNow 尽力而为）。
     */
    private fun noteUnresponsiveRead() {
        val now = System.nanoTime()
        synchronized(recycleLock) {
            if (now - lastRecycleAt < RECYCLE_COOLDOWN_NANOS) return
            if (now - firstTimeoutAt > TIMEOUT_WINDOW_NANOS) {
                firstTimeoutAt = now
                timeoutCount = 0
            }
            timeoutCount++
            if (timeoutCount < RECYCLE_THRESHOLD) return
            timeoutCount = 0
            lastRecycleAt = now
            val stale = executor
            val staleSlots = readSlots
            executor = newExecutor()
            readSlots = Semaphore(NODE_READ_CAPACITY)
            runCatching { stale.shutdownNow() }
            // 旧池里还在飞的任务结束时会 release 到旧信号量上，随它一起去吧
            @Suppress("UNUSED_EXPRESSION") staleSlots
        }
    }

    /**
     * 闪净：整段查询只跨一次线程。
     *
     * 上游是"每次读取跨一次线程"：submit 到 4 个读取线程之一，再 future.get 等回来。
     * 一次规则求值要读几十上百个属性，就是几十上百次排队 + 唤醒 + 等待。
     * 这里把整段求值放到读取线程上跑，段内的 read() 直接执行（见 [read] 的快路径），
     * 线程模型不变（还是那 4 个线程），只是不再逐次往返。
     */
    suspend fun <T> query(block: () -> T): T = runInterruptible(Dispatchers.IO) {
        if (onReaderThread()) return@runInterruptible block()
        val task = FutureTask(block)
        try {
            // 整段求值独占一个读取线程：并发上限仍然由线程池大小（4）保证，
            // 不再按"每次读取"去抢信号量，否则长查询会把槽占死、短读取反而被拒。
            executor.execute(Runnable { task.run() })
        } catch (error: RejectedExecutionException) {
            throw MatchNodeReadUnavailable(
                if (executor.isShutdown) MatchNodeReadFailure.ReaderClosed
                else MatchNodeReadFailure.CapacityExceeded,
                error,
            )
        }
        try {
            task.get(QUERY_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        } catch (error: TimeoutException) {
            noteUnresponsiveRead()
            throw MatchNodeReadUnavailable(MatchNodeReadFailure.Timeout, error)
        } catch (error: ExecutionException) {
            throw checkNotNull(error.cause)
        } finally {
            task.cancel(false)
        }
    }

    private fun onReaderThread(): Boolean = Thread.currentThread().isMatchReaderThread()

    /** Called within query. Future.get is interruptible even when the platform read is not. */
    fun <T> read(
        timeoutMillis: Long = DEFAULT_NODE_READ_TIMEOUT_MILLIS,
        name: String = NODE_READ_OPERATION_NAME,
        runId: Long = 0,
        rule: String? = null,
        page: Any? = null,
        arguments: List<MatchRecordedValue> = emptyList(),
        block: () -> T,
    ): T {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        // 已在读取线程（query 的整段求值里）：直接读，不再排队、不再等 Future
        if (Thread.currentThread().isMatchReaderThread()) return block()
        val trace = diagnostics?.takeIf { it.enabled }
        val observation = if (trace == null) null else MatchNodeObservation.current()
        val wait =
            trace?.beginOperation(
                "${name}Wait",
                runId,
                rule,
                page,
                parentOperationId = observation?.operation?.id,
                arguments = arguments,
                sessionId = observation?.sessionId,
                recording = observation?.recording,
            )
        var outcome = "returned"
        // Register before admission, outside the read timeout. Completion carries actual worker
        // timings; a rejected or cancelled-before-start task is explicitly marked not_started.
        val physical =
            if (trace == null || wait == null) null
            else
                trace.beginOperation(
                    if (name == NODE_READ_OPERATION_NAME) name
                    else "$NODE_READ_OPERATION_NAME:$name",
                    runId,
                    rule,
                    page,
                    parentOperationId = wait.id,
                    arguments = arguments,
                    sessionId = wait.sessionId,
                    recording = observation?.recording,
                    threadName = "match-node-read",
                )
        try {
            var readStarted = false
            // 捕获本次占用的那份信号量：换池之后 release 必须回到原处
            val slots = readSlots
            val readNode: () -> T = {
                readStarted = true
                try {
                    block()
                } finally {
                    // Free the slot before FutureTask makes the result available to its caller.
                    slots.release()
                }
            }
            val future =
                if (trace == null || physical == null) FutureTask(readNode)
                else diagnosticTask(trace, physical, readNode)
            try {
                submit(slots) {
                    try {
                        future.run()
                    } finally {
                        // A task cancelled before it starts never enters readNode.
                        if (!readStarted) slots.release()
                    }
                }
            } catch (error: RejectedExecutionException) {
                if (physical != null)
                    trace?.endOperation(physical, "not_started: ${error.javaClass.simpleName}")
                val reason =
                    if (executor.isShutdown) MatchNodeReadFailure.ReaderClosed
                    else MatchNodeReadFailure.CapacityExceeded
                if (trace?.enabled == true)
                    trace.nodeReadPressure(
                        reason,
                        executor.activeCount,
                        executor.maximumPoolSize,
                        sessionId = wait?.sessionId ?: observation?.sessionId,
                        failureMessage = error.toString(),
                        executorSnapshot = ::captureExecutor,
                    )
                throw MatchNodeReadUnavailable(reason, error)
            }
            return try {
                future.get(timeoutMillis, TimeUnit.MILLISECONDS)
            } catch (error: TimeoutException) {
                noteUnresponsiveRead()
                if (trace?.enabled == true)
                    trace.nodeReadPressure(
                        MatchNodeReadFailure.Timeout,
                        executor.activeCount,
                        executor.maximumPoolSize,
                        sessionId = wait?.sessionId ?: observation?.sessionId,
                        failureMessage = error.toString(),
                        executorSnapshot = ::captureExecutor,
                    )
                throw MatchNodeReadUnavailable(MatchNodeReadFailure.Timeout, error)
            } catch (error: ExecutionException) {
                throw checkNotNull(error.cause)
            } finally {
                // Do not interrupt Binder. A running task retains its pool slot until it really
                // exits.
                future.cancel(false)
            }
        } catch (error: Throwable) {
            if (wait != null) outcome = error.toString()
            throw error
        } finally {
            if (wait != null) trace.endOperationAsync(wait, outcome)
        }
    }

    private fun submit(slots: Semaphore, task: Runnable) {
        if (!slots.tryAcquire()) {
            throw RejectedExecutionException("All $NODE_READ_CAPACITY node read slots are occupied")
        }
        try {
            executor.execute(task)
        } catch (error: RejectedExecutionException) {
            slots.release()
            throw error
        }
    }

    private fun <T> diagnosticTask(
        trace: MatchDiagnostics,
        operation: MatchOperation,
        block: () -> T,
    ): FutureTask<T> {
        var started: Long? = null
        var finished: Long? = null
        var outcome = "not_started: cancelled"
        var failure: Throwable? = null
        return object :
            FutureTask<T>(
                {
                    started = trace.operationTimeNanos()
                    try {
                        block().also { result ->
                            outcome =
                                if (result == null) "null"
                                else if (result is Boolean && !result) "false" else "returned"
                        }
                    } catch (error: Throwable) {
                        failure = error
                        throw error
                    } finally {
                        finished = trace.operationTimeNanos()
                    }
                },
            ) {
            override fun run() {
                super.run()
                // FutureTask is already completed here. Never take the diagnostics lock on this
                // worker, including after the caller has timed out or cancelled its wait.
                trace.endOperationAsync(
                    operation,
                    failure?.toString() ?: outcome,
                    started,
                    finished,
                )
            }
        }
    }

    private fun captureExecutor() =
        MatchNodeExecutorSnapshot(
            poolSize = executor.poolSize,
            activeCount = executor.activeCount,
            largestPoolSize = executor.largestPoolSize,
            taskCount = executor.taskCount,
            completedTaskCount = executor.completedTaskCount,
            queueSize = executor.queue.size,
            shutdown = executor.isShutdown,
            terminating = executor.isTerminating,
            terminated = executor.isTerminated,
            threads =
                threads.map { thread ->
                    MatchNodeThreadSnapshot(
                        // Keep getId() for Android versions without Thread.threadId().
                        id = @Suppress("DEPRECATION") thread.id,
                        name = thread.name,
                        state = thread.state.name,
                        alive = thread.isAlive,
                        interrupted = thread.isInterrupted,
                        stackTrace = thread.stackTrace.map { it.toString() },
                    )
                },
        )

    override fun close() {
        executor.shutdown()
    }
}
