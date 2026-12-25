/*
 * 闪净 —— 自有功能「闪净一指」
 *
 * 运行时（Android 实现）。1.7.6 起完全独立于 GKD 引擎。
 *
 * 数据来自自有 SjFingerStore；匹配在真实无障碍节点树上跑自有 SjMatcher；
 * 触发由 A11yService 在词捕之后直接分发，不再经过 GKD 匹配循环。
 *
 * 从 GKD 引擎继承来的行为在这里逐档复刻：
 *   · 归属：包名不符一律不参与；页面收紧时 Activity 必须匹配。
 *   · 4 种 doType：点击 / 返回 / 长按 / 坐标点击（坐标走 dispatchGesture，等回调完成再推进）。
 *   · 4 种 mechanismType：
 *       - 只匹配不点：仅记账，不碰屏幕，也不消耗次数；
 *       - 每个界面：换界面 (activity) 计数清零，每界面各点 N 次；
 *       - 本应用累计：跨页面累计，切应用再回来才清零；
 *       - 不限次数：一直点，次数留空/0 才真的不限。
 *   · 计数上限 frequency、两次间隔 actionCdTime、命中延迟 delayTime。
 *   · 跨通道去重交给 SkipDispatcher，自有冷却防同屏连点。
 *   · 触发记录复用 RuntimeRecordRepository（与词捕同款 shameless 复用）。
 *
 * 计数状态只在内存里，重启即清零 —— 与 GKD 引擎一致。
 */
package app.shanjing.finger

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityNodeInfo
import app.shanjing.keyword.SjKeywordStore
import app.shanjing.runtime.appScope
import app.shanjing.vision.SjPixelMatch
import app.shanjing.vision.SjVisionRuntime
import app.shanjing.vision.SjVisionStore
import app.shanjing.runtime.launchLogged
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import li.gkd.app.data.publicBounds
import li.gkd.app.keyword.KeywordSkipEngine
import li.gkd.app.matching.AndroidAutomationSessions
import li.gkd.app.matching.SkipDispatcher
import li.gkd.app.matching.input.isInteractive
import li.gkd.app.record.ActionRecordInput
import li.gkd.app.record.RuntimeRecordRepository
import li.gkd.app.settings.AppPolicies
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.sjrule.SjMatchDetail
import li.gkd.app.sjrule.SjMatchLog
import li.gkd.app.sjrule.SjMatcher
import li.gkd.app.sjrule.SjNodeAdapter
import li.gkd.app.sjrule.SjRuleSpec
import li.gkd.app.sjrule.SjScreen

/** 单条规则的运行时计数状态。 */
private data class RuleState(
    var scopeKey: String = "", // 当前计数所属界面/应用
    var fired: Int = 0, // 该 scope 内已触发次数
    var lastActionAt: Long = 0L, // 上次动作时间（冷却）
)

/**
 * 规则自身的稳定标识：只取指纹，不取几何与动作。
 *
 * 几何和动作是"怎么点"，调整它们不该让这条规则变成另一条；
 * 指纹变了才是另一条规则。FNV-1a 算法保持原样，避免内存计数 key 变化。
 */
private fun stableRuleKey(spec: SjRuleSpec): Int {
    val seed =
        buildString {
            append(spec.activityName.orEmpty())
            append('|')
            append(spec.className.orEmpty())
            append('|')
            append(spec.text.orEmpty())
            append('|')
            append(spec.resId.orEmpty())
            append('|')
            append(spec.contentDescription.orEmpty())
        }
    var hash = -2128831035
    for (char in seed) {
        hash = hash xor char.code
        hash *= 16777619
    }
    return hash and 0x7FFFFFFF
}

object SjFingerRuntime {
    private val loaded = AtomicBoolean(false)
    private val states = mutableMapOf<Int, RuleState>()
    private var lastFingerprint = ""
    private var lastActionAt = 0L

    // ---- 任务组运行时状态（内存态，重启清零，与计数状态一致）----
    /** 当前正在执行的组；一次只跑一个，避免两组互相抢节点。 */
    private var activeRun: GroupRunState? = null
    /** 各组上次成功执行时间（定时触发用），key = 组 id。 */
    private val groupLastRunAt = mutableMapOf<String, Long>()
    /** 上一次事件看到的应用，用于检测「进入指定应用」。 */
    private var lastSeenAppId = ""

    /** 同屏内两次点击最小间隔（跨规则去重之外的兜底） */
    private const val COOLDOWN_MS = 500L

    // ---- 1.8.0o 性能：规则按应用预分组 + 内容事件节流 + 帧内一次取树 + 未命中缓存 ----
    /** 密集内容变化事件的最小间隔；窗口/Activity 切换由 key 变化立即放行 */
    private const val CONTENT_GAP_MS = 120L

    /** 同一页面「全部指法未命中」的结论缓存时长 */
    private const val MISS_CACHE_MS = 400L

    /** 1.8.0p：任务组同一步同页面指纹连续未中的轻量节流，只挡未中不挡命中/步骤推进 */
    private const val GROUP_MISS_GAP_MS = 150L

    // ---- 1.8.0r：手势完成回调 + 息屏停机（对齐上游 A11yGestures.awaitGesture 口径）----
    /** 极少数机型/时机回调不来时的兜底等待上限，超时按已完成放行，避免整轮挂死 */
    private const val GESTURE_WAIT_TIMEOUT_MS = 900L

    /** 1.8.2a M1：视觉证据异步取帧在途保护，避免同一帧并发多次截图 */
    private val pixelInFlight = AtomicBoolean(false)

    /** 已提交、尚未收到完成/取消回调的 dispatchGesture 是否存在 */
    @Volatile private var gestureInFlight = false

    /** 最近一次手势提交时间，配合超时兜底 */
    private var gestureSubmitAt = 0L

    private var indexedData: Any? = null
    private var indexedRules: List<SjRuleSpec>? = null
    private val rulesByApp = HashMap<String, List<SjRuleSpec>>()
    private var lastScanAt = 0L
    private var lastScanKey = ""
    private var missKey = ""
    private var missAt = 0L
    private var missRootSig = ""

    /** 页面指纹：类名 + 直接子节点数，两次属性读取即可跟上白屏→广告的过渡 */
    private fun rootSig(root: AccessibilityNodeInfo): String =
        "${root.className?.toString().orEmpty()}|${runCatching { root.childCount }.getOrDefault(0)}"

    /** 规则快照变化时重建按包名索引；未变化时零分配复用 */
    private fun indexOf(data: Any?, rules: List<SjRuleSpec>): HashMap<String, List<SjRuleSpec>> {
        if (indexedData !== data || indexedRules !== rules) {
            rulesByApp.clear()
            for (spec in rules) {
                if (spec.packageName.isEmpty() || !spec.status) continue
                val pkg = spec.packageName
                val prev = rulesByApp[pkg]
                rulesByApp[pkg] = if (prev == null) listOf(spec) else prev + spec
            }
            indexedData = data
            indexedRules = rules
            missKey = ""
            missAt = 0L
        }
        return rulesByApp
    }

    // ---- 1.8.0 可观测性：匹配明细写入 commonMain 的 SjMatchLog，供调试面板读取 ----
    private fun recordDetail(detail: SjMatchDetail) = SjMatchLog.record(detail)

    /**
     * 应用级分数门槛（1.8.0 阈值自适应）：来自 Store 的按应用覆盖，
     * 高于规则自身门槛时生效。0 表示无覆盖。读内存快照，无 IO。
     */
    private fun appThreshold(appId: String): Int = SjFingerStore.snapshot().appMinScores[appId] ?: 0

    /** 把应用级门槛合并进规则的 minScore（取高者）。无覆盖时原样返回，零分配。 */
    private fun withAppThreshold(spec: SjRuleSpec, appId: String): SjRuleSpec {
        val floor = appThreshold(appId)
        return if (floor > spec.effMinScore) spec.copy(minScore = floor) else spec
    }

    /** 单个任务组的执行状态。 */
    private data class GroupRunState(
        val group: SjFingerGroup,
        var stepIndex: Int = 0,
        /** 进入当前步骤的时间，用于「等页面」超时判定与步骤最小间隔。 */
        var stepEnterAt: Long = 0L,
        /** 启动延迟结束、可以开始找第 1 步的时间。触发时 = now + startDelayMs。 */
        val readyAt: Long = 0L,
        /** 当前步骤已重试次数。 */
        var retries: Int = 0,
        /** 触发执行时的应用，用于同应用约束。 */
        val appId: String = "",
        /** 上一步命中节点的文字，供后续步骤用 {prevText} 占位符引用。 */
        var prevText: String = "",
        /** 上一步命中节点的描述，供后续步骤用 {prevDesc} 占位符引用。 */
        var prevDesc: String = "",
        /** 1.8.0p：当前步骤最近一次未命中的页面指纹与时间，150ms 内同指纹不重复扫树。 */
        var lastMissSig: String = "",
        var lastMissAt: Long = 0L,
    )

    /** 启动时加载 Store（幂等，可 suspend 由 App 初始化链调用）。 */
    suspend fun ensureLoaded() {
        if (!loaded.compareAndSet(false, true)) return
        SjFingerStore.load()
        SjFingerStore.finalizeMigration()
    }

    /** 总开关是否打开。 */
    fun enabled(): Boolean = SjFingerStore.snapshot().fingerEnabled

    /**
     * 该应用的明鉴引擎（闪净一指）是否参与。
     *
     * 方案一：明鉴与词捕 / GKD 平级，是独立的第三路开关，默认全开。
     * 关掉某应用的明鉴即不跑它的一指规则与任务组，与规则态无关。
     * 判定收敛到 AppPolicies.fingerOn，每帧读一次内存态 StateFlow，无 IO、无 IPC。
     */
    private fun fingerAllows(appId: String): Boolean =
        AppPolicies.fingerOn(SettingsRepository.settings.value, appId)

    /**
     * 该应用是否允许视觉证据（找图 / 找色 / OCR）。
     *
     * 一指与词捕兜底共用的抓屏允许开关：抓屏 + 像素比对是最贵的一路，光有全局总闸不够 ——
     * 用户想「这个应用的指法照跑，但别为它截图」时没有落点。判定与明鉴同构
     * （显式关 → 显式开 → 跟随 defaultVisionOn），读内存态 StateFlow，无 IO、无 IPC。
     */
    private fun visionAllows(appId: String): Boolean =
        AppPolicies.visionOn(SettingsRepository.settings.value, appId)

    /**
     * 无障碍事件入口。由 A11yService 在词捕之后调用（非 suspend）。
     * 只处理窗口内容变化类事件：进入新页面、列表刷新时匹配一次。
     */
    fun onA11yEvent(service: AccessibilityService) {
        if (!enabled()) return
        val now = System.currentTimeMillis()

        // 1.8.0r 息屏停机：息屏期间不取树、不推进任务组、不点屏；
        // 清掉在途任务组，避免解锁后接着旧步骤误点。
        // isInteractive 由上游 initScreenEvents() 的息屏/解锁广播维护，并已按 PowerManager 校正。
        if (!isInteractive) {
            activeRun = null
            return
        }

        // 1.8.0r 手势在途等待：dispatchGesture 是异步的，等系统回调确认完成/取消后再处理下一帧，
        // 避免手势叠加和任务组步骤按固定 stepDelayMs 盲推进导致错位。
        // 回调不来时按 GESTURE_WAIT_TIMEOUT_MS 超时放行（与上游 awaitGesture 同口径）。
        if (gestureInFlight) {
            if (now - gestureSubmitAt < GESTURE_WAIT_TIMEOUT_MS) return
            gestureInFlight = false
        }

        val data = SjFingerStore.snapshot()
        val groups = data.groups
        val rules = SjFingerStore.rules()

        val root = AndroidAutomationSessions.getRoot() ?: return
        val top = li.gkd.app.matching.input.currentTopActivity
        val packageName = top.appId
        if (packageName.isBlank()) return
        val activityName = top.activityId

        // 方案一：明鉴是该应用独立的一路开关，关掉即不跑一指规则与任务组；
        // 与规则态 / 词捕无关，两路各走各的通道，互不干扰。
        if (!fingerAllows(packageName)) {
            // 明鉴关闭期间也推进 lastSeenAppId，避免用户临时开回时被误判成「刚进入应用」，
            // 触发任务组的 ON_ENTER。
            lastSeenAppId = packageName
            activeRun = null
            return
        }

        val metrics = service.resources.displayMetrics
        val screen = SjScreen(metrics.widthPixels, metrics.heightPixels)
        val adapter = FingerNodeAdapter()

        // 任务组优先：仅在「有组正在执行」或「本次触发了某个组」时消费事件；
        // 否则照常跑单条规则，两套功能互不饿死。任务组路径不做节流，保证步骤推进及时。
        if (activeRun != null || groups.isNotEmpty()) {
            if (onGroupEvent(service, groups, root, adapter, screen, packageName, activityName, now)) {
                return
            }
        }

        val index = indexOf(data, rules)
        val candidates = index[packageName].orEmpty()
        if (candidates.isEmpty()) return

        val key = "$packageName|${activityName.orEmpty()}"
        val sig = rootSig(root)
        // L1 事件节流：同一应用同一界面密集内容变化，120ms 内只跑一轮；
        // 换应用 / 换 Activity 时 key 变化，立即放行。
        if (key == lastScanKey && now - lastScanAt < CONTENT_GAP_MS) return
        // L3 未命中缓存：页面指纹没变、400ms 内已确认全部指法未命中，跳过整轮。
        // 只挡「未命中」；一旦有命中、发出动作或规则变更即失效，绝不跨帧复用节点对象。
        if (key == missKey && sig == missRootSig && now - missAt < MISS_CACHE_MS) return
        lastScanKey = key
        lastScanAt = now

        // L2 帧内一次取树：N 条指法共用同一份节点表，省掉 N-1 次跨进程遍历
        val frameNodes = SjMatcher.collectNodes(root, adapter)
        var anyHit = false
        for (spec in candidates) {
            // 归属先行：activity 收紧时参与，留空则整个应用都参与
            if (!spec.activityName.isNullOrBlank() && spec.activityName != activityName) continue

            // 阈值自适应：应用级门槛与规则自身门槛取高者
            val effectiveSpec = withAppThreshold(spec, packageName)
            val match =
                SjMatcher.findIn(
                    spec = effectiveSpec,
                    nodes = frameNodes,
                    adapter = adapter,
                    screen = screen,
                    onDetail = { recordDetail(it) },
                    appId = packageName,
                    activityName = activityName,
                ) ?: continue
            anyHit = true
            val node = match.node
            val ruleKey = stableRuleKey(spec)

            // 机制计数：判断这一条此刻是否还允许触发
            val state = states.getOrPut(ruleKey) { RuleState() }
            val scope = scopeOf(spec, packageName, activityName)
            if (state.scopeKey != scope) {
                state.scopeKey = scope
                state.fired = 0
            }
            if (!allowed(spec, state, now)) continue

            val x = node.publicBounds().centerX()
            val y = node.publicBounds().centerY()
            val target =
                SkipDispatcher.Target(
                    appId = packageName,
                    activityId = activityName,
                    source = SOURCE_FINGER,
                    x = x,
                    y = y,
                )
            // 跨通道去重 + 自有冷却
            val fp = "$packageName/${activityName.orEmpty()}@$x,$y"
            if (fp == lastFingerprint && now - lastActionAt < COOLDOWN_MS) continue

            val consumed =
                SkipDispatcher.dispatchNow(target) { perform(spec, node, service, x, y) }
            if (consumed == SkipDispatcher.Result.Dispatched) {
                state.fired++
                state.lastActionAt = now
                lastFingerprint = fp
                lastActionAt = now
                // 动作已发出：未命中缓存作废，下一帧重新看页面
                missKey = ""
                missAt = 0L
                // 只匹配不点档不写动作记录之外，其余都记；记账本身与 GKD 一致
                if (spec.mechanismType != SjRuleSpec.MECHANISM_PROPERTY) {
                    writeRecord(packageName, activityName)
                }
            }
        }
        if (!anyHit) {
            // 1.8.2a M1：节点树没命中时，才懒抓一帧跑视觉证据；默认关闭零开销。
            schedulePixelFallback(service, candidates, screen, packageName, activityName)
            missKey = key
            missAt = now
            missRootSig = sig
        }
    }

    /**
     * 视觉证据兜底：只在视觉识别总开关打开、该应用没单独关掉视觉证据、
     * 节点树全未命中、且有像素规则时异步取帧。
     * 取帧是回调式异步，不能阻塞无障碍事件回调；同帧只点一个像素目标，避免抢屏。
     * 任务组状态机对时序敏感，仍走节点树，不接入视觉证据。
     */
    private fun schedulePixelFallback(
        service: AccessibilityService,
        candidates: List<SjRuleSpec>,
        screen: li.gkd.app.sjrule.SjScreen,
        packageName: String,
        activityName: String?,
    ) {
        if (!SjVisionStore.snapshot().visionEnabled) return
        // 单应用先拦：这里返回就根本不申请帧，省电也省 MediaProjection 会话
        if (!visionAllows(packageName)) return
        val pixelSpecs =
            candidates.filter {
                it.status && it.hasPixel &&
                    (it.activityName.isNullOrBlank() || it.activityName == activityName)
            }
        if (pixelSpecs.isEmpty()) return
        if (!pixelInFlight.compareAndSet(false, true)) return
        appScope.launchLogged {
            try {
                val frame = SjVisionRuntime.acquireFrame(service, screen) ?: return@launchLogged
                // 取帧期间用户可能切了应用或改了开关，这里再核一遍
                if (!enabled() || !isInteractive || !fingerAllows(packageName)) return@launchLogged
                if (!visionAllows(packageName) || !SjVisionStore.snapshot().visionEnabled) return@launchLogged
                for (spec in pixelSpecs) {
                    val effective = withAppThreshold(spec, packageName)
                    val hit =
                        SjVisionRuntime.matchPixel(
                            frame, effective, packageName, activityName,
                        ) ?: continue
                    val t = System.currentTimeMillis()
                    val ruleKey = stableRuleKey(spec)
                    val state = states.getOrPut(ruleKey) { RuleState() }
                    val scope = scopeOf(spec, packageName, activityName.orEmpty())
                    if (state.scopeKey != scope) {
                        state.scopeKey = scope
                        state.fired = 0
                    }
                    if (!allowed(spec, state, t)) continue
                    val (x, y) = SjPixelMatch.anchorPoint(hit, spec.pixelAnchor)
                    val fp = "$packageName/${activityName.orEmpty()}@$x,$y"
                    if (fp == lastFingerprint && t - lastActionAt < COOLDOWN_MS) continue
                    val target =
                        SkipDispatcher.Target(
                            appId = packageName,
                            activityId = activityName.orEmpty(),
                            source = SOURCE_FINGER,
                            x = x,
                            y = y,
                        )
                    val consumed =
                        SkipDispatcher.dispatchNow(target) {
                            if (spec.mechanismType == SjRuleSpec.MECHANISM_PROPERTY) {
                                true
                            } else if (spec.delayTime > 0) {
                                appScope.launchLogged {
                                    delay(spec.delayTime)
                                    firePixelAction(spec, service, x, y)
                                }
                                true
                            } else {
                                firePixelAction(spec, service, x, y)
                            }
                        }
                    if (consumed == SkipDispatcher.Result.Dispatched) {
                        state.fired++
                        state.lastActionAt = t
                        lastFingerprint = fp
                        lastActionAt = t
                        missKey = ""
                        missAt = 0L
                        if (spec.mechanismType != SjRuleSpec.MECHANISM_PROPERTY) {
                            writeRecord(packageName, activityName)
                        }
                        break
                    }
                }
            } finally {
                pixelInFlight.set(false)
            }
        }
    }

    /** 像素命中没有节点可点，统一按屏幕坐标发手势。 */
    private fun firePixelAction(
        spec: SjRuleSpec,
        service: AccessibilityService,
        x: Int,
        y: Int,
    ): Boolean =
        when (spec.doType) {
            SjRuleSpec.DO_BACK ->
                runCatching { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
                    .getOrDefault(false)
            SjRuleSpec.DO_LONG_CLICK -> clickAt(service, x, y, 600L)
            else -> clickAt(service, x, y)
        }

    // ================================================================ 任务组状态机

    /**
     * 任务组事件处理。一次事件只做三件事之一：推进正在跑的组 / 启动一个新组 / 什么都不做。
     *
     * 触发与推进都只认「窗口内容变化」这一帧的语义树，复用 [SjMatcher] 与 [invokeAction]，
     * 不碰 GKD 引擎。所有状态在内存，重启清零。
     */
    /** 返回 true 表示本次事件被任务组消费（正在执行或刚启动），单条规则应跳过。 */
    private fun onGroupEvent(
        service: AccessibilityService,
        groups: List<SjFingerGroup>,
        root: AccessibilityNodeInfo,
        adapter: FingerNodeAdapter,
        screen: SjScreen,
        packageName: String,
        activityName: String?,
        now: Long,
    ): Boolean {
        // 应用进入检测对所有分支都要更新，否则组跑完那一帧会把「进入」标记吃掉。
        val entered = packageName != lastSeenAppId
        lastSeenAppId = packageName

        val running = activeRun
        if (running != null) {
            // 同应用约束：离开触发时的应用即中止复位。
            if (packageName != running.appId) {
                activeRun = null
                return false
            }
            advanceRun(running, service, root, adapter, screen, activityName, now)
            return true
        }
        // 没有正在跑的组：检查每个启用组的触发条件。
        for (group in groups) {
            if (!group.enabled || group.steps.isEmpty()) continue
            if (group.packageName != packageName) continue
            val triggerEnter =
                group.trigger and SjGroupTrigger.ON_ENTER != 0 && entered
            val triggerInterval =
                group.trigger and SjGroupTrigger.INTERVAL != 0 &&
                    now - (groupLastRunAt[group.id] ?: 0L) >= group.intervalMs
            if (triggerEnter || triggerInterval) {
                // 启动延迟：按这个词捕已学到的开屏习惯动态调整，
                // 期间状态机挂起但不超时，到点后才开始找第 1 步。
                val delay = effectiveStartDelay(group, packageName)
                var readyAt = now + delay
                // 词捕刚刚点过跳过：让开屏跳转落定，避免拿过渡中的树误匹配
                val yieldToKeyword = now - KeywordSkipEngine.lastClickedWallAt() < 700L
                if (yieldToKeyword) readyAt += 300L
                SjGroupRunLog.record(
                    appId = packageName,
                    groupName = group.name,
                    stage = "start",
                    stepCount = group.steps.size,
                    detail = "起步延迟 ${delay}ms" + (if (yieldToKeyword) " · 词捕让路 +300ms" else ""),
                )
                activeRun =
                    GroupRunState(
                        group = group,
                        stepEnterAt = readyAt,
                        readyAt = readyAt,
                        appId = packageName,
                    )
                // 启动这一帧不推进，等下一个事件，避免刚进页面节点还没稳就点。
                return true
            }
        }
        return false
    }

    /**
     * 任务组启动延迟（三路协同）：读词捕自学习画像，不改组配置、旧数据零迁移。
     *   · 学会「没有开屏广告」：最多等 300ms，进应用即跑签到；
     *   · 学会「广告来得晚」：至少等 命中延迟 + 300ms，等广告跳完再起步；
     *   · 其余：沿用组自身 startDelayMs（默认 2 秒）。
     */
    private fun effectiveStartDelay(group: SjFingerGroup, appId: String): Long {
        val habit = SjKeywordStore.habitOf(appId)
        return when {
            habit.noAd -> minOf(group.startDelayMs, 300L)
            habit.isLate -> maxOf(group.startDelayMs, habit.minHitDelayMs + 300L)
            else -> group.startDelayMs
        }
    }

    /** 推进当前组一步。 */
    private fun advanceRun(
        run: GroupRunState,
        service: AccessibilityService,
        root: AccessibilityNodeInfo,
        adapter: FingerNodeAdapter,
        screen: SjScreen,
        activityName: String?,
        now: Long,
    ) {
        val group = run.group
        val step = group.steps.getOrNull(run.stepIndex)
        if (step == null) {
            finishRun(run, now)
            return
        }

        // ① 启动延迟：只对第 1 步生效。进应用后先等 startDelayMs 让词捕 / GKD
        //    把开屏广告跳完，期间不找节点、不点、不计时超时。
        if (run.stepIndex == 0 && now < run.readyAt) return

        // ② 「等页面」衔接——真正查 Activity：抓取步骤时记录了目标 activityName，
        //    当前不在那一页就当作页面还没到，继续等（不拿开屏页的节点去误匹配）。
        //    这一步之前只靠 matcher 指纹，注释说查 Activity 却没查，开屏页容易空等或误碰。
        val pageNotReady =
            !step.activityName.isNullOrBlank() && step.activityName != activityName
        if (pageNotReady) {
            if (now - run.stepEnterAt > group.pageWaitTimeoutMs) {
                handleStepFailure(run, now, if (run.retries == 0) "等待目标页面超时" else "重试仍失败")
            }
            return
        }

        // ③ 在目标页上找节点。匹配不到同样继续等，超过 pageWaitTimeoutMs 按失败档位处理。
        //    数据传递：把上一步命中的文字/描述填进本步的 {prevText}/{prevDesc} 占位符。
        //    1.8.0p 轻量节流：同一步、同页面指纹 150ms 内的连续未中不取树、不扫节点、不写明细；
        //    超时判定与命中路径每帧照常，rootSig 变化立即放行。
        val effectiveStep = resolveStep(step, run, adapter)
        val sig = rootSig(root)
        val inMissWindow = sig == run.lastMissSig && now - run.lastMissAt < GROUP_MISS_GAP_MS
        val stepNo = run.stepIndex + 1
        val match =
            if (inMissWindow) {
                null
            } else {
                SjMatcher.find(
                    spec = withAppThreshold(effectiveStep, run.appId),
                    root = root,
                    adapter = adapter,
                    screen = screen,
                    onDetail = { recordDetail(it.copy(channel = "group", stepNo = stepNo)) },
                    appId = run.appId,
                    activityName = activityName,
                )
            }
        if (match == null) {
            run.lastMissSig = sig
            run.lastMissAt = now
            if (now - run.stepEnterAt > group.pageWaitTimeoutMs) {
                handleStepFailure(run, now, if (run.retries == 0) "等待页面/匹配超时" else "重试仍失败")
            }
            return
        }
        // 命中后清掉未中节流窗口，确保下一步（或本步后续帧）立即按真实节点判定
        run.lastMissSig = ""
        run.lastMissAt = 0L
        val node = match.node
        // 命中后记录文字/描述，供下一步引用（用 anchor：真正匹配上的那个节点）
        run.prevText = adapter.strValue(match.anchor, "text") ?: ""
        run.prevDesc = adapter.strValue(match.anchor, "desc") ?: ""
        val x = node.publicBounds().centerX()
        val y = node.publicBounds().centerY()

        // 固定步骤间隔：命中后到点才允许点，给页面切换留时间。
        if (now - run.stepEnterAt < group.stepDelayMs) return

        val isLast = run.stepIndex >= group.steps.lastIndex
        invokeAction(step, node, service, x, y)
        val hitText = run.prevText.ifEmpty { run.prevDesc }
        SjGroupRunLog.record(
            appId = run.appId,
            groupName = group.name,
            stage = "step",
            step = stepNo,
            stepCount = group.steps.size,
            detail = if (hitText.isEmpty()) step.doTypeText else "${step.doTypeText} · $hitText",
        )
        if (isLast) {
            finishRun(run, now)
        } else {
            run.stepIndex++
            run.stepEnterAt = now
            run.retries = 0
        }
    }

    /** 某一步失败：按组的失败处理档位处置。 */
    private fun handleStepFailure(run: GroupRunState, now: Long, reason: String) {
        val stepNo = run.stepIndex + 1
        when (run.group.onTimeout) {
            SjGroupOnTimeout.RETRY ->
                if (run.retries < run.group.retryCount) {
                    run.retries++
                    run.stepEnterAt = now // 重新计时，下一帧再试
                    run.lastMissSig = ""
                    run.lastMissAt = 0L
                    SjGroupRunLog.record(
                        run.appId, run.group.name, "retry", stepNo, run.group.steps.size,
                        "第 ${run.retries} 次重试 · $reason",
                    )
                    return
                }
            SjGroupOnTimeout.SKIP ->
                if (run.stepIndex < run.group.steps.lastIndex) {
                    run.stepIndex++
                    run.stepEnterAt = now
                    run.retries = 0
                    run.lastMissSig = ""
                    run.lastMissAt = 0L
                    SjGroupRunLog.record(
                        run.appId, run.group.name, "skip", stepNo, run.group.steps.size, reason,
                    )
                    return
                }
        }
        // STOP 或重试/跳过用尽：整体停止复位。
        SjGroupRunLog.record(run.appId, run.group.name, "fail", stepNo, run.group.steps.size, reason)
        activeRun = null
    }

    /**
     * 数据传递（1.8.0 P1-6）：把上一步命中的文字/描述填进本步的占位符。
     * 支持 {prevText} / {prevDesc}，出现在 text/desc/excludeText 字段里。
     * 没有占位符或上一步无可用值时原样返回，零分配。
     */
    private fun resolveStep(
        step: SjRuleSpec,
        run: GroupRunState,
        adapter: FingerNodeAdapter,
    ): SjRuleSpec {
        val hasPrev = run.prevText.isNotEmpty() || run.prevDesc.isNotEmpty()
        if (!hasPrev) return step
        fun fill(value: String?): String? {
            if (value.isNullOrEmpty()) return value
            var out = value
            if (run.prevText.isNotEmpty()) out = out.replace("{prevText}", run.prevText)
            if (run.prevDesc.isNotEmpty()) out = out.replace("{prevDesc}", run.prevDesc)
            return out
        }
        return step.copy(
            text = fill(step.text),
            contentDescription = fill(step.contentDescription),
            excludeText = fill(step.excludeText),
        )
    }

    /** 从节点读一个字符串属性（供数据传递记录命中文字）。 */
    private fun FingerNodeAdapter.strValue(node: AccessibilityNodeInfo, name: String): String? =
        (getAttr(node, name) as? CharSequence)?.toString()?.takeIf { it.isNotEmpty() }

    /** 组执行完成：记录时间、写一次触发记录、复位。 */
    private fun finishRun(run: GroupRunState, now: Long) {
        groupLastRunAt[run.group.id] = now
        SjGroupRunLog.record(
            run.group.packageName, run.group.name, "done",
            stepCount = run.group.steps.size,
        )
        writeRecord(run.group.packageName, null)
        activeRun = null
    }

    /** 计算这条规则的计数作用域。 */
    private fun scopeOf(spec: SjRuleSpec, packageName: String, activityName: String?): String =
        when (spec.mechanismType) {
            SjRuleSpec.MECHANISM_APP -> "app:$packageName"
            SjRuleSpec.MECHANISM_ALWAYS -> "always:$packageName"
            else -> "page:$packageName/${activityName.orEmpty()}"
        }

    /** 这条规则此刻是否允许触发（次数上限 + 冷却 + 命中延迟由 perform 处理）。 */
    private fun allowed(spec: SjRuleSpec, state: RuleState, now: Long): Boolean {
        // 只匹配不点：不消耗次数、不受冷却拦截，每次命中都记账
        if (spec.mechanismType == SjRuleSpec.MECHANISM_PROPERTY) return true
        // 冷却：两次动作间隔
        if (spec.actionCdTime > 0 && now - state.lastActionAt < spec.actionCdTime) return false
        // 次数上限：0 表示不限；不限次数档 0/1 都算不限，≥2 才按填的来
        val limit =
            when (spec.mechanismType) {
                SjRuleSpec.MECHANISM_ALWAYS -> spec.frequency.takeIf { it > 1 } ?: 0
                else -> spec.frequency
            }
        if (limit > 0 && state.fired >= limit) return false
        return true
    }

    /** 执行动作。返回是否消费了本次命中（供 SkipDispatcher / 记账判定）。 */
    private fun perform(
        spec: SjRuleSpec,
        node: AccessibilityNodeInfo,
        service: AccessibilityService,
        x: Int,
        y: Int,
    ): Boolean {
        // 只匹配不点：不碰屏幕，但算一次"动作"让去重与记账生效
        if (spec.mechanismType == SjRuleSpec.MECHANISM_PROPERTY) return true
        // 命中延迟：本次命中照常消费（计数/去重/记账立即生效），动作延后执行。
        // 延迟后节点可能已失效，因此坐标/返回键这类不依赖节点；节点点击失败则降级为坐标点击。
        if (spec.delayTime > 0) {
            val px = x
            val py = y
            appScope.launchLogged {
                delay(spec.delayTime)
                invokeAction(spec, node, service, px, py)
            }
            return true
        }
        return invokeAction(spec, node, service, x, y)
    }

    /** 真正把动作打到屏幕上。 */
    private fun invokeAction(
        spec: SjRuleSpec,
        node: AccessibilityNodeInfo,
        service: AccessibilityService,
        x: Int,
        y: Int,
    ): Boolean {
        return when (spec.doType) {
            SjRuleSpec.DO_BACK ->
                runCatching {
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                }.getOrDefault(false)
            SjRuleSpec.DO_LONG_CLICK ->
                runCatching { node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) }
                    .getOrDefault(false)
            SjRuleSpec.DO_CLICK_POSITION -> clickAt(service, x, y)
            else -> // DO_CLICK
                runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                    .getOrDefault(false)
        }
    }

    /** 触发记录：复用订阅记录管线，subsId 用一指专用负数。 */
    private fun writeRecord(appId: String, activityId: String?) {
        if (appId.isEmpty()) return
        val input =
            ActionRecordInput(
                appId = appId,
                activityId = activityId,
                subsId = SUBS_ID_FINGER,
                subsVersion = 1,
                groupKey = 0,
                groupType = 0,
                ruleIndex = 0,
                ruleKey = 0,
                time = System.currentTimeMillis(),
            )
        appScope.launchLogged { RuntimeRecordRepository.recordAction(input) }
    }

    /** 在屏幕坐标发一次真实触摸；等系统回调确认完成/取消后再放行下一帧（1.8.0r）。 */
    private fun clickAt(service: AccessibilityService, x: Int, y: Int, duration: Long = 40L): Boolean =
        runCatching {
            val path =
                Path().apply {
                    moveTo(x.toFloat(), y.toFloat())
                }
            val stroke = GestureDescription.StrokeDescription(path, 0, duration)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            // 先置在途再提交，避免回调先到、状态后写导致空等超时；提交失败立即复位。
            gestureInFlight = true
            gestureSubmitAt = System.currentTimeMillis()
            val submitted =
                service.dispatchGesture(
                    gesture,
                    object : AccessibilityService.GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription) {
                            gestureInFlight = false
                        }

                        override fun onCancelled(gestureDescription: GestureDescription) {
                            gestureInFlight = false
                        }
                    },
                    null,
                )
            if (!submitted) gestureInFlight = false
            submitted
        }.getOrDefault(false).also {
            if (!it) gestureInFlight = false
        }

    fun clearStates() {
        states.clear()
        lastFingerprint = ""
        lastActionAt = 0L
        activeRun = null
        groupLastRunAt.clear()
        lastSeenAppId = ""
        missKey = ""
        missAt = 0L
        lastScanKey = ""
        lastScanAt = 0L
        gestureInFlight = false
        gestureSubmitAt = 0L
        SjMatchLog.clear()
        SjGroupRunLog.clear()
    }

    const val SOURCE_FINGER = "finger"
    const val SUBS_ID_FINGER = -1001L

    /** 轻量节点读取：只实现 SjMatcher 需要的四个方法，直接读 AccessibilityNodeInfo。 */
    private class FingerNodeAdapter : SjNodeAdapter<AccessibilityNodeInfo> {
        override fun getAttr(target: Any, name: String): Any? {
            val node = target as? AccessibilityNodeInfo ?: return null
            return when (name) {
                "id" -> node.viewIdResourceName
                "text" -> node.text
                "desc" -> node.contentDescription
                "clickable" -> node.isClickable
                "longClickable" -> node.isLongClickable
                "visibleToUser" -> node.isVisibleToUser
                "parent" -> node.parent
                "left" -> node.publicBounds().left
                "top" -> node.publicBounds().top
                "right" -> node.publicBounds().right
                "bottom" -> node.publicBounds().bottom
                else -> null
            }
        }

        override fun getName(node: AccessibilityNodeInfo): String? = node.className?.toString()

        override fun getParent(node: AccessibilityNodeInfo): AccessibilityNodeInfo? = node.parent

        override fun getDescendants(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> =
            sequence {
                val stack = (0 until node.childCount).mapNotNull { node.getChild(it) }.toMutableList()
                stack.reverse()
                while (stack.isNotEmpty()) {
                    val cur = stack.removeAt(stack.lastIndex)
                    yield(cur)
                    for (i in cur.childCount - 1 downTo 0) {
                        cur.getChild(i)?.let { stack.add(it) }
                    }
                }
            }
    }
}
