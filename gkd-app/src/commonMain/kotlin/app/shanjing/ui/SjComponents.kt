/*
 * 闪净 —— 自有基础 UI 组件（脱离上游 li.gkd.app.ui.component）
 *
 * 只收录闪净自有页面实际用到的 5 个组件，全部基于 Material3 自建，
 * 零上游 GKD 依赖（无 li.gkd.* import、无上游 Res.string、无上游 CompositionLocal）：
 *   - SjSwitch            开关（完整复制上游颜色动画逻辑，避免主题切换双重动画）
 *   - SjCheckbox          勾选框（供 SjMenuItemCheckbox 用）
 *   - SjMenuGroupCard     菜单分组标题
 *   - SjMenuItemRadioButton 菜单单选条目
 *   - SjMenuItemCheckbox  菜单勾选条目
 *   - SjFilterIconButton  筛选图标按钮（排序图标 + 已筛选小圆点）
 *   - SjIconButton        通用图标按钮（替代 GkIconButton，自有 tooltip）
 *
 * 无障碍描述文字原取上游 Res.string（turned_on/turned_off/sort_filter），
 * 此处用等价中文字面量（已开启/已关闭/排序筛选），中文环境下行为一致。
 */
package app.shanjing.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

/** 开关：保留上游颜色动画逻辑，主题切换时无双重过渡。 */
@Composable
fun SjSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    key: Any? = null,
    enabled: Boolean = true,
    colors: SwitchColors = SwitchDefaults.colors(),
    interactionSource: MutableInteractionSource? = null,
) =
    key(key, MaterialTheme.colorScheme.primary) {
        val thumbColor by
            animateColorAsState(
                targetValue =
                    with(colors) {
                        if (enabled) {
                            if (checked) checkedThumbColor else uncheckedThumbColor
                        } else {
                            if (checked) disabledCheckedThumbColor else disabledUncheckedThumbColor
                        }
                    },
                animationSpec = tween(180),
                label = "switchThumbColor",
            )
        val trackColor by
            animateColorAsState(
                targetValue =
                    with(colors) {
                        if (enabled) {
                            if (checked) checkedTrackColor else uncheckedTrackColor
                        } else {
                            if (checked) disabledCheckedTrackColor else disabledUncheckedTrackColor
                        }
                    },
                animationSpec = tween(180),
                label = "switchTrackColor",
            )
        val borderColor by
            animateColorAsState(
                targetValue =
                    with(colors) {
                        if (enabled) {
                            if (checked) checkedBorderColor else uncheckedBorderColor
                        } else {
                            if (checked) disabledCheckedBorderColor
                            else disabledUncheckedBorderColor
                        }
                    },
                animationSpec = tween(180),
                label = "switchBorderColor",
            )
        val iconColor by
            animateColorAsState(
                targetValue =
                    with(colors) {
                        if (enabled) {
                            if (checked) checkedIconColor else uncheckedIconColor
                        } else {
                            if (checked) disabledCheckedIconColor else disabledUncheckedIconColor
                        }
                    },
                animationSpec = tween(180),
                label = "switchIconColor",
            )
        val animatedColors =
            SwitchColors(
                checkedThumbColor = thumbColor,
                checkedTrackColor = trackColor,
                checkedBorderColor = borderColor,
                checkedIconColor = iconColor,
                uncheckedThumbColor = thumbColor,
                uncheckedTrackColor = trackColor,
                uncheckedBorderColor = borderColor,
                uncheckedIconColor = iconColor,
                disabledCheckedThumbColor = thumbColor,
                disabledCheckedTrackColor = trackColor,
                disabledCheckedBorderColor = borderColor,
                disabledCheckedIconColor = iconColor,
                disabledUncheckedThumbColor = thumbColor,
                disabledUncheckedTrackColor = trackColor,
                disabledUncheckedBorderColor = borderColor,
                disabledUncheckedIconColor = iconColor,
            )
        val description = if (checked) "已开启" else "已关闭"
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier.semantics { stateDescription = description },
            enabled = enabled,
            colors = animatedColors,
            interactionSource = interactionSource,
        )
    }

/** 勾选框：保留上游颜色动画逻辑。 */
@Composable
fun SjCheckbox(
    checked: Boolean,
    modifier: Modifier = Modifier,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    key: Any? = null,
    enabled: Boolean = true,
    colors: CheckboxColors = CheckboxDefaults.colors(),
    interactionSource: MutableInteractionSource? = null,
) =
    key(key, MaterialTheme.colorScheme.primary) {
        val checkmarkColor by
            animateColorAsState(
                targetValue =
                    if (checked) colors.checkedCheckmarkColor else colors.uncheckedCheckmarkColor,
                animationSpec = tween(180),
                label = "checkboxCheckmarkColor",
            )
        val boxColor by
            animateColorAsState(
                targetValue =
                    with(colors) {
                        if (enabled) {
                            if (checked) checkedBoxColor else uncheckedBoxColor
                        } else {
                            if (checked) disabledCheckedBoxColor else disabledUncheckedBoxColor
                        }
                    },
                animationSpec = tween(180),
                label = "checkboxBoxColor",
            )
        val borderColor by
            animateColorAsState(
                targetValue =
                    with(colors) {
                        if (enabled) {
                            if (checked) checkedBorderColor else uncheckedBorderColor
                        } else {
                            if (checked) disabledBorderColor else disabledUncheckedBorderColor
                        }
                    },
                animationSpec = tween(180),
                label = "checkboxBorderColor",
            )
        val animatedColors =
            CheckboxColors(
                checkedCheckmarkColor = checkmarkColor,
                uncheckedCheckmarkColor = checkmarkColor,
                checkedBoxColor = boxColor,
                uncheckedBoxColor = boxColor,
                disabledCheckedBoxColor = boxColor,
                disabledUncheckedBoxColor = boxColor,
                disabledIndeterminateBoxColor = boxColor,
                checkedBorderColor = borderColor,
                uncheckedBorderColor = borderColor,
                disabledBorderColor = borderColor,
                disabledUncheckedBorderColor = borderColor,
                disabledIndeterminateBorderColor = borderColor,
            )
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
            colors = animatedColors,
            interactionSource = interactionSource,
        )
    }

@Composable
inline fun SjMenuGroupCard(inTop: Boolean = false, title: String, content: @Composable () -> Unit) {
    Text(
        text = title,
        modifier =
            Modifier.padding(MenuDefaults.DropdownMenuItemContentPadding)
                .padding(top = if (inTop) 0.dp else 8.dp, bottom = 4.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
    )
    content()
}

@Composable
fun SjMenuItemCheckbox(
    text: String,
    checked: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val colors = MenuDefaults.itemColors()
    val textColor by
        key(MaterialTheme.colorScheme.primary) {
            animateColorAsState(
                targetValue = if (enabled) colors.textColor else colors.disabledTextColor,
                animationSpec = tween(180),
                label = "menuCheckboxTextColor",
            )
        }
    DropdownMenuItem(
        text = { Text(text = text) },
        trailingIcon = {
            SjCheckbox(
                checked = checked,
                onCheckedChange = { onClick() },
                enabled = enabled,
            )
        },
        onClick = onClick,
        enabled = enabled,
        colors = colors.copy(textColor = textColor, disabledTextColor = textColor),
    )
}

@Composable
fun SjMenuItemRadioButton(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    DropdownMenuItem(
        text = { Text(text = text) },
        trailingIcon = {
            RadioButton(
                selected = selected,
                onClick = onClick,
                enabled = enabled,
            )
        },
        onClick = onClick,
        enabled = enabled,
    )
}

/** 筛选图标按钮：Material3 IconButton + 排序图标 + 已筛选小圆点 + 自有 tooltip。 */
@Composable
fun SjFilterIconButton(
    filtered: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String = "排序筛选",
) {
    val state = rememberTooltipState()
    Box(modifier) {
        TooltipBox(
            tooltip = { PlainTooltip { Text(text = contentDescription) } },
            state = state,
            positionProvider =
                TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        ) {
            IconButton(onClick = onClick, enabled = enabled) {
                Icon(
                    imageVector = SjIcons.Sort,
                    contentDescription = contentDescription,
                )
            }
        }
        if (filtered) {
            Box(
                Modifier.align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(6.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape),
            )
        }
    }
}

/** 通用图标按钮：替代上游 GkIconButton，保留自有 tooltip，参数覆盖闪净实际用法。 */
@Composable
fun SjIconButton(
    imageVector: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String? = null,
) {
    val state = rememberTooltipState()
    TooltipBox(
        modifier = modifier,
        tooltip = {
            if (contentDescription != null) {
                PlainTooltip { Text(text = contentDescription) }
            }
        },
        state = state,
        positionProvider =
            TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
    ) {
        IconButton(onClick = onClick, enabled = enabled) {
            Icon(imageVector = imageVector, contentDescription = contentDescription)
        }
    }
}
