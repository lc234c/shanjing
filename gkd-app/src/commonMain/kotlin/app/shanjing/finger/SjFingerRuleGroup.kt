/*
 * 闪净 —— 自有功能「闪净一指」· 应用内指法分组
 *
 * 1.8.0j 新增：把单条指法按应用内分组管理，对齐 GKD「应用 → 规则组 ⊃ 规则」的层级。
 * 分组只做「归类 + 批量开关」，不改变指法本身：每条指法仍是一条 SjRuleSpec，
 * 通过 groupId 归属到某个分组；groupId 为空表示不归属分组（界面平铺显示）。
 *
 * 关键约束：
 *  - 分组带 packageName，只归类同一应用下的指法（应用内分组）；
 *  - 分组开关不写进引擎：SjFingerStore.rules() 读取时过滤掉「所属分组已关闭」的指法，
 *    引擎 API 不变、SjMatcher 不变，单条指法自己的 status 也完整保留；
 *  - 删除分组不删指法：组内指法的 groupId 清空，不再归属分组、直接平铺；
 *  - 与 GKD 三件套零关系，GKD 订阅/手写规则/规则助手一行不改。
 *
 * 本机验证阶段，无存量用户，新字段带默认值兼容旧 JSON（ignoreUnknownKeys 已开）。
 */
package app.shanjing.finger

import kotlinx.serialization.Serializable

/** 应用内的一个指法分组。 */
@Serializable
data class SjFingerRuleGroup(
    val id: String = "",
    val name: String = "",
    /** 归属应用包名：本分组只归类同一应用下的指法 */
    val packageName: String = "",
    /** 分组开关：关掉后组内指法不参与匹配（在 rules() 读取时过滤，引擎不动） */
    val enabled: Boolean = true,
) {
    fun validate(): List<String> {
        val errors = mutableListOf<String>()
        if (name.isBlank()) errors += "分组名不能为空"
        if (packageName.isBlank()) errors += "缺少目标应用包名"
        return errors
    }
}
