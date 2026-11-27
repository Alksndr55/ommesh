package dev.cm4ker.meshnet.app.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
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
            conversationId.startsWith("p:") -> {
                val prefix = conversationId.removePrefix("p:").uppercase()
                prefix to "Неизвестный узел"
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
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(messages, key = { it.id }) { msg ->
                MessageBubble(
                    msg = msg,
                    showSender = conversationId.startsWith("ch:") && msg.direction == MessageDirection.IN,
                    timeStr = if (msg.timestamp > 0) timeFmt.format(Date(msg.timestamp * 1000L)) else ""
                )
            }
        }

        // Ommesh Composer (matches apps/web/src/styles/composer.css: transparent outlined .compose-box on --bg)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.bg)
                .navigationBarsPadding()
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            Surface(
                color = Color.Transparent,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, if (draft.isNotEmpty()) c.textFaint else c.borderStrong),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(3.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (draft.isEmpty()) {
                            Text(
                                text = "Сообщение…",
                                color = c.textFaint,
                                fontSize = 15.sp,
                                lineHeight = 20.sp
                            )
                        }
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            textStyle = TextStyle(
                                color = c.text,
                                fontSize = 15.sp,
                                lineHeight = 20.sp
                            ),
                            cursorBrush = SolidColor(c.accent),
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(Modifier.width(4.dp))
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
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(if (canSend) c.accent else Color.Transparent)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Отправить",
                            tint = if (canSend) c.accentContrast else c.textFaint,
                            modifier = Modifier.size(18.dp)
                        )
                    }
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
    val isFailed = isOut && msg.status == MessageStatus.FAILED
    // Matches apps/web/src/styles/messages.css (.bubble: 16px radius, 7px 11px 5px padding, 14px text)
    val shape = RoundedCornerShape(16.dp)
    val bubbleBg = when {
        isFailed -> c.danger.copy(alpha = 0.16f)
        isOut -> c.bubbleOut
        else -> c.bubbleIn
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isOut) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = bubbleBg,
            shape = shape,
            modifier = Modifier.widthIn(min = 68.dp, max = 300.dp)
        ) {
            Column {
                Column(modifier = Modifier.padding(start = 11.dp, end = 11.dp, top = 7.dp, bottom = 5.dp)) {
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
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    )
                    Row(
                        modifier = Modifier
                            .align(Alignment.End)
                            .padding(top = 3.dp),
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
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
                // Matches .msg-strip in messages.css for failed messages
                if (isFailed && !msg.error.isNullOrBlank()) {
                    HorizontalDivider(
                        color = c.danger.copy(alpha = 0.45f),
                        thickness = 1.dp
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = c.danger,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = msg.error,
                            color = c.danger,
                            fontSize = 11.sp,
                            lineHeight = 14.sp
                        )
                    }
                }
            }
        }
    }
}
