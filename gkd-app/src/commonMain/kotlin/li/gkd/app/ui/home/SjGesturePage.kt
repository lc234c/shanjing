/*
 * 闪净 —— 1.8.0t「手势连点」设置页
 *
 * 严格对齐 v2 渲染图屏 1：
 *   · 启用开关 + 写实提示；
 *   · 计划卡片（计划名 +「N 点」标签 + 编号准星 1、2… + ↑↓ 编辑 删除 ▶ 启动悬浮面板 + ＋ 新建计划）；
 *   · 运行参数五项平铺（动作间隔 / 动作执行次数 / 触摸和按住延迟 / 回圈延迟 / 延迟启动）。
 *
 * 独立的纯坐标回放模块，不并入词捕 / 明鉴 / GKD 三路统计。
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shanjing.gesture.SJ_GESTURE_MODE_ACTIONS
import app.shanjing.gesture.SJ_GESTURE_MODE_POINTS
import app.shanjing.gesture.SjGesturePlan
import app.shanjing.gesture.SjGestureStore
import app.shanjing.gesture.sjGestureHideOverlay
import app.shanjing.gesture.sjGestureShowOverlay
import app.shanjing.runtime.ShanjingToast
import app.shanjing.ui.SjIcons
import li.gkd.app.ui.MainViewModel

/** 与悬浮面板准星同色，渲染图里计划卡的点位圆环 / 编号是蓝色而非品牌绿。 */
private val GestureBlue = Color(0xFF2F80ED)
private val GestureBlueInk = Color(0xFF2F6FDB)

@Composable
fun SjGesturePage() {
    val mainVm = MainViewModel.requireCurrent()
    val data by SjGestureStore.state.collectAsStateWithLifecycle()
    var editingId by remember { mutableStateOf<String?>(null) }
    var pendingDeleteId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { SjGestureStore.ensureLoaded() }

    // 与运行时同口径：优先取当前激活且启用的计划，避免页面显示的计划和实际回放的不是同一个。
    val plan = SjGestureStore.activePlan(data) ?: data.plans.firstOrNull()

    fun loadPlan(id: String) {
        SjGestureStore.setActivePlanId(id)
        val target = SjGestureStore.snapshot().plans.firstOrNull { it.id == id }
        if (SjGestureStore.snapshot().enabled) {
            val err = sjGestureShowOverlay()
            ShanjingToast.show(
                err
                    ?: "已加载「${target?.name.orEmpty()}」· ${target?.stepCount ?: 0} ${if (target?.mode == SJ_GESTURE_MODE_POINTS) "个点位" else "个动作"}",
            )
        } else {
            ShanjingToast.show("已选中「${target?.name.orEmpty()}」，打开总开关后即可加载点位")
        }
    }

    SjPage(
        title = "手势连点",
        subtitle = "纯坐标 · 录手势 · 定时循环",
        onBack = { mainVm.navigator.pop() },
    ) {
        // ---- 启用开关 ----
        SjGroup {
            SjSwitchRow(
                title = "启用手势连点",
                checked = data.enabled,
                subtitle = "默认关闭 · 运行时暂停另外三路",
                onChange = {
                    SjGestureStore.setEnabled(it)
                    if (!it) sjGestureHideOverlay()
                },
            )
            SjDivider(startIndent = 12)
            GestureNote("纯坐标回放：按钮挪位置不会跟着走；不保证绕过任何应用检测。")
        }

        // ---- 计划 ----
        SjGroup("计划") {
            if (plan == null) {
                SjNote("还没有计划。点下方「＋ 新建计划」，再打开悬浮面板布点或录制。")
            } else {
                PlanCard(
                    plan = plan,
                    onLoadPlan = { id -> loadPlan(id) },
                    onMove = { delta -> SjGestureStore.movePlan(plan.id, delta) },
                    onEdit = { editingId = plan.id },
                    onStartOverlay = {
                        val err = sjGestureShowOverlay()
                        if (err != null) ShanjingToast.show(err)
                    },
                )
            }
            SjDivider(startIndent = 12)
            SjRow(
                title = "＋ 新建计划",
                icon = SjIcons.Add,
                accent = true,
                chevron = true,
            ) {
                val created =
                    SjGestureStore.upsertPlan(
                        SjGesturePlan(
                            id = SjGestureStore.newPlanId(),
                            name = "手势计划 ${data.plans.size + 1}",
                        ),
                    )
                SjGestureStore.setActivePlanId(created.id)
                ShanjingToast.show("已新建「${created.name}」，打开悬浮面板即可布点")
            }
            if (data.plans.size > 1) {
                SjDivider(startIndent = 12)
                SjNote("点其他计划名加载该计划的点位：")
                Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                    data.plans.filter { it.enabled }.forEach { p ->
                        Text(
                            p.name,
                            fontSize = 11.sp,
                            color = if (p.id == plan?.id) SjColor.Green else SjColor.TextSub,
                            modifier =
                                Modifier
                                    .clickable { loadPlan(p.id) }
                                    .padding(end = 10.dp),
                        )
                    }
                }
            }
        }

        // ---- 运行参数（渲染图五项平铺）----
        SjGroup("运行参数") {
            if (plan != null) {
                ParamRow("动作间隔时间", "${plan.loopIntervalMs} 毫秒") { editingId = plan.id }
                SjDivider(startIndent = 12)
                ParamRow("动作执行次数", "${plan.maxActions} 次（0 为不限）") { editingId = plan.id }
                SjDivider(startIndent = 12)
                ParamRow("触摸和按住延迟", "${plan.holdMs} 毫秒") { editingId = plan.id }
                SjDivider(startIndent = 12)
                ParamRow("回圈延迟时间", "${plan.roundDelayMs} 毫秒") { editingId = plan.id }
                SjDivider(startIndent = 12)
                ParamRow("延迟启动时间", "${plan.startDelayMs / 1000} 秒") { editingId = plan.id }
            }
        }

        Spacer(Modifier.height(10.dp))
        SjNote("悬浮面板：顶部 ■ / ‖ / ↻ 与次数、计时；右侧 ▶ ⊙ ＋ － ↩ ↝ ⚙ ◎ ✕ ⌃。↝ 滑动：绿①起点→红①终点；删除用工具栏「－」。")
        SjRow(title = "关闭悬浮面板", subtitle = "同时停止正在进行的回放") { sjGestureHideOverlay() }
    }

    val editing = data.plans.firstOrNull { it.id == editingId }
    if (editing != null) {
        PlanEditorDialog(
            plan = editing,
            onDismiss = { editingId = null },
            onSave = { updated ->
                SjGestureStore.updatePlanFields(editing.id) { updated }
                editingId = null
                ShanjingToast.show("计划已保存")
            },
            onDeleteRequest = {
                editingId = null
                pendingDeleteId = editing.id
            },
        )
    }

    val deleting = pendingDeleteId
    if (deleting != null) {
        val target = data.plans.firstOrNull { it.id == deleting }
        AlertDialog(
            onDismissRequest = { pendingDeleteId = null },
            title = { Text("删除计划「${target?.name.orEmpty()}」？") },
            text = { Text("只删除这个手势计划，不影响词捕、明鉴与 GKD 的任何配置。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteId = null
                        SjGestureStore.removePlan(deleting)
                        ShanjingToast.show("已删除手势计划")
                    },
                ) { Text("删除", color = SjColor.Warn) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteId = null }) { Text("取消") }
            },
        )
    }
}

/** 渲染图屏 1 的蓝色提示条：浅蓝底、细描边、深蓝文字。 */
@Composable
private fun GestureNote(text: String) {
    val shape = RoundedCornerShape(8.dp)
    Text(
        text,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        color = GestureBlueInk,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .clip(shape)
                .background(GestureBlue.copy(alpha = 0.08f))
                .border(1.dp, GestureBlue.copy(alpha = 0.22f), shape)
                .padding(horizontal = 9.dp, vertical = 7.dp),
    )
}

@Composable
private fun ParamRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 11.5.sp, color = SjColor.TextSub, modifier = Modifier.weight(1f))
        Text(value, fontSize = 12.sp, color = SjColor.TextMain, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun PlanCard(
    plan: SjGesturePlan,
    onLoadPlan: (String) -> Unit,
    onMove: (Int) -> Unit,
    onEdit: () -> Unit,
    onStartOverlay: () -> Unit,
) {
    val isPoints = plan.mode == SJ_GESTURE_MODE_POINTS
    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable { onLoadPlan(plan.id) },
        ) {
            Text(
                plan.name.ifBlank { "手势计划" },
                fontSize = 13.sp,
                color = SjColor.TextMain,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                "${plan.stepCount} ${if (isPoints) "点" else "动作"}",
                fontSize = 9.5.sp,
                color = SjColor.Green,
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(SjColor.Green.copy(alpha = 0.12f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
        Text(
            if (isPoints) {
                if (plan.tapPoints.isEmpty()) "还没有布点，点「＋」开始"
                else "按编号 1 → ${plan.tapPoints.size} 依次点击"
            } else {
                "按录制顺序回放 ${plan.actions.size} 个动作"
            },
            fontSize = 10.sp,
            color = SjColor.Foot,
            modifier = Modifier.padding(top = 3.dp),
        )
        // 编号准星行
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isPoints) {
                plan.tapPoints.forEachIndexed { index, _ ->
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .border(1.5.dp, GestureBlue, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${index + 1}",
                            fontSize = 13.sp,
                            color = GestureBlueInk,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    "＋ 点「＋」再加",
                    fontSize = 9.sp,
                    color = SjColor.Foot,
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .border(
                                1.dp,
                                SjColor.Line,
                                RoundedCornerShape(6.dp),
                            )
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                )
            } else {
                plan.actions.forEachIndexed { index, action ->
                    Text(
                        "${index + 1}·${action.type}",
                        fontSize = 11.sp,
                        color = GestureBlueInk,
                        modifier = Modifier.padding(end = 10.dp, top = 6.dp, bottom = 6.dp),
                    )
                }
                if (plan.actions.isEmpty()) {
                    Text("打开悬浮面板点「⊙」录制", fontSize = 9.5.sp, color = SjColor.Foot)
                }
            }
        }
        // 操作行：↑ ↓ 编辑 加载（左），▶ 启动悬浮面板（右侧小胶囊，不撑满整行）
        // 删除点位/动作统一走悬浮面板工具栏「－」，卡片上不再提供一点即删的入口。
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(
                "↑" to { onMove(-1) },
                "↓" to { onMove(1) },
                "编辑" to onEdit,
                "加载" to { onLoadPlan(plan.id) },
            ).forEach { (label, action) ->
                    Text(
                        label,
                        fontSize = 12.5.sp,
                        color = SjColor.TextSub,
                        modifier = Modifier.clickable { action() }.padding(end = 12.dp, top = 10.dp, bottom = 10.dp),
                    )
                }
            Spacer(Modifier.weight(1f))
            Text(
                "▶ 启动悬浮面板",
                fontSize = 11.5.sp,
                color = SjColor.Green,
                fontWeight = FontWeight.SemiBold,
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(SjColor.Green.copy(alpha = 0.12f))
                        .clickable { onStartOverlay() }
                        .heightIn(min = 46.dp)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PlanEditorDialog(
    plan: SjGesturePlan,
    onDismiss: () -> Unit,
    onSave: (SjGesturePlan) -> Unit,
    onDeleteRequest: () -> Unit,
) {
    var name by remember { mutableStateOf(plan.name) }
    var mode by remember { mutableStateOf(plan.mode) }
    var interval by remember { mutableStateOf(plan.loopIntervalMs.toString()) }
    var rounds by remember { mutableStateOf(plan.maxRounds.toString()) }
    var maxActions by remember { mutableStateOf(plan.maxActions.toString()) }
    var startDelay by remember { mutableStateOf(plan.startDelayMs.toString()) }
    var hold by remember { mutableStateOf(plan.holdMs.toString()) }
    var roundDelay by remember { mutableStateOf(plan.roundDelayMs.toString()) }
    var enabled by remember { mutableStateOf(plan.enabled) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑计划") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SjFormTextField("计划名", name) { name = it }
                Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                    listOf("布点连点" to SJ_GESTURE_MODE_POINTS, "录制回放" to SJ_GESTURE_MODE_ACTIONS)
                        .forEach { (label, value) ->
                            Text(
                                label,
                                fontSize = 12.sp,
                                color = if (mode == value) SjColor.Green else SjColor.TextSub,
                                fontWeight = if (mode == value) FontWeight.Medium else FontWeight.Normal,
                                modifier =
                                    Modifier
                                        .clickable { mode = value }
                                        .padding(end = 16.dp),
                            )
                        }
                }
                SjFormTextField("动作间隔时间（毫秒）", interval) { interval = it }
                SjFormTextField("动作执行次数（0 为不限）", maxActions) { maxActions = it }
                SjFormTextField("触摸和按住延迟（毫秒，10~60000）", hold) { hold = it }
                SjFormTextField("回圈延迟时间（毫秒）", roundDelay) { roundDelay = it }
                SjFormTextField("延迟启动时间（毫秒）", startDelay) { startDelay = it }
                SjFormTextField("最多轮数（0 为不限）", rounds) { rounds = it }
                SjSwitchRow("启用这个计划", enabled) { enabled = it }
                Text(
                    "删除整个计划…",
                    fontSize = 11.5.sp,
                    color = SjColor.Warn,
                    modifier =
                        Modifier
                            .clickable { onDeleteRequest() }
                            .padding(top = 10.dp, bottom = 4.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        plan.copy(
                            name = name.ifBlank { "手势计划" },
                            mode = mode,
                            loopIntervalMs = interval.toLongOrNull() ?: plan.loopIntervalMs,
                            maxRounds = rounds.toIntOrNull() ?: 0,
                            maxActions = maxActions.toIntOrNull() ?: 0,
                            startDelayMs = startDelay.toLongOrNull() ?: 0L,
                            holdMs = hold.toLongOrNull() ?: plan.holdMs,
                            roundDelayMs = roundDelay.toLongOrNull() ?: 0L,
                            enabled = enabled,
                        ),
                    )
                },
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
