package li.gkd.app.settings

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import li.gkd.app.app.applicationScope
import li.gkd.app.logging.LogUtils
import li.gkd.app.matching.MatchInvalidationReason
import li.gkd.app.matching.MatchingRuntime
import li.gkd.app.platform.requestAutomatorRestart
import li.gkd.app.platform.requestCompanionServiceUpdate
import li.gkd.app.storage.appStorage

private class PreparedValueRestore(
    val begin: suspend () -> Unit,
    val finish: suspend (committed: Boolean) -> Unit,
    val awaitPersistence: suspend () -> Unit,
)

private class PersistedValue<T>(
    val filename: String,
    private val storage: SettingsStorage,
    private val decode: (String?) -> T,
    private val encode: (T) -> String,
    private val scope: CoroutineScope,
    private val decodeBackup: (String) -> T = decode,
) : SynchronizedObject() {
    private data class WriteRequest<T>(
        val version: Long,
        val value: T,
    )

    private data class WriteResult(
        val version: Long,
        val error: Throwable?,
    )

    private val mutableState =
        MutableStateFlow(
            // 加固：配置文件损坏（手改、写一半断电、跨版本字段冲突）时不能直接崩在启动路径上，
            // 解码失败就退回默认值，并记一条日志。
            runCatching { storage.readValue(filename, decode) }
                .getOrElse { error ->
                    LogUtils.e("Settings read failed: $filename", error)
                    decode(null)
                },
        )
    val state: StateFlow<T>
        field = mutableState

    private val writeRequests = Channel<WriteRequest<T>>(Channel.CONFLATED)
    private val writeResult = MutableStateFlow(WriteResult(version = 0, error = null))
    private var currentVersion = 0L
    private val saveMutex = Mutex()

    private class RollbackState<T>(var value: T)

    private var rollbackState: RollbackState<T>? = null

    init {
        scope.launch(Dispatchers.IO) {
            for (request in writeRequests) {
                val result =
                    try {
                        storage.writeAtomically(filename, encode(request.value))
                        WriteResult(request.version, null)
                    } catch (e: Exception) {
                        WriteResult(request.version, e)
                    }
                writeResult.value = result
                result.error?.let { error ->
                    LogUtils.e("Settings write failed: $filename", error)
                }
            }
        }
    }

    fun encodeCurrent(): String = encode(state.value)

    fun prepareRestore(text: String): PreparedValueRestore {
        val restored = decodeBackup(text)
        var started = false
        return PreparedValueRestore(
            begin = {
                saveMutex.withLock {
                    synchronized(this) {
                        check(rollbackState == null) { "设置恢复已在进行: $filename" }
                        rollbackState = RollbackState(mutableState.value)
                        started = true
                        mutableState.value = restored
                        enqueue(restored)
                    }
                }
            },
            finish = { committed ->
                saveMutex.withLock {
                    synchronized(this) {
                        if (started) {
                            val rollback = checkNotNull(rollbackState).value
                            rollbackState = null
                            started = false
                            if (!committed) {
                                mutableState.value = rollback
                                enqueue(rollback)
                            }
                        }
                    }
                }
            },
            awaitPersistence = ::awaitPersistence,
        )
    }

    // Enter the per-file queue in call order; the application owns the accepted save.
    suspend fun save(transform: (T) -> T) =
        scope
            .async(start = CoroutineStart.UNDISPATCHED) {
                saveMutex.withLock {
                    val value = transform(mutableState.value)
                    synchronized(this@PersistedValue) { enqueue(value) }
                    awaitPersistence()
                    synchronized(this@PersistedValue) {
                        rollbackState?.let { it.value = transform(it.value) }
                        mutableState.value = value
                    }
                }
            }
            .await()

    fun update(transform: (T) -> T) =
        synchronized(this) {
            val value = transform(mutableState.value)
            // Keep later commands on both outcomes, without holding a lock across disk I/O.
            // Like MutableStateFlow.update, transforms must be pure and may run more than once.
            rollbackState?.let { it.value = transform(it.value) }
            mutableState.value = value
            enqueue(value)
        }

    suspend fun awaitPersistence() {
        val targetVersion = synchronized(this) { currentVersion }
        val result = writeResult.first { it.version >= targetVersion }
        result.error?.let { throw SettingsWriteException(filename, it) }
    }

    private fun enqueue(value: T) {
        currentVersion += 1
        val request = WriteRequest(currentVersion, value)
        check(writeRequests.trySend(request).isSuccess) { "设置写入队列已关闭: $filename" }
    }
}

enum class ScreenshotConfigResult {
    Unchanged,
    Saved,
    InvalidApp,
    InvalidSelector,
}

object SettingsRepository {
    fun saveHttpServerPort(value: String): Boolean {
        val port = value.toIntOrNull()?.takeIf { it in 1000..65535 } ?: return false
        if (settings.value.httpServerPort != port) updateSettings { it.copy(httpServerPort = port) }
        return true
    }

    suspend fun saveActionToast(enabled: Boolean, useSystemToast: Boolean, text: String): Boolean {
        require(text.isNotEmpty() && text.length <= 64)
        val store = settings.value
        val changed =
            store.toastWhenClick != enabled ||
                store.useSystemToast != useSystemToast ||
                store.actionToast != text
        updateSettings {
            it.copy(toastWhenClick = enabled, useSystemToast = useSystemToast, actionToast = text)
        }
        settingsValue.awaitPersistence()
        return changed
    }

    suspend fun saveNotificationText(
        titleEnabled: Boolean,
        subtitleEnabled: Boolean,
        title: String,
        text: String,
    ): Boolean {
        val store = settings.value
        val changed =
            store.useCustomNotifText != titleEnabled ||
                store.useCustomNotifSubtitle != subtitleEnabled ||
                store.customNotifTitle != title ||
                store.customNotifText != text
        updateSettings {
            it.copy(
                useCustomNotifText = titleEnabled,
                useCustomNotifSubtitle = subtitleEnabled,
                customNotifTitle = title,
                customNotifText = text,
            )
        }
        settingsValue.awaitPersistence()
        return changed
    }

    fun setBlockA11yAppListEnabled(enabled: Boolean) {
        updateSettings { it.copy(enableBlockA11yAppList = enabled) }
        if (!enabled) requestAutomatorRestart()
    }

    private val storage by lazy { FileSettingsStorage(appStorage().store) }
    private val scope
        get() = applicationScope()

    private val restoreMutex = Mutex()
    private val termsMutex = Mutex()
    val termsAccepted: StateFlow<Boolean>
        field = createTermsAcceptedFlow(storage)

    suspend fun acceptTerms() = termsMutex.withLock {
        if (!termsAccepted.value) {
            withContext(Dispatchers.IO) { storage.writeAtomically("terms_accepted.txt", "true") }
            termsAccepted.value = true
        }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    private fun decodeSettings(text: String): SettingsStore {
        val decoded =
            json.decodeFromJsonElement(
                SettingsStore.serializer(),
                JsonObject(
                    json
                        .encodeToJsonElement(SettingsStore.serializer(), defaultSettings())
                        .jsonObject
                        .filterKeys { key ->
                            key in setOf("actionToast", "customNotifTitle", "updateChannel")
                        } + json.parseToJsonElement(text).jsonObject,
                ),
            )
        // 老版本把默认提示文案写成了 "GKD"，更早的版本写的是旧品牌名，这里一次性换成现在的名字
        fun fixLabel(value: String): String {
            val v = value.trim()
            return if (v == "GKD" || v == "灵犀跳跃") "闪净" else value
        }
        // 旧版把所有自定义词塞在一个字符串里，这里一次性拆成逐条列表。
        // 迁移只在列表为空时发生；界面保存新格式时会清空 keywordText，不会把旧数据读回来。
        fun migrateItems(s: SettingsStore): List<KeywordItem> {
            if (s.keywordItems.isNotEmpty()) return s.keywordItems
            if (s.keywordText.isBlank()) return emptyList()
            return s.keywordText
                .split('\n', ',', '，', '、', ';', '；')
                .map { it.trim() }
                .filter { it.length in 2..10 }
                .distinct()
                .take(6)
                .map { KeywordItem(it) }
        }
        return decoded.copy(
            actionToast = fixLabel(decoded.actionToast),
            customNotifTitle = fixLabel(decoded.customNotifTitle),
            keywordItems = migrateItems(decoded),
        )
    }

    private val settingsValue by lazy {
        PersistedValue(
            filename = "store.json",
            storage = storage,
            decode = { text ->
                text?.let(::decodeSettings) ?: defaultSettings()
            },
            encode = { json.encodeToString(it) },
            scope = scope,
            decodeBackup = ::decodeSettings,
        )
    }
    private val actionCountValue by lazy {
        PersistedValue(
            filename = "action_count.txt",
            storage = storage,
            decode = { it?.toLongOrNull() ?: 0L },
            encode = { it.toString() },
            scope = scope,
            decodeBackup = String::toLong,
        )
    }
    private val blockMatchAppListValue by lazy {
        PersistedValue(
            filename = "block_match_app_list.txt",
            storage = storage,
            decode = { it?.let(SettingsAppIds::decode) ?: defaultBlockMatchAppList() },
            encode = SettingsAppIds::encode,
            scope = scope,
            decodeBackup = SettingsAppIds::decodeBackup,
        )
    }
    private val blockA11yAppListValue by lazy {
        PersistedValue(
            filename = "block_a11y_app_list.txt",
            storage = storage,
            decode = { it?.let(SettingsAppIds::decode) ?: emptySet() },
            encode = SettingsAppIds::encode,
            scope = scope,
            decodeBackup = SettingsAppIds::decodeBackup,
        )
    }
    private val companionScopeAppListValue by lazy {
        PersistedValue(
            filename = "companion_scope_app_list.txt",
            storage = storage,
            decode = { it?.let(SettingsAppIds::decode) ?: emptySet() },
            encode = SettingsAppIds::encode,
            scope = scope,
            decodeBackup = SettingsAppIds::decodeBackup,
        )
    }

    private val overlayPositionsValue by lazy {
        PersistedValue(
            filename = "overlay_position.json",
            storage = storage,
            decode = { text ->
                text?.let { json.decodeFromString<Map<String, List<Int>>>(it) } ?: emptyMap()
            },
            encode = { json.encodeToString(it) },
            scope = scope,
        )
    }
    val overlayPositions: StateFlow<Map<String, List<Int>>>
        get() = overlayPositionsValue.state

    fun updateOverlayPosition(key: String, x: Int, y: Int) = overlayPositionsValue.update {
        it + (key to listOf(x, y))
    }

    /**
     * 关键词跳过：用户自己填词。
     *
     * 这一版把「关键词」从规则引擎里彻底拆出来了 —— 它不再编译成 GKD 规则组，
     * 而是由 KeywordSkipEngine 直接吃无障碍事件自己判、自己点。
     * 所以这里只需要两样东西：词表 + 总开关。
     */
    private val keywordTextValue by lazy {
        PersistedValue(
            filename = "keyword_text.txt",
            storage = storage,
            decode = { it ?: "" },
            encode = { it },
            scope = scope,
        )
    }

    private val keywordEnabledValue by lazy {
        PersistedValue(
            filename = "keyword_enabled.txt",
            storage = storage,
            decode = { it == "1" },
            encode = { if (it) "1" else "0" },
            scope = scope,
        )
    }

    val keywordText: StateFlow<String>
        get() = keywordTextValue.state

    val keywordEnabled: StateFlow<Boolean>
        get() = keywordEnabledValue.state

    fun updateKeywordText(value: String) = keywordTextValue.update { value }

    fun updateKeywordEnabled(value: Boolean) = keywordEnabledValue.update { value }

    val actualBlockA11yAppList: Set<String>
        get() =
            AppScopePolicy.blockedA11y(
                settings.value,
                blockMatchAppList.value,
                blockA11yAppList.value,
            )

    fun checkAppBlockMatch(appId: String): Boolean =
        AppScopePolicy.blocksMatch(
            settings.value,
            blockMatchAppList.value,
            blockA11yAppList.value,
            appId,
        )

    val settings: StateFlow<SettingsStore>
        get() = settingsValue.state

    val actionCount: StateFlow<Long>
        get() = actionCountValue.state

    val blockMatchAppList: StateFlow<Set<String>>
        get() = blockMatchAppListValue.state

    val blockA11yAppList: StateFlow<Set<String>>
        get() = blockA11yAppListValue.state

    val companionScopeAppList: StateFlow<Set<String>>
        get() = companionScopeAppListValue.state

    val backupFilenames: Set<String> by lazy {
        setOf(
            settingsValue.filename,
            actionCountValue.filename,
            blockMatchAppListValue.filename,
            blockA11yAppListValue.filename,
            companionScopeAppListValue.filename,
        )
    }

    /**
     * Updates memory and enqueues persistence. The transform must be pure: a concurrent backup
     * restore may evaluate it twice.
     */
    fun updateSettings(transform: (SettingsStore) -> SettingsStore) {
        val previous = settings.value
        settingsValue.update(transform)
        val current = settings.value
        if (
            (previous.enableMatch && !current.enableMatch) ||
                (previous.enableAutomator && !current.enableAutomator)
        ) {
            MatchingRuntime.coordinator.invalidate(MatchInvalidationReason.AutomationDisabled)
        }
    }

    /** Mode selection preserves the enabled state until service handoff. */
    fun updateAutomatorMode(value: Int) {
        require(AutomatorMode.entries.any { it.value == value })
        updateSettings {
            it.copy(automatorMode = value)
        }
        requestCompanionServiceUpdate()
    }

    suspend fun awaitPersistence() {
        settingsValue.awaitPersistence()
        actionCountValue.awaitPersistence()
        blockMatchAppListValue.awaitPersistence()
        blockA11yAppListValue.awaitPersistence()
        companionScopeAppListValue.awaitPersistence()
        overlayPositionsValue.awaitPersistence()
    }

    fun incrementActionCount() = actionCountValue.update { it + 1 }

    /** 清空触发记录时一起归零，保证通知/文案里的次数和记录页一致 */
    fun resetActionCount() = actionCountValue.update { 0L }

    suspend fun updateBlockMatchAppList(transform: (Set<String>) -> Set<String>) =
        blockMatchAppListValue.save(transform)

    suspend fun saveBlockMatchAppList(value: Set<String>) = blockMatchAppListValue.save { value }

    suspend fun updateBlockA11yAppList(transform: (Set<String>) -> Set<String>) =
        blockA11yAppListValue.save(transform)

    suspend fun saveBlockA11yAppList(value: Set<String>) = blockA11yAppListValue.save { value }

    suspend fun updateCompanionScopeAppList(transform: (Set<String>) -> Set<String>) =
        companionScopeAppListValue.save(transform)

    suspend fun saveCompanionScopeAppList(value: Set<String>) = companionScopeAppListValue.save {
        value
    }

    fun exportBackupEntries(): Map<String, String> =
        mapOf(
            settingsValue.filename to settingsValue.encodeCurrent(),
            actionCountValue.filename to actionCountValue.encodeCurrent(),
            blockMatchAppListValue.filename to blockMatchAppListValue.encodeCurrent(),
            blockA11yAppListValue.filename to blockA11yAppListValue.encodeCurrent(),
            companionScopeAppListValue.filename to companionScopeAppListValue.encodeCurrent(),
        )

    /**
     * Persists imported values before [block]; on failure, rolls back while retaining later
     * commands.
     */
    suspend fun <T> withBackupRestore(entries: Map<String, String>, block: suspend () -> T): T =
        restoreMutex.withLock {
            // Decode everything before changing any value.
            val restores =
                listOf(
                        settingsValue,
                        actionCountValue,
                        blockMatchAppListValue,
                        blockA11yAppListValue,
                        companionScopeAppListValue,
                    )
                    .mapNotNull { value ->
                        entries[value.filename]?.let(value::prepareRestore)
                    }
            try {
                restores.forEach { it.begin() }
                restores.forEach { it.awaitPersistence() }
                val result = block()
                restores.forEach { it.finish(true) }
                applyAppLanguage(null)
                result
            } catch (error: Throwable) {
                withContext(NonCancellable) {
                    restores.forEach { restore ->
                        runCatching { restore.finish(false) }
                            .exceptionOrNull()
                            ?.let(error::addSuppressed)
                    }
                    restores.forEach { restore ->
                        runCatching { restore.awaitPersistence() }
                            .exceptionOrNull()
                            ?.let(error::addSuppressed)
                    }
                }
                throw error
            }
        }
}
