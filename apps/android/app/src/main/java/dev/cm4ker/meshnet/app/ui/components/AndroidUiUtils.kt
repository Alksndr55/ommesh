package dev.cm4ker.meshnet.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import dev.cm4ker.meshnet.app.ui.theme.OmmeshSharedTokens
import java.util.Locale
import kotlin.math.ceil

fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

fun sharePlainText(context: Context, text: String, chooserTitle: String? = null) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, chooserTitle))
    }
}

fun openExternalMaps(context: Context, lat: Double, lon: Double, label: String = "") {
    val q = if (label.isNotBlank()) {
        String.format(Locale.US, "%.5f,%.5f(%s)", lat, lon, Uri.encode(label))
    } else {
        String.format(Locale.US, "%.5f,%.5f", lat, lon)
    }
    val uri = Uri.parse(String.format(Locale.US, "geo:%.5f,%.5f?q=%s", lat, lon, q))
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
}

fun channelAccessOf(index: Int, name: String): ChannelAccess =
    if (index == 0 || name.equals("Public", ignoreCase = true) || name.startsWith("#")) {
        ChannelAccess.PUBLIC
    } else {
        ChannelAccess.PRIVATE
    }

fun formatDistanceBearingRu(lat1: Double, lon1: Double, lat2: Double, lon2: Double): String {
    val d = distanceKm(lat1, lon1, lat2, lon2)
    val dir = bearingCompassRu(lat1, lon1, lat2, lon2)
    return "${formatDistanceRu(d)} $dir"
}

/**
 * Resolves the persisted battery chemistry for the connected radio (falling back to global pref / Li-ion).
 */
fun readBatteryChemistry(prefs: SharedPreferences, radioPublicKey: String?): String {
    val key = radioPublicKey?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    val saved = (key?.let { prefs.getString("battery_type_$it", null) }
        ?: prefs.getString("battery_chemistry", "liion")
        ?: "liion").trim().lowercase(Locale.US)
    return normalizeBatteryType(saved)
}

fun normalizeBatteryType(raw: String): String = when (raw.trim().lowercase(Locale.US)) {
    "li-ion" -> "liion"
    "na-ion" -> "naion"
    "lto" -> "lto2s"
    "liion", "linear", "lifepo4", "naion", "lto1s", "lto2s", "none" -> raw.trim().lowercase(Locale.US)
    else -> "liion"
}

/** Explicitly chosen battery type for a specific node, or null when nobody has chosen one yet. */
fun readChosenBatteryType(prefs: SharedPreferences, nodePublicKey: String?): String? {
    val key = nodePublicKey?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    val saved = prefs.getString("battery_type_$key", null)?.trim()?.lowercase(Locale.US) ?: return null
    return normalizeBatteryType(saved)
}

fun writeBatteryType(prefs: SharedPreferences, nodePublicKey: String, type: String?) {
    val key = nodePublicKey.trim().lowercase()
    if (key.isEmpty()) return
    val edit = prefs.edit()
    if (type.isNullOrBlank()) {
        edit.remove("battery_type_$key")
    } else {
        edit.putString("battery_type_$key", normalizeBatteryType(type))
    }
    edit.apply()
}

/** Reactive wrapper around [readBatteryChemistry] that updates immediately on SharedPreferences writes/sync. */
@Composable
fun rememberBatteryChemistry(prefs: SharedPreferences, radioPublicKey: String?): String {
    val key = radioPublicKey?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    var value by remember(prefs, key) { mutableStateOf(readBatteryChemistry(prefs, key)) }
    DisposableEffect(prefs, key) {
        val prefKey = key?.let { "battery_type_$it" }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, changedKey ->
            if (changedKey == null || changedKey == prefKey || changedKey == "battery_chemistry") {
                value = readBatteryChemistry(p, key)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        value = readBatteryChemistry(prefs, key)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return value
}

/** Reactive wrapper around [readChosenBatteryType] that updates immediately on SharedPreferences writes/sync. */
@Composable
fun rememberChosenBatteryType(prefs: SharedPreferences, nodePublicKey: String?): String? {
    val key = nodePublicKey?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    var value by remember(prefs, key) { mutableStateOf(readChosenBatteryType(prefs, key)) }
    DisposableEffect(prefs, key) {
        val prefKey = key?.let { "battery_type_$it" }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, changedKey ->
            if (changedKey == null || changedKey == prefKey) {
                value = readChosenBatteryType(p, key)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        value = readChosenBatteryType(prefs, key)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return value
}

/** Reactive map of `lowercaseNodeKey -> batteryType` backed by `ommesh_prefs` (`battery_type_*`). */
@Composable
fun rememberBatteryTypesMap(prefs: SharedPreferences): Map<String, String> {
    fun loadAll(p: SharedPreferences): Map<String, String> {
        val map = HashMap<String, String>()
        for ((k, v) in p.all) {
            if (k.startsWith("battery_type_") && v is String) {
                val nodeKey = k.removePrefix("battery_type_").lowercase(Locale.ROOT)
                if (nodeKey.isNotEmpty()) map[nodeKey] = normalizeBatteryType(v)
            }
        }
        return map
    }
    var value by remember(prefs) { mutableStateOf(loadAll(prefs)) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, changedKey ->
            if (changedKey == null || changedKey.startsWith("battery_type_")) {
                value = loadAll(p)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        value = loadAll(prefs)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return value
}

fun readSavedNodePassword(prefs: SharedPreferences, nodePublicKey: String): String? =
    prefs.getString("node_pwd_${nodePublicKey.trim().lowercase()}", null)

fun hasSavedNodePassword(prefs: SharedPreferences, nodePublicKey: String): Boolean =
    prefs.contains("node_pwd_${nodePublicKey.trim().lowercase()}")

fun writeSavedNodePassword(prefs: SharedPreferences, nodePublicKey: String, password: String?) {
    val key = "node_pwd_${nodePublicKey.trim().lowercase()}"
    val edit = prefs.edit()
    if (password.isNullOrEmpty()) edit.remove(key) else edit.putString(key, password)
    edit.apply()
}

/**
 * Exact Ommesh toast matching `ToastHost` in `apps/web/src/ui/Menu.tsx` and `styles/toast.css`:
 * fixed dark card in every theme (`OmmeshSharedTokens.toastBg`), optional error tone, detail line,
 * and Undo/action button with animated countdown ring.
 */
@Composable
fun OmmeshToastBanner(
    text: String?,
    modifier: Modifier = Modifier,
    detail: String? = null,
    isError: Boolean = false,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    durationMs: Int = if (actionLabel != null) 8000 else if (isError) 5000 else 2800,
    onDismiss: (() -> Unit)? = null
) {
    val c = LocalOmmeshColors.current
    val short = actionLabel == null && detail.isNullOrBlank() && !isError
    val iconGlyph = when {
        isError -> "!"
        actionLabel != null -> "✓"
        else -> null
    }
    val bgColor = if (isError) OmmeshSharedTokens.toastErrorBg else OmmeshSharedTokens.toastBg
    val borderColor = if (isError) OmmeshSharedTokens.toastErrorBorder else OmmeshSharedTokens.toastBorder
    val shape = c.shape(14.dp)

    AnimatedVisibility(
        visible = text != null,
        enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 3 },
        exit = fadeOut(tween(180)),
        modifier = modifier
    ) {
        Surface(
            color = bgColor,
            shape = shape,
            border = BorderStroke(1.dp, borderColor),
            shadowElevation = 8.dp,
            modifier = Modifier
                .widthIn(max = 480.dp)
                .let { if (short) it else it.fillMaxWidth() }
                .let { if (onDismiss != null) it.clickable(onClick = onDismiss) else it }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (iconGlyph != null) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(c.shape(999.dp))
                            .background(if (isError) OmmeshSharedTokens.toastErrorIcon else OmmeshSharedTokens.toastIcon),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = iconGlyph,
                            color = if (isError) OmmeshSharedTokens.toastError else OmmeshSharedTokens.toastAccent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Column(modifier = if (short) Modifier else Modifier.weight(1f)) {
                    Text(
                        text = text.orEmpty(),
                        color = OmmeshSharedTokens.toastText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = if (isError) 4 else 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!detail.isNullOrBlank()) {
                        Text(
                            text = detail,
                            color = OmmeshSharedTokens.toastMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (actionLabel != null && onAction != null) {
                    val progress = remember(text, actionLabel, durationMs) { Animatable(1f) }
                    LaunchedEffect(text, actionLabel, durationMs) {
                        progress.snapTo(1f)
                        progress.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(durationMillis = durationMs, easing = LinearEasing)
                        )
                    }
                    val secsLeft = ceil((progress.value * durationMs) / 1000f).toInt().coerceAtLeast(1)
                    Row(
                        modifier = Modifier
                            .clip(c.shape(4.dp))
                            .clickable(onClick = onAction)
                            .padding(start = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = actionLabel,
                            color = OmmeshSharedTokens.toastAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Box(
                            modifier = Modifier.size(20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Canvas(modifier = Modifier.size(20.dp)) {
                                val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                                drawCircle(color = OmmeshSharedTokens.toastTrack, style = stroke)
                                drawArc(
                                    color = OmmeshSharedTokens.toastAccent,
                                    startAngle = -90f,
                                    sweepAngle = 360f * progress.value,
                                    useCenter = false,
                                    style = stroke
                                )
                            }
                            Text(
                                text = secsLeft.toString(),
                                color = OmmeshSharedTokens.toastRingText,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 9.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MuteDurationSheet(
    title: String,
    muted: Boolean,
    onUnmute: () -> Unit,
    onMuteForMs: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val c = LocalOmmeshColors.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.elevated,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(vertical = 12.dp)
        ) {
            Text(
                text = title,
                color = c.textMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            if (muted) {
                HorizontalDivider(color = c.border)
                OmmeshLinkRow(
                    icon = OmmeshIcons.Bell,
                    label = "Включить уведомления",
                    showChevron = false,
                    onClick = {
                        onUnmute()
                        onDismiss()
                    }
                )
            }
            listOf(
                "Без звука на 1 час" to 3_600_000L,
                "Без звука на 8 часов" to 28_800_000L,
                "Без звука на 2 дня" to 172_800_000L,
                "Выключить навсегда" to Long.MAX_VALUE / 2
            ).forEach { (lbl, dur) ->
                HorizontalDivider(color = c.border)
                OmmeshLinkRow(
                    icon = OmmeshIcons.BellOff,
                    label = lbl,
                    showChevron = false,
                    onClick = {
                        onMuteForMs(dur)
                        onDismiss()
                    }
                )
            }
        }
    }
}
