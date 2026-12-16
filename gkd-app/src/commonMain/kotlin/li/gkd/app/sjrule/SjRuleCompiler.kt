/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 自定义规则 ↔ GKD 规则的双向编译。
 *
 * 为什么还要编译成 GKD 的 RawAppRule：这样自定义规则就能完整继承引擎已有的
 * 一切 —— 计数、冷却、生效次数、按应用开关、触发记录、导出备份、订阅页展示，
 * 全都是一份代码。自定义的部分只有「怎么匹配」（[SjMatcher]）和「怎么呈现」。
 *
 * 字段映射表：
 *   activityName  → activityIds（GKD 用 startsWith 匹配，天然兼容内部类/子类）
 *   doType 0 点击 → action="click"（命中节点不可点击时由 matcher 升级到可点击祖先）
 *   doType 1 返回 → action="back"
 *   doType 2 长按 → action="longClick"
 *   doType 3 坐标 → action=null + position（引擎会自动退化为 clickCenter）
 *   mechanismType → resetMatch + actionMaximum + action
 *     · 每个界面     → activity / N（默认 1）
 *     · 本应用累计   → app / N（默认 1）
 *     · 不限次数     → activity / 不设上限，次数 > 0 时仍按次数
 *     · 只匹配不点   → activity / N + action="none"
 *       （引擎自带 none：不碰屏幕，只记账；置空 action 会被引擎退化成点击）
 *   delayTime     → actionDelay（命中后等多久才开始）
 *   actionCdTime  → actionCd（两次动作之间至少隔多久）
 *   frequency     → actionMaximum（0 = 不限）
 */
package li.gkd.app.sjrule

import li.gkd.app.subscription.RawSubscription

object SjRuleCompiler {
    /** group key 的高位固定为 0x4C（'L'），避免和用户手写规则的 key 撞在一起 */
    private const val GROUP_KEY_PREFIX = 0x4C000000

    /** 由包名生成稳定的 group key */
    /** 组的描述前缀。订阅页靠它认出「这组是闪净一指生成的」 */
    const val GROUP_DESC_PREFIX = "闪净一指"

    fun groupKey(packageName: String): Int {
        // FNV-1a 32 位
        var hash = -2128831035
        for (char in packageName) {
            hash = hash xor char.code
            hash *= 16777619
        }
        return GROUP_KEY_PREFIX or (hash and 0x00FFFFFF)
    }

    /**
     * 规则自身的稳定标识：只取指纹，不取几何与动作。
     *
     * 几何和动作是"怎么点"，调整它们不该让这条规则变成另一条；
     * 指纹变了才是另一条规则。
     */
    fun stableRuleKey(spec: SjRuleSpec): Int {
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

    fun toRawRule(spec: SjRuleSpec, key: Int): RawSubscription.RawAppRule {
        val coordinateClick = spec.doType == SjRuleSpec.DO_CLICK_POSITION
        val position =
            if (coordinateClick) {
                val x = spec.centerX ?: 50
                val y = spec.centerY ?: 50
                RawSubscription.Position(
                    left = null,
                    top = null,
                    right = null,
                    bottom = null,
                    x = "screenWidth * $x / 100",
                    y = "screenHeight * $y / 100",
                )
            } else null
        val action =
            // 「只匹配不点」用引擎自带的 none：不碰屏幕、只记账。
            // 不能置空 —— 坐标点击那档就是 null，引擎会退化成点击中心。
            if (spec.mechanismType == SjRuleSpec.MECHANISM_PROPERTY) {
                "none"
            } else {
                when (spec.doType) {
                    SjRuleSpec.DO_BACK -> "back"
                    SjRuleSpec.DO_LONG_CLICK -> "longClick"
                    SjRuleSpec.DO_CLICK_POSITION -> null
                    else -> "click"
                }
            }
        // 计数范围：本应用累计跨页面累计，其余两档翻页清零
        val resetMatch =
            if (spec.mechanismType == SjRuleSpec.MECHANISM_APP) "app" else "activity"
        // 次数上限：0 = 不限，只有「不限次数」档允许；
        // 这一档填 0 或 1 都算不限（1 次没有意义），≥2 才按填的来。
        // 以前这档无条件置空，填了次数也会被吞掉，现在填了就按填的执行
        val actionMaximum =
            when {
                spec.mechanismType == SjRuleSpec.MECHANISM_ALWAYS -> spec.frequency.takeIf { it > 1 }
                spec.frequency > 0 -> spec.frequency
                else -> 1
            }
        return RawSubscription.RawAppRule(
            key = key,
            name = spec.remark?.takeIf { it.isNotBlank() } ?: spec.summary(),
            preKeys = null,
            action = action,
            position = position,
            swipeArg = null,
            // 自定义规则不用 selector：匹配完全交给 SjMatcher。
            // 四个 selector 列表留空是合法的，编译期不会报错（见 RuleGroupCompilation）。
            matches = null,
            excludeMatches = null,
            excludeAllMatches = null,
            anyMatches = null,
            actionCdKey = null,
            actionMaximumKey = null,
            actionCd = spec.actionCdTime.takeIf { it > 0 },
            actionDelay = spec.delayTime.takeIf { it > 0 },
            fastQuery = null,
            matchRoot = null,
            actionMaximum = actionMaximum,
            priorityTime = null,
            priorityActionMaximum = null,
            order = null,
            forcedTime = null,
            matchDelay = null,
            matchTime = null,
            resetMatch = resetMatch,
            snapshotUrls = null,
            excludeSnapshotUrls = null,
            exampleUrls = null,
            activityIds = spec.activityName?.takeIf { it.isNotBlank() }?.let { listOf(it) },
            excludeActivityIds = null,
            versionCode = null,
            versionName = null,
            lx = spec,
        )
    }

    /** 从一个应用下的全部规则编译成一个 GKD 应用分组 */
    fun toRawGroup(
        packageName: String,
        appName: String?,
        specs: List<SjRuleSpec>,
    ): RawSubscription.RawAppGroup {
        val keys = mutableSetOf<Int>()
        val rules =
            specs.map { spec ->
                // key 由指纹内容决定，不由下标决定：
                // 用户在同组里增删一条规则时，其余规则的 key 必须保持不变，
                // 否则 ResolvedRule 的执行状态（已点次数、冷却）会整体重置。
                var key = stableRuleKey(spec)
                while (!keys.add(key)) key++
                toRawRule(spec, key)
            }
        return RawSubscription.RawAppGroup(
            key = groupKey(packageName),
            name = appName?.takeIf { it.isNotBlank() } ?: packageName,
            desc = "$GROUP_DESC_PREFIX · ${specs.size} 条 · 编辑请回闪净一指",
            enable = true,
            scopeKeys = null,
            actionCdKey = null,
            actionMaximumKey = null,
            actionCd = null,
            actionDelay = null,
            fastQuery = null,
            matchRoot = null,
            actionMaximum = null,
            priorityTime = null,
            priorityActionMaximum = null,
            order = null,
            forcedTime = null,
            matchDelay = null,
            matchTime = null,
            resetMatch = null,
            snapshotUrls = null,
            excludeSnapshotUrls = null,
            exampleUrls = null,
            activityIds = null,
            excludeActivityIds = null,
            rules = rules,
            versionCode = null,
            versionName = null,
            ignoreGlobalGroupMatch = true,
        )
    }

    /** 反向：从引擎里的规则取回自定义规则（编辑器回填用） */
    fun specOf(rule: RawSubscription.RawAppRule): SjRuleSpec? = rule.lx

    /** 判断一条 GKD 规则是不是自定义规则 */
    fun isFingerRule(rule: RawSubscription.RawRuleProps?): Boolean =
        rule is RawSubscription.RawAppRule && rule.lx != null
}
