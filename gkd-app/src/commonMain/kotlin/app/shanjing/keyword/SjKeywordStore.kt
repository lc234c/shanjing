/*
 * 闪净 —— 自有功能「闪净一词」（词捕）
 *
 * 词捕数据的自有持久化。
 *
 * 1.7.5 起，词捕的纯数据字段从 GKD 的 SettingsStore(store.json) 搬到这里，
 * 独立文件 shanjing-keyword.json，不进订阅、不进 GKD 设置。与闪净一指
 * 同一套模式：内存 StateFlow 快照 + 原子落盘，UI 直接 collect，引擎同步读 .value。
 *
 * 搬迁的字段（纯词捕数据）：
 *   keywordEnabled  总开关
 *   keywordText     旧版整串词（仅迁移用）
 *   keywordItems    逐条自定义词
 *   scanProfile     扫描档位
 *   splashHabits    每应用开屏习惯画像（自学习）
 *   keywordClickMode 每应用有效点击方式（自学习）
 *
 * 不搬的字段（策略枢纽，仍留在 GKD SettingsStore）：
 *   appPolicy / defaultAppPolicy / keywordAppMode / keywordWhitelistOnly /
 *   keywordWhitelist / keywordOffApps —— 这六项是「一词与 GKD 订阅如何分工」
 *   的兼容四态策略（界面为三路独立开关），AppPolicies 把它们当整体读写，
 *   物理上属于策略层而非词捕数据。
 *
 * 一次性迁移：首次加载时若本文件不存在，从 SettingsRepository 读旧值写入新文件，
 * 并落一个迁移标记。之后即使旧字段被清空，也不会再读回来。序列化失败时把损坏
 * 内容另存为 .corrupt-*，以空表启动，绝不因为一次写入异常丢掉用户数据。
 */
package app.shanjing.keyword

import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import li.gkd.app.logging.LogUtils
import li.gkd.app.settings.FileSettingsStorage
import li.gkd.app.settings.KeywordItem
import li.gkd.app.settings.ScanProfile
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.settings.SplashHabit
import li.gkd.app.storage.appStorage

/** 用户标记过「点错了」的落点（屏幕像素，90px 内视为同一处）。 */
@Serializable
data class WrongSpot(val x: Int, val y: Int)

/** 词捕的纯数据快照。默认值与旧 SettingsStore 字段逐一对齐。 */
@Serializable
data class SjKeywordData(
    val keywordEnabled: Boolean = false,
    val keywordText: String = "",
    val keywordItems: List<KeywordItem> = emptyList(),
    val scanProfile: String = ScanProfile.DEFAULT,
    val splashHabits: Map<String, SplashHabit> = emptyMap(),
    val keywordClickMode: Map<String, String> = emptyMap(),
    /** 1.8.0o 误点反馈：每个应用最多记 8 个不再点的落点；旧 JSON 缺字段取空表。 */
    val wrongSpots: Map<String, List<WrongSpot>> = emptyMap(),
)

object SjKeywordStore {
    private const val FILENAME = "shanjing-keyword.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val storage by lazy { FileSettingsStorage(appStorage().store) }

    private val mutableState = MutableStateFlow(SjKeywordData())
    val state: StateFlow<SjKeywordData>
        get() = mutableState

    /** 同步快照。引擎每次事件读一次，避免多次读 flow。 */
    fun snapshot(): SjKeywordData = mutableState.value

    private val loaded = atomic(false)

    /**
     * 启动时调用一次（幂等）。首次会尝试迁移旧字段；已有数据则只加载。
     */
    fun load() {
        if (!loaded.compareAndSet(false, true)) return
        val text = runCatching { storage.read(FILENAME) }.getOrNull()
        if (text == null) {
            // 新文件不存在：迁移旧数据。迁移后文件即存在，之后走 load 分支，只做一次。
            persist(migrateFromSettings())
            return
        }
        val decoded =
            try {
                json.decodeFromString<SjKeywordData>(text)
            } catch (error: Throwable) {
                val recovery = "$FILENAME.corrupt-${UUID.randomUUID()}"
                runCatching { storage.writeAtomically(recovery, text) }
                LogUtils.w("SjKeywordStore decode failed; saved as $recovery", error)
                SjKeywordData()
            }
        mutableState.value = decoded
    }

    /** 从旧的 SettingsStore 读一次词捕字段。只在首次迁移时调用。 */
    private fun migrateFromSettings(): SjKeywordData {
        val old = SettingsRepository.settings.value
        return SjKeywordData(
            keywordEnabled = old.keywordEnabled,
            keywordText = old.keywordText,
            keywordItems = old.keywordItems,
            scanProfile = old.scanProfile,
            splashHabits = old.splashHabits,
            keywordClickMode = old.keywordClickMode,
        )
    }

    private fun persist(data: SjKeywordData) {
        mutableState.value = data
        val text = json.encodeToString(SjKeywordData.serializer(), data)
        runCatching { storage.writeAtomically(FILENAME, text) }
            .onFailure { LogUtils.w("SjKeywordStore write failed", it) }
    }

    // ------------------------------------------------------------------ 写操作

    fun setEnabled(value: Boolean) = persist(snapshot().copy(keywordEnabled = value))

    fun setItems(list: List<KeywordItem>) =
        persist(snapshot().copy(keywordItems = list, keywordText = ""))

    fun setScanProfile(value: String) = persist(snapshot().copy(scanProfile = value))

    fun setClickMode(appId: String, mode: String) =
        persist(snapshot().copy(keywordClickMode = snapshot().keywordClickMode + (appId to mode)))

    /** 自学习画像写回：只在值变化时落盘，避免每次会话都写文件。 */
    fun updateHabit(appId: String, transform: (SplashHabit) -> SplashHabit) {
        val current = snapshot()
        val old = current.splashHabits[appId] ?: SplashHabit()
        val updated = transform(old)
        if (updated == old) return
        persist(current.copy(splashHabits = current.splashHabits + (appId to updated)))
    }

    fun habitOf(appId: String): SplashHabit = snapshot().splashHabits[appId] ?: SplashHabit()

    // ------------------------------------------------------------------ 1.8.0o 诊断闭环

    /** 一键补自定义词。返回非空错误原因表示未加入。 */
    fun addCustomWord(word: String): String? {
        val trimmed = word.trim()
        if (trimmed.length !in 2..10) return "自定义词要 2~10 个字"
        val current = snapshot()
        val items = current.keywordItems
        if (items.size >= 6) return "自定义词已达上限 6 个，先删掉一个再加"
        if (items.any { it.text.equals(trimmed, ignoreCase = true) }) return "这个词已经有了"
        setItems(items + KeywordItem(trimmed))
        return null
    }

    /** 用户标记「这一下点错了」：记住落点并反写习惯画像，打破 noAd 僵化。 */
    fun noteWrongClick(appId: String, x: Int, y: Int) {
        if (appId.isBlank() || x < 0 || y < 0) return
        val current = snapshot()
        val old = current.wrongSpots[appId].orEmpty()
        val near = old.any { kotlin.math.abs(it.x - x) <= 90 && kotlin.math.abs(it.y - y) <= 90 }
        val spots = if (near) old else (old + WrongSpot(x, y)).takeLast(8)
        updateHabit(appId) { it.copy(falseHits = it.falseHits + 1, misses = 0) }
        val latest = snapshot()
        persist(latest.copy(wrongSpots = latest.wrongSpots + (appId to spots)))
    }

    /** 这个落点是否已被用户标记过「点错了」。 */
    fun isWrongSpot(appId: String, x: Int, y: Int): Boolean =
        snapshot().wrongSpots[appId].orEmpty()
            .any { kotlin.math.abs(it.x - x) <= 90 && kotlin.math.abs(it.y - y) <= 90 }

    /** 重置某个应用的开屏习惯与误点落点，让它重新学习。 */
    fun resetHabit(appId: String) {
        val current = snapshot()
        persist(
            current.copy(
                splashHabits = current.splashHabits - appId,
                wrongSpots = current.wrongSpots - appId,
                keywordClickMode = current.keywordClickMode - appId,
            )
        )
    }
}
