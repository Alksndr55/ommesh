package dev.cm4ker.meshnet.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ChatListItem(
    val conversationId: String,
    val title: String,
    val isChannel: Boolean,
    val preview: String,
    val lastTimestamp: Long,
    val unread: Int
)

@Composable
fun ChatsScreen(
    snapshot: SessionSnapshot,
    onOpenConversation: (String) -> Unit
) {
    val c = LocalOmmeshColors.current
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    val items = remember(snapshot) {
        val list = mutableListOf<ChatListItem>()
        val included = mutableSetOf<String>()
        for (ch in snapshot.channels) {
            included.add(ch.conversationId)
            val msgs = snapshot.messages[ch.conversationId].orEmpty()
            val last = msgs.lastOrNull()
            val preview = when {
                last == null -> "Нет сообщений"
                last.senderName != null -> "${last.senderName}: ${last.text}"
                else -> last.text
            }
            list.add(
                ChatListItem(
                    conversationId = ch.conversationId,
                    title = ch.name.ifBlank { "Канал ${ch.index}" },
                    isChannel = true,
                    preview = preview,
                    lastTimestamp = last?.timestamp ?: 0L,
                    unread = snapshot.unread[ch.conversationId] ?: 0
                )
            )
        }
        for (contact in snapshot.contacts) {
            val msgs = snapshot.messages[contact.conversationId].orEmpty()
            if (msgs.isEmpty() && contact.type != 1) continue
            included.add(contact.conversationId)
            val last = msgs.lastOrNull()
            list.add(
                ChatListItem(
                    conversationId = contact.conversationId,
                    title = contact.name.ifBlank { contact.publicKey.take(8) },
                    isChannel = false,
                    preview = last?.text ?: "Нажмите, чтобы написать",
                    lastTimestamp = last?.timestamp ?: contact.lastAdvert,
                    unread = snapshot.unread[contact.conversationId] ?: 0
                )
            )
        }
        // Include any unknown-sender prefix conversations (`p:<hex>`) so unread badges are never orphaned.
        for ((convId, msgs) in snapshot.messages) {
            if (convId in included || msgs.isEmpty()) continue
            val last = msgs.last()
            val label = convId.removePrefix("p:").removePrefix("c:").take(12).uppercase()
            list.add(
                ChatListItem(
                    conversationId = convId,
                    title = last.senderName?.ifBlank { label } ?: label,
                    isChannel = false,
                    preview = last.text,
                    lastTimestamp = last.timestamp,
                    unread = snapshot.unread[convId] ?: 0
                )
            )
        }
        list.sortedWith(
            compareByDescending<ChatListItem> { it.unread > 0 }
                .thenByDescending { it.lastTimestamp }
                .thenBy { it.title.lowercase() }
        )
    }

    if (items.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(c.bg),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Пока нет чатов и каналов",
                color = c.textMuted,
                fontSize = 15.sp
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
    ) {
        items(items, key = { it.conversationId }) { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenConversation(item.conversationId) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(if (item.isChannel) c.accent.copy(alpha = 0.18f) else c.chrome),
                    contentAlignment = Alignment.Center
                ) {
                    if (item.isChannel) {
                        Icon(
                            imageVector = Icons.Rounded.Tag,
                            contentDescription = null,
                            tint = c.accent,
                            modifier = Modifier.size(22.dp)
                        )
                    } else {
                        Text(
                            text = item.title.take(1).uppercase(),
                            color = c.text,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.title,
                            color = c.text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (item.lastTimestamp > 0) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = timeFmt.format(Date(item.lastTimestamp * 1000L)),
                                color = c.textFaint,
                                fontSize = 12.sp
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 3.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.preview,
                            color = c.textMuted,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (item.unread > 0) {
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(c.accent)
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = item.unread.toString(),
                                    color = c.accentContrast,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
            HorizontalDivider(
                color = c.border,
                thickness = 0.5.dp,
                modifier = Modifier.padding(start = 72.dp)
            )
        }
    }
}
