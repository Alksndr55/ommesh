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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import dev.cm4ker.meshnet.app.ui.theme.avatarBgColor
import dev.cm4ker.meshnet.app.ui.theme.avatarFgColor
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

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
    val bg = remember(name) { avatarBgColor(name) }
    val fg = remember(name) { avatarFgColor(name) }
    val iconSize = size * 0.55f

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(bg),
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
 * 40x24dp pill, 20dp white circle knob, `--border-strong` off, `--success` on.
 */
@Composable
fun OmmeshSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val knobOffset by animateDpAsState(
        targetValue = if (checked) 18.dp else 2.dp,
        animationSpec = tween(150),
        label = "switchKnob"
    )
    Box(
        modifier = modifier
            .size(width = 40.dp, height = 24.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (checked) c.success else c.borderStrong)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onCheckedChange(!checked) },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = knobOffset)
                .size(20.dp)
                .shadow(1.dp, CircleShape)
                .clip(CircleShape)
                .background(c.onFill)
        )
    }
}

enum class OmmeshButtonVariant { DEFAULT, PRIMARY, DANGER, GHOST }
enum class OmmeshButtonSize { SM, DEFAULT, LG }

/**
 * Exact Ommesh button matching `.button` in `apps/web/src/styles/controls.css`.
 */
@Composable
fun OmmeshButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: OmmeshButtonVariant = OmmeshButtonVariant.DEFAULT,
    size: OmmeshButtonSize = OmmeshButtonSize.DEFAULT,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    val c = LocalOmmeshColors.current
    val height = when (size) {
        OmmeshButtonSize.SM -> 26.dp
        OmmeshButtonSize.DEFAULT -> 34.dp
        OmmeshButtonSize.LG -> 40.dp
    }
    val hPad = when (size) {
        OmmeshButtonSize.SM -> 8.dp
        OmmeshButtonSize.DEFAULT -> 12.dp
        OmmeshButtonSize.LG -> 16.dp
    }
    val bg = when (variant) {
        OmmeshButtonVariant.PRIMARY -> c.accent
        OmmeshButtonVariant.DEFAULT -> c.elevated
        OmmeshButtonVariant.DANGER -> c.elevated
        OmmeshButtonVariant.GHOST -> Color.Transparent
    }
    val border = when (variant) {
        OmmeshButtonVariant.PRIMARY -> BorderStroke(1.dp, c.accent)
        OmmeshButtonVariant.DEFAULT -> BorderStroke(1.dp, c.borderStrong)
        OmmeshButtonVariant.DANGER -> BorderStroke(1.dp, c.danger.copy(alpha = 0.5f))
        OmmeshButtonVariant.GHOST -> null
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(4.dp),
        border = border,
        modifier = modifier
            .height(height)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(RoundedCornerShape(4.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = hPad),
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}

/**
 * Exact `.icon-button` from `controls.css` (32dp square, 4dp radius).
 */
@Composable
fun OmmeshIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    size: Dp = 36.dp,
    content: @Composable () -> Unit
) {
    val c = LocalOmmeshColors.current
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(4.dp))
            .background(if (active) c.accentSubtle else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

/**
 * Exact `.search` field from `apps/web/src/styles/screens.css`:
 * 34dp height, 8dp radius, `--hover` bg, leading SearchIcon, optional trailing note & clear button.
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
    Row(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(c.hover)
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
                    fontSize = 14.sp,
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
                    fontSize = 14.sp
                ),
                cursorBrush = SolidColor(c.accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (value.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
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
 * Exact `.input` from `apps/web/src/styles/controls.css`.
 */
@Composable
fun OmmeshTextInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    val c = LocalOmmeshColors.current
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(c.bg)
            .border(1.dp, c.borderStrong, RoundedCornerShape(4.dp))
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                color = c.textFaint,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            textStyle = TextStyle(color = c.text, fontSize = 14.sp),
            cursorBrush = SolidColor(c.accent),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

data class SegmentedTab(
    val id: String,
    val label: String,
    val icon: ImageVector
)

/**
 * Exact `.segmented` from `apps/web/src/styles/controls.css`.
 */
@Composable
fun OmmeshSegmentedControl(
    tabs: List<SegmentedTab>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .clip(RoundedCornerShape(4.dp))
            .border(1.dp, c.borderStrong, RoundedCornerShape(4.dp))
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
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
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
                .clip(RoundedCornerShape(10.dp))
                .background(c.panel),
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
    HorizontalDivider(color = c.border, thickness = 1.dp)
}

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
    onClick: (() -> Unit)? = null
) {
    val c = LocalOmmeshColors.current
    val labelColor = if (danger) c.danger else c.text
    val iconColor = if (danger) c.danger else c.textMuted
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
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
                fontSize = 13.5.sp,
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
                fontSize = 13.5.sp,
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 155.dp)
            )
        }
        if (showChevron) {
            OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textFaint, size = 14.dp)
        }
    }
}

/**
 * Exact `.screen-head` from `apps/web/src/styles/screens.css`.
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
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.bg)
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
                    OmmeshIcon(OmmeshIcons.Back, tint = c.textMuted, size = 20.dp)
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
                    color = c.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = c.textMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            actions()
        }
        HorizontalDivider(color = c.border, thickness = 1.dp)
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
            .clip(RoundedCornerShape(999.dp))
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
 * Exact `RadioTag` from `apps/web/src/components/RadioTag.tsx`.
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
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        if (!online) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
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
            Text(
                text = "$batteryPercent%",
                color = if (low) c.warning else c.textMuted,
                fontSize = 12.sp
            )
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

fun trailingEmoji(name: String): String? {
    val trimmed = name.trimEnd()
    if (trimmed.isEmpty()) return null
    val lastCp = trimmed.codePointBefore(trimmed.length)
    val isEmojiCp = (lastCp in 0x1F300..0x1FAFF) || (lastCp in 0x2600..0x27BF)
    if (!isEmojiCp) return null
    val chars = Character.toChars(lastCp)
    return String(chars)
}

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
    (lat != 0.0 || lon != 0.0) && lat in -90.0..90.0 && lon in -180.0..180.0

fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6371.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
        sin(dLon / 2) * sin(dLon / 2)
    return 2 * r * atan2(sqrt(a), sqrt(1 - a))
}

fun bearingCompassRu(lat1: Double, lon1: Double, lat2: Double, lon2: Double): String {
    val y = sin(Math.toRadians(lon2 - lon1)) * cos(Math.toRadians(lat2))
    val x = cos(Math.toRadians(lat1)) * sin(Math.toRadians(lat2)) -
        sin(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * cos(Math.toRadians(lon2 - lon1))
    val deg = (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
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
