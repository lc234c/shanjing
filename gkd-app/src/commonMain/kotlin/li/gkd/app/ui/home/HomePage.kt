/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 没有底部导航：首页就是唯一入口，其它页面从首页的行进入，
 * 系统返回键 / 左上返回箭头回到首页。
 */
package li.gkd.app.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.platform.GkBackHandler

@Composable
fun HomePage() {
    val navigator = MainViewModel.requireCurrent().navigator
    val vm = viewModel { HomeViewModel() }
    // 订阅页（路由）靠这个引用取订阅状态。
    // 不能放在 DisposableEffect 的 onDispose 里清空：navigation3 只组合栈顶 entry，
    // 从首页压栈到一指页时 HomePage 会被 dispose，一清空订阅页就永远是「数据还没准备好」。
    // HomeViewModel 本身挂在 HomeRoute 的 ViewModelStore 上，Home 在栈底不会被回收，
    // 所以这里只登记、不清理，引用随 MainViewModel 一起结束。
    SideEffect { MainViewModel.requireCurrent().homeViewModel = vm }
    DisposableEffect(vm, navigator) {
        navigator.bindHomeState(vm.homeState)
        onDispose { navigator.unbindHomeState(vm.homeState) }
    }
    val latest = vm.latestState.collectAsStateWithLifecycle()
    val apps = vm.appsState.collectAsStateWithLifecycle()
    val subscriptions = vm.subscriptionsState.collectAsStateWithLifecycle()
    val selected by vm.homeState.selectedTab.collectAsStateWithLifecycle()
    val backToHome: () -> Unit = { vm.homeState.selectTab(BottomNavItem.Dashboard) }
    GkBackHandler(enabled = selected != BottomNavItem.Dashboard) { backToHome() }
    GkHomeHost(vm.homeState) { tab ->
        when (tab) {
            BottomNavItem.Dashboard -> dashboardPage(vm)
            BottomNavItem.AppList -> appListPage(vm, apps.value, onBack = backToHome)
            BottomNavItem.SubsManage -> subsManagePage(vm, subscriptions.value, onBack = backToHome)
            BottomNavItem.Settings -> settingsPage(vm, onBack = backToHome)
        }
    }
}
