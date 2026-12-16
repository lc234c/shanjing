package li.gkd.app.ui.state

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import li.gkd.app.state.Loadable

abstract class BaseViewModel : ViewModel() {
    val scope
        get() = viewModelScope

    fun <T> Flow<T>.stateInit(initialValue: T): StateFlow<T> {
        return stateIn(scope, SharingStarted.Eagerly, initialValue)
    }

    /**
     * 把数据流转成 UI 状态。
     *
     * 两个关键点（之前都没有，是进入页面卡顿的根源）：
     *   ① `flowOn(Dispatchers.Default)` —— 上游的 combine/map（比如"把上千个应用
     *      和触发记录合起来排序"）必须离开主线程。没有这一行时，这些计算跑在
     *      viewModelScope 的 Main 上，页面一进去就掉帧；触发记录越多越明显。
     *   ② `WhileSubscribed` —— 页面关掉后停止收集，不在后台空转。
     */
    fun <T : Any> Flow<T>.stateLoadable(): StateFlow<Loadable<T>> {
        return map<T, Loadable<T>> { Loadable.Ready(it) }
            .catch { emit(Loadable.Failure(it)) }
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), Loadable.Loading)
    }
}
