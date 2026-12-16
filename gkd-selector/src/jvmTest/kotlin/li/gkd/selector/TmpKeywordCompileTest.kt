package li.gkd.selector

import kotlin.test.Test

/** 临时诊断：把认词生成的选择器逐个编译，找出非法的那个 */
class TmpKeywordCompileTest {
    private val tail = listOf("(", "（", ":", "：", ">", ">>", "|", "｜", "s", "S", " 秒", "秒", "广告")
    private val head = listOf("|", "｜", ")", "）")

    @Test
    fun compileAll() {
        val word = "跳过"
        val list = buildList {
            add("[text=\"$word\"]")
            add("[desc=\"$word\"]")
            tail.forEach {
                add("[text=\"$word$it\"]")
                add("[text^=\"$word$it\"]")
            }
            add("[text~=\"^$word\\s*\\d+$\"]")
            head.forEach { add("[text^=\"${it}$word\"]") }
        }
        val bad = list.filter { runCatching { Selector.compile(it) }.isFailure }
        println("BAD_COUNT=" + bad.size)
        bad.forEach { println("BAD_SELECTOR=" + it) }
        println("TOTAL=" + list.size)
    }
}
