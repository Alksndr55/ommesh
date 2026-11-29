package dev.cm4ker.meshnet.app.ui.components

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors

private val SUGGESTED_REGIONS = listOf("#omsk", "#msk", "#spb", "#nsk", "#ekb")

fun normalizeRegionTag(raw: String): String {
    val t = raw.trim().lowercase().removePrefix("#").replace(Regex("""[^a-z0-9_-]"""), "")
    return if (t.isEmpty()) "" else "#$t"
}

/**
 * 1-to-1 port of `apps/web/src/components/RegionSheet.tsx`:
 * Flood scope / region picker for a channel or the radio itself ("Вся сеть" or `#region`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RegionSheet(
    title: String,
    prefKey: String,
    currentRegion: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("ommesh_prefs", Context.MODE_PRIVATE) }
    var custom by remember(currentRegion) { mutableStateOf(currentRegion) }

    fun applyRegion(raw: String) {
        val norm = normalizeRegionTag(raw)
        prefs.edit().putString(prefKey, norm).apply()
        onSelect(norm)
        onDismiss()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.bg,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(top = 14.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(title, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                OmmeshIconButton(onClick = onDismiss) {
                    OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                }
            }
            HorizontalDivider(color = c.border)

            OmmeshGroup(
                note = "Если задан регион, ретрансляторы передают пакеты только внутри него. «Вся сеть» — без ограничения."
            ) {
                OmmeshLinkRow(
                    label = "Вся сеть",
                    value = if (currentRegion.isEmpty()) "✓" else null,
                    showChevron = false,
                    onClick = { applyRegion("") }
                )
                SUGGESTED_REGIONS.forEach { reg ->
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        label = reg,
                        value = if (currentRegion.equals(reg, ignoreCase = true)) "✓" else null,
                        showChevron = false,
                        onClick = { applyRegion(reg) }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OmmeshTextInput(
                    value = custom,
                    onValueChange = { custom = it },
                    placeholder = "#свой-регион",
                    modifier = Modifier.weight(1f)
                )
                OmmeshButton(
                    onClick = { applyRegion(custom) },
                    variant = OmmeshButtonVariant.PRIMARY,
                    enabled = normalizeRegionTag(custom).isNotEmpty()
                ) {
                    Text("Задать", color = c.accentContrast, fontSize = 13.sp)
                }
            }
        }
    }
}
