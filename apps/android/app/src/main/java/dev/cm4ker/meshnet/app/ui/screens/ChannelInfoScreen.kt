package dev.cm4ker.meshnet.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.ChannelRecord
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.ui.components.ChannelAccess
import dev.cm4ker.meshnet.app.ui.components.OmmeshAvatar
import dev.cm4ker.meshnet.app.ui.components.OmmeshButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonVariant
import dev.cm4ker.meshnet.app.ui.components.OmmeshGroup
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcons
import dev.cm4ker.meshnet.app.ui.components.OmmeshLinkRow
import dev.cm4ker.meshnet.app.ui.components.OmmeshRowDivider
import dev.cm4ker.meshnet.app.ui.components.OmmeshScreenHead
import dev.cm4ker.meshnet.app.ui.components.OmmeshSwitch
import dev.cm4ker.meshnet.app.ui.components.OmmeshTextInput
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors

/**
 * Full-screen `ChannelView` matching `apps/web/src/components/ChannelView.tsx`:
 * 68dp hero avatar, channel slot, mute switch, writers with mini-avatars,
 * editable channel name, copyable 32-hex secret, and channel removal.
 */
@Composable
fun ChannelInfoScreen(
    channel: ChannelRecord,
    messages: List<MessageRecord>,
    muted: Boolean,
    onToggleMute: () -> Unit,
    onRenameChannel: (Int, String, String) -> Unit,
    onRemoveChannel: (Int) -> Unit,
    onBack: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    var nameDraft by remember(channel.name) { mutableStateOf(channel.name) }
    var showWriters by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var keyCopied by remember { mutableStateOf(false) }

    val access = if (channel.index == 0 || channel.name.equals("Public", ignoreCase = true) || channel.name.startsWith("#")) {
        ChannelAccess.PUBLIC
    } else {
        ChannelAccess.PRIVATE
    }
    val displayTitle = channel.name.ifBlank { "Канал ${channel.index}" }
    val writers = remember(messages) {
        messages.mapNotNull { it.senderName?.ifBlank { null } }.distinct()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
    ) {
        OmmeshScreenHead(title = "Канал", onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Centered 68dp Hero (matches .hero in ChannelView.tsx)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OmmeshAvatar(name = displayTitle, size = 68.dp, channel = access)
                Text(
                    text = displayTitle,
                    color = c.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("channel", displayTitle))
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
                Text(
                    text = "Канал ${channel.index} в радио",
                    color = c.textMuted,
                    fontSize = 12.5.sp
                )
            }

            // Notifications switch
            OmmeshGroup {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { onToggleMute() }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OmmeshIcon(if (muted) OmmeshIcons.BellOff else OmmeshIcons.Bell, tint = c.textMuted, size = 18.dp)
                        Text("Уведомления канала", color = c.text, fontSize = 13.5.sp)
                    }
                    OmmeshSwitch(checked = !muted, onCheckedChange = { onToggleMute() })
                }
            }

            // Writers list with overlapping 22dp mini-avatars (matches ChannelView.tsx:62-79)
            if (writers.isNotEmpty()) {
                OmmeshGroup {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { showWriters = !showWriters }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Кто писал", color = c.text, fontSize = 13.5.sp)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row {
                                writers.take(3).forEachIndexed { idx, w ->
                                    Box(modifier = Modifier.offset(x = (-idx * 5).dp)) {
                                        OmmeshAvatar(name = w, size = 22.dp)
                                    }
                                }
                            }
                            Text("${writers.size}", color = c.textMuted, fontSize = 13.5.sp)
                            OmmeshIcon(
                                if (showWriters) OmmeshIcons.ChevronDown else OmmeshIcons.ChevronRight,
                                tint = c.textFaint,
                                size = 14.dp
                            )
                        }
                    }
                    if (showWriters) {
                        writers.forEach { w ->
                            OmmeshRowDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OmmeshAvatar(name = w, size = 28.dp)
                                Text(w, color = c.text, fontSize = 13.5.sp)
                            }
                        }
                    }
                }
            }

            // Editable channel name
            OmmeshGroup(title = "НАЗВАНИЕ") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val canSave = nameDraft.trim().isNotEmpty() && nameDraft.trim() != channel.name
                    OmmeshTextInput(
                        value = nameDraft,
                        onValueChange = { if (it.toByteArray(Charsets.UTF_8).size <= 31) nameDraft = it },
                        placeholder = "Название канала",
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (canSave) {
                        OmmeshButton(
                            onClick = { onRenameChannel(channel.index, nameDraft.trim(), channel.secret) },
                            variant = OmmeshButtonVariant.PRIMARY,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Сохранить название", color = c.accentContrast, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            // Channel secret key (copyable)
            OmmeshGroup(
                title = "КЛЮЧ",
                note = "Канал читает каждый, у кого есть этот ключ. Отправьте его тем, кого хотите позвать."
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("channel-key", channel.secret))
                            keyCopied = true
                        }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = if (keyCopied) "Ключ скопирован · ${channel.secret}" else channel.secret,
                        color = if (keyCopied) c.success else c.text,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    OmmeshIcon(OmmeshIcons.Copy, tint = c.textFaint, size = 15.dp)
                }
            }

            if (channel.index == 0) {
                Text(
                    text = "Первый канал остаётся в радио.",
                    color = c.textFaint,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 24.dp)
                )
            } else {
                OmmeshGroup {
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Trash,
                        label = "Удалить канал",
                        danger = true,
                        showChevron = false,
                        onClick = { confirmRemove = true }
                    )
                }
            }
        }
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            containerColor = c.elevated,
            titleContentColor = c.text,
            textContentColor = c.textMuted,
            title = { Text("Удалить $displayTitle?", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    text = "Радио перестанет его слушать. Сообщения останутся на этом устройстве.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                OmmeshButton(
                    onClick = {
                        confirmRemove = false
                        onRemoveChannel(channel.index)
                    },
                    variant = OmmeshButtonVariant.DANGER
                ) {
                    Text("Удалить", color = c.danger, fontSize = 13.sp)
                }
            },
            dismissButton = {
                OmmeshButton(onClick = { confirmRemove = false }) {
                    Text("Отмена", color = c.text, fontSize = 13.sp)
                }
            }
        )
    }
}
