package li.gkd.app.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shanjing.ui.SjIcons
import li.gkd.app.META
import li.gkd.app.error.messageResource
import li.gkd.app.model.findOption
import li.gkd.app.network.AppLinks
import li.gkd.app.resources.*
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.state.Loadable
import li.gkd.app.subscription.SubscriptionRepository
import li.gkd.app.subscription.SubscriptionResult
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.home.SjGroup
import li.gkd.app.ui.home.SjRow

import li.gkd.app.ui.component.GkAlertDialog
import li.gkd.app.ui.component.GkAnimatedFloatingActionButton
import li.gkd.app.ui.component.GkBatchActionMenuItem
import li.gkd.app.ui.component.GkDesktopKeyHandler
import li.gkd.app.ui.component.GkIcons
import li.gkd.app.ui.component.GkLoadingState
import li.gkd.app.ui.component.GkMultiSelectionActions
import li.gkd.app.ui.component.GkMultiSelectionTopAppBar
import li.gkd.app.ui.component.GkPullToRefreshBox
import li.gkd.app.ui.component.GkSettingsDialog
import li.gkd.app.ui.component.GkSubsItemCard
import li.gkd.app.ui.component.GkSubscriptionActions
import li.gkd.app.ui.component.GkTextMenu
import li.gkd.app.ui.component.GkTextSwitch
import li.gkd.app.ui.component.SubscriptionCardData
import li.gkd.app.ui.component.gkPageBottomSpace
import li.gkd.app.ui.component.rememberPinnedListScrollState
import li.gkd.app.ui.component.rememberReorderSession
import li.gkd.app.ui.option.UpdateTimeOption
import li.gkd.app.ui.platform.GkBackHandler
import li.gkd.app.ui.share.launchUi
import li.gkd.app.ui.subscription.SubsManageUiState
import li.gkd.app.ui.text.formatTimeAgo
import li.gkd.app.util.ToastUtils
import li.gkd.db.SubscriptionIds
import org.jetbrains.compose.resources.stringResource
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/**
 * 路由版订阅页：从「闪净一指」压栈进来。
 *
 * 数据仍复用 HomeViewModel（首页在栈底常驻，ViewModel 不会先于它销毁），
 * 区别只在返回动作：tab 版是切回首页，路由版是真正的 pop，能回到一指页。
 */
@Composable
fun subsManageRoutePage() {
    val mainVm = MainViewModel.requireCurrent()
    val vm = mainVm.homeViewModel
    if (vm == null) {
        // 正常路径碰不到（HomePage 是根路由）。深链直达或 Activity 重建瞬间
        // 可能短暂为空，给个能返回的提示页，不要在这一步崩。
        SjPage(title = "订阅规则", onBack = mainVm.navigator::pop) {
            SjGroup(null) { SjRow(title = "订阅数据还没准备好", "返回重进一次") }
        }
        return
    }
    val state by vm.subscriptionsState.collectAsStateWithLifecycle()
    GkHomeScaffold(page = subsManagePage(vm, state, onBack = mainVm.navigator::pop))
}

@Composable
fun subsManagePage(
    vm: HomeViewModel,
    loadableState: Loadable<SubsManageUiState>,
    onBack: (() -> Unit)? = null,
): ScaffoldExt {
    val mainVm = MainViewModel.requireCurrent()
    val state = loadableState.value
    val refresh: () -> Unit = {
        vm.scope.launchUi { vm.refreshSubscriptions().message()?.let { ToastUtils.show(it) } }
    }
    GkDesktopKeyHandler(Key.F5, onKey = refresh)
    val settingsDialogVisible by vm.settingsDialogVisible.collectAsStateWithLifecycle()
    val powerWarningItem by vm.powerWarningItemFlow.collectAsStateWithLifecycle()
    val store by SettingsRepository.settings.collectAsStateWithLifecycle()
    // 本地订阅（一指规则 + 手写规则组）已经挪到「闪净一指」页，
    // 这里只管理远程订阅，避免同一份数据两个入口。
    val subItems = state?.subItems.orEmpty().filterNot { SubscriptionIds.isLocal(it.id) }
    val subsIdToRaw = state?.subscriptions.orEmpty()

    val refreshProgress by SubscriptionRepository.refreshing.collectAsStateWithLifecycle()
    val refreshing by SubscriptionRepository.updating.collectAsStateWithLifecycle()
    val selectionState = vm.selection
    val selectionSnapshot by selectionState.state.collectAsStateWithLifecycle()
    val allIds = remember(subItems) { subItems.mapTo(mutableSetOf()) { it.id } }
    val selectedIds = selectionSnapshot.selectedKeys intersect allIds
    val isSelectedMode = selectionSnapshot.active
    val reorderSession = rememberReorderSession(subItems) { it.id }
    val orderSubItems = reorderSession.items
    GkBackHandler(isSelectedMode) {
        selectionState.clear()
    }
    LaunchedEffect(allIds, loadableState) {
        if (loadableState is Loadable.Ready) selectionState.retain(allIds)
    }

    if (settingsDialogVisible) {
        GkSettingsDialog(
            onDismissRequest = { vm.setSettingsDialogVisible(false) },
            title = stringResource(Res.string.subscription_settings),
        ) {
            GkTextMenu(
                title = stringResource(Res.string.subscriptions_update),
                option = UpdateTimeOption.objects.findOption(store.updateSubsInterval),
                onOptionChange = { vm.setUpdateInterval(it.value) },
            )
            GkTextSwitch(
                title = stringResource(Res.string.subscription_battery_warning),
                subtitle = stringResource(Res.string.subscription_battery_warning_setting),
                checked = store.subsPowerWarn,
                onCheckedChange = vm::setPowerWarningEnabled,
            )
        }
    }

    powerWarningItem?.let { item ->
        GkAlertDialog(
            title = { Text(text = stringResource(Res.string.subscription_battery_warning)) },
            text = {
                Column {
                    Text(text = stringResource(Res.string.subscription_multiple_enabled_warning))
                    Text(
                        text = stringResource(Res.string.subscription_battery_help),
                        modifier =
                            Modifier.clickable(
                                onClick = {
                                    vm.dismissPowerWarning()
                                    mainVm.navigator.openWebPage(AppLinks.BackgroundRunningHelp)
                                },
                            ),
                        textDecoration = TextDecoration.Underline,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            },
            onDismissRequest = {},
            confirmButton = {
                TextButton(
                    onClick = { vm.scope.launchUi { vm.confirmPowerWarning() } },
                    colors =
                        ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                ) {
                    Text(text = stringResource(Res.string.enable_anyway))
                }
            },
            dismissButton = {
                TextButton(onClick = vm::dismissPowerWarning) {
                    Text(text = stringResource(Res.string.action_cancel))
                }
            },
        )
    }

    val pageScrollState = rememberPinnedListScrollState()
    val scrollBehavior = pageScrollState.scrollBehavior
    val lazyListState = pageScrollState.listState
    ResetPageScrollOnRequest(
        vm.homeState,
        BottomNavItem.SubsManage,
        pageScrollState::resetScrollAndAwait,
    )
    return ScaffoldExt(
        navItem = BottomNavItem.SubsManage,
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            GkMultiSelectionTopAppBar(
                onNavigateBack = onBack,
                selectedMode = isSelectedMode,
                selectedCount = selectedIds.size,
                onExitSelection = selectionState::clear,
                scrollBehavior = scrollBehavior,
                title = {
                    Text(text = BottomNavItem.SubsManage.label)
                },
                actions = { selectedMode ->
                    if (selectedMode) {
                        GkMultiSelectionActions(
                            selected = selectionSnapshot.selectedKeys,
                            keys = allIds,
                            onSelectAll = selectionState::selectAll,
                            onInvert = selectionState::invert,
                            enabled = !refreshing && !reorderSession.dragging,
                        ) { dismiss ->
                            val canDeleteIds = selectedIds - SubscriptionIds.LOCAL
                            GkBatchActionMenuItem(
                                text =
                                    if (canDeleteIds.isEmpty())
                                        stringResource(Res.string.subscription_delete_except_local)
                                    else
                                        stringResource(
                                            Res.string.action_delete,
                                        ),
                                enabled = canDeleteIds.isNotEmpty(),
                                onDismiss = dismiss,
                                onClick = {
                                    val idsToDelete = canDeleteIds
                                    val text =
                                        Res.string.subscriptions_delete_confirmation.getSync(
                                            idsToDelete.size,
                                        ) +
                                            if (SubscriptionIds.LOCAL in selectedIds)
                                                Res.string.subscriptions_local_excluded_suffix
                                                    .getSync()
                                            else ""
                                    vm.scope.launchUi {
                                        if (
                                            !mainVm.dialogRequests.confirm(
                                                Res.string.subscription_delete.getSync(),
                                                text,
                                                error = true,
                                            )
                                        )
                                            return@launchUi
                                        val result = vm.deleteSubscriptions(idsToDelete)
                                        if (result is SubscriptionResult.Success) {
                                            selectionState.removeDeleted(idsToDelete)
                                            ToastUtils.show(
                                                if (result.count > 0)
                                                    Res.string.subscriptions_deleted_count.getSync(
                                                        result.count,
                                                    )
                                                else
                                                    Res.string.selected_subscriptions_changed
                                                        .getSync(),
                                            )
                                        } else {
                                            result.message()?.let { ToastUtils.show(it) }
                                        }
                                    }
                                },
                            )
                        }
                    } else {
                        GkSubscriptionActions(
                            onSettings = { vm.setSettingsDialogVisible(true) },
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            GkAnimatedFloatingActionButton(
                contentDescription = stringResource(Res.string.subscription_add),
                onClickLabel = stringResource(Res.string.subscription_add_dialog_open),
                visible = !isSelectedMode,
                onClick = {
                    if (refreshing) {
                        ToastUtils.show(Res.string.subscription_refresh_wait_compact.getSync())
                    } else {
                        vm.scope.launchUi {
                            mainVm.subsLinkDialog.request()
                        }
                    }
                },
                imageVector = GkIcons.Add,
            )
        },
    ) { contentPadding ->
        // 订阅项在 LazyColumn 里的起始位置：加载中会多一个状态条目，其余情况就是 0。
        // 首页已经有「认词」入口，这里不再放那张卡。
        val headerCount = if (loadableState is Loadable.Ready) 0 else 1
        val reorderableLazyColumnState =
            rememberReorderableLazyListState(lazyListState) { from, to ->
                val fromIndex = from.index - headerCount
                val toIndex = to.index - headerCount
                if (fromIndex >= 0 && toIndex >= 0) {
                    reorderSession.move(fromIndex, toIndex)
                }
            }
        Column(modifier = Modifier.padding(contentPadding).fillMaxSize()) {
            // 与「闪净一词」「闪净一指」同款主开关，替代原来的顶栏小胶囊与上游提示卡
            SjGroup(null) {
                SjSwitchRow(
                    title = "GKD 规则匹配",
                    checked = store.enableMatch,
                    icon = SjIcons.FlashOn,
                    subtitle =
                        if (store.enableMatch) {
                            "规则匹配已开启 · 订阅与手写规则生效中"
                        } else {
                            "规则匹配已关闭 · 不会自动点任何东西"
                        },
                ) { on ->
                    SettingsRepository.updateSettings { it.copy(enableMatch = on) }
                }
            }
            Spacer(Modifier.height(6.dp))
            GkPullToRefreshBox(
                modifier = Modifier.weight(1f),
                isRefreshing = refreshProgress,
                onRefresh = refresh,
            ) {
                LazyColumn(
                    state = lazyListState,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (loadableState !is Loadable.Ready) {
                        item("load-state") {
                            when (loadableState) {
                                Loadable.Loading -> GkLoadingState()
                                is Loadable.Failure ->
                                    Text(
                                        text = loadableState.cause.messageResource(),
                                        modifier = Modifier.padding(16.dp),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                is Loadable.Ready -> Unit
                            }
                        }
                    }
                    if (orderSubItems.isEmpty() && loadableState is Loadable.Ready) {
                        item("empty") {
                            Column(
                                Modifier.fillMaxWidth().padding(top = 72.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    "还没有订阅",
                                    fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "右上角 ＋ 粘贴订阅链接。指法和手写规则在「闪净一指」里，不占这里的位置。",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 32.dp),
                                )
                            }
                        }
                    }
                    itemsIndexed(
                        items = orderSubItems,
                        key = { _, subItem -> subItem.id },
                        contentType = { _, _ -> "subs" },
                    ) { index, subItem ->
                        // Keep the initial gesture alive after it enters selection mode.
                        val canDrag =
                            orderSubItems.size > 1 &&
                                (reorderSession.dragging || (!refreshing && !isSelectedMode))
                        ReorderableItem(
                            state = reorderableLazyColumnState,
                            key = subItem.id,
                            enabled = canDrag,
                        ) {
                            val interactionSource = remember { MutableInteractionSource() }
                            // 卡片数据每帧重建会让整张卡被认为「参数变了」，滚动时白重组一遍；
                            // 这里按订阅项缓存，顺带把 formatTimeAgo 这种字符串格式化也省下来
                            val loadErrorText = state?.loadErrors?.get(subItem.id)?.messageResource()
                            val updatedAtText = formatTimeAgo(subItem.mtime)
                            val cardData =
                                remember(subItem, subsIdToRaw, state, loadErrorText, updatedAtText) {
                                    val raw = subsIdToRaw[subItem.id]
                                    SubscriptionCardData(
                                        id = subItem.id,
                                        enabled = subItem.enable,
                                        name = raw?.name,
                                        version = raw?.version ?: 0,
                                        author = raw?.author,
                                        globalGroups = raw?.globalGroups?.size ?: 0,
                                        apps = raw?.apps?.size ?: 0,
                                        appGroups = raw?.appGroups?.size ?: 0,
                                        ruleCount =
                                            raw?.let { subscription ->
                                                subscription.globalGroups.sumOf { it.rules.size } +
                                                    subscription.apps.sumOf { app ->
                                                        app.groups.sumOf { it.rules.size }
                                                    }
                                            } ?: 0,
                                        triggerCount = state?.triggerCounts?.get(subItem.id) ?: 0L,
                                        updatedAt = updatedAtText,
                                        appName = META.appName,
                                        loadError = loadErrorText,
                                        updateFailed =
                                            state?.refreshErrors?.containsKey(subItem.id) == true,
                                    )
                                }
                            GkSubsItemCard(
                                modifier =
                                    Modifier.longPressDraggableHandle(
                                        enabled = canDrag,
                                        interactionSource = interactionSource,
                                        onDragStarted = {
                                            reorderSession.startDragging()
                                            if (!isSelectedMode) {
                                                selectionState.select(subItem.id)
                                            }
                                        },
                                        onDragStopped = {
                                            val result = reorderSession.finishDragging()
                                            if (result.moved) {
                                                selectionState.clear()
                                            }
                                            result.reorderedItems?.let { reorderedItems ->
                                                val changedItems =
                                                    reorderedItems.mapIndexedNotNull { index, item
                                                        ->
                                                        item.copy(order = index).takeIf {
                                                            it.order != item.order
                                                        }
                                                    }
                                                if (changedItems.isNotEmpty()) {
                                                    vm.scope.launchUi {
                                                        vm.updateOrder(changedItems)
                                                    }
                                                }
                                            }
                                        },
                                    ),
                                interactionSource = interactionSource,
                                data = cardData,
                                matchingEnabled = store.enableMatch,
                                index = index + 1,
                                isSelectedMode = isSelectedMode,
                                selectionEnabled = !refreshing && !reorderSession.dragging,
                                handlesLongPress = !canDrag,
                                onSelect = {
                                    if (!refreshing && !reorderSession.dragging) {
                                        selectionState.select(subItem.id)
                                    }
                                },
                                isSelected = selectedIds.contains(subItem.id),
                                refreshing = refreshing,
                                onOpen = {
                                    mainVm.subsSheet.show(subItem.id)
                                },
                                onCheckedChange = { checked ->
                                    vm.scope.launchUi {
                                        vm.requestSubscriptionEnabled(subItem, checked)
                                    }
                                },
                                onSelectedChange = { selectionState.toggle(subItem.id) },
                                onMenuUpdate = {
                                    vm.scope.launchUi {
                                        SubscriptionRepository.refresh(subItem.id)
                                            .message()
                                            ?.let(ToastUtils::show)
                                    }
                                },
                                onMenuDelete = {
                                    val name = subsIdToRaw[subItem.id]?.name ?: "${subItem.id}"
                                    vm.scope.launchUi {
                                        if (
                                            !mainVm.dialogRequests.confirm(
                                                Res.string.subscription_delete.getSync(),
                                                name,
                                                error = true,
                                            )
                                        )
                                            return@launchUi
                                        val result = vm.deleteSubscriptions(setOf(subItem.id))
                                        if (result is SubscriptionResult.Success) {
                                            ToastUtils.show(
                                                Res.string.subscriptions_deleted_count.getSync(
                                                    result.count
                                                )
                                            )
                                        } else {
                                            result.message()?.let { ToastUtils.show(it) }
                                        }
                                    }
                                },
                            )
                        }
                    }
                    gkPageBottomSpace()
                }
            }
        }
    }
}

