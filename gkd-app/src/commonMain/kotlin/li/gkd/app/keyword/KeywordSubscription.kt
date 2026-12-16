/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 认词在「触发记录」里的身份。
 *
 * 引擎每次点完都往 action_log 写一条记录，subsId 用这个负数，
 * 记录页据此显示「认词」而不是「规则已不存在」。
 */
package li.gkd.app.keyword

object KeywordSubscription {
    /** 负数，不会和线上订阅 id 冲突 */
    const val ID = -1000L

    const val NAME = "闪净一词"
}
