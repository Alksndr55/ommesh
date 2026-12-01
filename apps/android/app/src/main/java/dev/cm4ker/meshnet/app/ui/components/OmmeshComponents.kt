package dev.cm4ker.meshnet.app.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.location.LosEngine
import dev.cm4ker.meshnet.app.text.SharedDomainText
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import dev.cm4ker.meshnet.app.ui.theme.ThemeLook
import dev.cm4ker.meshnet.app.ui.theme.avatarBgColor
import dev.cm4ker.meshnet.app.ui.theme.avatarFgColor
import dev.cm4ker.meshnet.app.ui.theme.ommeshClassicRaised
import dev.cm4ker.meshnet.app.ui.theme.ommeshClassicSunken
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

enum class ChannelAccess { PUBLIC, PRIVATE, KEYLESS }

/**
 * Exact Ommesh Avatar matching `apps/web/src/components/Avatar.tsx` & `controls.css`.
 */
@Composable
fun OmmeshAvatar(
    name: String,
    size: Dp = 40.dp,
    nodeType: Int = 1,
    channel: ChannelAccess? = null,
    overrideIcon: ImageVector? = null,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val isLcd = c.look == ThemeLook.LCD
    val bg = if (isLcd) Color.Transparent else remember(name) { avatarBgColor(name) }
    val fg = if (isLcd) c.text else remember(name) { avatarFgColor(name) }
    val shape = c.shape(999.dp)
    val iconSize = size * 0.55f

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(bg)
            .let { m -> if (isLcd) m.border(2.dp, c.text, shape) else m },
        contentAlignment = Alignment.Center
    ) {
        when {
            overrideIcon != null -> OmmeshIcon(overrideIcon, tint = fg, size = iconSize)
            channel == ChannelAccess.PRIVATE -> OmmeshIcon(OmmeshIcons.Lock, tint = fg, size = iconSize)
            channel == ChannelAccess.KEYLESS -> OmmeshIcon(OmmeshIcons.Unlock, tint = fg, size = iconSize)
            channel == ChannelAccess.PUBLIC -> Text(
                text = "#",
                color = fg,
                fontSize = (size.value * 0.42f).sp,
                fontWeight = FontWeight.SemiBold
            )
            nodeType == 2 -> OmmeshIcon(OmmeshIcons.Repeater, tint = fg, size = iconSize)
            nodeType == 3 -> OmmeshIcon(OmmeshIcons.Room, tint = fg, size = iconSize)
            nodeType == 4 -> OmmeshIcon(OmmeshIcons.Sensor, tint = fg, size = iconSize)
            else -> {
                val emoji = remember(name) { trailingEmoji(name) }
                if (emoji != null) {
                    Text(
                        text = emoji,
                        fontSize = (size.value * 0.52f).sp
                    )
                } else {
                    Text(
                        text = remember(name) { initials(name) },
                        color = fg,
                        fontSize = (size.value * 0.38f).sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.02.sp
                    )
                }
            }
        }
    }
}

/**
 * Exact Ommesh switch matching `.switch` in `apps/web/src/styles/row-parts.css`:
 * 40x24dp pill (square in LCD/Classic), 20dp knob, `--border-strong` off, `--success` on.
 */
@Composable
fun OmmeshSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val c = LocalOmmeshColors.current
    val isLcd = c.look == ThemeLook.LCD
    val trackShape = c.shape(12.dp)
    val knobShape = c.shape(10.dp)
    val knobOffset by animateDpAsState(
        targetValue = if (checked) 18.dp else 2.dp,
        animationSpec = tween(150),
        label = "switchKnob"
    )
    Box(
        modifier = modifier
            .size(width = 40.dp, height = 24.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(trackShape)
            .background(if (checked) c.success else c.borderStrong)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onCheckedChange(!checked) },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = knobOffset)
                .size(20.dp)
                .let { m -> if (isLcd) m else m.shadow(1.dp, knobShape) }
                .clip(knobShape)
                .background(if (isLcd) c.bg else c.onFill)
        )
    }
}

/** Exact `.spinner` from `apps/web/src/styles/controls.css`. */
@Composable
fun OmmeshSpinner(
    size: Dp = 14.dp,
    color: Color = LocalOmmeshColors.current.textMuted,
    strokeWidth: Dp = 2.dp,
    modifier: Modifier = Modifier
) {
    CircularProgressIndicator(
        color = color,
        strokeWidth = strokeWidth,
        modifier = modifier.size(size)
    )
}

enum class OmmeshButtonVariant { DEFAULT, PRIMARY, DANGER, GHOST }
enum class OmmeshButtonSize { SM, DEFAULT, LG }

/**
 * Exact Ommesh button matching `.button` in `apps/web/src/styles/controls.css`:
 * 24 / 32 / 40dp heights, 4dp radius (0dp in LCD/Classic), and `busy` spinner state.
 */
@Composable
fun OmmeshButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: OmmeshButtonVariant = OmmeshButtonVariant.DEFAULT,
    size: OmmeshButtonSize = OmmeshButtonSize.DEFAULT,
    enabled: Boolean = true,
    busy: Boolean = false,
    content: @Composable RowScope.() -> Unit
) {
    val c = LocalOmmeshColors.current
    val isClassic = c.look == ThemeLook.CLASSIC
    val height = when (size) {
        OmmeshButtonSize.SM -> 24.dp
        OmmeshButtonSize.DEFAULT -> 32.dp
        OmmeshButtonSize.LG -> 40.dp
    }
    val hPad = when (size) {
        OmmeshButtonSize.SM -> 8.dp
        OmmeshButtonSize.DEFAULT -> 12.dp
        OmmeshButtonSize.LG -> 16.dp
    }
    val bg = when (variant) {
        OmmeshButtonVariant.PRIMARY -> c.accent
        OmmeshButtonVariant.DEFAULT -> if (isClassic) c.panel else c.elevated
        OmmeshButtonVariant.DANGER -> if (isClassic) c.panel else c.elevated
        OmmeshButtonVariant.GHOST -> Color.Transparent
    }
    val border = when {
        isClassic && variant != OmmeshButtonVariant.GHOST -> null
        variant == OmmeshButtonVariant.PRIMARY -> BorderStroke(1.dp, c.accent)
        variant == OmmeshButtonVariant.DEFAULT -> BorderStroke(1.dp, c.borderStrong)
        variant == OmmeshButtonVariant.DANGER -> BorderStroke(1.dp, lerp(c.borderStrong, c.danger, 0.5f))
        else -> null
    }
    val shape = c.shape(4.dp)
    val interactive = enabled && !busy
    Surface(
        color = bg,
        shape = shape,
        border = border,
        modifier = modifier
            .height(height)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(shape)
            .let { m -> if (isClassic && variant != OmmeshButtonVariant.GHOST) m.ommeshClassicRaised(c) else m }
            .clickable(enabled = interactive, onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Row(
                modifier = Modifier
                    .padding(horizontal = hPad)
                    .alpha(if (busy) 0f else 1f),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                content = content
            )
            if (busy) {
                OmmeshSpinner(
                    size = 14.dp,
                    color = if (variant == OmmeshButtonVariant.PRIMARY) c.accentContrast else c.textMuted
                )
            }
        }
    }
}

/**
 * Exact `.icon-button` from `controls.css` (32dp square, 4dp radius, 0.4 alpha when disabled).
 */
@Composable
fun OmmeshIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    size: Dp = 32.dp,
    content: @Composable () -> Unit
) {
    val c = LocalOmmeshColors.current
    val shape = c.shape(4.dp)
    Box(
        modifier = modifier
            .size(size)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(shape)
            .background(if (active) c.accentSubtle else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

/**
 * Exact `.search` field from `apps/web/src/styles/screens.css`:
 * 32dp height, 8dp radius (0dp in LCD/Classic), `--hover` bg, leading SearchIcon, optional trailing note & clear button.
 */
@Composable
fun OmmeshSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    trailingNote: String? = null,
    noteHighlighted: Boolean = false
) {
    val c = LocalOmmeshColors.current
    val isClassic = c.look == ThemeLook.CLASSIC
    val shape = c.shape(8.dp)
    Row(
        modifier = modifier
            .height(32.dp)
            .clip(shape)
            .background(if (isClassic) c.elevated else c.hover)
            .let { m -> if (isClassic) m.ommeshClassicSunken(c) else m }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OmmeshIcon(OmmeshIcons.Search, tint = c.textFaint, size = 15.dp)
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    color = c.textFaint,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = c.text,
                    fontSize = 13.sp
                ),
                cursorBrush = SolidColor(c.accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (value.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(c.shape(999.dp))
                    .clickable { onValueChange("") },
                contentAlignment = Alignment.Center
            ) {
                OmmeshIcon(OmmeshIcons.Close, tint = c.textFaint, size = 14.dp)
            }
        } else if (!trailingNote.isNullOrBlank()) {
            Text(
                text = trailingNote,
                color = if (noteHighlighted) c.accent else c.textFaint,
                fontSize = 12.sp,
                maxLines = 1
            )
        }
    }
}

/**
 * Exact `Field` wrapper from `apps/web/src/ui/Field.tsx`: label above, optional hint below.
 */
@Composable
fun OmmeshField(
    label: String,
    hint: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val c = LocalOmmeshColors.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            color = c.textMuted,
            fontSize = 12.sp
        )
        content()
        if (!hint.isNullOrBlank()) {
            Text(
                text = hint,
                color = c.textFaint,
                fontSize = 11.sp
            )
        }
    }
}

/**
 * Exact `.input` from `apps/web/src/styles/controls.css`:
 * 32dp height, 4dp radius (0dp in LCD/Classic), optional leading prefix (e.g. "#") and trailing slot.
 */
@Composable
fun OmmeshTextInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    enabled: Boolean = true,
    prefix: String? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    val c = LocalOmmeshColors.current
    val isClassic = c.look == ThemeLook.CLASSIC
    val shape = c.shape(4.dp)
    Row(
        modifier = modifier
            .height(32.dp)
            .alpha(if (enabled) 1f else 0.6f)
            .clip(shape)
            .background(if (isClassic) c.elevated else c.bg)
            .let { m ->
                if (isClassic) m.ommeshClassicSunken(c) else m.border(1.dp, c.borderStrong, shape)
            }
            .padding(start = 8.dp, end = if (trailing != null) 0.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!prefix.isNullOrEmpty()) {
            Text(
                text = prefix,
                color = c.textFaint,
                fontSize = 13.sp,
                modifier = Modifier.padding(end = 2.dp)
            )
        }
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    color = c.textFaint,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = singleLine,
                visualTransformation = visualTransformation,
                textStyle = TextStyle(color = c.text, fontSize = 13.sp),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (trailing != null) {
            trailing()
        }
    }
}

/**
 * Exact `PasswordInput` from `apps/web/src/ui/Field.tsx`: masked input with an eye button to reveal/hide.
 */
@Composable
fun OmmeshPasswordInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    val c = LocalOmmeshColors.current
    var shown by remember { mutableStateOf(false) }
    OmmeshTextInput(
        value = value,
        onValueChange = onValueChange,
        placeholder = placeholder,
        modifier = modifier,
        enabled = enabled,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        trailing = {
            OmmeshIconButton(
                onClick = { shown = !shown },
                enabled = enabled,
                size = 32.dp
            ) {
                OmmeshIcon(
                    imageVector = if (shown) OmmeshIcons.EyeOff else OmmeshIcons.Eye,
                    tint = if (shown) c.accent else c.textFaint,
                    size = 18.dp
                )
            }
        }
    )
}

data class SegmentedTab(
    val id: String,
    val label: String,
    val icon: ImageVector
)

/**
 * Exact `.segmented` from `apps/web/src/styles/controls.css`: 32dp height, 4dp radius.
 */
@Composable
fun OmmeshSegmentedControl(
    tabs: List<SegmentedTab>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val shape = c.shape(4.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(32.dp)
            .clip(shape)
            .border(1.dp, c.borderStrong, shape)
    ) {
        tabs.forEachIndexed { idx, tab ->
            if (idx > 0) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(c.borderStrong)
                )
            }
            val selected = tab.id == selectedId
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(if (selected) c.selected else Color.Transparent)
                    .clickable { onSelect(tab.id) },
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OmmeshIcon(
                    imageVector = tab.icon,
                    tint = if (selected) c.text else c.textMuted,
                    size = 15.dp
                )
                Text(
                    text = tab.label,
                    color = if (selected) c.text else c.textMuted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Exact `.signal-bars` from `apps/web/src/styles/connect-ways.css`.
 * RSSI -> 1..4 bars, or `quiet = true` for empty outlined bars when radio is not heard.
 */
@Composable
fun SignalBars(
    bars: Int,
    large: Boolean = false,
    quiet: Boolean = false,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val totalHeight = if (large) 18.dp else 14.dp
    val barWidth = if (large) 4.dp else 3.dp
    val gap = if (large) 3.dp else 2.dp
    val fractions = floatArrayOf(0.25f, 0.50f, 0.75f, 1.0f)

    Row(
        modifier = modifier.height(totalHeight),
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalAlignment = Alignment.Bottom
    ) {
        fractions.forEachIndexed { index, frac ->
            val on = !quiet && index < bars
            val barMod = Modifier
                .width(barWidth)
                .fillMaxHeight(frac)
                .clip(RoundedCornerShape(1.dp))
                .let { m ->
                    if (quiet) {
                        m.border(1.dp, c.borderStrong, RoundedCornerShape(1.dp))
                    } else {
                        m.background(if (on) c.success else c.borderStrong)
                    }
                }
            Box(modifier = barMod)
        }
    }
}

fun rssiToBars(rssi: Int): Int = when {
    rssi >= -60 -> 4
    rssi >= -75 -> 3
    rssi >= -90 -> 2
    else -> 1
}

/**
 * Exact `.group` / `.group-title` / `.group-body` from `apps/web/src/styles/rows.css`.
 */
@Composable
fun OmmeshGroup(
    title: String? = null,
    note: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val c = LocalOmmeshColors.current
    val isClassic = c.look == ThemeLook.CLASSIC
    val shape = c.shape(10.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
    ) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title.uppercase(),
                color = c.textFaint,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.7.sp,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 6.dp)
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(if (isClassic) c.elevated else c.panel)
                .let { m -> if (isClassic) m.ommeshClassicSunken(c) else m },
            content = content
        )
        if (!note.isNullOrBlank()) {
            Text(
                text = note,
                color = c.textFaint,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp)
            )
        }
    }
}

@Composable
fun OmmeshRowDivider() {
    val c = LocalOmmeshColors.current
    val dividerColor = if (c.look == ThemeLook.CLASSIC) c.hover else c.border
    HorizontalDivider(color = dividerColor, thickness = 1.dp)
}

/** Exact `AirMark` from `apps/web/src/ui/List.tsx`: marks actions that transmit over LoRa. */
@Composable
fun OmmeshAirMark(modifier: Modifier = Modifier) {
    val c = LocalOmmeshColors.current
    OmmeshIcon(
        imageVector = OmmeshIcons.Air,
        tint = c.textFaint,
        size = 14.dp,
        modifier = modifier
    )
}

enum class OmmeshRowTone { DEFAULT, ACCENT, WARN, DANGER }

/**
 * Exact `LinkRow` (`.line`) from `apps/web/src/ui/List.tsx` & `rows.css`.
 */
@Composable
fun OmmeshLinkRow(
    icon: ImageVector? = null,
    label: String,
    value: String? = null,
    hint: String? = null,
    danger: Boolean = false,
    showChevron: Boolean = true,
    tone: OmmeshRowTone = if (danger) OmmeshRowTone.DANGER else OmmeshRowTone.DEFAULT,
    selected: Boolean = false,
    disabled: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val c = LocalOmmeshColors.current
    val effectiveTone = if (danger) OmmeshRowTone.DANGER else tone
    val labelColor = when (effectiveTone) {
        OmmeshRowTone.DANGER -> c.danger
        OmmeshRowTone.WARN -> c.warning
        OmmeshRowTone.ACCENT -> c.accent
        OmmeshRowTone.DEFAULT -> c.text
    }
    val iconColor = when (effectiveTone) {
        OmmeshRowTone.DANGER -> c.danger
        OmmeshRowTone.WARN -> c.warning
        OmmeshRowTone.ACCENT -> c.accent
        OmmeshRowTone.DEFAULT -> c.textMuted
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .alpha(if (disabled) 0.45f else 1f)
            .background(if (selected) c.selected else Color.Transparent)
            .let { if (onClick != null && !disabled) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (icon != null) {
            Box(modifier = Modifier.width(20.dp), contentAlignment = Alignment.Center) {
                OmmeshIcon(icon, tint = iconColor, size = 17.dp)
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = labelColor,
                fontSize = 14.sp,
                lineHeight = 18.sp
            )
            if (!hint.isNullOrBlank()) {
                Text(
                    text = hint,
                    color = c.textFaint,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 1.dp)
                )
            }
        }
        if (!value.isNullOrBlank()) {
            Text(
                text = value,
                color = c.textMuted,
                fontSize = 14.sp,
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 155.dp)
            )
        }
        if (trailing != null) {
            trailing()
        } else if (showChevron) {
            OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textFaint, size = 14.dp)
        }
    }
}

/** Exact `SwitchRow` from `apps/web/src/ui/List.tsx`. */
@Composable
fun OmmeshSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: ImageVector? = null,
    hint: String? = null,
    disabled: Boolean = false
) {
    OmmeshLinkRow(
        icon = icon,
        label = label,
        hint = hint,
        showChevron = false,
        disabled = disabled,
        onClick = { onCheckedChange(!checked) },
        trailing = {
            OmmeshSwitch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = !disabled
            )
        }
    )
}

/** Exact `ActionRow` from `apps/web/src/ui/List.tsx`: immediate action with optional AirMark or busy spinner. */
@Composable
fun OmmeshActionRow(
    label: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    hint: String? = null,
    danger: Boolean = false,
    air: Boolean = false,
    busy: Boolean = false,
    disabled: Boolean = false
) {
    val c = LocalOmmeshColors.current
    OmmeshLinkRow(
        icon = icon,
        label = label,
        hint = hint,
        danger = danger,
        showChevron = false,
        disabled = disabled || busy,
        onClick = onClick,
        trailing = when {
            busy -> ({ OmmeshSpinner(size = 12.dp, color = c.textMuted) })
            air -> ({ OmmeshAirMark() })
            else -> null
        }
    )
}

/** Exact `InfoRow` from `apps/web/src/ui/List.tsx`: a read-only label and value, optionally monospace. */
@Composable
fun OmmeshInfoRow(
    label: String,
    value: String,
    icon: ImageVector? = null,
    hint: String? = null,
    mono: Boolean = false
) {
    val c = LocalOmmeshColors.current
    OmmeshLinkRow(
        icon = icon,
        label = label,
        hint = hint,
        showChevron = false,
        onClick = null,
        trailing = {
            Text(
                text = value,
                color = c.textMuted,
                fontSize = if (mono) 13.sp else 14.sp,
                fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
                textAlign = TextAlign.End,
                maxLines = if (mono) 1 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 175.dp)
            )
        }
    )
}

/** Exact `ChoiceRow` from `apps/web/src/ui/List.tsx`: radio choice carrying a checkmark when selected. */
@Composable
fun OmmeshChoiceRow(
    label: String,
    checked: Boolean,
    onSelect: () -> Unit,
    icon: ImageVector? = null,
    hint: String? = null,
    value: String? = null,
    disabled: Boolean = false
) {
    val c = LocalOmmeshColors.current
    OmmeshLinkRow(
        icon = icon,
        label = label,
        hint = hint,
        value = value,
        showChevron = false,
        disabled = disabled,
        onClick = onSelect,
        trailing = {
            Box(modifier = Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                if (checked) {
                    OmmeshIcon(OmmeshIcons.Check, tint = c.accent, size = 16.dp)
                }
            }
        }
    )
}

/** Exact `StepperRow` from `apps/web/src/ui/List.tsx`: minus/plus buttons with the value between them. */
@Composable
fun OmmeshStepperRow(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    onValueChange: (Int) -> Unit,
    icon: ImageVector? = null,
    hint: String? = null,
    format: ((Int) -> String)? = null,
    disabled: Boolean = false
) {
    val c = LocalOmmeshColors.current
    val shape = c.shape(4.dp)
    OmmeshLinkRow(
        icon = icon,
        label = label,
        hint = hint,
        showChevron = false,
        disabled = disabled,
        onClick = null,
        trailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val canDec = !disabled && value > min
                val canInc = !disabled && value < max
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .alpha(if (canDec) 1f else 0.35f)
                        .clip(shape)
                        .border(1.dp, c.borderStrong, shape)
                        .background(c.bg)
                        .clickable(enabled = canDec) { onValueChange(value - 1) },
                    contentAlignment = Alignment.Center
                ) {
                    OmmeshIcon(OmmeshIcons.Minus, tint = c.text, size = 14.dp)
                }
                Text(
                    text = format?.invoke(value) ?: value.toString(),
                    color = c.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(min = 28.dp)
                )
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .alpha(if (canInc) 1f else 0.35f)
                        .clip(shape)
                        .border(1.dp, c.borderStrong, shape)
                        .background(c.bg)
                        .clickable(enabled = canInc) { onValueChange(value + 1) },
                    contentAlignment = Alignment.Center
                ) {
                    OmmeshIcon(OmmeshIcons.Plus, tint = c.text, size = 14.dp)
                }
            }
        }
    )
}

/**
 * Exact `.screen-head` from `apps/web/src/styles/screens.css` and Classic Pebble titlebar from `styles/looks.css`.
 */
@Composable
fun OmmeshScreenHead(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val c = LocalOmmeshColors.current
    val isClassic = c.look == ThemeLook.CLASSIC
    val titleColor = if (isClassic) c.accentContrast else c.text
    val subColor = if (isClassic) c.accentContrast.copy(alpha = 0.85f) else c.textMuted
    val headBgModifier = if (isClassic) {
        Modifier.background(
            Brush.horizontalGradient(
                listOf(c.accent, lerp(c.accentContrast, c.accent, 0.35f))
            )
        )
    } else {
        Modifier.background(c.bg)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(headBgModifier)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .heightIn(min = 52.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (onBack != null) {
                OmmeshIconButton(onClick = onBack) {
                    OmmeshIcon(OmmeshIcons.Back, tint = if (isClassic) c.accentContrast else c.textMuted, size = 20.dp)
                }
            }
            if (leading != null) {
                leading()
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp)
            ) {
                Text(
                    text = title,
                    color = titleColor,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = subColor,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            actions()
        }
        if (!isClassic) {
            HorizontalDivider(color = c.border, thickness = 1.dp)
        }
    }
}

/**
 * Unread count pill badge matching `.badge` in `controls.css`.
 */
@Composable
fun OmmeshBadge(
    count: Int,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val h = if (compact) 16.dp else 18.dp
    val hPad = if (compact) 4.dp else 6.dp
    val fs = if (compact) 10.sp else 11.sp
    Box(
        modifier = modifier
            .height(h)
            .widthIn(min = h)
            .clip(c.shape(999.dp))
            .background(c.accent)
            .padding(horizontal = hPad),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = count.toString(),
            color = c.accentContrast,
            fontSize = fs,
            fontWeight = FontWeight.SemiBold,
            lineHeight = fs
        )
    }
}

/**
 * Unread reaction badge matching `.badge.react` in `controls.css`: 18dp danger circle with filled heart.
 */
@Composable
fun OmmeshReactionBadge(modifier: Modifier = Modifier) {
    val c = LocalOmmeshColors.current
    Box(
        modifier = modifier
            .size(18.dp)
            .clip(c.shape(999.dp))
            .background(c.danger),
        contentAlignment = Alignment.Center
    ) {
        OmmeshIcon(
            imageVector = OmmeshIcons.HeartFilled,
            tint = c.accentContrast,
            size = 10.dp
        )
    }
}

/**
 * Exact `RadioTag` from `apps/web/src/components/RadioTag.tsx` (including AlertIcon on low charge).
 */
@Composable
fun OmmeshRadioTag(
    name: String,
    batteryPercent: Int?,
    online: Boolean,
    onClick: () -> Unit
) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .height(32.dp)
            .clip(c.shape(4.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        if (!online) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(c.shape(999.dp))
                    .background(c.danger)
            )
        }
        Text(
            text = name,
            color = if (online) c.text else c.textMuted,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 130.dp)
        )
        if (online && batteryPercent != null) {
            val low = batteryPercent <= 20
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (low) {
                    OmmeshIcon(
                        imageVector = OmmeshIcons.Alert,
                        tint = c.warning,
                        size = 11.dp
                    )
                }
                Text(
                    text = "$batteryPercent%",
                    color = if (low) c.warning else c.textMuted,
                    fontSize = 12.sp
                )
            }
        }
    }
}

// ---- Formatting helpers matching `apps/web/src/lib/format.ts` & `geo.ts` ----

fun initials(name: String): String {
    val words = name
        .trim()
        .split(Regex("\\s+"))
        .map { w -> w.filter { it.isLetterOrDigit() } }
        .filter { it.isNotEmpty() }
    if (words.isEmpty()) return "?"
    if (words.size == 1) return words[0].take(2).uppercase()
    return (words[0].first().toString() + words[1].first().toString()).uppercase()
}

fun trailingEmoji(name: String): String? =
    SharedDomainText.firstEmojiGrapheme(name)

fun formatAgo(unixSeconds: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (unixSeconds <= 0L) return ""
    val ms = unixSeconds * 1000L
    val delta = (nowMs - ms).coerceAtLeast(0L)
    return when {
        delta < 60_000L -> "только что"
        delta < 3_600_000L -> "${delta / 60_000L} мин"
        delta < 86_400_000L -> "${delta / 3_600_000L} ч"
        delta < 7 * 86_400_000L -> "${delta / 86_400_000L} д"
        else -> SimpleDateFormat("d MMM", Locale.forLanguageTag("ru")).format(Date(ms))
    }
}

fun formatDayLabel(unixSeconds: Long, nowMs: Long = System.currentTimeMillis()): String {
    val calMsg = Calendar.getInstance().apply { timeInMillis = unixSeconds * 1000L }
    val calNow = Calendar.getInstance().apply { timeInMillis = nowMs }
    val sameDay = calMsg.get(Calendar.YEAR) == calNow.get(Calendar.YEAR) &&
        calMsg.get(Calendar.DAY_OF_YEAR) == calNow.get(Calendar.DAY_OF_YEAR)
    if (sameDay) return "Сегодня"
    calNow.add(Calendar.DAY_OF_YEAR, -1)
    val yesterday = calMsg.get(Calendar.YEAR) == calNow.get(Calendar.YEAR) &&
        calMsg.get(Calendar.DAY_OF_YEAR) == calNow.get(Calendar.DAY_OF_YEAR)
    if (yesterday) return "Вчера"
    val ru = Locale.forLanguageTag("ru")
    val fmt = if (calMsg.get(Calendar.YEAR) == Calendar.getInstance().get(Calendar.YEAR)) {
        SimpleDateFormat("d MMM", ru)
    } else {
        SimpleDateFormat("d MMM yyyy", ru)
    }
    return fmt.format(Date(unixSeconds * 1000L))
}

fun pluralRu(count: Int, one: String, few: String, many: String): String {
    val n = kotlin.math.abs(count) % 100
    val n1 = n % 10
    val word = when {
        n in 11..19 -> many
        n1 == 1 -> one
        n1 in 2..4 -> few
        else -> many
    }
    return "$count $word"
}

fun hasValidPosition(lat: Double, lon: Double): Boolean =
    lat.isFinite() && lon.isFinite() && (lat != 0.0 || lon != 0.0) && lat in -90.0..90.0 && lon in -180.0..180.0

fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
    LosEngine.distanceM(lat1, lon1, lat2, lon2) / 1000.0

fun bearingCompassRu(lat1: Double, lon1: Double, lat2: Double, lon2: Double): String {
    val deg = LosEngine.bearingDeg(lat1, lon1, lat2, lon2)
    val dirs = arrayOf("С", "СВ", "В", "ЮВ", "Ю", "ЮЗ", "З", "СЗ")
    return dirs[((deg + 22.5) / 45.0).toInt() % 8]
}

fun formatDistanceRu(km: Double): String = when {
    km < 1.0 -> "${(km * 1000).roundToInt()} м"
    km < 10.0 -> String.format(Locale.forLanguageTag("ru"), "%.1f км", km)
    else -> "${km.roundToInt()} км"
}

fun routeLabelRu(outPathLen: Int): String? {
    if (outPathLen == 0xFF || outPathLen < 0) return null
    val hops = outPathLen and 0x3F
    return when {
        hops == 0 -> "напрямую"
        hops in 1..63 -> "через ${pluralRu(hops, "ретранслятор", "ретранслятора", "ретрансляторов")}"
        else -> null
    }
}

fun nodeKindRu(type: Int): String = when (type) {
    1 -> "Человек"
    2 -> "Репитер"
    3 -> "Комната"
    4 -> "Датчик"
    else -> "Узел"
}
