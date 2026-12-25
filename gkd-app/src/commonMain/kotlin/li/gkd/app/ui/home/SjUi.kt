/*
 * 闪净 —— 基于 gkd-kit/gkd 修改 (GPL-3.0-only)
 *
 * 全应用统一的视觉层。设计语言（这一版开始与上游 GKD 完全脱钩）：
 *   底色  中性偏冷的雾绿 #F2F6F1（不再是旧版的闷绿）
 *   卡片  纯白 + 1dp 描边 #E7EDE7，圆角 18dp，无阴影（2026-12 对齐瞬启的质感）
 *   主色  深绿 #08331D → #157A45 渐变
 *   点缀  青柠 #C9F27E，只用在「运行中」、关键数字、标题里的重音
 *   列表  每行左侧一枚 28dp 图标胶囊（浅绿底 + 深绿图标），行高 46dp
 *   标题  二级页 18sp SemiBold，标题左侧不画线，靠留白建立层级
 */
package li.gkd.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shanjing.ui.SjCheckbox
import app.shanjing.ui.SjSwitch

object SjColor {
    /** 页面底色：中性雾绿，比旧版更冷、更干净 */
    val Bg = Color(0xFFF2F6F1)
    /** 卡片：纯白，靠描边分层，不用阴影 */
    val Card = Color(0xFFFFFFFF)
    /** 深绿：#08331D，用于 hero 与重色块 */
    val Deep = Color(0xFF08331D)
    /** 主绿：#157A45 */
    val Green = Color(0xFF157A45)
    /** 品牌点缀：青柠 */
    val Lime = Color(0xFFC9F27E)
    /** 青柠的深色版（文字用，保证对比度） */
    val LimeInk = Color(0xFF3F6B1E)
    /** 图标胶囊底色 */
    val IconBg = Color(0xFFEDF5EB)
    val TextMain = Color(0xFF12241A)
    val TextSub = Color(0xFF6C7F74)
    val Foot = Color(0xFF93A49A)
    val Line = Color(0xFFE7EDE7)
    val HeadSub = Color(0xFFB4D2BE)
    val CardLine = Color(0xFFE7EDE7)

    /** 中等强度（琥珀，规则只有描述或可点标记时用） */
    val Amber = Color(0xFFA8762F)

    /** 失败/危险色（低饱和砖红，和整体克制的调子一致） */
    val Warn = Color(0xFFB4543F)
}

/**
 * 二级页外壳：顶部栏 + 内容区。
 *
 * [scrollable] 为 false 时内容区不再套 verticalScroll，交给调用方用 LazyColumn 滚动 ——
 * 应用策略那种几百行的页面必须这样，否则一次性组合完全部行，进入页面会明显卡住。
 */
@Composable
fun SjPage(
    title: String,
    onBack: (() -> Unit)?,
    subtitle: String? = null,
    scrollable: Boolean = true,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(SjColor.Bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 18.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(SjColor.Card)
                        .clickable { onBack() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("‹", fontSize = 22.sp, color = SjColor.TextMain)
                }
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    fontSize = 18.sp,
                    color = SjColor.TextMain,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.2.sp,
                )
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        subtitle,
                        fontSize = 11.sp,
                        color = SjColor.TextSub,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                }
            }
        }
        val contentModifier =
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = if (scrollable) 20.dp else 0.dp)
        Column(
            if (scrollable) contentModifier.verticalScroll(rememberScrollState()) else contentModifier,
        ) {
            content()
        }
        footer?.invoke()
    }
}

/** 卡片组：可选组标题 + 白卡 + 描边 */
@Composable
fun SjGroup(
    title: String? = null,
    subtitle: String? = null,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        if (!title.isNullOrEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 10.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    fontSize = 12.sp,
                    color = SjColor.TextSub,
                    letterSpacing = 0.6.sp,
                    fontWeight = FontWeight.Medium,
                )
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        subtitle,
                        fontSize = 10.5.sp,
                        color = SjColor.Foot,
                        fontWeight = FontWeight.Normal,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }
        val shape = RoundedCornerShape(18.dp)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(SjColor.Card)
                .border(1.dp, SjColor.Line, shape),
        ) {
            content()
        }
    }
}

/** 行内左侧图标胶囊：34dp 方块 + 浅绿底 */
@Composable
private fun SjRowIcon(icon: ImageVector) {
    Box(
        Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(SjColor.IconBg),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = SjColor.Green,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
fun SjRow(
    title: String,
    value: String = "",
    icon: ImageVector? = null,
    accent: Boolean = false,
    chevron: Boolean = false,
    subtitle: String = "",
    subtitleAccent: String = "",
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            SjRowIcon(icon)
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                fontSize = 15.5.sp,
                color = SjColor.TextMain,
                fontWeight = FontWeight.Medium,
            )
            if (subtitle.isNotEmpty()) {
                // 副标题里要突出的那一段（比如「GKD 订阅」）单独上色，其余保持次要灰。
                val body = buildAnnotatedString {
                    val hit = if (subtitleAccent.isEmpty()) -1 else subtitle.indexOf(subtitleAccent)
                    if (hit < 0) {
                        append(subtitle)
                    } else {
                        append(subtitle.substring(0, hit))
                        withStyle(SpanStyle(color = SjColor.Green, fontWeight = FontWeight.Medium)) {
                            append(subtitleAccent)
                        }
                        append(subtitle.substring(hit + subtitleAccent.length))
                    }
                }
                Text(
                    body,
                    fontSize = 11.5.sp,
                    color = SjColor.Foot,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (value.isNotEmpty()) {
            Text(
                value,
                fontSize = 13.sp,
                color = if (accent) SjColor.Green else SjColor.TextSub,
                fontWeight = if (accent) FontWeight.Medium else FontWeight.Normal,
            )
        }
        if (onClick != null && chevron) {
            Text("›", fontSize = 18.sp, color = SjColor.Foot, modifier = Modifier.padding(start = 6.dp))
        }
    }
}

@Composable
fun SjDivider(startIndent: Int = 12) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = startIndent.dp)
            .height(1.dp)
            .background(SjColor.Line),
    )
}

/**
 * 开关配色：和首页的深绿一致，不跟随系统主题。
 *
 * KeywordPage 之前有一份逐字段相同的私有副本（还叫 lxSwitchColors），已合并到这里。
 * 轨道未选中态的黑色透明度统一取 0x1A —— 两份原值分别是 0x1A / 0x1F，肉眼不可分，
 * 留一个就行。
 */
@Composable
fun sjSwitchColors() =
    SwitchDefaults.colors(
        checkedThumbColor = Color.White,
        checkedTrackColor = SjColor.Green,
        checkedBorderColor = SjColor.Green,
        uncheckedThumbColor = Color.White,
        uncheckedTrackColor = Color(0x1A000000),
        uncheckedBorderColor = SjColor.Foot,
    )

/** 开关行：整行可点，右侧是标准 Switch 控件 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun SjSwitchRow(
    title: String,
    checked: Boolean,
    subtitle: String? = null,
    icon: ImageVector? = null,
    onText: String = "开",
    offText: String = "关",
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            SjRowIcon(icon)
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.5.sp, color = SjColor.TextMain, fontWeight = FontWeight.Medium)
            if (subtitle != null) {
                Text(
                    subtitle,
                    fontSize = 12.sp,
                    color = SjColor.Foot,
                    maxLines = 2,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        SjSwitch(
            checked = checked,
            onCheckedChange = onChange,
            modifier = Modifier.padding(start = 10.dp),
            colors = sjSwitchColors(),
        )
    }
}

/**
 * 模式药丸：应用策略的切换弹层和「应用规则」页的模式选择共用。
 * 32dp 高、16dp 圆角，四颗刚好一行；文案不换行，避免「双引擎叠加」被折成两行。
 */
@Composable
fun SjModeChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .height(32.dp)
            .clip(shape)
            .background(if (selected) SjColor.Green else Color(0xFFF2F6F1))
            .border(1.dp, if (selected) SjColor.Green else Color(0xFFE1E9DF), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            fontSize = 12.5.sp,
            color = if (selected) Color.White else Color(0xFF4A6154),
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

/** 单选行：整行可点，左侧标题 + 说明，右侧勾选标记 */
@Composable
fun SjChoice(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (enabled) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                fontSize = 15.5.sp,
                color = if (enabled) SjColor.TextMain else SjColor.Foot,
            )
            Spacer(Modifier.height(2.dp))
            Text(subtitle, fontSize = 12.sp, color = SjColor.TextSub)
        }
        Text(
            if (selected) "✓" else "",
            fontSize = 16.sp,
            color = SjColor.Green,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}

/** 说明文字块（卡片内） */
@Composable
fun SjNote(text: String, warn: Boolean = false) {
    Text(
        text = text,
        fontSize = 12.sp,
        color = if (warn) SjColor.Warn else SjColor.TextSub,
        lineHeight = 18.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
    )
}

// ---------------------------------------------------------------- 表单组件（1.8.0d 统一）
// 任务组编辑器原用一套 G 系列自绘组件，这里给出 Sj 系列等价实现，
// 与一词/一指页共用同一套视觉（标签 11sp 次要灰、输入 14sp、行内边距 12/5）。

/** 单行文本输入：小标签 + 输入框 */
@Composable
fun SjFormTextField(
    label: String,
    value: String,
    placeholder: String = "",
    onChange: (String) -> Unit,
) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 5.dp)) {
        Text(label, fontSize = 11.sp, color = SjColor.TextSub)
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            textStyle = LocalTextStyle.current.copy(fontSize = 14.sp),
            placeholder = { Text(placeholder, fontSize = 12.sp, color = SjColor.Foot) },
        )
    }
}

/** 纯数字输入：只保留数字字符 */
@Composable
fun SjFormNumberField(
    label: String,
    value: Int?,
    placeholder: String,
    onChange: (Int?) -> Unit,
) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text(label, fontSize = 11.sp, color = SjColor.TextSub)
        OutlinedTextField(
            value = value?.toString().orEmpty(),
            onValueChange = { onChange(it.filter { c -> c.isDigit() }.toIntOrNull()) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            textStyle = LocalTextStyle.current.copy(fontSize = 14.sp),
            placeholder = { Text(placeholder, fontSize = 12.sp, color = SjColor.Foot) },
        )
    }
}

/** 多选勾选行：位掩码，整行可点，左侧 SjCheckbox */
@Composable
fun SjFormCheckRow(
    options: List<Pair<Int, String>>,
    mask: Int,
    onToggle: (Int, Boolean) -> Unit,
) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        options.forEach { (flag, text) ->
            val on = mask and flag != 0
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onToggle(flag, !on) }
                    .padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SjCheckbox(checked = on, onCheckedChange = { onToggle(flag, it) })
                Spacer(Modifier.width(8.dp))
                Text(text, fontSize = 13.sp, color = SjColor.TextMain)
            }
        }
    }
}

/** 单选药丸行：多个 SjModeChip 横排 */
@Composable
fun SjFormChoiceRow(
    options: List<Pair<Int, String>>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        options.forEachIndexed { index, (value, text) ->
            if (index > 0) Spacer(Modifier.width(6.dp))
            SjModeChip(text = text, selected = value == selected) { onSelect(value) }
        }
    }
}
