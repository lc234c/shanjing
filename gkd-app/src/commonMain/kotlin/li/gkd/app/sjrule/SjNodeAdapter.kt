/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 一指匹配专用的节点读取接口。
 *
 * 目的：把 [SjMatcher] 从上游 gkd-selector 的 NodeAdapter 上摘开。
 * NodeAdapter 是给「选择器表达式匹配」设计的庞大类（关系遍历、fast query、
 * 诊断 observer……），而一指匹配只用得到四个最朴素的节点读取动作。这里只
 * 声明这四个，让 SjMatcher 不再 import 任何 gkd-selector 的符号。
 *
 * 四个方法的签名刻意与上游 NodeAdapter 保持一致（尤其 getAttr 的 target 是
 * Any 而非 N），这样 A11yNodeAdapter 只要额外 implements 本接口即可，四个
 * 方法体一行都不用改 —— 一指与 GKD 订阅共用同一份节点读取实现，但不产生
 * 编译期依赖。
 */
package li.gkd.app.sjrule

/** 把平台节点树抽象成「能读属性、能读父子、能遍历后代」的最小接口。 */
interface SjNodeAdapter<N : Any> {
    /** 读节点属性。属性名见 A11yQueryContext.readAttr（id/text/desc/clickable/bounds…）。 */
    fun getAttr(target: Any, name: String): Any?

    /** 节点的类名（className）。 */
    fun getName(node: N): String?

    /** 父节点；用于命中 TextView 时向上找可点击祖先。 */
    fun getParent(node: N): N?

    /** 深度优先遍历后代（不含自身）。 */
    fun getDescendants(node: N): Sequence<N>
}
