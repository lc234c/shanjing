/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 词捕引擎（KeywordSense）：读无障碍语义树，本文件不截图、不 OCR、不联网。
 * 1.8.2d 的 OCR 兜底是并列外挂（见 SjKeywordOcrFallback.kt），不进入本匹配循环。
 *   按文字找开屏广告的「跳过」并点掉；1.4.9 起认按钮上的倒计时秒数（5→4→3）
 *   作为强确认信号 —— 数字在变才是真广告，比几何位置可靠。
 * 「闪净一指」走上游 GKD 引擎（规则驱动），不在这里。
 * 角探（CornerSense）因误点率过高，1.4.8 起移除。
 *
 * 四个设计点：
 *   1. 找节点用系统文本索引（findAccessibilityNodeInfosByText），由无障碍框架
 *      在目标应用进程内完成，一次跨进程调用就返回候选；只有索引没命中时才回退
 *      一次有限深度的遍历。整树遍历的代价与页面规模成正比，索引查找不是。
 *   2. 整页否决：页面里出现列表/网页容器就一个都不点，避免在信息流里误触
 *      「跳过」之类的普通文字。
 *   3. 倒计时确认：秒数在相邻两帧间递减（5→4）时写一条诊断作为铁证，
 *      但只做确认、不否决点击 —— 没看到递减也照常按文字点，绝不漏跳。
 *   4. 时间闸 + 自学习：只在应用进入前台后的一小段时间内动作；补探窗口按每个应用
 *      的开屏习惯（SplashHabit）自适应 —— 认出得晚就延长，从不认出就降频省电。
 *      并对内容变化事件分档节流，广告页每秒几十条事件也不会把电池吃穿。
 *
 * 激活码只是本地开关，校验在 KeywordActivation 里（存的是码点混淆后的值）。
 */
package li.gkd.app.keyword

import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import li.gkd.app.app
import li.gkd.app.matching.SkipDispatcher
import li.gkd.app.matching.input.currentTopActivity
import li.gkd.app.record.KeywordRecord
import li.gkd.app.settings.AppPolicies
import li.gkd.app.settings.ScanProfile
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.settings.SettingsStore
import li.gkd.app.settings.SplashHabit
import app.shanjing.runtime.SjActionToastTemplate
import app.shanjing.keyword.SjKeywordStore
import li.gkd.app.util.AndroidToastUtils

object KeywordSkipEngine {
    /**
     * 词捕（KeywordSense）的内置词表（精简版）。
     *
     * 每个词都是一次系统索引查询，所以越少越快。这 5 个覆盖了
     * 绝大多数开屏广告的跳过按钮；「跳过 5」「跳过(3)」这类会被
     * 「跳过」的包含匹配一起命中，不需要单独列。
     *
     * 「skip」是唯一的纯拉丁词：海外包和部分 SDK 的按钮上只有它。
     */
    private val BASE_WORDS = listOf("跳过", "跳過", "略過", "关闭广告", "skip")

    /**
     * 允许出现在「跳过」前面的修饰词：「点击跳过」「快速跳过」「直接跳过」。
     *
     * 这类文案在真实开屏里比单纯的「跳过」还常见，但归一化后不等于词表里的任何一条，
     * 以前被等值判定直接丢掉 —— 而系统文本索引本来是**包含**匹配，已经把它们捞回来了。
     * 这里补的是「判定」，不是「查找」，所以不增加任何一次跨进程调用。
     */
    private val HEAD_WORDS =
        arrayOf("点击", "點擊", "快速", "广告", "廣告", "立即", "直接", "一键", "一鍵")

    /**
     * 词后面允许出现的「装饰」：只能由这些字符组成，多一个别的字就不算。
     *
     * 「跳过广告」「跳过 5s」「跳过(3)」「跳过·3s」都通过；
     * 「跳过广告领奖励」「跳过引导」不会（领、奖、励、引、导 都不在集合里）。
     */
    private val TAIL_DECOR = Regex("[s秒后广告廣告此该ad|>》】\\]()（）:：,，.。·\\-—~～ ]*")

    /** 词前面允许出现的倒计时残留：「5s 跳过」→ 头部的 s、「5秒后跳过」→ 秒后 */
    private val HEAD_DECOR = Regex("[s秒后|>》：:()（）\\-—~～ ]*")

    /**
     * 自定义词上限。
     *
     * 每个词都是一次 findAccessibilityNodeInfosByText 跨进程调用，
     * 6 个自定义 + 4 个内置 = 最多 10 次，开屏窗口期内还可以接受；
     * 再多，每次内容变化事件的开销就会明显变大。
     */
    private const val MAX_CUSTOM_WORDS = 6

    /** 视为"装饰"的字符：归一化后清理首尾用 */
    private val DECORATIONS = charArrayOf('(', ')', '（', '）', ':', '：', '|', '｜', '·', '>', '»', '/', '\\', '-')

    /** 倒计时残留："5s 跳过" → "s跳过"、"5秒后跳过" → "秒后跳过"，比对前削掉 */
    private val COUNTDOWN_TRIM = charArrayOf('s', '秒', '后')

    /**
     * 倒计时确认：从按钮「原始文字」里抓秒数（"跳过|5"→5、"5s跳过"→5）。
     *
     * normalize() 把数字当噪声丢掉了，那份归一化串只用来认「是不是跳过」；
     * 认「是不是真广告」要的是另一条信号 —— 秒数在相邻两帧间递减（5→4→3）。
     * 这是时间行为信号，正常内容页的静态「跳过」文字不会变化，比几何位置可靠。
     * 只认 1~2 位、0~59 的数字，避免把「跳过100元」这类误当成倒计时。
     */
    private val COUNTDOWN_NUM = Regex("(\\d{1,2})")

    /** 倒计时确认：同一按钮两次观测的最小/最大间隔，超出窗口就不比较 */
    private const val COUNTDOWN_MIN_GAP_MS = 250L
    private const val COUNTDOWN_MAX_GAP_MS = 4_000L

    /** 出现这些词说明是广告主体或付费按钮，不是跳过按钮 */

    private val NEGATIVE_WORDS = listOf("vip", "会员", "元", "块")

    /**
     * 页面级否决的判据：无障碍树里只要出现这些容器（且有实际尺寸），整页放弃。
     *
     * 开屏广告是"一张图 + 一个跳过"，页面里不会有列表容器；而信息流页面
     * （RecyclerView / ListView / WebView）一定会有 —— 这类页面里的「跳过」
     * 往往是内容的一部分，点了就是误触。
     */
    private val CONTENT_CONTAINERS =
        listOf("EditText", "RecyclerView", "ViewPager", "WebView", "ScrollView", "ListView")

    /** 这些是别的功能，不是开屏跳过 */
    private val EXCLUDE_WORDS =
        listOf("联网", "网络", "片头", "片尾", "引导", "登录", "注册", "介绍", "验证", "教程", "课程", "视频")

    /**
     * 高频跳过控件 id（短名）。
     *
     * 为什么要有这一层：大量 SDK 的开屏按钮是「纯 View + 背景图」，`text` 和
     * `contentDescription` 都是空的 —— 文字索引对它们完全无能为力，整类漏跳。
     *
     * 为什么不用整树遍历去找：这里用的是和文字索引同一套系统索引
     * （`findAccessibilityNodeInfosByViewId`），一次跨进程调用直接返回节点，
     * 不像扫描那样要读上百个节点的属性。5 个 id = 5 次调用，一次开屏的总成本
     * 和读 5 个节点相当。
     *
     * 资源 id 的包名前缀是**宿主**包名：SDK 的布局文件是打进宿主 apk 的，
     * 所以用当前前台应用包名拼接即可（穿山甲独立进程渲染的少数情形见 [FULL_VIEW_IDS]）。
     */
    private val HOT_IDS =
        listOf(
            "tt_splash_skip_btn", // 穿山甲
            "ksad_splash_circle_skip_view", // 快手联盟
            "hiad_skip_text", // 华为
            "tv_skip", // 通用
            "skip", // 通用
        )

    /**
     * 第二梯队 id：只在第一梯队和文字都没命中时才查，且只在入场窗口内。
     *
     * 多 13 次调用换来的是「边角 SDK 也不漏」，代价只在真正什么都没找到的页面上付。
     */
    private val MORE_IDS =
        listOf(
            "tt_splash_clickbar_skip",
            "ksad_splash_circle_skip_left_view",
            "splash_skip_text",
            "tv_operation_skip",
            "tobid_splash_skip_text",
            "anythink_myoffer_splash_skip",
            "welcome_ad_view_skip",
            "tv_main_splash_skip",
            "skip_view",
            "btn_skip",
            "skip_btn",
            "ms_skipView",
            "tv_close_time",
        )

    /**
     * 少数 SDK 在自己的进程里渲染（资源属于 SDK 自己的包），这时 id 前缀不是宿主包名，
     * 只能按全名查。数量少，跟着 [HOT_IDS] 一起查。
     */
    private val FULL_VIEW_IDS =
        listOf(
            "com.byted.pangle:id/tt_splash_skip_btn",
            "com.byted.pangle:id/tt_splash_clickbar_skip",
            "com.huawei.hms.ads.uiengine:id/hiad_skip_text",
        )

    /** 完全不处理的包 */
    private val BLOCKED =
        listOf(
            "com.tencent.mm",
            "com.eg.android.AlipayGphone",
            "com.tencent.tmgp.pubgmhd",
            "com.tencent.tmgp.sgame",
            "app.shanjing",
        )

    /** 页面否决扫描的节点预算 */
    private const val VETO_MAX_NODES = 300

    /**
     * WebView 型开屏的认定门槛：网页容器面积 ≥ 整屏的 85%。
     *
     * 开屏 H5 广告是「一个 WebView 铺满屏幕」，而普通内容页的 WebView 通常
     * 带标题栏或底部导航，占比明显低于这个数。
     */
    private const val WEBVIEW_SPLASH_MIN_PERCENT = 85

    /**
     * 快速判定里"算得上容器"的最小面积（占屏百分比）。
     *
     * 一个只占 30% 高的滚动区不足以说明这是内容页；
     * 真正的开屏容器要么是整屏 WebView，要么是大半个屏幕的列表。
     */
    private const val FAST_CONTAINER_MIN_PERCENT = 55

    /**
     * WebView 型开屏里，候选控件允许出现的纵向范围（占屏高百分比）。
     *
     * 开屏的跳过按钮几乎都在右上角一带（top 约 5%~12%），少数在左上角。
     * 网页正文里出现「跳过」两个字不会贴着顶部，所以用这条把误判挡掉。
     */
    private const val SPLASH_TOP_REGION_PERCENT = 35

    /** 回退 BFS 时的节点预算（只在索引没命中时才用） */
    private const val FALLBACK_MAX_NODES = 120

    /** 同一界面两次动作的最小间隔 */
    private const val ACTION_GAP_MS = 1200L

    /** 同一个按钮在这个时间内不重复点（换应用会清零，见 handle） */
    private const val SAME_TARGET_GAP_MS = 2500L

    // ---------------- 扫描时间参数（ScanProfile，用户可选档位）----------------

    /**
     * 补探收敛：前 [PROBE_EARLY_COUNT] 枪连续都没有扫到候选，说明这一页多半不是广告页，
     * 中间几枪直接不打。三档通用，不随档位变。
     *
     * 只数「真实扫描且没找到」—— 命中缓存返回的空不算。否则前几枪全是缓存命中，
     * 会提前收敛，把 800ms 才渲染完的广告整段跳过。
     */
    private const val PROBE_EARLY_COUNT = 5

    /**
     * 当前档位的全部时间参数（开屏窗口、节流、补探序列、兜底窗口）。
     * 集中定义在 [ScanProfile]，引擎与设置页共用；标准档数值等于引入档位前的写死常量。
     * 每次事件都读一次，档位切换即时生效。
     */
    private fun timing(): ScanProfile.Timing = ScanProfile.of(kw().scanProfile)

    /** 窗口根节点缓存的有效期 */
    private const val ROOTS_CACHE_MS = 250L

    /**
     * 「整页是内容页」这个结论的缓存时间。
     *
     * 信息流页面每秒几十条内容事件，节流后仍会两三次全树扫描；而页面形态不会
     * 在 1 秒内从信息流变成开屏广告（真变了 activity 通常也会换）。
     * 缓存只作用在 Veto 上 —— Allow / WebViewSplash 一律实时判定，避免漏跳。
     */
    private const val VETO_CACHE_MS = 1_200L

    /**
     * 「这一页一个候选都没有」的缓存时间。
     *
     * 这是比 Veto 更常见的结论 —— 正常页面根本没有「跳过」两个字，而这条路径
     * 以前完全没有缓存：每个内容事件都从 5 个词重新查一遍文字索引。
     *
     * 不能设长：开屏广告最常见的形态是同一个 Activity 从白屏过渡到广告，
     * activityId 全程不变。窗口一长就会把刚渲染出来的广告一起吃掉。
     * 500ms 内「从空页到广告铺满」的概率很低，而补探在 540 / 780ms 正好接上。
     */
    private const val MISS_CACHE_MS = 500L

    /** 屏幕尺寸缓存。折叠屏展开、分屏切换时状态会变，500ms 足够跟上 */
    private const val SCREEN_CACHE_MS = 500L

    /** 手指按在屏幕上多久之内不动手（刚点完最近任务就打开时会撞上） */
    private const val FINGER_HOLD_MS = 750L

    /**
     * 点击后多久复查。
     *
     * 太短：广告 SDK 还在跳转中，按钮没消失，会把"正在跳"误判成"没点上"；
     * 太长：用户已经进内容页，新页面上的同名文字会被当成残留目标。
     * 600ms 是两边折中：常见开屏跳转在 300~500ms 内完成。
     */
    private const val VERIFY_DELAY_MS = 600L

    @Volatile private var fingerDown = false
    private var fingerAt = 0L

    private var lastActionAt = 0L

    /** 词捕最近一次真正点下跳过按钮的墙上时间，供任务组协同让路（只读，无 IPC） */
    @Volatile private var lastClickedWallAt = 0L

    fun lastClickedWallAt(): Long = lastClickedWallAt

    /**
     * 刚刚点过的那个按钮（文字 + 位置）。
     *
     * 腾讯视频的互动广告点不动，于是每个内容变化事件都会再找到同一个「跳过」、
     * 再点一次 —— 90 秒里点了 40 多次，日志刷屏、耗电，页面也可能被点乱。
     * 同一个按钮 2.5 秒内只点一次。
     */
    private var lastTargetKey: String? = null
    private var lastTargetAt = 0L

    /** 上一次见到的前台包名，用来判断"是不是新的一次前台会话" */
    private var lastForegroundApp: String? = null

    /** 进入应用的时间点：开屏窗口期（节流分档）从这一刻算起 */
    private var appEnterAt = 0L

    private val handler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private var lastSearchAt = 0L

    /** 上次判为「内容页」的 (appId|activityId) 与时间，见 [VETO_CACHE_MS] */
    private var vetoKey: String? = null
    private var vetoAt = 0L

    /** 上次扫完「一个候选都没有」的 (appId|activityId) 与时间，见 [MISS_CACHE_MS] */
    private var missKey: String? = null
    private var missAt = 0L

    /** 写 [missKey] 时几个窗口根节点的指纹，用来识别「同一 Activity 内页面已经换了内容」 */
    private var missRootSig = ""

    /** 本轮 [locateTarget] 是否真的扫了。false = 命中缓存，什么都没查 */
    private var lastScanReal = false

    /** 本次前台会话里，补探连续「真实扫描且没找到」的次数，见 [PROBE_EARLY_COUNT] */
    private var probeMissStreak = 0

    /** 屏幕尺寸缓存（整屏像素，含系统栏，与 boundsInScreen 同一坐标系） */
    @Volatile private var screenW = 0
    @Volatile private var screenH = 0
    private var screenAt = 0L

    /**
     * 每个应用上次命中的文字词。
     *
     * 同一个 App 的跳过按钮文案基本固定，下次把这条词提到词表最前面，
     * 第一层索引就能命中，省掉后面几次跨进程查询。只在内存里：
     * 进程重启后第一次照常全量查，代价可接受，也省去一份持久化。
     */
    private val hitMemo = HashMap<String, String>()

    /**
     * 每个候选按钮上一帧的倒计时秒数。key 是「去掉数字的稳定 label + 屏幕位置」——
     * 不能用原始 label，否则 "跳过|5" 和 "跳过|4" 会被当成两个不同按钮，永远比不出递减。
     * value 记 (秒数, 观测时刻)，切应用时整张表清空。
     */
    private data class CountdownSeen(val num: Int, val at: Long)
    private val countdownMemo = HashMap<String, CountdownSeen>()

    /** 本轮定位里是哪个词命中的，供 [hitMemo] 记账 */
    private var lastHitWord: String? = null

    // ---------------- 当前会话的开屏观察（用来结算 SplashHabit）----------------

    /** 本次前台会话是否已经命中过（点了且复查确认跳过） */
    private var sessionHit = false

    /** 本次会话命中距进入应用多久（毫秒），0 表示尚未命中 */
    private var sessionHitDelayMs = 0L

    /** 本次会话是否真的扫过（排除"刚切进来就被判内容页、连索引都没查"的空会话） */
    private var sessionScanned = false

    /** 上次会话结算用的应用包名，切走时把结果写回它的档案 */
    private var observedApp: String? = null

    /** 窗口根节点缓存：同一瞬间的事件回调与补探共用一次 Binder 往返 */
    private var rootsCache: List<AccessibilityNodeInfo> = emptyList()
    private var rootsCacheAt = 0L

    /** 桌面包名。缓存后不再每条事件都做一次 PackageManager IPC */
    @Volatile private var launcherPackage: String? = null

    /** 状态栏高度（像素）。-1 表示还没取过 */
    @Volatile private var statusBarPx = -1

    /** 最近一次整页判定的结果，只给诊断用（决定"没找到"时该记 veto 还是 no-candidate） */
    private var lastVerdict: PageVerdict = PageVerdict.Allow

    /** 点击后验证的序号：新的一次点击会让旧回调作废，避免连点时互相踩 */
    private var verifyToken = 0

    private val diagFormat by lazy {
        java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US)
    }

    private fun diagTime(): String =
        runCatching { synchronized(this) { diagFormat.format(java.util.Date()) } }.getOrDefault("")

    fun noteTouchStart() {
        fingerDown = true
        fingerAt = SystemClock.elapsedRealtime()
    }

    fun noteTouchEnd() {
        fingerDown = false
    }


    private fun settings() = SettingsRepository.settings.value

    /** 词捕自有数据快照（1.7.5 起独立于 GKD SettingsStore） */
    private fun kw() = SjKeywordStore.snapshot()

    /** 是否已激活。校验只有一处：KeywordActivation.activated() */
    private fun isActivated(): Boolean = activated()

    private fun activated(): Boolean =
        kw().keywordEnabled && KeywordActivation.activated(kw().keywordText)

    fun onA11yEvent(service: Any?, event: AccessibilityEvent) {
        // 无障碍事件在系统线程回调，任何未捕获异常都会让服务停止工作。
        runCatching { handle(service, event) }
    }

    private fun handle(service: Any?, event: AccessibilityEvent) {
        val svc = service as? android.accessibilityservice.AccessibilityService ?: return
        val type = event.eventType
        val isStateChange = type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        if (!isStateChange && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return

        // 一次事件只读一次设置快照
        val store = settings()
        if (!activated()) return
        if (fingerHeld()) return

        val top = currentTopActivity
        val appId = top.appId
        if (appId.isEmpty()) return

        // 换了前台应用（含回到桌面）= 新的一次前台会话。
        // 用户清后台再打开同一应用时，广告还在同一位置、还是同样的文字，
        // 不清这个记忆，第二次就会被当成"刚点过的按钮"而不点。
        val newSession = appId != lastForegroundApp
        if (newSession) {
            // 结算上一个应用的开屏习惯：这次会话到底有没有跳成功，写回它的档案
            settleHabit()
            observedApp = appId
            sessionHit = false
            sessionHitDelayMs = 0L
            sessionScanned = false
            lastForegroundApp = appId
            lastTargetKey = null
            lastTargetAt = 0L
            lastActionAt = 0L
            // 倒计时记忆按应用隔离：跨应用的秒数不能拿来比较
            countdownMemo.clear()
            // 换了应用，上一页的根节点缓存必须作废
            rootsCache = emptyList()
            rootsCacheAt = 0L
            // 「上一页是内容页」的结论同理
            vetoKey = null
            vetoAt = 0L
            // 「上一页没有候选」的结论也作废
            missKey = null
            missAt = 0L
            missRootSig = ""
        }
        // 桌面不可能有开屏广告 —— 之前会误点桌面上的「跳过」类文字。
        // resolveActivity 是 PackageManager IPC，广告页每秒几十条事件时不能每条都查一次。
        // 桌面、黑名单、系统组件（设置/安装器/SystemUI）一律不碰：
        // 这些界面上出现「跳过」是正常文案，点了后果不可控
        if (shouldSkipPackage(svc, appId)) return
        // 按应用通道：该应用被关掉认词时直接返回，连补探都不排。
        // 这是省电最彻底的一档 —— 不是缓存少查几次，而是这条事件在这里就结束了。
        if (!keywordAppAllowed(store, appId)) return

        // 这个应用的开屏习惯（1.4.8 自学习），决定补探与节流策略
        val habit = habitOf(appId)
        // 用户选的扫描档位（标准 / 省电 / 稳妥）
        val timing = timing()

        // 换应用 = 新的一次前台会话，按习惯安排补探（见 scheduleProbes）
        if (newSession) {
            scheduleProbes(svc, appId, habit, timing)
        }

        val now = SystemClock.elapsedRealtime()

        // 省电：连续多次判定"没广告"的应用，事件驱动的扫描整段跳过 —— 弹菜单、切页面、
        // 弹 Dialog 都会发 WINDOW_STATE_CHANGED，逐条 attempt 既耗电又刷诊断日志。
        // 这类应用只在会话开头的补探里扫两次（见 scheduleProbes 的 probeNoAd），
        // 保留"哪天突然加了广告"的发现能力，会话中期不再响应任何事件。
        if (habit.noAd) return

        // 硬时间闸：进了应用超过档位最长窗口后，不论有没有广告都不再扫描、不再记日志。
        // appEnterAt 在每次新会话（切应用 / 清后台重进）重置，所以下次打开照常能跳。
        // 补探是定时的、最晚一点正好卡在 maxWindowMs，闸落在它之后，不影响补探。
        if (appEnterAt > 0 && now - appEnterAt > timing.maxWindowMs) return

        // 延迟型应用的开屏窗口更长，快节流跟着延长；其余应用按档位窗口。
        val window = if (habit.isLate) timing.lateFallbackWindowMs else timing.splashWindowMs
        val inSplashWindow = appEnterAt > 0 && now - appEnterAt <= window
        val gap = if (inSplashWindow) timing.fastSearchGapMs else timing.searchGapMs
        if (!isStateChange && now - lastSearchAt < gap) return

        attempt(svc, appId, top.activityId)
    }

    /**
     * 找目标并点击。事件和定时补探共用同一条路径。
     */
    private fun attempt(
        svc: android.accessibilityservice.AccessibilityService,
        appId: String,
        activityId: String?,
        fromProbe: Boolean = false,
    ) {
        val now = SystemClock.elapsedRealtime()
        // 同一应用两次动作至少间隔 ACTION_GAP_MS；换应用时这个时间点会被清零
        if (now - lastActionAt < ACTION_GAP_MS) return

        lastSearchAt = now
        refreshScreen(svc, now)
        // 延迟型应用的整树兜底窗口更长，才接得住几秒后才弹的广告
        val t = timing()
        val deepWindow = if (habitOf(appId).isLate) t.lateFallbackWindowMs else t.fallbackWindowMs
        val allowDeepSearch = appEnterAt > 0 && now - appEnterAt <= deepWindow
        // 补探不吃「没候选」缓存：补探的意义就是「到点了主动再看一眼」，
        // 读缓存等于没看。收敛也依赖每一次都是真实扫描。
        val found = locateTarget(svc, appId, activityId, allowDeepSearch, useMissCache = !fromProbe)
        // 真实扫过一次就算这个会话"看过"，供 settleHabit 判断是否值得记一次漏跳
        if (lastScanReal) sessionScanned = true
        if (found == null) {
            // 命中缓存说明这一页刚扫过、结论没变，不必再记一条诊断，
            // 否则「漏跳最多」会被同一个页面的重复空扫刷满。
            if (lastScanReal) {
                if (fromProbe) probeMissStreak++
                recordMiss(now, appId, activityId)
            }
            return
        }

        val targetKey = targetKeyOf(found)
        if (targetKey != null && targetKey == lastTargetKey && now - lastTargetAt < SAME_TARGET_GAP_MS) {
            return
        }

        val label =
            runCatching { labelOf(found.text?.toString(), found.contentDescription?.toString()) }
                .getOrNull()

        // 倒计时确认（方案A：强确认信号，不否决点击）。
        // 同一按钮的秒数在窗口内递减（5→4）说明是真广告在跳秒，记一条诊断让用户看得见；
        // 数字没动也照常走下面的点击 —— 绝不因为"没看到递减"就漏跳。
        val tick = countdownTick(found, now)
        if (tick != null) {
            diag(now, appId, activityId, "countdown", label, null, "秒数 $tick 递减，确认真广告")
        }

        val markRect =
            runCatching {
                    val r = android.graphics.Rect()
                    found.getBoundsInScreen(r)
                    r
                }
                .getOrNull()
        val cx = markRect?.centerX() ?: -1
        val cy = markRect?.centerY() ?: -1
        // 误点反馈：用户标记过这个落点就不再点，避免反复踩同一个坑
        if (cx >= 0 && cy >= 0 && SjKeywordStore.isWrongSpot(appId, cx, cy)) {
            diag(now, appId, activityId, "wrong-spot", label, detail = "这个落点被标记过点错，不点", x = cx, y = cy)
            return
        }

        val mode = kw().keywordClickMode[appId]
        var usedMode: String? = null
        // 唯一执行点击的入口。它只做跨通道去重：闪净自己的节流
        // （同目标 2.5s、同界面 1.2s）已经够了，别在门里再叠一层。
        val outcome =
            SkipDispatcher.dispatchNow(
                SkipDispatcher.Target(
                    appId = appId,
                    activityId = activityId,
                    source = SkipDispatcher.SOURCE_KEYWORD,
                    x = markRect?.centerX() ?: -1,
                    y = markRect?.centerY() ?: -1,
                ),
            ) {
                // 点一次，并如实返回用的是哪种方式（不能再点第二次来"试探"）
                usedMode = clickAndReport(svc, found, mode)
                usedMode != null
            }
        if (outcome != SkipDispatcher.Result.Dispatched) {
            diag(now, appId, activityId, "blocked", label, usedMode, "被跨通道去重拦下")
            return
        }
        val appliedMode = usedMode
        if (appliedMode != null && appliedMode != mode) {
            SjKeywordStore.setClickMode(appId, appliedMode)
        }

        lastActionAt = SystemClock.elapsedRealtime()
        lastTargetKey = targetKey
        lastTargetAt = lastActionAt
        // 已经点下去了，页面即将切换，上一页「没有候选」的结论就此作废
        missKey = null
        missAt = 0L
        missRootSig = ""

        lastClickedWallAt = System.currentTimeMillis()
        diag(lastActionAt, appId, activityId, "clicked", label, appliedMode, x = cx, y = cy)
        // 点了不代表跳过了。先不记账、不弹提示 —— 等 450ms 复查确认真的过去了才算数。
        // 以前是动作发出就 +1，一屏点四下就会虚增四次。
        if (appliedMode != null) {
            scheduleVerify(svc, appId, activityId, appliedMode, lastActionAt, label)
        }
    }

    /** 没找到目标时，把"为什么没找到"记进诊断 */
    private fun recordMiss(now: Long, appId: String, activityId: String?) {
        when (lastVerdict) {
            PageVerdict.Veto ->
                diag(now, appId, activityId, "vetoed", detail = "整页判定为内容页，一个都不点")

            PageVerdict.WebViewSplash ->
                diag(now, appId, activityId, "out-of-region", detail = "网页开屏，但候选不在顶部区域")

            PageVerdict.Allow ->
                diag(now, appId, activityId, "no-candidate", detail = "页面里没有可点的候选")
        }
    }

    /**
     * 点击后复查。
     *
     * 复查只看一件事：同一个应用里还能不能找到一个可点的「跳过」。
     *   · 找不到了（广告消失 / 已经进内容页）→ 记一条 verify，什么都不做
     *   · 还在 → 说明刚才那下没生效（SDK 只认另一种通道），换一种再点一次
     *
     * 只重试一次，且用 [verifyToken] 作废旧回调，避免连点时互相踩。
     */
    private fun scheduleVerify(
        svc: android.accessibilityservice.AccessibilityService,
        appId: String,
        activityId: String?,
        usedMode: String,
        clickedAt: Long,
        label: String?,
    ) {
        val token = ++verifyToken
        handler.postDelayed(
            {
                runCatching {
                    if (token != verifyToken) return@postDelayed
                    // 已经切到别的应用 = 跳转成功，这一下算数
                    if (lastForegroundApp != appId) {
                        confirmSkipped(appId, activityId, label)
                        return@postDelayed
                    }
                    // 期间又发生了新的点击，状态已经往前走，不要重复动作
                    if (lastActionAt > clickedAt) return@postDelayed

                    val words = wordsOf()
                    var still: AccessibilityNodeInfo? = null
                    for (root in applicationRoots(svc)) {
                        still = findTarget(root, appId, false, words)
                        if (still != null) break
                    }
                    if (still == null) {
                        confirmSkipped(appId, activityId, label)
                        diag(SystemClock.elapsedRealtime(), appId, activityId, "verify", detail = "按钮已消失")
                        return@postDelayed
                    }

                    val other = if (usedMode == "touch") "action" else "touch"
                    val stillLabel =
                        runCatching { labelOf(still.text?.toString(), still.contentDescription?.toString()) }
                            .getOrNull()
                    val ok = clickAndReport(svc, still, other) != null
                    if (ok) confirmSkipped(appId, activityId, stillLabel)
                    diag(
                        SystemClock.elapsedRealtime(),
                        appId,
                        activityId,
                        "retry",
                        word = stillLabel,
                        mode = other,
                        detail = if (ok) "换通道重点成功" else "换通道也没点动",
                    )
                }
            },
            VERIFY_DELAY_MS,
        )
    }

    /** 累计跳过次数，供提示模板里的第三个变量使用 */
    private var skipCount = 0L

    /** 上一次弹提示的时间，防止连点刷屏 */
    private var lastToastAt = 0L

    /**
     * 确认跳过成功之后才走这里：记账 + 弹提示。
     *
     * 提示文案来自设置里的 actionToast 模板（和规则命中共用），
     * 三个变量分别是按钮文字、功能名、累计次数。
     */
    private fun confirmSkipped(appId: String, activityId: String?, label: String?) {
        // 先记这次会话命中（和提示开关无关），供 settleHabit 养成这个应用的开屏习惯
        noteSessionHit()
        runCatching { KeywordRecord.write(appId, activityId) }
        val store = settings()
        if (!store.toastWhenClick) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastToastAt < 1500L) return
        lastToastAt = now
        skipCount++
        val text =
            SjActionToastTemplate.render(
                store.actionToast,
                label ?: "跳过",
                KeywordSubscription.NAME,
                skipCount,
            )
        runCatching { AndroidToastUtils.previewAction(text, store.useSystemToast) }
    }

    private fun diag(
        now: Long,
        appId: String,
        activityId: String?,
        stage: String,
        word: String? = null,
        mode: String? = null,
        detail: String? = null,
        x: Int = -1,
        y: Int = -1,
    ) {
        runCatching {
            SkipDiag.record(now, diagTime(), appId, activityId, stage, word, mode, detail, x, y)
        }
    }

    /**
     * 在所有应用窗口里找一个可点的「跳过」。
     *
     * 先找候选（文本索引，毫秒级）再做整页否决扫描（最多 300 个节点）：
     * 冷启动前几百毫秒页面往往是空的，这个顺序能让空探测不必付扫描的钱。
     *
     * 进门前先看一眼 [vetoKey]：同一页面 1.2 秒内已经判过「这是内容页」，
     * 就直接返回，不必再查一次索引 + 扫一遍树。这是信息流页面最主要的开销来源。
     */
    private fun locateTarget(
        svc: android.accessibilityservice.AccessibilityService,
        appId: String,
        activityId: String?,
        allowDeepSearch: Boolean,
        useMissCache: Boolean = true,
    ): AccessibilityNodeInfo? {
        val now = SystemClock.elapsedRealtime()
        val cacheKey = "$appId|${activityId.orEmpty()}"
        lastScanReal = false
        if (cacheKey == vetoKey && now - vetoAt < VETO_CACHE_MS) {
            lastVerdict = PageVerdict.Veto
            return null
        }

        val roots = applicationRoots(svc)
        val sig = rootSig(roots)
        // 同一页面 500ms 内已经确认「没有候选」，直接返回。
        // 除了 activityId 还要比对根节点指纹 —— 开屏最常见的形态是同一个 Activity
        // 从白屏过渡到广告，activityId 全程不变，只看它会把刚出现的广告吃掉。
        if (
            useMissCache &&
            roots.isNotEmpty() &&
            cacheKey == missKey &&
            now - missAt < MISS_CACHE_MS &&
            sig == missRootSig
        ) {
            lastVerdict = PageVerdict.Allow
            return null
        }
        lastScanReal = true

        // 词表每次定位时算一遍：用户可能刚在设置里改过自定义词
        val base = wordsOf()
        // 上次命中的词提到最前，通常第一层索引就能结束
        val memo = hitMemo[appId]
        val words = if (memo != null && memo !in base) listOf(memo) + base else base
        lastHitWord = null
        for (root in roots) {
            val candidate = findTarget(root, appId, allowDeepSearch, words)
            if (candidate == null) {
                // 没候选时只做一次第一层的廉价判定，给诊断一个说法；
                // 这里绝不做 300 节点的完整扫描 —— 信息流页面每秒几十条事件，代价太大
                lastVerdict = fastVerdict(root) ?: PageVerdict.Allow
                continue
            }
            val verdict = pageVerdict(root)
            lastVerdict = verdict
            when (verdict) {
                PageVerdict.Allow -> {
                    rememberHit(appId)
                    return candidate
                }
                PageVerdict.Veto -> {
                    // 记忆里的词把页面判成了内容页：这条记忆多半过期了，下次回到全量查
                    if (memo != null && memo == lastHitWord) hitMemo.remove(appId)
                    vetoKey = cacheKey
                    vetoAt = now
                    continue
                }
                PageVerdict.WebViewSplash -> {
                    // WebView 型开屏：整页只有一个铺满屏幕的网页容器，不能整页否决，
                    // 改成「只认屏幕上方那一带」。先看默认候选在不在区域内，不在就带着
                    // 区域条件重找一次 —— 网页里可能有多个「跳过」，位置才对的那个才算数。
                    if (inSplashTopRegion(candidate)) {
                        rememberHit(appId)
                        return candidate
                    }
                    val scoped = findTarget(root, appId, allowDeepSearch, words) {
                        inSplashTopRegion(it)
                    }
                    if (scoped != null) {
                        rememberHit(appId)
                        return scoped
                    }
                }
            }
        }
        // 扫完全部窗口还是没有候选：记下来，500ms 内的事件不必再查一遍。
        // 根节点取不到时不记 —— 页面可能还没起来，缓存一个空结论会挡住广告。
        if (roots.isNotEmpty()) {
            missKey = cacheKey
            missAt = now
            missRootSig = sig
        }
        return null
    }

    /**
     * 窗口根节点的指纹：类名 + 直接子节点数。
     *
     * 只用来判断「同一个 Activity 里页面是不是已经换了内容」。读两个属性，
     * 成本远低于一次扫描。白屏到广告最常见的变化就是根节点下多了一层容器，
     * childCount 会跟着变；如果广告是在同一个子节点里 inflate 的，指纹不变，
     * 那就只能靠 500ms 窗口兜住 —— 这也是窗口不能设长的原因。
     */
    private fun rootSig(roots: List<AccessibilityNodeInfo>): String {
        if (roots.isEmpty()) return ""
        val sb = StringBuilder(roots.size * 24)
        for (root in roots) {
            sb.append(runCatching { root.className?.toString().orEmpty() }.getOrDefault(""))
                .append(':')
                .append(runCatching { root.childCount }.getOrDefault(0))
                .append(';')
        }
        return sb.toString()
    }

    /** 记住这个应用是哪个词命中的，下次提到词表最前 */
    private fun rememberHit(appId: String) {
        val word = lastHitWord ?: return
        if (hitMemo.size > 200) hitMemo.clear()
        hitMemo[appId] = word
    }

    /**
     * 进入应用后的定时补探：事件驱动有时太晚，这里按习惯补几枪。
     *
     * 探测点由这个应用的开屏习惯 [habit] 和用户档位 [timing] 共同决定：
     *   · 无广告型：只留档位的 probeNoAd 两个低频点，省电；
     *   · 延迟型：常规序列之外再接档位的 probeLateExtra，兜住慢弹广告；
     *   · 其余：走档位的 probeDelays（标准档即原 12 点，行为与 1.4.7 一致）。
     *
     * 前 [PROBE_EARLY_COUNT] 枪连续没扫到候选时会收敛，只留档位的 probeKeepWhenMissing
     * 两个点。真有广告的应用通常前一两枪就命中，走不到收敛。
     */
    private fun scheduleProbes(
        svc: android.accessibilityservice.AccessibilityService,
        appId: String,
        habit: SplashHabit,
        timing: ScanProfile.Timing,
    ) {
        appEnterAt = SystemClock.elapsedRealtime()
        probeMissStreak = 0
        val delays =
            when {
                habit.noAd -> timing.probeNoAd
                habit.isLate -> timing.probeDelays + timing.probeLateExtra
                else -> timing.probeDelays
            }
        for (delay in delays) {
            handler.postDelayed(
                {
                    runCatching {
                        if (lastForegroundApp != appId) return@postDelayed
                        if (currentTopActivity.appId != appId) return@postDelayed
                        if (!isActivated()) return@postDelayed
                        if (fingerHeld()) return@postDelayed
                        // 收敛：前几枪都没扫到，中间几枪不必再打（无广告型只有两点，不收敛）
                        if (!habit.noAd &&
                            probeMissStreak >= PROBE_EARLY_COUNT &&
                            delay !in timing.probeKeepWhenMissing
                        ) {
                            return@postDelayed
                        }
                        attempt(svc, appId, currentTopActivity.activityId, fromProbe = true)
                    }
                },
                delay,
            )
        }
    }

    /** 读这个应用当前养成出的开屏习惯；没有记录就是全默认（等同 1.4.7 行为） */
    private fun habitOf(appId: String): SplashHabit = SjKeywordStore.habitOf(appId)

    /**
     * 结算上一个前台会话的开屏习惯。
     *
     * 只在"这次真的扫过"时记账，避免把"刚切进来就被判内容页、连索引都没查"的空会话
     * 算成一次漏跳。命中过（[sessionHit]）就把连续漏跳清零并记录延迟，否则累加漏跳。
     * 写回走 [SjKeywordStore.updateHabit]，节流点在切应用 —— 频率天然很低。
     */
    private fun settleHabit() {
        val appId = observedApp ?: return
        if (!sessionScanned) return
        val hit = sessionHit
        val delay = sessionHitDelayMs.coerceAtLeast(0L)
        SjKeywordStore.updateHabit(appId) { old ->
            if (hit) {
                val becameLate = delay >= SplashHabit.LATE_HIT_MS
                old.copy(
                    scans = old.scans + 1,
                    hits = old.hits + 1,
                    misses = 0,
                    minHitDelayMs = if (old.minHitDelayMs == 0L) delay else minOf(old.minHitDelayMs, delay),
                    // 这次来得晚 → lateHits+1；这次在窗口内命中 → 逐步回收，跟着应用变化
                    lateHits = if (becameLate) old.lateHits + 1 else (old.lateHits - 1).coerceAtLeast(0),
                )
            } else {
                old.copy(scans = old.scans + 1, misses = old.misses + 1)
            }
        }
    }

    /**
     * 命中并复查确认后调用：标记本次会话已跳过，记下距进入应用的延迟。
     * 延迟用于判定"延迟型"应用，把补探窗口量身延长。
     */
    private fun noteSessionHit() {
        if (sessionHit) return
        sessionHit = true
        sessionHitDelayMs =
            if (appEnterAt > 0) (SystemClock.elapsedRealtime() - appEnterAt).coerceAtLeast(0L) else 0L
    }

    /** 按钮身份：文字 + 屏幕位置。用来判断"是不是刚刚点过的那个" */
    private fun targetKeyOf(node: AccessibilityNodeInfo): String? =
        runCatching {
                val rect = android.graphics.Rect()
                node.getBoundsInScreen(rect)
                val label = node.text?.toString() ?: node.contentDescription?.toString() ?: ""
                "$label@${rect.left},${rect.top},${rect.right},${rect.bottom}"
            }
            .getOrNull()

    /**
     * 从按钮原始文字里抓倒计时秒数。用原文而不是 [normalize] 的结果 —— 归一化把数字丢了。
     * 取第一个 1~2 位、0~59 的数字：「跳过|5」→5、「5s跳过」→5、「跳过(3)」→3。
     * text 和 contentDescription 都试（有的 SDK 把文案放 desc 里）。没有数字返回 null。
     */
    private fun extractCountdown(node: AccessibilityNodeInfo): Int? {
        val texts =
            listOfNotNull(
                node.text?.toString(),
                node.contentDescription?.toString(),
            )
        for (text in texts) {
            val m = COUNTDOWN_NUM.find(text) ?: continue
            val n = m.value.toIntOrNull() ?: continue
            if (n in 0..59) return n
        }
        return null
    }

    /**
     * 倒计时记忆的 key：文字里抹掉数字 + 屏幕位置。
     * "跳过|5" 和 "跳过|4" 抹掉数字后都是 "跳过|"，同一个按钮跨帧拿到同一个 key，
     * 才比得出 5→4。位置再带一层，区分上下两个不同的跳过按钮。
     */
    private fun countdownKeyOf(node: AccessibilityNodeInfo): String? =
        runCatching {
                val rect = android.graphics.Rect()
                node.getBoundsInScreen(rect)
                val label = (node.text?.toString() ?: node.contentDescription?.toString() ?: "")
                val stable = COUNTDOWN_NUM.replace(label, "#")
                "$stable@${rect.left},${rect.top}"
            }
            .getOrNull()

    /**
     * 倒计时递减确认 —— 方案A：只做「强确认信号」，绝不反过来否决点击（不漏跳）。
     *
     * 同一按钮在 [COUNTDOWN_MIN_GAP_MS]~[COUNTDOWN_MAX_GAP_MS] 窗口内，
     * 秒数严格变小（5→4→3）就返回 "5→4"，作为真广告的铁证写进诊断、给命中提权；
     * 数字不变、没有数字、间隔不符，都返回 null —— 一律照常按文字判定点击，不影响原有逻辑。
     */
    private fun countdownTick(node: AccessibilityNodeInfo, now: Long): String? {
        val num = extractCountdown(node) ?: return null
        val key = countdownKeyOf(node) ?: return null
        val prev = countdownMemo[key]
        countdownMemo[key] = CountdownSeen(num, now)
        if (prev == null) return null
        val gap = now - prev.at
        if (gap < COUNTDOWN_MIN_GAP_MS || gap > COUNTDOWN_MAX_GAP_MS) return null
        if (num < prev.num) return "${prev.num}→$num"
        return null
    }

    /** 节点面积，用来在多个候选里挑最小的那个（跳过按钮通常很小） */
    private fun nodeArea(node: AccessibilityNodeInfo): Long =
        runCatching {
                val rect = android.graphics.Rect()
                node.getBoundsInScreen(rect)
                if (rect.isEmpty) Long.MAX_VALUE else rect.width().toLong() * rect.height()
            }
            .getOrDefault(Long.MAX_VALUE)

    /** 可见性：不可见的节点点了也没用 */
    private fun isVisible(node: AccessibilityNodeInfo): Boolean =
        runCatching { node.isVisibleToUser }.getOrDefault(false)

    /** 取当前所有应用窗口的根节点（腾讯视频的广告常在独立窗口里，只查第一个会漏） */
    private fun applicationRoots(
        service: android.accessibilityservice.AccessibilityService,
    ): List<AccessibilityNodeInfo> {
        // 一次事件爆发里补探和事件回调常常前后脚各取一次，窗口列表 150ms 内不会变
        val now = SystemClock.elapsedRealtime()
        if (rootsCache.isNotEmpty() && now - rootsCacheAt < ROOTS_CACHE_MS) return rootsCache
        val roots =
            runCatching {
                    service.windows
                        .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                        .mapNotNull { runCatching { it.root }.getOrNull() }
                        .ifEmpty {
                            listOfNotNull(
                                runCatching { service.rootInActiveWindow }.getOrNull(),
                            )
                        }
                }
                .getOrElse { emptyList() }
        rootsCache = roots
        rootsCacheAt = now
        return roots
    }

    /**
     * 内置词 + 用户自定义词。
     *
     * 自定义词存在 `SettingsStore.keywordText` 里，一行一个（也兼容逗号、顿号、分号）。
     * 过滤掉过短（1 个字，误点面太大）和过长（超过 10 个字，`acceptable` 本来就会拒）
     * 的条目，最多取 [MAX_CUSTOM_WORDS] 个，避免把每次查找变成十几次跨进程调用。
     */
    /**
     * 生效词表 = 内置 5 个 + 已启用的自定义词。
     *
     * 关掉的词直接不参与查找：少一个词就少一次跨进程索引调用，这本身就是收益。
     * item 列表为空时才回退到旧版字符串，保证升级后第一次打开词还在。
     */
    private fun wordsOf(): List<String> {
        val data = kw()
        val raw: List<String> =
            if (data.keywordItems.isNotEmpty()) {
                data.keywordItems.filter { it.enabled }.map { it.text }
            } else {
                data.keywordText.split('\n', ',', '，', '、', ';', '；')
            }
        val custom =
            raw.map { it.trim() }
                .filter { it.length in 2..10 }
                // 自定义词也要走同一套归一化：用户填 "Skip"，界面上是 "skip" 才能对上
                .map { normalize(it) }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(MAX_CUSTOM_WORDS)
        return if (custom.isEmpty()) BASE_WORDS else (BASE_WORDS + custom).distinct()
    }

    /**
     * 系统文本索引查找：无障碍框架在目标进程内按文本包含匹配，毫秒级。
     * 命中多个节点时取面积最小的那个 —— 跳过按钮通常很小，
     * 而大容器（信息流卡片、整屏广告）点中心会落到主体上。
     */
    private fun findByIndex(
        root: AccessibilityNodeInfo,
        words: List<String>,
        accept: (AccessibilityNodeInfo) -> Boolean = { true },
    ): AccessibilityNodeInfo? {
        for (word in words) {
            val nodes =
                runCatching { root.findAccessibilityNodeInfosByText(word) }.getOrNull()
                    ?: continue
            val candidates =
                nodes.filter { node ->
                    val label =
                        labelOf(
                            runCatching { node.text?.toString() }.getOrNull(),
                            runCatching { node.contentDescription?.toString() }.getOrNull(),
                        )
                    label != null &&
                        acceptable(label, words) &&
                        isVisible(node) &&
                        isLeaf(node) &&
                        accept(node)
                }
            if (candidates.isNotEmpty()) {
                lastHitWord = word
                return candidates.minByOrNull { nodeArea(it) }
            }
        }
        return null
    }

    /**
     * 先走系统文本索引（一次跨进程调用），再走 id 索引，只有在 [allowDeepSearch] 时才做整树兜底遍历。
     *
     * 三层都是「一次调用拿结果」，不是「扫一遍树」：
     *   · 文字索引 → 有文字的跳过按钮（绝大多数）
     *   · id 索引   → 文字为空、由图片画出来的按钮（穿山甲/快手/华为等都在这层）
     *   · 兜底遍历 → 连 id 都对不上的自绘按钮（极少），代价与页面规模成正比，所以放最后、且限窗口
     */
    private fun findTarget(
        root: AccessibilityNodeInfo,
        appId: String,
        allowDeepSearch: Boolean,
        words: List<String>,
        accept: (AccessibilityNodeInfo) -> Boolean = { true },
    ): AccessibilityNodeInfo? {
        findByIndex(root, words, accept)?.let {
            return it
        }
        if (!allowDeepSearch) return null
        // 只在入场窗口内查 id：这些 id 只出现在开屏上，日常页面上查纯属浪费
        val prefix = "$appId:id/"
        findByIdIndex(root, HOT_IDS, prefix, accept)?.let {
            return it
        }
        findByIdIndex(root, FULL_VIEW_IDS, "", accept)?.let {
            return it
        }
        // 第二梯队 13 次调用，比 120 个节点的遍历便宜，所以排在遍历前面
        findByIdIndex(root, MORE_IDS, prefix, accept)?.let {
            return it
        }
        return findByBfs(root, words, accept)
    }

    /**
     * id 索引查找。
     *
     * [prefix] 为空时 [ids] 是完整 id（`pkg:id/name`），否则拼在前缀后面。
     * 命中后还要过一道尺寸闸门 —— id 可能被复用在别的控件上（比如某个页面的
     * "skip" 是个整屏引导层），点它中心会落到广告主体上。
     */
    private fun findByIdIndex(
        root: AccessibilityNodeInfo,
        ids: List<String>,
        prefix: String,
        accept: (AccessibilityNodeInfo) -> Boolean = { true },
    ): AccessibilityNodeInfo? {
        for (id in ids) {
            val nodes =
                runCatching { root.findAccessibilityNodeInfosByViewId(prefix + id) }.getOrNull()
            if (nodes.isNullOrEmpty()) continue
            for (node in nodes) {
                if (isVisible(node) && acceptableSize(node) && accept(node)) return node
            }
        }
        return null
    }

    /**
     * 尺寸闸门：跳过按钮一定不大。
     *
     * 宽 ≤ 85% 屏、高 ≤ 32% 屏、面积 ≤ 38% 屏 —— 阈值来自旧版的组件尺寸判定，
     * 比单纯「面积小于半屏」更严：整屏 WebView、大图广告容器都会被挡在外面。
     */
    private fun acceptableSize(node: AccessibilityNodeInfo): Boolean =
        runCatching {
                val rect = android.graphics.Rect()
                node.getBoundsInScreen(rect)
                if (rect.isEmpty) return@runCatching false
                val dm = android.content.res.Resources.getSystem().displayMetrics
                rect.width() <= dm.widthPixels * 0.85f &&
                    rect.height() <= dm.heightPixels * 0.32f &&
                    rect.width().toLong() * rect.height() <=
                    dm.widthPixels.toLong() * dm.heightPixels * 0.38f
            }
            .getOrDefault(false)

    /** 兜底：索引没命中时遍历一次（只读 text / desc，不读别的属性） */
    private fun findByBfs(
        root: AccessibilityNodeInfo,
        words: List<String>,
        accept: (AccessibilityNodeInfo) -> Boolean = { true },
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < FALLBACK_MAX_NODES) {
            val node = queue.removeFirst()
            visited++
            val text = runCatching { node.text?.toString() }.getOrNull()
            val desc = runCatching { node.contentDescription?.toString() }.getOrNull()
            val label = labelOf(text, desc)
            // 叶子节点 + 文字合格（整页否决在 locateTarget 里做）
            if (label != null &&
                acceptable(label, words) &&
                isVisible(node) &&
                isLeaf(node) &&
                accept(node)
            ) {
                return node
            }
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until minOf(count, 10)) {
                runCatching { node.getChild(i) }.getOrNull()?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun labelOf(text: String?, desc: String?): String? {
        val t = text?.trim()
        if (!t.isNullOrEmpty()) return t
        val d = desc?.trim()
        if (!d.isNullOrEmpty()) return d
        return null
    }

    /**
     * 只处理叶子节点（childCount == 0）。
     *
     * 带子节点的容器即使有文字也不是按钮，点它的中心往往落在别的东西上 ——
     * 信息流里那种不可点的「跳过」小字就是典型。
     */
    private fun isLeaf(node: AccessibilityNodeInfo): Boolean =
        runCatching { node.childCount == 0 }.getOrDefault(false)

    /** 整页判定结果 */
    private enum class PageVerdict {
        /** 没发现内容容器：当作开屏广告页，正常处理 */
        Allow,

        /** 有列表/输入框等容器：当作内容页，这一页一个都不点 */
        Veto,

        /**
         * 唯一的内容容器是一个铺满屏幕的 WebView：H5 型开屏广告。
         *
         * 这种情况以前被 [Veto] 一刀切掉了 —— WebView 在 CONTENT_CONTAINERS 里，
         * 而 H5 开屏的广告内容全在 WebView 内部，外面没有独立的整屏大图，
         * 于是「有容器 + 无容器外大图」直接判定为内容页。穿山甲、优量汇、
         * 快手联盟的模板广告大量是这种形态，等于整类漏掉。
         */
        WebViewSplash,
    }

    /**
     * 整页判定。
     *
     * 遍历整棵树，按容器形态区分三种页面（见 [PageVerdict]）。判定是按整页做的，
     * 不按候选节点的位置做 —— 否则「跳过」两个字只要不在容器节点里面就能绕过去。
     */
    /**
     * 第一层的廉价判定：只看根节点的直接子节点，最多 8 个。
     *
     * 覆盖最常见的两种形态：
     *   · 直接铺一个整屏 WebView（H5 开屏）
     *   · 直接铺一个大列表（信息流，明确是内容页）
     * 判不出来就返回 null，交给完整扫描 —— 省掉的是"大页面扫 300 个节点"的钱。
     */
    private fun fastVerdict(root: AccessibilityNodeInfo): PageVerdict? {
        val screen = screenArea()
        if (screen <= 0L) return null
        val count = runCatching { root.childCount }.getOrDefault(0)
        if (count !in 1..8) return null

        var webArea = 0L
        var hasOtherContainer = false
        var sawBigContainer = false

        for (i in 0 until count) {
            val child = runCatching { root.getChild(i) }.getOrNull() ?: continue
            val cls = runCatching { child.className?.toString() }.getOrNull().orEmpty()
            if (cls.isEmpty() || CONTENT_CONTAINERS.none { cls.contains(it) }) continue
            val area = nodeArea(child)
            if (area < screen * FAST_CONTAINER_MIN_PERCENT / 100) continue
            sawBigContainer = true
            if (cls.contains("WebView")) {
                if (area > webArea) webArea = area
            } else {
                hasOtherContainer = true
            }
        }

        if (!sawBigContainer) return null
        if (hasOtherContainer) return PageVerdict.Veto
        if (webArea >= screen * WEBVIEW_SPLASH_MIN_PERCENT / 100) {
            return PageVerdict.WebViewSplash
        }
        return PageVerdict.Veto
    }

    private fun pageVerdict(root: AccessibilityNodeInfo): PageVerdict {
        // 第一层就能下结论的，不扫全树
        fastVerdict(root)?.let { return it }
        val screen = screenArea()
        var hasContainer = false
        var hasNonWebContainer = false
        var webViewArea = 0L
        // "广告盖在内容之上"：整屏大图，而且它自己不在列表容器里面。
        // 百度网盘的广告层和文件列表是并排的两棵子树 —— 这种情况不该否决；
        // 酷安信息流里的大图是列表项的一部分 —— 那种不算，照旧否决。
        var adOutsideContainer = false

        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Boolean>>()
        stack.addLast(root to false)
        var visited = 0
        while (stack.isNotEmpty() && visited < VETO_MAX_NODES) {
            val (node, insideContainer) = stack.removeLast()
            visited++
            val className = runCatching { node.className?.toString() }.getOrNull().orEmpty()
            // 面积要跨进程读 boundingBox，只有"可能是容器/大图"的节点才算，其余只读类名
            val maybeContainer =
                className.isNotEmpty() && CONTENT_CONTAINERS.any { className.contains(it) }
            val isContainer = maybeContainer && nodeArea(node) > 0L
            if (isContainer) {
                hasContainer = true
                if (className.contains("WebView")) {
                    webViewArea = maxOf(webViewArea, nodeArea(node))
                } else {
                    hasNonWebContainer = true
                }
            }
            if (!isContainer && !insideContainer && screen > 0L && isMediaClass(className)) {
                if (nodeArea(node) >= screen * 55 / 100) adOutsideContainer = true
            }
            if (hasContainer && adOutsideContainer) return PageVerdict.Allow

            val nextInside = insideContainer || isContainer
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until minOf(count, 12)) {
                runCatching { node.getChild(i) }.getOrNull()?.let { stack.addLast(it to nextInside) }
            }
        }
        if (!hasContainer) return PageVerdict.Allow
        // 只有 WebView 这一类容器、且它几乎铺满屏幕 → H5 型开屏，放行但限制区域
        if (!hasNonWebContainer &&
            screen > 0L &&
            webViewArea >= screen * WEBVIEW_SPLASH_MIN_PERCENT / 100
        ) {
            return PageVerdict.WebViewSplash
        }
        return PageVerdict.Veto
    }

    /**
     * 刷新屏幕尺寸（整屏像素）。
     *
     * 用 WindowMetrics 而不是 Resources.getSystem()：后者是进程级缓存，
     * 折叠屏展开、分屏切换、横竖屏旋转后可能还是旧值，会让顶部区域判定和
     * 尺寸闸门整体偏移。无障碍节点的 boundsInScreen 是整屏坐标，两者要对齐。
     */
    private fun refreshScreen(svc: android.accessibilityservice.AccessibilityService, now: Long) {
        if (screenW > 0 && screenH > 0 && now - screenAt < SCREEN_CACHE_MS) return
        screenAt = now
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val wm = svc.getSystemService(android.view.WindowManager::class.java)
                val bounds = wm?.currentWindowMetrics?.bounds
                if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                    screenW = bounds.width()
                    screenH = bounds.height()
                    return
                }
            }
            val dm = android.content.res.Resources.getSystem().displayMetrics
            if (dm.widthPixels > 0 && dm.heightPixels > 0) {
                screenW = dm.widthPixels
                screenH = dm.heightPixels
            }
        }
    }

    /** 屏幕高度（像素）。取不到返回 0，调用方按"不限区域"处理 */
    private fun screenHeight(): Int =
        screenH.takeIf { it > 0 }
            ?: runCatching { android.content.res.Resources.getSystem().displayMetrics.heightPixels }
                .getOrDefault(0)

    /**
     * 候选控件是否落在屏幕上方那一带。
     *
     * 只给 [PageVerdict.WebViewSplash] 用：H5 开屏的跳过按钮位置极固定（右上角，
     * 少数左上角），而网页正文里的「跳过」不会贴着顶边。取不到坐标时放行 ——
     * 宁可交给后面按应用关闭的开关兜底，也不要因为一次读不到属性就整页放弃。
     */
    private fun inSplashTopRegion(node: AccessibilityNodeInfo): Boolean {
        val height = screenHeight()
        if (height <= 0) return true
        return runCatching {
                val rect = android.graphics.Rect()
                node.getBoundsInScreen(rect)
                rect.top >= 0 && rect.top <= height * SPLASH_TOP_REGION_PERCENT / 100
            }
            .getOrDefault(true)
    }

    /** 整屏广告的载体：图片 / 视频 / Surface */
    private fun isMediaClass(className: String): Boolean =
        className.contains("ImageView") ||
            className.contains("VideoView") ||
            className.contains("SurfaceView")

    private fun screenArea(): Long {
        val w = screenW
        val h = screenH
        if (w > 0 && h > 0) return w.toLong() * h
        return runCatching {
                val dm = android.content.res.Resources.getSystem().displayMetrics
                dm.widthPixels.toLong() * dm.heightPixels
            }
            .getOrDefault(0L)
    }

    /**
     * 文字是否可接受：
     *   · 长度 ≤ 14
     *   · 不含排除词（跳过联网 / 片头 / 引导…）
     *   · 必须以下列词开头，且剩下的部分为空或只有"装饰 + 数字"
     */
    /**
     * 文字是否是我们想点的那个按钮。
     *
     * 先把空格、数字、全角符号归一化再比对，一份词表就覆盖所有倒计时写法：
     *   "跳过 5"    → "跳过"
     *   "跳过(3)"   → "跳过"
     *   "5s 跳过"   → "跳过"（去掉 s）
     *   "5秒后跳过" → "跳过"（去掉 秒/后）
     *
     * 归一化后仍要求整体等于某个词，所以 "跳过广告领奖励" 这类不会被误判。
     */
    private fun acceptable(value: String, words: List<String>): Boolean {
        val raw = value.trim()
        // 跳过按钮的文案都很短，超过 10 个字的一律不是
        if (raw.isEmpty() || raw.length > 10) return false
        if (EXCLUDE_WORDS.any { raw.contains(it) }) return false
        // 负面词：广告主体或付费按钮，不是跳过。大小写不敏感 —— "VIP跳过" 也要拦住
        val lower = raw.lowercase(java.util.Locale.ROOT)
        if (NEGATIVE_WORDS.any { lower.contains(it) }) return false

        val normalized = normalize(raw)
        if (normalized.isEmpty()) return false
        // 「跳过｜」「跳过()」这类：先削掉首尾装饰符
        val stripped = normalized.trim { it in DECORATIONS }
        // 「5s 跳过」→「s跳过」、「5秒后跳过」→「秒后跳过」：再削掉倒计时残留
        val loose = stripped.trim(*COUNTDOWN_TRIM)
        return words.any { word ->
            // ① 完全相等（含削掉装饰、倒计时后的相等）
            if (normalized == word || stripped == word || loose == word) return@any true
            // ② 词后面只剩装饰字符：「跳过广告」「跳过5s」「跳过(3)」「跳过·3s」
            if (normalized.length > word.length &&
                normalized.startsWith(word) &&
                TAIL_DECOR.matches(normalized.substring(word.length))
            ) {
                return@any true
            }
            // ③ 词前面只剩修饰词或倒计时：「点击跳过」「快速跳过」「5s跳过」「5秒后跳过」
            if (normalized.length > word.length && normalized.endsWith(word)) {
                val head = normalized.substring(0, normalized.length - word.length)
                if (HEAD_WORDS.any { it == head }) return@any true
                if (HEAD_DECOR.matches(head)) return@any true
            }
            false
        }
    }

    /** 去掉空格、数字、全角变半角；英文转小写 */
    private fun normalize(value: String): String {
        val sb = StringBuilder(value.length)
        for (c in value) {
            when {
                c.isWhitespace() -> {}
                c.isDigit() -> {}
                c == '：' -> sb.append(':')
                c == '（' -> sb.append('(')
                c == '）' -> sb.append(')')
                c == '｜' -> sb.append('|')
                else -> sb.append(c.lowercaseChar())
            }
        }
        return sb.toString()
    }

    // ---------------------------------------------------------------- 点击

    /**
     * 点击策略：
     *   · 普通位置 → 真实触摸优先（广告 SDK 只认触摸）
     *   · 按钮在状态栏范围内 → 无障碍点击优先（手势容易被状态栏吃掉）
     * 两者都不成功就返回 false，交给上层决定。
     */
    /**
     * 按应用记住的方式去点，返回实际生效的通道（`touch` / `action`）。
     *
     * 记住的那一种是优先尝试，失败才换另一种 —— 只点一次，不做重复试探。
     * 没有记忆时：按钮在状态栏范围内用无障碍点击（手势会被状态栏吃掉），否则真实触摸优先。
     */
    private fun clickAndReport(
        service: android.accessibilityservice.AccessibilityService,
        node: AccessibilityNodeInfo,
        preferred: String?,
    ): String? {
        // 节点矩形只取一次：判断"是否在状态栏里"和真正落点用的是同一份数据
        val rect =
            runCatching {
                    val r = android.graphics.Rect()
                    node.getBoundsInScreen(r)
                    r
                }
                .getOrNull()
        fun touch() = clickAt(service, rect).takeIf { it }?.let { "touch" }
        fun action() = clickNode(node).takeIf { it }?.let { "action" }
        return when (preferred) {
            "touch" -> touch() ?: action()
            "action" -> action() ?: touch()
            else -> {
                val statusBar = statusBarHeight(service)
                val underStatusBar = rect != null && statusBar > 0 && rect.centerY() < statusBar
                if (underStatusBar) action() ?: touch() else touch() ?: action()
            }
        }
    }

    private fun clickNode(node: AccessibilityNodeInfo): Boolean =
        runCatching { node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
            .getOrDefault(false)

    /**
     * 在节点自己的中心点发一次真实触摸。
     *
     * 绝不下移去"避开状态栏"：百度网盘在真按钮下面叠了一张一模一样的「跳过」大图，
     * 往下偏正好点在那张假图上，等于没点。状态栏挡住的情况改用无障碍点击（见调用方）。
     */
    private fun clickAt(
        service: android.accessibilityservice.AccessibilityService,
        rect: android.graphics.Rect?,
    ): Boolean {
        if (rect == null || rect.isEmpty) return false
        val x = rect.centerX()
        val y = rect.centerY()
        return runCatching {
                val path =
                    android.graphics.Path().apply {
                        moveTo(x.toFloat(), y.toFloat())
                    }
                val stroke =
                    android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 40)
                val gesture =
                    android.accessibilityservice.GestureDescription.Builder()
                        .addStroke(stroke)
                        .build()
                service.dispatchGesture(gesture, null, null)
            }
            .getOrDefault(false)
    }

    /** 状态栏高度（像素）。取不到就返回 0，不做任何偏移。只查一次，之后用缓存。 */
    private fun statusBarHeight(service: android.accessibilityservice.AccessibilityService): Int {
        val cached = statusBarPx
        if (cached >= 0) return cached
        val value =
            runCatching {
                    val res = service.resources
                    val id = res.getIdentifier("status_bar_height", "dimen", "android")
                    if (id > 0) res.getDimensionPixelSize(id) else 0
                }
                .getOrDefault(0)
        statusBarPx = value
        return value
    }

    /** 完全不处理的包。BLOCKED 里的条目连同其子包一起挡掉 */
    private fun isBlockedApp(appId: String): Boolean =
        BLOCKED.any { appId == it || (appId.startsWith(it) && appId.getOrNull(it.length) == '.') }

    /**
     * 有桌面图标的包（含厂商自家应用）。
     *
     * 用来区分「系统组件」和「系统里的用户应用」：SystemUI、设置、安装器、权限控制器
     * 都没有桌面图标，出现在它们界面上的「跳过」是正常文案（跳过引导、跳过验证、
     * 跳过联网设置），点下去后果不可控。有桌面图标的基本是给用户用的应用，照常处理。
     * 只算一次，之后查 Set —— queryIntentActivities 是重调用，不能进事件路径。
     */
    private val launcherPackages: Set<String> by lazy {
        runCatching {
                val intent =
                    android.content.Intent(android.content.Intent.ACTION_MAIN)
                        .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                app.packageManager
                    .queryIntentActivities(intent, 0)
                    .mapNotNull { it.activityInfo?.packageName }
                    .toSet()
            }
            .getOrDefault(emptySet())
    }

    /**
     * 包名 → 要不要跳过处理。
     *
     * `getApplicationInfo` 是 PackageManager IPC，开屏页每秒几十条事件，
     * 每条都查一次会明显拖慢事件线程，所以结果按包名缓存（进程内）。
     * 缓存不落盘：系统升级/应用卸载会让结论过期。
     */
    private val packageSkipCache = HashMap<String, Boolean>()

    /**
     * 这个应用的认词通道是否打开。
     *
     * 判定收敛到 [AppPolicies]：它把「应用策略」页的三路开关（底层四态）和旧的
     * keywordAppMode / keywordWhitelistOnly 统一成一次判断。
     * 不参与的应用在这里就返回 —— 不进 locateTarget、不排补探，
     * 这是整条链路上最省的一刀。
     */
    private fun keywordAppAllowed(store: SettingsStore, appId: String): Boolean =
        AppPolicies.keywordChannelOn(store, SettingsRepository.blockMatchAppList.value, appId)

    private fun shouldSkipPackage(
        service: android.accessibilityservice.AccessibilityService,
        appId: String,
    ): Boolean {
        packageSkipCache[appId]?.let {
            return it
        }
        val skip = isBlockedApp(appId) || isLauncherApp(service, appId) || isSystemShell(service, appId)
        packageSkipCache[appId] = skip
        return skip
    }

    /**
     * 系统组件判定：FLAG_SYSTEM 且（无桌面图标 或 属于 AOSP 系）。
     *
     * AOSP 系包名（`com.android.*` / `com.google.android.*` / `android.*`）一律拦，
     * 哪怕它有桌面图标 —— 这类都是系统工具，界面里不会出现真正的开屏广告。
     * 厂商自家的系统应用（小米商城、华为视频之类）有图标、包名也不在 AOSP 系，放行。
     */
    private fun isSystemShell(
        service: android.accessibilityservice.AccessibilityService,
        appId: String,
    ): Boolean =
        runCatching {
                val info = service.packageManager.getApplicationInfo(appId, 0)
                val system = (info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                if (!system) return@runCatching false
                if (appId !in launcherPackages) return@runCatching true
                appId.startsWith("com.android.") ||
                    appId.startsWith("com.google.android.") ||
                    appId.startsWith("android.")
            }
            .getOrDefault(false)

    /** 当前前台是不是桌面。包名缓存一次，别每条事件都做一次 PackageManager IPC */
    private fun isLauncherApp(
        service: android.accessibilityservice.AccessibilityService,
        appId: String,
    ): Boolean {
        val home =
            launcherPackage
                ?: runCatching {
                        val intent =
                            android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
                                addCategory(android.content.Intent.CATEGORY_HOME)
                            }
                        service.packageManager
                            .resolveActivity(
                                intent,
                                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY,
                            )
                            ?.activityInfo
                            ?.packageName
                            .orEmpty()
                    }
                    .getOrDefault("")
                    .also { launcherPackage = it }
        return home.isNotEmpty() && home == appId
    }

    private fun fingerHeld(): Boolean {
        if (!fingerDown) return false
        if (SystemClock.elapsedRealtime() - fingerAt > FINGER_HOLD_MS) {
            fingerDown = false
            return false
        }
        return true
    }
}
