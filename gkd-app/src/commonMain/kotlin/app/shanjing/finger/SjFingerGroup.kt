/*
 * 闪净 —— 自有功能「闪净一指」· 任务组
 *
 * 任务组 = 把若干条一指规则按步骤串成一个流程，按顺序执行。
 * 典型场景：签到任务 = 步骤①点「进入签到页」→ 步骤②点「签到按钮」。
 *
 * 设计边界：
 *  - 组本身只负责「何时启动、按什么顺序、步骤间怎么衔接、失败怎么办」；
 *  - 每一步仍是一条普通的 SjRuleSpec，匹配走自有 SjMatcher、动作走自有运行时；
 *  - 组与单条规则互不干扰：删单条规则不会让组悬空，组自带步骤副本；
 *  - 与 GKD 三件套零关系，GKD 订阅/手写规则/规则助手一行不改。
 *
 * 1.7.8 新增。本机验证阶段，无存量用户，新字段直接用默认值兼容旧 JSON
 * （SjFingerStore 的 Json 配置已开 ignoreUnknownKeys）。
 */
package app.shanjing.finger

import kotlinx.serialization.Serializable
import li.gkd.app.sjrule.SjRuleSpec

/** 触发方式：进入指定应用自动跑 / 定时跑，可同时开。 */
object SjGroupTrigger {
    const val ON_ENTER = 1
    const val INTERVAL = 2
}

/** 步骤完成后的失败处理（任一步超时/匹配不到时）。 */
object SjGroupOnTimeout {
    const val STOP = 0 // 整体停止并复位（默认）
    const val RETRY = 1 // 重试当前步 N 次
    const val SKIP = 2 // 跳过该步继续下一步
}

/**
 * 一个任务组。
 *
 * [steps] 是有序的步骤，每步一条完整规则（自带副本，独立于单条规则列表）。
 * [trigger] 用位标志，见 [SjGroupTrigger]；0 表示只手动执行。
 * [intervalMs] 定时跑间隔；仅在 trigger 含 INTERVAL 时有效。
 * [stepDelayMs] 步骤之间的固定间隔（毫秒），给页面切换留时间。
 * [pageWaitTimeoutMs] 「等页面」衔接时，等待目标 Activity 出现的最长时间。
 * [onTimeout] 失败处理，见 [SjGroupOnTimeout]；[retryCount] 仅在 RETRY 时有效。
 * [enabled] 组级开关；[lastRunAt] 上次成功执行的时间戳（内存态，重启清零）。
 */
@Serializable
data class SjFingerGroup(
    val id: String = "",
    val name: String = "",
    val packageName: String = "",
    val enabled: Boolean = true,
    val trigger: Int = SjGroupTrigger.ON_ENTER,
    val intervalMs: Long = 15 * 60 * 1000L,
    /**
     * 启动延迟：从「进入应用」触发到开始找第 1 步之间先等这么久，
     * 让词捕 / GKD 先把开屏广告跳完，避免任务组在开屏页空等甚至误碰。
     * 默认 2 秒。0 表示不等（老组迁移时会补上）。
     */
    val startDelayMs: Long = 2000L,
    val stepDelayMs: Long = 600L,
    /** 等页面/匹配超时。默认 10 秒，给开屏广告 + 页面跳转留足时间（旧版 3 秒太短）。 */
    val pageWaitTimeoutMs: Long = 10000L,
    /** 失败策略默认改为重试，超时后多等一轮再放弃，比直接 STOP 稳。 */
    val onTimeout: Int = SjGroupOnTimeout.RETRY,
    val retryCount: Int = 2,
    val steps: List<SjRuleSpec> = emptyList(),
) {
    val triggerText: String
        get() =
            buildString {
                if (trigger and SjGroupTrigger.ON_ENTER != 0) append("进入应用")
                if (trigger and SjGroupTrigger.INTERVAL != 0) {
                    if (isNotEmpty()) append(" + ")
                    append("每 ${intervalMs / 60000} 分钟")
                }
                if (isEmpty()) append("仅手动")
            }

    val onTimeoutText: String
        get() =
            when (onTimeout) {
                SjGroupOnTimeout.RETRY -> "重试 $retryCount 次"
                SjGroupOnTimeout.SKIP -> "跳过继续"
                else -> "超时停止"
            }

    fun validate(): List<String> {
        val errors = mutableListOf<String>()
        if (name.isBlank()) errors += "组名不能为空"
        if (packageName.isBlank()) errors += "缺少目标应用包名"
        if (steps.size < 2) errors += "至少要有 2 个步骤"
        steps.forEachIndexed { i, step ->
            step.validate().forEach { errors += "步骤${i + 1}：$it" }
        }
        if (intervalMs < 0 || startDelayMs < 0 || stepDelayMs < 0 || pageWaitTimeoutMs < 0) {
            errors += "间隔与超时不能为负"
        }
        if (trigger and SjGroupTrigger.INTERVAL != 0 && intervalMs <= 0) {
            errors += "定时跑的间隔要大于 0"
        }
        return errors
    }
}
