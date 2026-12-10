package dev.cm4ker.meshnet.app.ui.components

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.DomainHelpers
import dev.cm4ker.meshnet.app.session.AppSettingsStore
import dev.cm4ker.meshnet.app.session.RadioSessionManager
import dev.cm4ker.meshnet.app.session.RadioSlotSummary
import dev.cm4ker.meshnet.app.text.LocalOmmeshLang
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.text.i18n
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import dev.cm4ker.meshnet.app.ui.theme.avatarBgColor
import dev.cm4ker.meshnet.app.ui.theme.avatarFgColor

/**
 * Bottom sheet for switching between simultaneously connected MeshCore radios,
 * disconnecting an individual radio, or adding another radio.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadioSwitcherSheet(
    slots: List<RadioSlotSummary>,
    onSelectSlot: (String) -> Unit,
    onDisconnectSlot: (String) -> Unit,
    onAddRadio: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val context = LocalContext.current
    val sp = remember(context) { context.getSharedPreferences(AppSettingsStore.PREFS_NAME, Context.MODE_PRIVATE) }
    val canAddMore = slots.size < RadioSessionManager.MAX_RADIOS

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.elevated,
        contentColor = c.text,
        shape = c.sheetShape(),
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp)
        ) {
            OmmeshSheetGrab()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = i18n("connect.multi.title"),
                    color = c.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
                OmmeshIconButton(onClick = onDismiss) {
                    OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                }
            }

            if (slots.isNotEmpty()) {
                OmmeshGroup(onSheet = true) {
                    slots.forEachIndexed { idx, slot ->
                        if (idx > 0) OmmeshRowDivider()
                        val battChem = rememberBatteryChemistry(sp, slot.radioKey.orEmpty())
                        val battPct = slot.batteryMv?.let { mv ->
                            if (battChem == "none") null else DomainHelpers.batteryPercent(battChem, mv)
                        }
                        val statusColor = when {
                            slot.online -> c.success
                            slot.reconnecting || slot.connecting -> c.warning
                            else -> c.danger
                        }
                        val subtitleParts = buildList {
                            slot.transportLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
                            slot.freqLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
                        }
                        val stateParts = buildList {
                            if (battPct != null) add("$battPct%")
                            when {
                                !slot.online && (slot.reconnecting || slot.connecting) ->
                                    add(OmmeshI18n.t("radio.home.offlineReconnecting", lang = lang))
                                !slot.online ->
                                    add(OmmeshI18n.t("radio.home.offline", lang = lang))
                                slot.isActive ->
                                    add(OmmeshI18n.t("connect.multi.activeNow", lang = lang))
                                else ->
                                    add(OmmeshI18n.t("connect.multi.inBackground", lang = lang))
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (slot.isActive) c.accentSubtle else c.bg.copy(alpha = 0f))
                                .clickable {
                                    onSelectSlot(slot.slotId)
                                    onDismiss()
                                }
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(11.dp)
                        ) {
                            Box(modifier = Modifier.size(40.dp)) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(c.shape(11.dp))
                                        .background(avatarBgColor(slot.name)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = initials(slot.name),
                                        color = avatarFgColor(slot.name),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(12.dp)
                                        .clip(c.shape(999.dp))
                                        .background(c.bg)
                                        .padding(2.dp)
                                        .clip(c.shape(999.dp))
                                        .background(statusColor)
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = slot.name,
                                        color = c.text,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (slot.isActive) {
                                        OmmeshIcon(
                                            imageVector = OmmeshIcons.Check,
                                            tint = c.accent,
                                            size = 14.dp
                                        )
                                    }
                                }
                                if (subtitleParts.isNotEmpty()) {
                                    Text(
                                        text = subtitleParts.joinToString(" · "),
                                        color = c.textMuted,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (stateParts.isNotEmpty()) {
                                    Text(
                                        text = stateParts.joinToString(" · "),
                                        color = c.textFaint,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (!slot.isActive && slot.unread > 0) {
                                    OmmeshBadge(count = slot.unread, compact = true)
                                } else if (!slot.isActive && slot.hasUnreadReactions) {
                                    OmmeshReactionBadge()
                                }
                                Surface(
                                    color = c.hover,
                                    shape = c.shape(8.dp),
                                    border = BorderStroke(1.dp, c.borderStrong),
                                    modifier = Modifier
                                        .clip(c.shape(8.dp))
                                        .clickable { onDisconnectSlot(slot.slotId) }
                                ) {
                                    Text(
                                        text = i18n("connect.multi.disconnectShort"),
                                        color = c.textMuted,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Box(modifier = Modifier.padding(horizontal = 12.dp)) {
                OmmeshButton(
                    onClick = {
                        onDismiss()
                        onAddRadio()
                    },
                    enabled = canAddMore,
                    variant = OmmeshButtonVariant.PRIMARY,
                    size = OmmeshButtonSize.DEFAULT,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OmmeshIcon(
                        imageVector = OmmeshIcons.Plus,
                        tint = c.accentContrast,
                        size = 16.dp
                    )
                    Text(
                        text = if (canAddMore) {
                            i18n("connect.multi.addAnother")
                        } else {
                            i18n("connect.multi.limitReached", "max" to RadioSessionManager.MAX_RADIOS)
                        },
                        color = c.accentContrast,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }

            if (slots.size >= 2) {
                Text(
                    text = i18n("connect.multi.holdHint"),
                    color = c.textFaint,
                    fontSize = 11.5.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 10.dp)
                )
            }
        }
    }
}
