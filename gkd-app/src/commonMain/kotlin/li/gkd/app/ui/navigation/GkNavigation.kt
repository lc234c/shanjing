package li.gkd.app.ui.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay

/**
 * 全站统一的页面过渡：淡入 + 小幅横移（180ms）。
 *
 * 原来有两套（Standard 无动画、Editor 竖直滑入 250ms）：
 *   · 应用列表等 Standard 路由是硬切，看着生硬；
 *   · 详情页用 Editor，一边滑一边组合重量级内容，掉帧明显。
 * 现在统一成一套短时长、低位移的过渡：所有页面手感一致，
 * 动画时间短也意味着"卡"的暴露窗口更小。
 */
object GkNavigationTransitions {
    private const val DURATION = 180
    private const val EXIT_DURATION = 120
    private const val OFFSET_DIVISOR = 16

    val standard =
        NavDisplay.transitionSpec {
            (fadeIn(tween(DURATION)) +
                slideInHorizontally(tween(DURATION)) { it / OFFSET_DIVISOR }) togetherWith
                fadeOut(tween(EXIT_DURATION))
        } +
            NavDisplay.popTransitionSpec {
                fadeIn(tween(EXIT_DURATION)) togetherWith
                    (fadeOut(tween(DURATION)) +
                        slideOutHorizontally(tween(DURATION)) { it / OFFSET_DIVISOR })
            } +
            NavDisplay.predictivePopTransitionSpec {
                fadeIn(tween(EXIT_DURATION)) togetherWith
                    (fadeOut(tween(DURATION)) +
                        slideOutHorizontally(tween(DURATION)) { it / OFFSET_DIVISOR })
            }

    /** 进入：淡入 + 小幅横移 */
    fun enter() =
        (fadeIn(tween(DURATION)) +
            slideInHorizontally(tween(DURATION)) { it / OFFSET_DIVISOR }) togetherWith
            fadeOut(tween(EXIT_DURATION))

    /** 返回：反向 */
    fun exit() =
        fadeIn(tween(EXIT_DURATION)) togetherWith
            (fadeOut(tween(DURATION)) +
                slideOutHorizontally(tween(DURATION)) { it / OFFSET_DIVISOR })
}

/** Both hosts use the same entry lifecycle, saved UI state and route transitions. */
@Composable
fun <T : Any> GkNavigation(
    backStack: List<T>,
    onBack: () -> Unit,
    entryProvider: (T) -> NavEntry<T>,
) {
    NavDisplay(
        backStack = backStack,
        onBack = onBack,
        entryProvider = entryProvider,
        entryDecorators =
            listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberRouteRemovedNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
        transitionSpec = { GkNavigationTransitions.enter() },
        popTransitionSpec = { GkNavigationTransitions.exit() },
        predictivePopTransitionSpec = { GkNavigationTransitions.exit() },
    )
}
