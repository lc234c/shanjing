package li.gkd.app.settings

/**
 * 词捕扫描档位。
 *
 * 把开屏观察窗、补探序列、延迟兜底等一整组时间参数打包成一档，用户只选档、不碰单个毫秒数，
 * 避免调出互相矛盾的组合。引擎和设置页共用这里的定义，文案与行为不会漂移。
 *
 * 标准档的每个数值都等于引入档位前的写死常量 —— 默认配置的行为完全不变。
 */
object ScanProfile {
    const val SAVING = "saving"
    const val STANDARD = "standard"
    const val THOROUGH = "thorough"

    /** 缺省档：旧配置没有 scanProfile 字段时走这里，行为与 1.5.0 一致 */
    const val DEFAULT = STANDARD

    /** 一档对应的全部时间参数 */
    data class Timing(
        val value: String,
        val title: String,
        val subtitle: String,
        val badge: String,
        /** 快节流窗口（应用进入前台后这段时间用 FAST_SEARCH_GAP） */
        val splashWindowMs: Long,
        /** 常规内容变化节流 */
        val searchGapMs: Long,
        /** 开屏窗口内的快节流 */
        val fastSearchGapMs: Long,
        /** 普通应用允许整树兜底遍历的窗口 */
        val fallbackWindowMs: Long,
        /** 延迟型应用允许整树兜底遍历的窗口 */
        val lateFallbackWindowMs: Long,
        /** 定时补探点 */
        val probeDelays: LongArray,
        /** 收敛后保留的补探点 */
        val probeKeepWhenMissing: LongArray,
        /** 判定无广告后保留的低频补探点 */
        val probeNoAd: LongArray,
        /** 延迟型应用追加的补探点 */
        val probeLateExtra: LongArray,
        /**
         * 本次前台会话的最长观察窗口：过了这个点，不论有没有广告都不再扫描、不再记日志。
         * 取全部补探点里最晚的一个（= probeDelays 与 probeLateExtra 的末点较大者），
         * 保证补探全部跑完后才封闸。下次重新打开应用会重置计时、照常能跳。
         */
        val maxWindowMs: Long,
    )

    /** 解析档位；未知值一律回落标准，防止旧数据或手改配置导致异常行为 */
    fun of(value: String?): Timing =
        when (value) {
            SAVING -> Saving
            THOROUGH -> Thorough
            else -> Standard
        }

    private val Standard =
        Timing(
            value = STANDARD,
            title = "标准",
            subtitle = "观察 2.5s · 补探到 5.2s · 延迟广告到 12s",
            badge = "推荐 · 默认",
            splashWindowMs = 2_500L,
            searchGapMs = 400L,
            fastSearchGapMs = 120L,
            fallbackWindowMs = 6_000L,
            lateFallbackWindowMs = 12_000L,
            probeDelays = longArrayOf(80L, 190L, 340L, 540L, 780L, 1060L, 1400L, 1800L, 2300L, 2900L, 4000L, 5200L),
            probeKeepWhenMissing = longArrayOf(2300L, 5200L),
            probeNoAd = longArrayOf(340L, 2300L),
            probeLateExtra = longArrayOf(6400L, 8200L, 10_500L, 12_000L),
            maxWindowMs = 12_000L,
        )

    private val Saving =
        Timing(
            value = SAVING,
            title = "省电",
            subtitle = "观察 1.5s · 补探到 3s · 延迟广告到 8s",
            badge = "",
            splashWindowMs = 1_500L,
            searchGapMs = 600L,
            fastSearchGapMs = 150L,
            fallbackWindowMs = 3_500L,
            lateFallbackWindowMs = 8_000L,
            probeDelays = longArrayOf(80L, 190L, 340L, 540L, 780L, 1060L, 1500L, 2200L, 3000L),
            probeKeepWhenMissing = longArrayOf(1500L, 3000L),
            probeNoAd = longArrayOf(340L, 1800L),
            probeLateExtra = longArrayOf(4200L, 6000L, 8000L),
            maxWindowMs = 8_000L,
        )

    private val Thorough =
        Timing(
            value = THOROUGH,
            title = "稳妥",
            subtitle = "观察 4s · 补探到 8s · 延迟广告到 20s",
            badge = "",
            splashWindowMs = 4_000L,
            searchGapMs = 400L,
            fastSearchGapMs = 120L,
            fallbackWindowMs = 10_000L,
            lateFallbackWindowMs = 20_000L,
            probeDelays = longArrayOf(80L, 190L, 340L, 540L, 780L, 1060L, 1400L, 1800L, 2300L, 2900L, 4000L, 5200L, 6600L, 8000L),
            probeKeepWhenMissing = longArrayOf(4000L, 8000L),
            probeNoAd = longArrayOf(340L, 3000L),
            probeLateExtra = longArrayOf(9500L, 12_000L, 16_000L, 20_000L),
            maxWindowMs = 20_000L,
        )

    /** UI 展示顺序：标准 / 省电 / 稳妥（声明在档位之后，避免初始化顺序问题） */
    val options: List<Timing> = listOf(Standard, Saving, Thorough)
}
