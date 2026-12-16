package li.gkd.app.ui.component

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import li.gkd.app.resources.*
import li.gkd.app.ui.home.SjColor
import org.jetbrains.compose.resources.stringResource

data class SubscriptionCardData(
    val id: Long,
    val enabled: Boolean,
    val name: String?,
    val version: Int = 0,
    val author: String? = null,
    val globalGroups: Int = 0,
    val apps: Int = 0,
    val appGroups: Int = 0,
    /** 全部规则条数（全局组 + 各组），卡片第二行显示 */
    val ruleCount: Int = 0,
    val updatedAt: String,
    val appName: String,
    val loadError: String? = null,
    val updateFailed: Boolean = false,
    val triggerCount: Long = 0,
)

/**
 * 订阅卡片。
 *
 * 参照瞬启的样子收成两行：名称 / 「N 条规则 · 更新于 X」，右侧开关 + ⋮。
 * 原来那行 GkRuleStats 图标统计和「作者 · 版本」在卡片高度里挤了三行，
 * 信息密度反而低；规则条数一个数字就够了，作者和版本仍能在详情里看到。
 */
@Composable
fun GkSubsItemCard(
    modifier: Modifier = Modifier,
    interactionSource: MutableInteractionSource,
    data: SubscriptionCardData,
    matchingEnabled: Boolean,
    index: Int,
    isSelectedMode: Boolean,
    isSelected: Boolean,
    selectionEnabled: Boolean = true,
    handlesLongPress: Boolean = true,
    onSelect: () -> Unit,
    refreshing: Boolean,
    onOpen: () -> Unit,
    onCheckedChange: ((Boolean) -> Unit),
    onSelectedChange: (() -> Unit)? = null,
    onMenuUpdate: (() -> Unit)? = null,
    onMenuDelete: (() -> Unit)? = null,
) {
    val selectedLabel = stringResource(Res.string.selected)
    val notSelectedLabel = stringResource(Res.string.not_selected)
    val pausedLabel = stringResource(Res.string.subscription_switch_paused_description)
    val enabledLabel = stringResource(Res.string.enabled)
    val disabledLabel = stringResource(Res.string.disabled)
    val deselectLabel = stringResource(Res.string.selection_deselect)
    val selectLabel = stringResource(Res.string.selection_select)
    val detailsLabel = stringResource(Res.string.subscription_details_view)
    val selectionModeLabel = stringResource(Res.string.selection_mode_enter)
    val orderLabel =
        stringResource(Res.string.subscription_order_description, index, data.name.orEmpty())
    val dragged by interactionSource.collectIsDraggedAsState()
    var menuOpen by remember { mutableStateOf(false) }
    val onClick = {
        if (!dragged) {
            if (isSelectedMode) {
                if (selectionEnabled) onSelectedChange?.invoke()
            } else if (!refreshing) {
                onOpen()
            }
        }
    }
    Card(
        modifier =
            modifier
                .padding(16.dp, 4.dp)
                .clip(MaterialTheme.shapes.small)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    enabled = !isSelectedMode || selectionEnabled,
                    onClick = onClick,
                    onLongClick = if (handlesLongPress && selectionEnabled) onSelect else null,
                )
                .semantics {
                    stateDescription =
                        if (isSelectedMode) {
                            if (isSelected) selectedLabel else notSelectedLabel
                        } else if (!matchingEnabled) {
                            pausedLabel
                        } else {
                            if (data.enabled) enabledLabel else disabledLabel
                        }
                    if (isSelectedMode) {
                        selected = isSelected
                        role = Role.Checkbox
                    }
                    this.onClick(
                        label =
                            if (isSelectedMode) {
                                if (isSelected) deselectLabel else selectLabel
                            } else detailsLabel,
                        action = null,
                    )
                    if (selectionEnabled) {
                        this.onLongClick(
                            label = if (isSelectedMode) selectLabel else selectionModeLabel,
                        ) {
                            onSelect()
                            true
                        }
                    }
                },
        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        colors =
            CardDefaults.cardColors(
                containerColor =
                    if (isSelected) MaterialTheme.colorScheme.primaryContainer else SjColor.Card,
            ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 13.dp, bottom = 13.dp),
        ) {
            Column(
                modifier =
                    Modifier
                        .weight(1f)
                        .semantics { contentDescription = orderLabel },
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text =
                        data.name?.takeIf { it.isNotBlank() }
                            ?: stringResource(Res.string.subscription_id_description, data.id),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style =
                        MaterialTheme.typography.bodyLarge.copy(
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = SjColor.TextMain,
                        ),
                )
                SubtitleLine(data = data, refreshing = refreshing)
            }
            if (isSelectedMode) {
                GkCheckbox(
                    checked = isSelected,
                    onCheckedChange = null,
                    enabled = selectionEnabled,
                    modifier =
                        Modifier
                            .minimumInteractiveComponentSize()
                            .padding(end = 6.dp),
                )
            } else {
                GkSwitch(
                    key = data.id,
                    checked = matchingEnabled && data.enabled,
                    enabled = matchingEnabled,
                    onCheckedChange = onCheckedChange,
                )
                Box {
                    GkIconButton(
                        imageVector = GkIcons.MoreVert,
                        onClick = { menuOpen = true },
                        contentDescription = stringResource(Res.string.more_actions),
                        enabled = !refreshing,
                    )
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("立即更新") },
                            onClick = {
                                menuOpen = false
                                onMenuUpdate?.invoke()
                            },
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "删除订阅",
                                    color = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = {
                                menuOpen = false
                                onMenuDelete?.invoke()
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 第二行：正常是「N 条规则 · 更新于 X」，出错时直接显示原因 */
@Composable
private fun SubtitleLine(data: SubscriptionCardData, refreshing: Boolean) {
    val text: String
    val color: androidx.compose.ui.graphics.Color
    when {
        data.loadError != null -> {
            text = data.loadError
            color = MaterialTheme.colorScheme.error
        }
        data.name == null -> {
            text = stringResource(Res.string.file_missing)
            color = MaterialTheme.colorScheme.error
        }
        data.updateFailed -> {
            text = "更新失败 · 仍在使用 $data.updatedAt 的版本"
            color = MaterialTheme.colorScheme.error
        }
        refreshing -> {
            text = "正在更新…"
            color = MaterialTheme.colorScheme.primary
        }
        else -> {
            text =
                if (data.ruleCount > 0) {
                    "${data.ruleCount} 条规则 · 更新于 ${data.updatedAt}"
                } else {
                    "更新于 ${data.updatedAt}"
                }
            color = SjColor.Foot
        }
    }
    Text(
        text = text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style =
            MaterialTheme.typography.labelMedium.copy(
                fontSize = 12.sp,
                color = color,
            ),
    )
}
