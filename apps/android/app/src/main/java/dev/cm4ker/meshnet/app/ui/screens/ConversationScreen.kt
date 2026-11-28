package dev.cm4ker.meshnet.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.R
import dev.cm4ker.meshnet.app.model.MessageDirection
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.model.MessageStatus
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.ui.components.ChannelAccess
import dev.cm4ker.meshnet.app.ui.components.OmmeshAvatar
import dev.cm4ker.meshnet.app.ui.components.OmmeshBadge
import dev.cm4ker.meshnet.app.ui.components.OmmeshGroup
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIconButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcons
import dev.cm4ker.meshnet.app.ui.components.OmmeshLinkRow
import dev.cm4ker.meshnet.app.ui.components.OmmeshRowDivider
import dev.cm4ker.meshnet.app.ui.components.OmmeshScreenHead
import dev.cm4ker.meshnet.app.ui.components.OmmeshSearchField
import dev.cm4ker.meshnet.app.ui.components.formatDayLabel
import dev.cm4ker.meshnet.app.ui.components.pluralRu
import dev.cm4ker.meshnet.app.ui.components.routeLabelRu
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import dev.cm4ker.meshnet.app.ui.theme.senderNameColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private const val MAX_LORA_BYTES = 150
private val URL_REGEX = Regex("https?://\\S+")
private val COORD_REGEX = Regex("(~?)\\s*(-?\\d{1,2}\\.\\d{2,6})\\s*,\\s*(-?\\d{1,3}\\.\\d{2,6})")
private val QUICK_REACTIONS = listOf("👍", "❤️", "🔥", "😂", "😮", "😢")

private val EXACT_LOOKALIKES = mapOf(
    'а' to 'a', 'е' to 'e', 'о' to 'o', 'р' to 'p', 'с' to 'c', 'х' to 'x', 'і' to 'i',
    'А' to 'A', 'В' to 'B', 'Е' to 'E', 'К' to 'K', 'М' to 'M', 'Н' to 'H',
    'О' to 'O', 'Р' to 'P', 'С' to 'C', 'Т' to 'T', 'Х' to 'X', 'І' to 'I'
)
private val PRESERVE_TOKENS = Regex("(@\\[[^\\]\\n]{1,32}\\]|\\$\\$(?!\\$)[\\s\\S]+?\\$\\$)")

/**
 * Exact `packLookalikes()` from `apps/web/src/lib/lookalikes.ts`:
 * replaces Cyrillic visual twins with 1-byte Latin twins outside `@[mentions]` and `$$formulas$$`.
 */
fun packLookalikes(text: String): String {
    val out = StringBuilder(text.length)
    var last = 0
    for (m in PRESERVE_TOKENS.findAll(text)) {
        for (i in last until m.range.first) {
            val ch = text[i]
            out.append(EXACT_LOOKALIKES[ch] ?: ch)
        }
        out.append(m.value)
        last = m.range.last + 1
    }
    for (i in last until text.length) {
        val ch = text[i]
        out.append(EXACT_LOOKALIKES[ch] ?: ch)
    }
    return out.toString()
}

private data class ParsedReply(
    val mention: String?,
    val quote: String?,
    val body: String
)

private val REPLY_MENTION_QUOTE = Regex("^@\\[([^\\]\\n]{1,32})\\]\\s*>([^\\n]+)\\n([\\s\\S]*)$")
private val REPLY_QUOTE_ONLY = Regex("^>([^\\n]+)\\n([\\s\\S]*)$")
private val REPLY_MENTION_ONLY = Regex("^@\\[([^\\]\\n]{1,32})\\]\\s+([\\s\\S]+)$")

private fun parseReplyHead(text: String): ParsedReply? {
    REPLY_MENTION_QUOTE.matchEntire(text)?.let { m ->
        return ParsedReply(mention = m.groupValues[1], quote = m.groupValues[2].trim(), body = m.groupValues[3])
    }
    REPLY_QUOTE_ONLY.matchEntire(text)?.let { m ->
        return ParsedReply(mention = null, quote = m.groupValues[1].trim(), body = m.groupValues[2])
    }
    REPLY_MENTION_ONLY.matchEntire(text)?.let { m ->
        return ParsedReply(mention = m.groupValues[1], quote = null, body = m.groupValues[2])
    }
    return null
}

/**
 * Cuts a quoted line at ~24 chars on a word boundary + "..." matching `quoteOf()` in `composer.ts`.
 */
private fun buildQuoteSnippet(text: String): String {
    val clean = text.replace(Regex("^@\\[[^\\]\\n]{1,32}\\]\\s*(?:>[^\\n]+\\n)?"), "")
        .replace(Regex("^>[^\\n]+\\n"), "")
        .replace('\n', ' ')
        .trim()
    if (clean.length <= 24) return clean
    val cut = clean.take(24)
    val space = cut.lastIndexOf(' ')
    val base = if (space >= 10) cut.substring(0, space) else cut
    return base.trimEnd(' ', '.', ',', ';', ':', '!', '?', '-') + "..."
}

private data class ParsedPlace(
    val approx: Boolean,
    val lat: Double,
    val lon: Double,
    val caption: String
)

private fun parsePlaceCoords(text: String): ParsedPlace? {
    val m = COORD_REGEX.find(text) ?: return null
    val lat = m.groupValues[2].toDoubleOrNull() ?: return null
    val lon = m.groupValues[3].toDoubleOrNull() ?: return null
    if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
    val caption = text.removeRange(m.range).trim().trimStart('-', '·', ':', '\n').trim()
    return ParsedPlace(approx = m.groupValues[1] == "~", lat = lat, lon = lon, caption = caption)
}

private fun isSoloEmoji(text: String): Boolean {
    val s = text.trim()
    if (s.isEmpty() || s.length > 10 || s.any { it.isLetterOrDigit() || it.isWhitespace() }) return false
    val firstCp = s.codePointAt(0)
    return firstCp >= 0x2000
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationScreen(
    conversationId: String,
    snapshot: SessionSnapshot,
    backdropEnabled: Boolean,
    largeEmoji: Boolean = true,
    homoglyphsEnabled: Boolean = true,
    initialDraft: String = "",
    onDraftChange: (String) -> Unit = {},
    onOpenChannelInfo: ((Int) -> Unit)? = null,
    onOpenContactProfile: ((String) -> Unit)? = null,
    onBack: () -> Unit,
    onSend: (String) -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val messages = snapshot.messages[conversationId].orEmpty()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var draft by remember(conversationId) { mutableStateOf(initialDraft) }
    var searching by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var inspectedMsg by remember { mutableStateOf<MessageRecord?>(null) }
    var longPressMsg by remember { mutableStateOf<MessageRecord?>(null) }
    var replyTarget by remember(conversationId) { mutableStateOf<MessageRecord?>(null) }
    var flashMsgId by remember { mutableStateOf<String?>(null) }
    var toastMsg by remember { mutableStateOf<String?>(null) }
    var inspectedPlace by remember { mutableStateOf<ParsedPlace?>(null) }
    var headerInfoSheetOpen by remember { mutableStateOf(false) }
    var reactionsByMsg by remember(conversationId) { mutableStateOf<Map<String, Map<String, Int>>>(emptyMap()) }
    var attachSheetOpen by remember { mutableStateOf(false) }
    var locationSheetOpen by remember { mutableStateOf(false) }
    var matchCursor by remember { mutableIntStateOf(0) }
    val initialUnread = remember(conversationId) { snapshot.unread[conversationId] ?: 0 }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    LaunchedEffect(flashMsgId) {
        if (flashMsgId != null) {
            delay(1_800)
            flashMsgId = null
        }
    }
    LaunchedEffect(toastMsg) {
        if (toastMsg != null) {
            delay(2_000)
            toastMsg = null
        }
    }

    val isChannel = conversationId.startsWith("ch:")

    val headerInfo = remember(conversationId, snapshot) {
        when {
            conversationId.startsWith("ch:") -> {
                val idx = conversationId.removePrefix("ch:").toIntOrNull() ?: 0
                val ch = snapshot.channels.find { it.index == idx }
                val name = ch?.name?.ifBlank { "Канал $idx" } ?: "Канал $idx"
                val access = if (idx == 0 || name.equals("Public", ignoreCase = true) || name.startsWith("#")) {
                    ChannelAccess.PUBLIC
                } else {
                    ChannelAccess.PRIVATE
                }
                Triple(name, null as String?, Pair(0, access))
            }
            conversationId.startsWith("c:") -> {
                val key = conversationId.removePrefix("c:")
                val contact = snapshot.contacts.find { it.publicKey.equals(key, ignoreCase = true) }
                val name = contact?.name?.ifBlank { key.take(8) } ?: key.take(8)
                val route = (contact?.let { routeLabelRu(it.outPathLen) } ?: "маршрут неизвестен") + " ›"
                Triple(name, route, Pair(contact?.type ?: 1, null))
            }
            conversationId.startsWith("p:") -> {
                val prefix = conversationId.removePrefix("p:").uppercase()
                Triple(prefix, "Неизвестный узел", Pair(1, null))
            }
            else -> Triple(conversationId, null, Pair(1, null))
        }
    }
    val (title, subtitle, avatarMeta) = headerInfo
    val (nodeType, channelAccess) = avatarMeta

    val qLower = searchQuery.trim().lowercase()
    val matchIndices = remember(messages, searching, qLower) {
        if (!searching || qLower.isEmpty()) emptyList()
        else messages.mapIndexedNotNull { idx, m ->
            if (m.text.lowercase().contains(qLower) || (m.senderName?.lowercase()?.contains(qLower) == true)) idx else null
        }
    }
    LaunchedEffect(matchIndices.size, qLower) {
        if (matchIndices.isNotEmpty()) {
            matchCursor = matchIndices.lastIndex
            listState.animateScrollToItem(matchIndices[matchCursor])
        } else {
            matchCursor = 0
        }
    }
    val visibleMessages = messages

    LaunchedEffect(visibleMessages.size) {
        if (visibleMessages.isNotEmpty() && !searching) {
            listState.scrollToItem(visibleMessages.lastIndex)
        }
    }

    val showJumpButton by remember {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            visibleMessages.isNotEmpty() && lastVisible < visibleMessages.lastIndex - 1
        }
    }
    val unreadBelow by remember(visibleMessages.size, initialUnread) {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: visibleMessages.lastIndex
            val hiddenBelow = (visibleMessages.lastIndex - lastVisible).coerceAtLeast(0)
            if (initialUnread > 0) minOf(initialUnread, hiddenBelow) else 0
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
            .imePadding()
    ) {
        // Exact `.screen-head` (solid --bg over chat backdrop)
        if (searching) {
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
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OmmeshSearchField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = "Поиск в чате",
                        trailingNote = if (qLower.isNotEmpty()) {
                            if (matchIndices.isEmpty()) "0" else "${matchCursor + 1}/${matchIndices.size}"
                        } else null,
                        modifier = Modifier.weight(1f)
                    )
                    if (matchIndices.size > 1) {
                        OmmeshIconButton(
                            onClick = {
                                matchCursor = if (matchCursor > 0) matchCursor - 1 else matchIndices.lastIndex
                                scope.launch { listState.animateScrollToItem(matchIndices[matchCursor]) }
                            },
                            size = 32.dp
                        ) {
                            Text("▲", color = c.textMuted, fontSize = 11.sp)
                        }
                        OmmeshIconButton(
                            onClick = {
                                matchCursor = if (matchCursor < matchIndices.lastIndex) matchCursor + 1 else 0
                                scope.launch { listState.animateScrollToItem(matchIndices[matchCursor]) }
                            },
                            size = 32.dp
                        ) {
                            Text("▼", color = c.textMuted, fontSize = 11.sp)
                        }
                    }
                    Text(
                        text = "Отмена",
                        color = c.accent,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable {
                                searching = false
                                searchQuery = ""
                            }
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                    )
                }
                HorizontalDivider(color = c.border, thickness = 1.dp)
            }
        } else {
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
                    OmmeshIconButton(onClick = onBack) {
                        OmmeshIcon(OmmeshIcons.Back, tint = c.textMuted, size = 20.dp)
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                val chIdx = if (conversationId.startsWith("ch:")) {
                                    conversationId.removePrefix("ch:").toIntOrNull()
                                } else null
                                val contactKey = if (conversationId.startsWith("c:")) {
                                    conversationId.removePrefix("c:")
                                } else null
                                when {
                                    chIdx != null && onOpenChannelInfo != null -> onOpenChannelInfo(chIdx)
                                    contactKey != null && onOpenContactProfile != null -> onOpenContactProfile(contactKey)
                                    else -> headerInfoSheetOpen = true
                                }
                            }
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OmmeshAvatar(
                            name = title,
                            size = 32.dp,
                            nodeType = nodeType,
                            channel = channelAccess
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                color = c.text,
                                fontSize = 14.5.sp,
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
                    }
                    OmmeshIconButton(onClick = { searching = true }) {
                        OmmeshIcon(OmmeshIcons.Search, tint = c.textMuted, size = 18.dp)
                    }
                }
                HorizontalDivider(color = c.border, thickness = 1.dp)
            }
        }

        // Chat body with seamless tiled doodles backdrop
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (backdropEnabled) {
                TiledChatBackdrop(isDark = c.isDark)
            }

            if (visibleMessages.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        color = c.panel.copy(alpha = 0.9f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = if (searching) "Совпадений не найдено" else "Пока тихо.",
                            color = c.textMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    itemsIndexed(visibleMessages, key = { _, m -> m.id }) { index, msg ->
                        val prev = visibleMessages.getOrNull(index - 1)
                        val next = visibleMessages.getOrNull(index + 1)

                        val showDay = msg.timestamp > 0 && (prev == null || !sameDay(prev.timestamp, msg.timestamp))
                        val isIn = msg.direction == MessageDirection.IN
                        val samePrevSender = prev != null &&
                            prev.direction == msg.direction &&
                            prev.senderName == msg.senderName &&
                            !showDay
                        val sameNextSender = next != null &&
                            next.direction == msg.direction &&
                            next.senderName == msg.senderName &&
                            sameDay(msg.timestamp, next.timestamp)

                        val isLead = !samePrevSender && index > 0 && !showDay
                        val showSenderHeader = isChannel && isIn && !samePrevSender && !msg.senderName.isNullOrBlank()
                        val showChannelAvatar = isChannel && isIn && !sameNextSender

                        if (showDay) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(c.panel)
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = formatDayLabel(msg.timestamp),
                                        color = c.textMuted,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }

                        val firstUnreadIndex = if (initialUnread in 1..visibleMessages.size) {
                            visibleMessages.size - initialUnread
                        } else -1
                        if (index == firstUnreadIndex && !searching) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp)
                                    .background(c.accentSubtle)
                                    .padding(vertical = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = pluralRu(initialUnread, "новое сообщение", "новых сообщения", "новых сообщений"),
                                    color = c.accent,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        val isSearchMatch = searching && qLower.isNotEmpty() && index in matchIndices
                        val isActiveMatch = (isSearchMatch && matchIndices.getOrNull(matchCursor) == index) || flashMsgId == msg.id

                        MessageRow(
                            msg = msg,
                            isChannel = isChannel,
                            isLead = isLead,
                            showSender = showSenderHeader,
                            showAvatar = showChannelAvatar,
                            largeEmoji = largeEmoji,
                            selfName = snapshot.selfInfo?.name,
                            timeStr = if (msg.timestamp > 0) timeFmt.format(Date(msg.timestamp * 1000L)) else "",
                            reactions = reactionsByMsg[msg.id].orEmpty(),
                            selfLat = snapshot.selfInfo?.lat,
                            selfLon = snapshot.selfInfo?.lon,
                            highlightMatch = isActiveMatch,
                            onToggleReaction = { emoji ->
                                val cur = reactionsByMsg[msg.id].orEmpty().toMutableMap()
                                val next = (cur[emoji] ?: 0)
                                if (next > 0) cur.remove(emoji) else cur[emoji] = 1
                                reactionsByMsg = reactionsByMsg + (msg.id to cur)
                            },
                            onReply = { replyTarget = msg },
                            onJumpToQuote = { mention, quote ->
                                val qPrefix = quote?.removeSuffix("...")?.trim().orEmpty()
                                val targetIdx = visibleMessages.indexOfLast { candidate ->
                                    candidate.id != msg.id &&
                                        (mention == null || candidate.senderName.equals(mention, ignoreCase = true) || (!isChannel && candidate.direction == MessageDirection.IN)) &&
                                        (qPrefix.isEmpty() || candidate.text.contains(qPrefix, ignoreCase = true))
                                }
                                if (targetIdx >= 0) {
                                    flashMsgId = visibleMessages[targetIdx].id
                                    scope.launch { listState.animateScrollToItem(targetIdx) }
                                }
                            },
                            onOpenPlace = { inspectedPlace = it },
                            onClick = { inspectedMsg = msg },
                            onLongClick = { longPressMsg = msg }
                        )
                    }
                }
            }

            // `.chat-jump` floating scroll-to-bottom button with optional unread badge
            if (showJumpButton) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 12.dp, bottom = 14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .shadow(4.dp, CircleShape)
                            .clip(CircleShape)
                            .background(c.elevated)
                            .border(1.dp, c.borderStrong, CircleShape)
                            .clickable {
                                scope.launch {
                                    if (visibleMessages.isNotEmpty()) {
                                        listState.animateScrollToItem(visibleMessages.lastIndex)
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        OmmeshIcon(OmmeshIcons.ChevronDown, tint = c.textMuted, size = 18.dp)
                    }
                    if (unreadBelow > 0) {
                        OmmeshBadge(
                            count = unreadBelow,
                            compact = true,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 4.dp, y = (-6).dp)
                        )
                    }
                }
            }

            // Floating toast feedback (e.g. "Скопировано")
            androidx.compose.animation.AnimatedVisibility(
                visible = toastMsg != null,
                enter = fadeIn(tween(150)),
                exit = fadeOut(tween(200)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp)
            ) {
                Surface(
                    color = c.elevated.copy(alpha = 0.96f),
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, c.borderStrong),
                    shadowElevation = 4.dp
                ) {
                    Text(
                        text = toastMsg.orEmpty(),
                        color = c.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
        }

        // Exact Ommesh Composer (`.compose` / `.compose-box` + `.compose-reply` from composer.css)
        val replyPrefix = remember(replyTarget, isChannel, title) {
            val rt = replyTarget ?: return@remember ""
            val who = rt.senderName?.ifBlank { null }
                ?: if (rt.direction == MessageDirection.OUT) snapshot.selfInfo?.name else title
            val snippet = buildQuoteSnippet(rt.text)
            if (isChannel && !who.isNullOrBlank()) {
                "@[$who] >$snippet\n"
            } else {
                ">$snippet\n"
            }
        }
        val wireText = remember(replyPrefix, draft, homoglyphsEnabled) {
            val raw = replyPrefix + draft
            if (homoglyphsEnabled) packLookalikes(raw) else raw
        }
        val byteLen = remember(wireText) { wireText.toByteArray(Charsets.UTF_8).size }
        val overLimit = byteLen > MAX_LORA_BYTES
        val nearLimit = byteLen > MAX_LORA_BYTES - 20

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.bg)
                .navigationBarsPadding()
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Reply Banner above Composer (`.compose-reply`)
                val rt = replyTarget
                if (rt != null) {
                    val replyAuthor = rt.senderName?.ifBlank { null }
                        ?: if (rt.direction == MessageDirection.OUT) (snapshot.selfInfo?.name ?: "Вы") else title
                    val replySnippet = remember(rt.text) { buildQuoteSnippet(rt.text) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp, end = 4.dp, bottom = 6.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(c.panel)
                            .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .height(30.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(c.accent)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Ответ · $replyAuthor",
                                color = c.accent,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = replySnippet,
                                color = c.textMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OmmeshIconButton(onClick = { replyTarget = null }, size = 28.dp) {
                            OmmeshIcon(OmmeshIcons.Close, tint = c.textFaint, size = 14.dp)
                        }
                    }
                }

                if (draft.isNotEmpty() || replyTarget != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 10.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(c.bg)
                                .border(
                                    1.dp,
                                    when {
                                        overLimit -> c.danger.copy(alpha = 0.5f)
                                        nearLimit -> c.warning.copy(alpha = 0.5f)
                                        else -> c.border
                                    },
                                    RoundedCornerShape(4.dp)
                                )
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "$byteLen / $MAX_LORA_BYTES Б",
                                color = when {
                                    overLimit -> c.danger
                                    nearLimit -> c.warning
                                    else -> c.textMuted
                                },
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .border(
                            1.dp,
                            if (draft.isNotEmpty()) c.textFaint else c.borderStrong,
                            RoundedCornerShape(16.dp)
                        )
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(3.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 36.dp)
                                    .padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (draft.isEmpty()) {
                                    Text(
                                        text = "",
                                        color = c.textFaint,
                                        fontSize = 15.sp,
                                        lineHeight = 20.sp
                                    )
                                }
                                BasicTextField(
                                    value = draft,
                                    onValueChange = {
                                        draft = it
                                        onDraftChange(it)
                                    },
                                    textStyle = TextStyle(
                                        color = c.text,
                                        fontSize = 15.sp,
                                        lineHeight = 21.sp
                                    ),
                                    cursorBrush = SolidColor(c.accent),
                                    maxLines = 5,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            if (draft.isBlank()) {
                                // Exact idle composer icons from ref_04_conversation.png (Attach + Location)
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .clickable { attachSheetOpen = true },
                                    contentAlignment = Alignment.Center
                                ) {
                                    OmmeshIcon(OmmeshIcons.Attach, tint = c.textMuted, size = 18.dp)
                                }
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .clickable { locationSheetOpen = true },
                                    contentAlignment = Alignment.Center
                                ) {
                                    OmmeshIcon(OmmeshIcons.Location, tint = c.textMuted, size = 18.dp)
                                }
                            } else {
                                val canSend = !overLimit
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(if (canSend) c.accent else Color.Transparent)
                                        .clickable(enabled = canSend) {
                                            val text = draft.trim()
                                            if (text.isNotEmpty()) {
                                                val full = replyPrefix + text
                                                val payload = if (homoglyphsEnabled) packLookalikes(full) else full
                                                onSend(payload)
                                                draft = ""
                                                replyTarget = null
                                                onDraftChange("")
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    OmmeshIcon(
                                        OmmeshIcons.Send,
                                        tint = if (canSend) c.accentContrast else c.danger,
                                        size = 16.dp
                                    )
                                }
                            }
                        }

                        // Byte meter along bottom edge (`.compose-meter`)
                        if (draft.isNotEmpty()) {
                            val fraction = (byteLen.toFloat() / MAX_LORA_BYTES).coerceIn(0.02f, 1f)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp)
                                    .height(2.5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(fraction)
                                        .height(2.5.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(
                                            when {
                                                overLimit -> c.danger
                                                nearLimit -> c.warning
                                                else -> c.accent
                                            }
                                        )
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Telegram-style Long-Press Message Action Sheet
    val lpMsg = longPressMsg
    if (lpMsg != null) {
        val lpAuthor = lpMsg.senderName?.ifBlank { null }
            ?: if (lpMsg.direction == MessageDirection.OUT) (snapshot.selfInfo?.name ?: "Вы") else title
        val lpParsed = remember(lpMsg.text) { parseReplyHead(lpMsg.text) }
        val lpBodyText = lpParsed?.body?.ifBlank { lpMsg.text } ?: lpMsg.text
        val lpSnippet = remember(lpMsg.text) { buildQuoteSnippet(lpMsg.text) }
        val lpFailed = lpMsg.direction == MessageDirection.OUT && lpMsg.status == MessageStatus.FAILED
        ModalBottomSheet(
            onDismissRequest = { longPressMsg = null },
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
                // Quick reaction pill bar (6 reactions, matches web Reactions.tsx)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val curReacts = reactionsByMsg[lpMsg.id].orEmpty()
                    QUICK_REACTIONS.forEach { emoji ->
                        val active = (curReacts[emoji] ?: 0) > 0
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) c.accentSubtle else c.panel)
                                .border(
                                    width = 1.dp,
                                    color = if (active) c.accent else c.border,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable {
                                    val updated = curReacts.toMutableMap()
                                    if (active) updated.remove(emoji) else updated[emoji] = 1
                                    reactionsByMsg = reactionsByMsg + (lpMsg.id to updated)
                                    longPressMsg = null
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = emoji, fontSize = 21.sp)
                        }
                    }
                }

                // Message preview strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(c.panel)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(2.5.dp)
                            .height(30.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(c.accent)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = lpAuthor,
                            color = c.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = lpSnippet,
                            color = c.textMuted,
                            fontSize = 12.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                OmmeshGroup {
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Send,
                        label = "Ответить",
                        showChevron = false,
                        onClick = {
                            replyTarget = lpMsg
                            longPressMsg = null
                        }
                    )
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Copy,
                        label = "Скопировать текст",
                        showChevron = false,
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("message", lpBodyText))
                            toastMsg = "Скопировано"
                            longPressMsg = null
                        }
                    )
                    if (isChannel && !lpMsg.senderName.isNullOrBlank()) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Search,
                            label = "Найти сообщения от ${lpMsg.senderName}",
                            showChevron = false,
                            onClick = {
                                searching = true
                                searchQuery = lpMsg.senderName
                                longPressMsg = null
                            }
                        )
                    }
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Clock,
                        label = "Как прошло сообщение",
                        showChevron = false,
                        onClick = {
                            longPressMsg = null
                            inspectedMsg = lpMsg
                        }
                    )
                    if (lpFailed) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Refresh,
                            label = "Переотправить",
                            showChevron = false,
                            onClick = {
                                onSend(lpMsg.text)
                                longPressMsg = null
                            }
                        )
                    }
                }
            }
        }
    }

    // Message Details Sheet ("Как прошло сообщение")
    val detailMsg = inspectedMsg
    if (detailMsg != null) {
        ModalBottomSheet(
            onDismissRequest = { inspectedMsg = null },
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
                    Text(
                        text = "Как прошло сообщение",
                        color = c.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    OmmeshIconButton(onClick = { inspectedMsg = null }) {
                        OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                    }
                }
                // Quick reaction picker strip (matches web Reactions.tsx)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val curReacts = reactionsByMsg[detailMsg.id].orEmpty()
                    QUICK_REACTIONS.forEach { emoji ->
                        val active = (curReacts[emoji] ?: 0) > 0
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) c.accentSubtle else c.panel)
                                .border(
                                    width = 1.dp,
                                    color = if (active) c.accent else c.border,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable {
                                    val updated = curReacts.toMutableMap()
                                    if (active) updated.remove(emoji) else updated[emoji] = 1
                                    reactionsByMsg = reactionsByMsg + (detailMsg.id to updated)
                                    inspectedMsg = null
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = emoji, fontSize = 20.sp)
                        }
                    }
                }
                OmmeshGroup {
                    if (!detailMsg.senderName.isNullOrBlank()) {
                        OmmeshLinkRow(label = "Отправитель", value = detailMsg.senderName, showChevron = false)
                        OmmeshRowDivider()
                    }
                    if (detailMsg.timestamp > 0) {
                        val fullFmt = SimpleDateFormat("d MMM, HH:mm:ss", Locale.forLanguageTag("ru"))
                        OmmeshLinkRow(
                            label = "Время",
                            value = fullFmt.format(Date(detailMsg.timestamp * 1000L)),
                            showChevron = false
                        )
                    }
                    if (detailMsg.snr != null) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "Сигнал (SNR)",
                            value = String.format(Locale.US, "%.1f дБ", detailMsg.snr),
                            showChevron = false
                        )
                    }
                    if (detailMsg.hops != null) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "Путь",
                            value = if (detailMsg.hops == 0) "напрямую" else "${detailMsg.hops} прыжк.",
                            showChevron = false
                        )
                    }
                    if (detailMsg.roundTripMs != null) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "Подтверждение",
                            value = "${detailMsg.roundTripMs} мс",
                            showChevron = false
                        )
                    }
                    if (!detailMsg.error.isNullOrBlank()) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "Ошибка",
                            value = detailMsg.error,
                            danger = true,
                            showChevron = false
                        )
                    }
                }
                OmmeshGroup {
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Send,
                        label = if (!detailMsg.senderName.isNullOrBlank()) "Ответить ${detailMsg.senderName}" else "Ответить",
                        showChevron = false,
                        onClick = {
                            replyTarget = detailMsg
                            inspectedMsg = null
                        }
                    )
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Copy,
                        label = "Скопировать текст",
                        showChevron = false,
                        onClick = {
                            val parsed = parseReplyHead(detailMsg.text)
                            val copyText = parsed?.body?.ifBlank { detailMsg.text } ?: detailMsg.text
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("message", copyText))
                            toastMsg = "Скопировано"
                            inspectedMsg = null
                        }
                    )
                }
            }
        }
    }

    // Attach Action Sheet
    if (attachSheetOpen) {
        ModalBottomSheet(
            onDismissRequest = { attachSheetOpen = false },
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
                    Text(
                        text = "Вложение",
                        color = c.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    OmmeshIconButton(onClick = { attachSheetOpen = false }) {
                        OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                    }
                }
                OmmeshGroup {
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Location,
                        label = "Местоположение",
                        hint = "Отправить координаты радио в чат",
                        showChevron = false,
                        onClick = {
                            attachSheetOpen = false
                            locationSheetOpen = true
                        }
                    )
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Copy,
                        label = "Вставить из буфера",
                        hint = "Подставить текст из буфера обмена",
                        showChevron = false,
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                            if (clipText.isNotBlank()) {
                                draft = if (draft.isBlank()) clipText else "$draft $clipText"
                            }
                            attachSheetOpen = false
                        }
                    )
                }
                Text(
                    text = "По LoRa передаётся до $MAX_LORA_BYTES байт текста в одном пакете. Изображения и файлы отправляются ссылкой.",
                    color = c.textFaint,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
        }
    }

    // Location Share Sheet
    if (locationSheetOpen) {
        val self = snapshot.selfInfo
        val hasPos = self != null && (self.lat != 0.0 || self.lon != 0.0)
        ModalBottomSheet(
            onDismissRequest = { locationSheetOpen = false },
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
                    Text(
                        text = "Отправить местоположение",
                        color = c.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    OmmeshIconButton(onClick = { locationSheetOpen = false }) {
                        OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                    }
                }
                if (hasPos) {
                    val exactLat = self!!.lat
                    val exactLon = self.lon
                    val approxLat = kotlin.math.round(exactLat * 100.0) / 100.0
                    val approxLon = kotlin.math.round(exactLon * 100.0) / 100.0
                    OmmeshGroup {
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Location,
                            label = "Точные координаты",
                            hint = String.format(Locale.US, "%.5f, %.5f", exactLat, exactLon),
                            showChevron = false,
                            onClick = {
                                onSend(String.format(Locale.US, "geo:%.5f,%.5f", exactLat, exactLon))
                                locationSheetOpen = false
                            }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Locate,
                            label = "Примерно, до 1 км",
                            hint = String.format(Locale.US, "%.2f, %.2f", approxLat, approxLon),
                            showChevron = false,
                            onClick = {
                                onSend(String.format(Locale.US, "geo:%.2f,%.2f (~1 км)", approxLat, approxLon))
                                locationSheetOpen = false
                            }
                        )
                    }
                } else {
                    Text(
                        text = "У радио пока нет координат. Задайте местоположение в настройках радио или дождитесь фиксации GPS.",
                        color = c.textMuted,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
        }
    }

    // Header Info Sheet (Contact Profile or Channel Info)
    if (headerInfoSheetOpen) {
        val contact = if (conversationId.startsWith("c:")) {
            val key = conversationId.removePrefix("c:")
            snapshot.contacts.find { it.publicKey.equals(key, ignoreCase = true) }
        } else null
        val writers = remember(messages) {
            messages.mapNotNull { it.senderName?.ifBlank { null } }.distinct()
        }
        ModalBottomSheet(
            onDismissRequest = { headerInfoSheetOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.bg,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(top = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OmmeshAvatar(name = title, size = 48.dp, nodeType = nodeType, channel = channelAccess)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        if (!subtitle.isNullOrBlank()) {
                            Text(subtitle.removeSuffix(" ›"), color = c.textMuted, fontSize = 12.5.sp)
                        } else if (isChannel) {
                            Text(
                                text = if (channelAccess == ChannelAccess.PUBLIC) "Публичный канал" else "Закрытый канал",
                                color = c.textMuted,
                                fontSize = 12.5.sp
                            )
                        }
                    }
                    OmmeshIconButton(onClick = { headerInfoSheetOpen = false }) {
                        OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                    }
                }
                OmmeshGroup {
                    if (contact != null) {
                        OmmeshLinkRow(
                            label = "Маршрут",
                            value = routeLabelRu(contact.outPathLen),
                            showChevron = false
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "Публичный ключ",
                            value = contact.publicKey.take(12).uppercase() + "…",
                            showChevron = false,
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("pubkey", contact.publicKey))
                            }
                        )
                        if (dev.cm4ker.meshnet.app.ui.components.hasValidPosition(contact.lat, contact.lon)) {
                            OmmeshRowDivider()
                            OmmeshLinkRow(
                                label = "Координаты",
                                value = String.format(Locale.US, "%.4f, %.4f", contact.lat, contact.lon),
                                showChevron = false
                            )
                        }
                    } else {
                        OmmeshLinkRow(
                            label = "Сообщений в истории",
                            value = "${messages.size}",
                            showChevron = false
                        )
                        if (writers.isNotEmpty()) {
                            OmmeshRowDivider()
                            OmmeshLinkRow(
                                label = "Участники",
                                value = writers.take(4).joinToString(", ") + if (writers.size > 4) " +${writers.size - 4}" else "",
                                showChevron = false
                            )
                        }
                    }
                }
            }
        }
    }

    // Place View Sheet (tap on PlaceCard)
    val placeDetail = inspectedPlace
    if (placeDetail != null) {
        ModalBottomSheet(
            onDismissRequest = { inspectedPlace = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.bg,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(top = 14.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Местоположение", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    OmmeshIconButton(onClick = { inspectedPlace = null }) {
                        OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                    }
                }
                OmmeshGroup {
                    OmmeshLinkRow(
                        label = "Координаты",
                        value = String.format(Locale.US, "%.5f, %.5f", placeDetail.lat, placeDetail.lon),
                        showChevron = false
                    )
                    if (placeDetail.approx) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(label = "Точность", value = "примерно, до 1 км", showChevron = false)
                    }
                    if (placeDetail.caption.isNotEmpty()) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(label = "Подпись", value = placeDetail.caption, showChevron = false)
                    }
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Location,
                        label = "Открыть в картах",
                        onClick = {
                            val uri = Uri.parse(
                                String.format(Locale.US, "geo:%.5f,%.5f?q=%.5f,%.5f", placeDetail.lat, placeDetail.lon, placeDetail.lat, placeDetail.lon)
                            )
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                            inspectedPlace = null
                        }
                    )
                }
            }
        }
    }
}

@Composable
internal fun TiledChatBackdrop(isDark: Boolean) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val targetPx = with(density) { 400.dp.roundToPx() }.coerceAtLeast(256)

    val shaderPaint = remember(isDark, targetPx) {
        val resId = if (isDark) R.drawable.bg_doodles_dark else R.drawable.bg_doodles_light
        val raw = BitmapFactory.decodeResource(context.resources, resId)
        val scaled = if (raw != null && raw.width > 0) {
            val h = (raw.height.toFloat() * targetPx / raw.width).toInt().coerceAtLeast(256)
            Bitmap.createScaledBitmap(raw, targetPx, h, true)
        } else null
        Paint().apply {
            isFilterBitmap = true
            if (scaled != null) {
                shader = BitmapShader(scaled, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            }
        }
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, shaderPaint)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageRow(
    msg: MessageRecord,
    isChannel: Boolean,
    isLead: Boolean,
    showSender: Boolean,
    showAvatar: Boolean,
    largeEmoji: Boolean = true,
    selfName: String? = null,
    timeStr: String,
    reactions: Map<String, Int>,
    selfLat: Double?,
    selfLon: Double?,
    highlightMatch: Boolean = false,
    onToggleReaction: (String) -> Unit,
    onReply: () -> Unit = {},
    onJumpToQuote: (String?, String?) -> Unit = { _, _ -> },
    onOpenPlace: (ParsedPlace) -> Unit = {},
    onClick: () -> Unit,
    onLongClick: () -> Unit = {}
) {
    val c = LocalOmmeshColors.current
    val haptics = LocalHapticFeedback.current
    val isOut = msg.direction == MessageDirection.OUT
    val isFailed = isOut && msg.status == MessageStatus.FAILED
    val bubbleBg = when {
        isFailed -> c.bubbleBad
        isOut -> c.bubbleOut
        else -> c.bubbleIn
    }
    val replyHead = remember(msg.text) { parseReplyHead(msg.text) }
    val displayBody = replyHead?.body ?: msg.text
    val soloEmoji = remember(displayBody, replyHead, largeEmoji, isFailed) {
        replyHead == null && largeEmoji && !isFailed && isSoloEmoji(displayBody)
    }
    val place = remember(displayBody) { parsePlaceCoords(displayBody) }
    val dragOffset = remember(msg.id) { Animatable(0f) }
    var hapticFired by remember(msg.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val maxPullPx = with(density) { 48.dp.toPx() }
    val triggerPx = with(density) { 28.dp.toPx() }

    val annotatedText = remember(displayBody, c.bubbleAccent) {
        buildAnnotatedString {
            append(displayBody)
            for (match in URL_REGEX.findAll(displayBody)) {
                addLink(
                    url = LinkAnnotation.Url(
                        url = match.value,
                        styles = TextLinkStyles(
                            style = SpanStyle(
                                color = c.bubbleAccent,
                                textDecoration = TextDecoration.Underline
                            )
                        )
                    ),
                    start = match.range.first,
                    end = match.range.last + 1
                )
            }
        }
    }

    val pullProgress = (dragOffset.value / triggerPx).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (isLead) 8.dp else 1.dp, bottom = 1.dp)
    ) {
        if (pullProgress > 0.05f) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 4.dp)
                    .size(28.dp)
                    .alpha(pullProgress)
                    .clip(CircleShape)
                    .background(if (pullProgress >= 1f) c.accent else c.elevated)
                    .border(1.dp, if (pullProgress >= 1f) c.accent else c.borderStrong, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                OmmeshIcon(
                    OmmeshIcons.Send,
                    tint = if (pullProgress >= 1f) c.accentContrast else c.textMuted,
                    size = 13.dp
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(dragOffset.value.roundToInt(), 0) }
                .pointerInput(msg.id) {
                    detectHorizontalDragGestures(
                        onDragStart = { hapticFired = false },
                        onDragEnd = {
                            val shouldReply = dragOffset.value >= triggerPx
                            hapticFired = false
                            scope.launch { dragOffset.animateTo(0f, tween(160)) }
                            if (shouldReply) onReply()
                        },
                        onDragCancel = {
                            hapticFired = false
                            scope.launch { dragOffset.animateTo(0f, tween(160)) }
                        },
                        onHorizontalDrag = { _, dragAmount ->
                            if (dragAmount > 0f || dragOffset.value > 0f) {
                                val next = (dragOffset.value + dragAmount).coerceIn(0f, maxPullPx)
                                if (next >= triggerPx && !hapticFired) {
                                    hapticFired = true
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                scope.launch { dragOffset.snapTo(next) }
                            }
                        }
                    )
                },
            horizontalArrangement = if (isOut) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.Bottom
        ) {
            if (isChannel && !isOut) {
                Box(
                    modifier = Modifier
                        .width(34.dp)
                        .padding(end = 6.dp),
                    contentAlignment = Alignment.BottomStart
                ) {
                    if (showAvatar) {
                        OmmeshAvatar(
                            name = msg.senderName ?: "?",
                            size = 28.dp
                        )
                    }
                }
            }

            if (soloEmoji) {
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .combinedClickable(
                            onClick = onClick,
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLongClick()
                            }
                        )
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalAlignment = if (isOut) Alignment.End else Alignment.Start
                ) {
                    if (showSender && !msg.senderName.isNullOrBlank()) {
                        Text(
                            text = msg.senderName,
                            color = senderNameColor(msg.senderName, c.isDark),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(text = displayBody.trim(), fontSize = 44.sp, lineHeight = 50.sp)
                    if (timeStr.isNotEmpty()) {
                        Text(text = timeStr, color = c.textFaint, fontSize = 11.sp)
                    }
                }
                return
            }

            Surface(
                color = bubbleBg,
                shape = RoundedCornerShape(14.dp),
                border = if (highlightMatch) BorderStroke(1.5.dp, c.accent) else null,
                modifier = Modifier
                    .widthIn(min = 56.dp, max = 286.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .combinedClickable(
                        onClick = onClick,
                        onLongClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLongClick()
                        }
                    )
            ) {
                Column(modifier = Modifier.width(IntrinsicSize.Max)) {
                    if (place != null) {
                        // PlaceCard preview strip (matches PlaceCard.tsx)
                        Box(
                            modifier = Modifier
                                .width(240.dp)
                                .height(110.dp)
                                .background(if (c.isDark) Color(0xFF1A2220) else Color(0xFFDCE7DF))
                                .clickable { onOpenPlace(place) },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (place.approx) 64.dp else 28.dp)
                                    .clip(CircleShape)
                                    .background(c.accent.copy(alpha = if (place.approx) 0.22f else 0.9f))
                                    .border(
                                        width = 1.5.dp,
                                        color = c.accent,
                                        shape = CircleShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (!place.approx) {
                                    OmmeshIcon(OmmeshIcons.Location, tint = c.accentContrast, size = 16.dp)
                                }
                            }
                        }
                    }
                    Column(
                        modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 5.dp)
                    ) {
                        if (showSender && !msg.senderName.isNullOrBlank()) {
                            Text(
                                text = msg.senderName,
                                color = senderNameColor(msg.senderName, c.bubbleIsDark),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(bottom = 1.dp)
                            )
                        }
                        if (replyHead != null) {
                            val isSelfMention = !replyHead.mention.isNullOrBlank() &&
                                !selfName.isNullOrBlank() &&
                                replyHead.mention.equals(selfName, ignoreCase = true)
                            if (replyHead.quote != null) {
                                // Quoted reply block (matches .msg-quote in ChatView.tsx)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 2.dp, bottom = 4.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(
                                            if (c.bubbleIsDark) Color.White.copy(alpha = 0.08f)
                                            else Color.Black.copy(alpha = 0.06f)
                                        )
                                        .clickable { onJumpToQuote(replyHead.mention, replyHead.quote) }
                                        .padding(horizontal = 7.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(2.dp)
                                            .height(if (replyHead.mention != null) 28.dp else 16.dp)
                                            .clip(RoundedCornerShape(1.dp))
                                            .background(c.bubbleAccent)
                                    )
                                    Column(modifier = Modifier.weight(1f, fill = false)) {
                                        if (!replyHead.mention.isNullOrBlank()) {
                                            Text(
                                                text = replyHead.mention,
                                                color = if (isSelfMention) c.bubbleAccent else c.bubbleAccent,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            text = replyHead.quote,
                                            color = c.bubbleTextMuted,
                                            fontSize = 12.sp,
                                            lineHeight = 15.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            } else if (!replyHead.mention.isNullOrBlank()) {
                                // Pure @mention pill (matches .mention in ChatView.tsx)
                                Box(
                                    modifier = Modifier
                                        .padding(bottom = 2.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(
                                            if (isSelfMention) c.bubbleAccent.copy(alpha = 0.22f)
                                            else c.bubbleAccent.copy(alpha = 0.12f)
                                        )
                                        .clickable { onJumpToQuote(replyHead.mention, null) }
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = "@${replyHead.mention}",
                                        color = c.bubbleAccent,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                        if (place != null) {
                            val distText = if (selfLat != null && selfLon != null &&
                                dev.cm4ker.meshnet.app.ui.components.hasValidPosition(selfLat, selfLon)
                            ) {
                                val km = dev.cm4ker.meshnet.app.ui.components.distanceKm(selfLat, selfLon, place.lat, place.lon)
                                val dir = dev.cm4ker.meshnet.app.ui.components.bearingCompassRu(selfLat, selfLon, place.lat, place.lon)
                                val prefix = if (place.approx) "≈ " else ""
                                String.format(Locale.forLanguageTag("ru"), "%s%.1f км · %s", prefix, km, dir)
                            } else {
                                String.format(Locale.US, "%.4f, %.4f", place.lat, place.lon)
                            }
                            Text(
                                text = distText,
                                color = c.bubbleText,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                            if (place.approx) {
                                Text(
                                    text = "примерно, до 1 км",
                                    color = c.bubbleTextMuted,
                                    fontSize = 11.5.sp
                                )
                            }
                            if (place.caption.isNotEmpty()) {
                                Text(
                                    text = place.caption,
                                    color = c.bubbleText,
                                    fontSize = 14.sp,
                                    lineHeight = 19.sp,
                                    modifier = Modifier.padding(top = 3.dp)
                                )
                            }
                        }
                        val inlineMeta = place == null && replyHead == null && reactions.isEmpty() && displayBody.length <= 28 && !displayBody.contains('\n') && !isFailed
                        if (place == null && inlineMeta) {
                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = annotatedText,
                                    color = c.bubbleText,
                                    fontSize = 14.sp,
                                    lineHeight = 19.sp
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(bottom = 1.dp)
                                ) {
                                    if (timeStr.isNotEmpty()) {
                                        Text(
                                            text = timeStr,
                                            color = c.bubbleTextFaint,
                                            fontSize = 11.sp
                                        )
                                    }
                                    if (isOut) {
                                        val (icon, tint) = when (msg.status) {
                                            MessageStatus.SENDING -> OmmeshIcons.Clock to c.bubbleTextFaint
                                            MessageStatus.SENT -> OmmeshIcons.Check to c.bubbleTextFaint
                                            MessageStatus.DELIVERED -> OmmeshIcons.DoubleCheck to c.bubbleAccent
                                            MessageStatus.FAILED -> OmmeshIcons.Alert to c.bubbleDanger
                                        }
                                        OmmeshIcon(icon, tint = tint, size = 13.dp)
                                    }
                                }
                            }
                        } else {
                            if (place == null && displayBody.isNotEmpty()) {
                                Text(
                                    text = annotatedText,
                                    color = c.bubbleText,
                                    fontSize = 14.sp,
                                    lineHeight = 19.sp
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                if (reactions.isNotEmpty()) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        reactions.forEach { (emoji, count) ->
                                            Row(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .background(c.accentSubtle)
                                                    .clickable { onToggleReaction(emoji) }
                                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                Text(text = emoji, fontSize = 12.sp)
                                                Text(text = "$count", color = c.bubbleText, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                            }
                                        }
                                    }
                                } else {
                                    Spacer(Modifier.width(1.dp))
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    if (timeStr.isNotEmpty()) {
                                        Text(
                                            text = timeStr,
                                            color = c.bubbleTextFaint,
                                            fontSize = 11.sp
                                        )
                                    }
                                    if (isOut) {
                                        val (icon, tint) = when (msg.status) {
                                            MessageStatus.SENDING -> OmmeshIcons.Clock to c.bubbleTextFaint
                                            MessageStatus.SENT -> OmmeshIcons.Check to c.bubbleTextFaint
                                            MessageStatus.DELIVERED -> OmmeshIcons.DoubleCheck to c.bubbleAccent
                                            MessageStatus.FAILED -> OmmeshIcons.Alert to c.bubbleDanger
                                        }
                                        OmmeshIcon(icon, tint = tint, size = 13.dp)
                                    }
                                }
                            }
                        }
                    }
                    if (isFailed && !msg.error.isNullOrBlank()) {
                        HorizontalDivider(
                            color = c.bubbleDanger.copy(alpha = 0.45f),
                            thickness = 1.dp
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OmmeshIcon(OmmeshIcons.Alert, tint = c.bubbleDanger, size = 14.dp)
                            Text(
                                text = msg.error,
                                color = c.bubbleDanger,
                                fontSize = 11.sp,
                                lineHeight = 14.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun sameDay(ts1: Long, ts2: Long): Boolean {
    if (ts1 <= 0L || ts2 <= 0L) return false
    val c1 = Calendar.getInstance().apply { timeInMillis = ts1 * 1000L }
    val c2 = Calendar.getInstance().apply { timeInMillis = ts2 * 1000L }
    return c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) &&
        c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
}
