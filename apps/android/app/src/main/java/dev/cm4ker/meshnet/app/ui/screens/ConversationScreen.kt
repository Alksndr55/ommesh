package dev.cm4ker.meshnet.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.MessageDirection
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.model.MessageStatus
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ConversationScreen(
    conversationId: String,
    snapshot: SessionSnapshot,
    onBack: () -> Unit,
    onSend: (String) -> Unit
) {
    val c = LocalOmmeshColors.current
    val messages = snapshot.messages[conversationId].orEmpty()
    val listState = rememberLazyListState()
    var draft by remember { mutableStateOf("") }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    val (title, subtitle) = remember(conversationId, snapshot) {
        when {
            conversationId.startsWith("ch:") -> {
                val idx = conversationId.removePrefix("ch:").toIntOrNull() ?: 0
                val ch = snapshot.channels.find { it.index == idx }
                (ch?.name?.ifBlank { "Канал $idx" } ?: "Канал $idx") to "Канал #$idx"
            }
            conversationId.startsWith("c:") -> {
                val key = conversationId.removePrefix("c:")
                val contact = snapshot.contacts.find { it.publicKey.equals(key, ignoreCase = true) }
                (contact?.name?.ifBlank { key.take(8) } ?: key.take(8)) to
                    (contact?.typeLabel ?: "Личный чат")
            }
            else -> conversationId to ""
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
            .imePadding()
    ) {
        // Top Bar
        Surface(
            color = c.panel,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Назад",
                        tint = c.text
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = c.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            color = c.textFaint,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = c.border, thickness = 0.5.dp)

        // Messages
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(messages, key = { it.id }) { msg ->
                MessageBubble(
                    msg = msg,
                    showSender = conversationId.startsWith("ch:") && msg.direction == MessageDirection.IN,
                    timeStr = if (msg.timestamp > 0) timeFmt.format(Date(msg.timestamp * 1000L)) else ""
                )
            }
        }

        // Composer
        HorizontalDivider(color = c.border, thickness = 0.5.dp)
        Surface(
            color = c.panel,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("Сообщение…", color = c.textFaint) },
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(22.dp)),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = c.bg,
                        unfocusedContainerColor = c.bg,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedTextColor = c.text,
                        unfocusedTextColor = c.text
                    ),
                    maxLines = 4
                )
                Spacer(Modifier.width(8.dp))
                val canSend = draft.isNotBlank()
                IconButton(
                    onClick = {
                        val text = draft.trim()
                        if (text.isNotEmpty()) {
                            onSend(text)
                            draft = ""
                        }
                    },
                    enabled = canSend,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(if (canSend) c.accent else c.chrome)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Отправить",
                        tint = if (canSend) c.accentContrast else c.textFaint,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(
    msg: MessageRecord,
    showSender: Boolean,
    timeStr: String
) {
    val c = LocalOmmeshColors.current
    val isOut = msg.direction == MessageDirection.OUT
    val shape = RoundedCornerShape(
        topStart = 16.dp,
        topEnd = 16.dp,
        bottomStart = if (isOut) 16.dp else 4.dp,
        bottomEnd = if (isOut) 4.dp else 16.dp
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isOut) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = if (isOut) c.bubbleOut else c.bubbleIn,
            shape = shape,
            modifier = Modifier.widthIn(min = 72.dp, max = 300.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (showSender && !msg.senderName.isNullOrBlank()) {
                    Text(
                        text = msg.senderName,
                        color = c.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(bottom = 2.dp)
                    )
                }
                Text(
                    text = msg.text,
                    color = c.text,
                    fontSize = 15.sp,
                    lineHeight = 20.sp
                )
                Row(
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (!isOut && msg.snr != null) {
                        val hopsPart = msg.hops?.let { if (it == 0) "direct" else "${it}h" }
                        val meta = listOfNotNull(
                            String.format(Locale.US, "%.1f dB", msg.snr),
                            hopsPart
                        ).joinToString(" • ")
                        Text(
                            text = meta,
                            color = c.textFaint,
                            fontSize = 10.sp
                        )
                    }
                    if (isOut && msg.roundTripMs != null) {
                        Text(
                            text = "${msg.roundTripMs} ms",
                            color = c.success,
                            fontSize = 10.sp
                        )
                    }
                    if (timeStr.isNotEmpty()) {
                        Text(
                            text = timeStr,
                            color = c.textFaint,
                            fontSize = 10.sp
                        )
                    }
                    if (isOut) {
                        val (icon, tint) = when (msg.status) {
                            MessageStatus.SENDING -> Icons.Rounded.Schedule to c.textFaint
                            MessageStatus.SENT -> Icons.Rounded.Check to c.textMuted
                            MessageStatus.DELIVERED -> Icons.Rounded.DoneAll to c.success
                            MessageStatus.FAILED -> Icons.Rounded.ErrorOutline to c.danger
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }
}
