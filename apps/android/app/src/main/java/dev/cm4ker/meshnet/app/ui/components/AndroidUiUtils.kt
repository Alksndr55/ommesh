package dev.cm4ker.meshnet.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import java.util.Locale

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
    return when (saved) {
        "li-ion" -> "liion"
        "na-ion" -> "naion"
        "lto" -> "lto2s"
        else -> saved
    }
}

@Composable
fun OmmeshToastBanner(
    text: String?,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    AnimatedVisibility(
        visible = text != null,
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(180)),
        modifier = modifier
    ) {
        Surface(
            color = c.elevated.copy(alpha = 0.96f),
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(1.dp, c.borderStrong),
            shadowElevation = 6.dp
        ) {
            Text(
                text = text.orEmpty(),
                color = c.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
            )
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
