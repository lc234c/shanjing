/*
 * 闪净 —— 自有功能「闪净一指」· 诊断日志的磁盘接口
 *
 * 与词捕 SkipDiag 同款模式：commonMain 持有环形缓冲，平台侧注入读写实现，
 * 保证重启后还能回答「刚才那条指法/任务组为什么没跑」。
 */
package li.gkd.app.sjrule

/** 诊断日志的最小磁盘接口，由平台侧实现，避免 commonMain 依赖 Context */
interface SjLogStore {
    fun load(): String?
    fun save(text: String)
}
