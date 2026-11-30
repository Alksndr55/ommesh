package dev.cm4ker.meshnet.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.MessageDirection
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.ui.components.ChannelAccess
import dev.cm4ker.meshnet.app.ui.components.OmmeshAvatar
import dev.cm4ker.meshnet.app.ui.components.OmmeshBadge
import dev.cm4ker.meshnet.app.ui.components.OmmeshButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonVariant
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIconButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcons
import dev.cm4ker.meshnet.app.ui.components.OmmeshRadioTag
import dev.cm4ker.meshnet.app.ui.components.OmmeshSearchField
import dev.cm4ker.meshnet.app.ui.components.OmmeshSwitch
import dev.cm4ker.meshnet.app.ui.components.OmmeshTextInput
import dev.cm4ker.meshnet.app.ui.components.formatAgo
import dev.cm4ker.meshnet.app.ui.components.nodeKindRu
import dev.cm4ker.meshnet.app.ui.components.pluralRu
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class ChatSortOrder(val shortLabel: String, val fullLabel: String) {
    RECENT("Недавние", "По последнему сообщению"),
    NAME("По имени", "По имени"),
    UNREAD("Непрочитанные", "Сначала непрочитанные")
}

data class ChatListItem(
    val conversationId: String,
    val title: String,
    val isChannel: Boolean,
    val channelAccess: ChannelAccess?,
    val nodeType: Int,
    val isFavourite: Boolean,
    val preview: String,
    val lastTimestamp: Long,
    val unread: Int,
    val hasUnreadReaction: Boolean = false
)

private data class MessageSearchHit(
    val message: MessageRecord,
    val chat: ChatListItem
)

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ChatsScreen(
    snapshot: SessionSnapshot,
    pinnedIds: Set<String>,
    mutedIds: Set<String>,
    drafts: Map<String, String> = emptyMap(),
    onTogglePin: (String) -> Unit,
    onToggleMute: (String) -> Unit,
    onMarkRead: (String) -> Unit = {},
    onDeleteConversation: (String) -> Unit = {},
    onCreateChannel: (Int, String, String?) -> Unit = { _, _, _ -> },
    onOpenConversation: (String) -> Unit,
    onOpenProfile: (String) -> Unit = {},
    onOpenChannelInfo: (Int) -> Unit = {},
    onOpenSettings: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("ommesh_prefs", Context.MODE_PRIVATE) }

    var query by rememberSaveable { mutableStateOf("") }
    var sortOrder by remember {
        val saved = prefs.getString("chat_sort_order", ChatSortOrder.RECENT.name)
        mutableStateOf(ChatSortOrder.entries.find { it.name == saved } ?: ChatSortOrder.RECENT)
    }
    var channelsFirst by remember {
        mutableStateOf(prefs.getBoolean("chat_channels_first", false))
    }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var newChatOpen by remember { mutableStateOf(false) }
    var menuTarget by remember { mutableStateOf<ChatListItem?>(null) }
    var muteTarget by remember { mutableStateOf<ChatListItem?>(null) }
    var deleteTarget by remember { mutableStateOf<ChatListItem?>(null) }
    var clearedIds by remember { mutableStateOf(emptySet<String>()) }
    var deletedDmIds by remember { mutableStateOf(emptySet<String>()) }
    var toastMsg by remember { mutableStateOf<String?>(null) }
    var quietUntil by remember { mutableStateOf(prefs.getLong("quiet_until", 0L)) }
    var quietMenuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(toastMsg) {
        if (toastMsg != null) {
            delay(2_200)
            toastMsg = null
        }
    }

    val allItems = remember(snapshot, clearedIds, deletedDmIds) {
        val list = mutableListOf<ChatListItem>()
        val included = mutableSetOf<String>()
        for (ch in snapshot.channels) {
            included.add(ch.conversationId)
            val msgs = if (ch.conversationId in clearedIds) emptyList() else snapshot.messages[ch.conversationId].orEmpty()
            val last = msgs.lastOrNull()
            val preview = when {
                last == null -> "Пока тихо."
                !last.senderName.isNullOrBlank() -> "${last.senderName}: ${formatChatPreviewText(last.text)}"
                else -> formatChatPreviewText(last.text)
            }
            val access = when {
                ch.index == 0 || ch.name.equals("Public", ignoreCase = true) || ch.name.startsWith("#") -> ChannelAccess.PUBLIC
                else -> ChannelAccess.PRIVATE
            }
            list.add(
                ChatListItem(
                    conversationId = ch.conversationId,
                    title = ch.name.ifBlank { "Канал ${ch.index}" },
                    isChannel = true,
                    channelAccess = access,
                    nodeType = 0,
                    isFavourite = false,
                    preview = preview,
                    lastTimestamp = last?.timestamp ?: 0L,
                    unread = if (ch.conversationId in clearedIds) 0 else (snapshot.unread[ch.conversationId] ?: 0),
                    hasUnreadReaction = ch.conversationId !in clearedIds && snapshot.unreadReactions.containsKey(ch.conversationId)
                )
            )
        }
        for (contact in snapshot.contacts) {
            if (contact.conversationId in deletedDmIds) continue
            val msgs = snapshot.messages[contact.conversationId].orEmpty()
            if (msgs.isEmpty() && contact.type != 1) continue
            included.add(contact.conversationId)
            val last = msgs.lastOrNull()
            list.add(
                ChatListItem(
                    conversationId = contact.conversationId,
                    title = contact.name.ifBlank { contact.publicKey.take(8) },
                    isChannel = false,
                    channelAccess = null,
                    nodeType = contact.type,
                    isFavourite = (contact.flags and 1) != 0,
                    preview = last?.let { formatChatPreviewText(it.text) } ?: "Пока тихо.",
                    lastTimestamp = last?.timestamp ?: contact.lastAdvert,
                    unread = snapshot.unread[contact.conversationId] ?: 0,
                    hasUnreadReaction = snapshot.unreadReactions.containsKey(contact.conversationId)
                )
            )
        }
        for ((convId, msgs) in snapshot.messages) {
            if (convId in included || convId in deletedDmIds || msgs.isEmpty()) continue
            val last = msgs.last()
            val label = convId.removePrefix("p:").removePrefix("c:").take(12).uppercase()
            list.add(
                ChatListItem(
                    conversationId = convId,
                    title = last.senderName?.ifBlank { label } ?: label,
                    isChannel = false,
                    channelAccess = null,
                    nodeType = 1,
                    isFavourite = false,
                    preview = formatChatPreviewText(last.text),
                    lastTimestamp = last.timestamp,
                    unread = snapshot.unread[convId] ?: 0,
                    hasUnreadReaction = snapshot.unreadReactions.containsKey(convId)
                )
            )
        }
        list
    }

    val comparator = remember(sortOrder) {
        when (sortOrder) {
            ChatSortOrder.RECENT -> compareByDescending<ChatListItem> { it.lastTimestamp }
                .thenBy { it.title.trimStart('#').lowercase() }
            ChatSortOrder.NAME -> compareBy<ChatListItem> { it.title.trimStart('#').lowercase() }
                .thenByDescending { it.lastTimestamp }
            ChatSortOrder.UNREAD -> compareByDescending<ChatListItem> { it.unread > 0 }
                .thenByDescending { it.lastTimestamp }
                .thenBy { it.title.trimStart('#').lowercase() }
        }
    }

    val q = query.trim().lowercase()
    val pinnedRows = remember(allItems, pinnedIds, comparator) {
        allItems.filter { it.conversationId in pinnedIds }.sortedWith(comparator)
    }
    val regularRows = remember(allItems, pinnedIds, comparator) {
        allItems.filter { it.conversationId !in pinnedIds }.sortedWith(comparator)
    }
    val regularChannels = remember(regularRows, channelsFirst) {
        if (channelsFirst) regularRows.filter { it.isChannel } else emptyList()
    }
    val regularDirect = remember(regularRows, channelsFirst) {
        if (channelsFirst) regularRows.filter { !it.isChannel } else emptyList()
    }
    val unreadChatsCount = remember(allItems) { allItems.count { it.unread > 0 } }

    val matchedChats = remember(allItems, q, comparator) {
        if (q.isEmpty()) emptyList()
        else allItems.filter { it.title.contains(q, ignoreCase = true) }.sortedWith(comparator)
    }
    // Off-UI-thread debounced global message search with zero-allocation ignoreCase matching
    var matchedMessages by remember { mutableStateOf<List<MessageSearchHit>>(emptyList()) }
    LaunchedEffect(snapshot.messages, allItems, q) {
        if (q.length < 2) {
            matchedMessages = emptyList()
            return@LaunchedEffect
        }
        delay(45)
        matchedMessages = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val byId = allItems.associateBy { it.conversationId }
            val hits = ArrayList<MessageSearchHit>(48)
            var checked = 0
            for ((convId, msgs) in snapshot.messages) {
                val chat = byId[convId] ?: continue
                var convHits = 0
                for (i in msgs.lastIndex downTo 0) {
                    if ((++checked and 1023) == 0) {
                        kotlinx.coroutines.currentCoroutineContext().let { ctx ->
                            if (ctx[kotlinx.coroutines.Job]?.isActive == false) return@withContext emptyList()
                        }
                    }
                    val m = msgs[i]
                    if (m.text.contains(q, ignoreCase = true) ||
                        (m.senderName?.contains(q, ignoreCase = true) == true)
                    ) {
                        hits.add(MessageSearchHit(m, chat))
                        if (++convHits >= 40) break
                    }
                }
            }
            hits.sortByDescending { it.message.timestamp }
            if (hits.size > 40) hits.subList(0, 40) else hits
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Exact `.list-head` (screens.css)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .heightIn(min = 52.dp)
                    .padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Чаты",
                    color = c.text,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.2).sp
                )
                val nowMs = System.currentTimeMillis()
                if (quietUntil > nowMs) {
                    val forever = quietUntil >= Long.MAX_VALUE / 2
                    val untilLabel = if (forever) null else {
                        java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(quietUntil))
                    }
                    Surface(
                        color = c.panel,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, c.borderStrong),
                        modifier = Modifier
                            .height(28.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { quietMenuOpen = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = if (forever) 7.dp else 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            OmmeshIcon(OmmeshIcons.BellOff, tint = c.accent, size = 14.dp)
                            if (untilLabel != null) {
                                Text(untilLabel, color = c.textMuted, fontSize = 11.5.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (snapshot.selfInfo != null) {
                    OmmeshRadioTag(
                        name = snapshot.selfInfo.name.ifBlank { "Радио" },
                        batteryPercent = snapshot.battery?.percent,
                        online = snapshot.status == SessionStatus.READY,
                        onClick = onOpenSettings
                    )
                }
                OmmeshIconButton(onClick = { newChatOpen = true }) {
                    OmmeshIcon(OmmeshIcons.Plus, tint = c.textMuted, size = 20.dp)
                }
            }

            // Exact `.search` (screens.css)
            OmmeshSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Найти",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
            )

            if (allItems.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Пока нет чатов и каналов",
                        color = c.textMuted,
                        fontSize = 14.sp
                    )
                }
            } else if (q.isNotEmpty()) {
                // Search results mode (chats + messages, just like ChatList.tsx)
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    if (matchedChats.isEmpty() && matchedMessages.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("Ничего не нашлось", color = c.textMuted, fontSize = 14.sp)
                            }
                        }
                    }
                    if (matchedChats.isNotEmpty()) {
                        item {
                            ListGroupLabel("ЧАТЫ")
                        }
                        items(matchedChats, key = { "sc:${it.conversationId}" }, contentType = { "chat" }) { item ->
                            SwipeableChatRow(
                                item = item,
                                pinned = item.conversationId in pinnedIds,
                                muted = item.conversationId in mutedIds,
                                draft = drafts[item.conversationId],
                                onClick = { onOpenConversation(item.conversationId) },
                                onLongClick = { menuTarget = item },
                                onSwipeDelete = { deleteTarget = item }
                            )
                        }
                    }
                    if (matchedMessages.isNotEmpty()) {
                        item {
                            ListGroupLabel("СООБЩЕНИЯ · ${matchedMessages.size}")
                        }
                        items(matchedMessages, key = { "sm:${it.message.id}" }, contentType = { "msg_hit" }) { hit ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 64.dp)
                                    .clickable { onOpenConversation(hit.chat.conversationId) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                OmmeshAvatar(
                                    name = hit.chat.title,
                                    size = 44.dp,
                                    nodeType = hit.chat.nodeType,
                                    channel = hit.chat.channelAccess
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = hit.chat.title,
                                            color = c.text,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = formatAgo(hit.message.timestamp),
                                            color = c.textMuted,
                                            fontSize = 11.sp
                                        )
                                    }
                                    val prefix = when {
                                        hit.message.direction == MessageDirection.OUT -> "Вы: "
                                        hit.chat.isChannel && !hit.message.senderName.isNullOrBlank() -> "${hit.message.senderName}: "
                                        else -> ""
                                    }
                                    val snippetText = prefix + hit.message.text
                                    val highlighted = remember(snippetText, q, c) {
                                        buildHighlightedSnippet(snippetText, q, c.text, c.accentSubtle)
                                    }
                                    Text(
                                        text = highlighted,
                                        color = c.textMuted,
                                        fontSize = 12.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    // Exact `.list-summary` with count + SortButton
                    item(key = "summary") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 28.dp)
                                .padding(start = 12.dp, end = 8.dp, top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val countStr = buildString {
                                append(pluralRu(allItems.size, "чат", "чата", "чатов"))
                                if (unreadChatsCount > 0) {
                                    append(" · ")
                                    append(pluralRu(unreadChatsCount, "непрочитанный", "непрочитанных", "непрочитанных"))
                                }
                            }
                            Text(
                                text = countStr,
                                color = c.textMuted,
                                fontSize = 11.5.sp,
                                modifier = Modifier.weight(1f)
                            )
                            val changed = sortOrder != ChatSortOrder.RECENT || channelsFirst
                            Row(
                                modifier = Modifier
                                    .height(28.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .clickable { sortMenuOpen = true }
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                OmmeshIcon(
                                    OmmeshIcons.Sort,
                                    tint = if (changed) c.accent else c.textMuted,
                                    size = 14.dp
                                )
                                Text(
                                    text = sortOrder.shortLabel,
                                    color = if (changed) c.accent else c.textMuted,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                OmmeshIcon(
                                    OmmeshIcons.ChevronDown,
                                    tint = if (changed) c.accent else c.textMuted,
                                    size = 12.dp
                                )
                            }
                        }
                    }

                    val nonEmptyChannelGroups = if (channelsFirst) {
                        (if (pinnedRows.isNotEmpty()) 1 else 0) +
                            (if (regularChannels.isNotEmpty()) 1 else 0) +
                            (if (regularDirect.isNotEmpty()) 1 else 0)
                    } else 0
                    val showChannelGroupTitles = channelsFirst && nonEmptyChannelGroups > 1

                    // Pinned group
                    if (pinnedRows.isNotEmpty()) {
                        if (showChannelGroupTitles) {
                            item(key = "hdr-pinned") { ListGroupLabel("ЗАКРЕПЛЁННЫЕ") }
                        }
                        items(pinnedRows, key = { it.conversationId }) { item ->
                            SwipeableChatRow(
                                item = item,
                                pinned = true,
                                muted = item.conversationId in mutedIds,
                                draft = drafts[item.conversationId],
                                onClick = { onOpenConversation(item.conversationId) },
                                onLongClick = { menuTarget = item },
                                onSwipeDelete = { deleteTarget = item }
                            )
                        }
                        if (regularRows.isNotEmpty() && !showChannelGroupTitles) {
                            item(key = "pinned-divider") {
                                HorizontalDivider(color = c.borderStrong, thickness = 1.dp)
                            }
                        }
                    }

                    if (channelsFirst) {
                        if (regularChannels.isNotEmpty()) {
                            if (showChannelGroupTitles) {
                                item(key = "hdr-channels") { ListGroupLabel("КАНАЛЫ") }
                            }
                            items(regularChannels, key = { it.conversationId }) { item ->
                                SwipeableChatRow(
                                    item = item,
                                    pinned = false,
                                    muted = item.conversationId in mutedIds,
                                    draft = drafts[item.conversationId],
                                    onClick = { onOpenConversation(item.conversationId) },
                                    onLongClick = { menuTarget = item },
                                    onSwipeDelete = { deleteTarget = item }
                                )
                            }
                        }
                        if (regularDirect.isNotEmpty()) {
                            if (showChannelGroupTitles) {
                                item(key = "hdr-direct") { ListGroupLabel("ЛИЧНЫЕ") }
                            }
                            items(regularDirect, key = { it.conversationId }) { item ->
                                SwipeableChatRow(
                                    item = item,
                                    pinned = false,
                                    muted = item.conversationId in mutedIds,
                                    draft = drafts[item.conversationId],
                                    onClick = { onOpenConversation(item.conversationId) },
                                    onLongClick = { menuTarget = item },
                                    onSwipeDelete = { deleteTarget = item }
                                )
                            }
                        }
                    } else {
                        // Regular chats (one unified list)
                        items(regularRows, key = { it.conversationId }) { item ->
                            SwipeableChatRow(
                                item = item,
                                pinned = false,
                                muted = item.conversationId in mutedIds,
                                draft = drafts[item.conversationId],
                                onClick = { onOpenConversation(item.conversationId) },
                                onLongClick = { menuTarget = item },
                                onSwipeDelete = { deleteTarget = item }
                            )
                        }
                    }
                }
            }
        }

        // ToastHost
        AnimatedVisibility(
            visible = toastMsg != null,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Surface(
                color = c.elevated,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, c.borderStrong),
                shadowElevation = 6.dp
            ) {
                Text(
                    text = toastMsg.orEmpty(),
                    color = c.text,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                )
            }
        }
    }

    // Exact web "Сортировка чатов" Bottom Sheet (`openSortMenu` in ChatList.tsx:290-313)
    if (sortMenuOpen) {
        val (cornerBottomPad, _) = rememberBottomCornerClearance()
        ModalBottomSheet(
            onDismissRequest = { sortMenuOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.elevated,
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
            dragHandle = {
                Box(
                    modifier = Modifier
                        .padding(top = 10.dp, bottom = 6.dp)
                        .width(38.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(c.borderStrong)
                )
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 18.dp + cornerBottomPad),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Сортировка чатов",
                    color = c.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                )

                // Card 1: Order choices with accent checkmark
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.panel)
                        .border(1.dp, c.border, RoundedCornerShape(12.dp))
                ) {
                    ChatSortOrder.entries.forEachIndexed { idx, order ->
                        if (idx > 0) {
                            HorizontalDivider(color = c.border, thickness = 1.dp)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clickable {
                                    sortOrder = order
                                    prefs.edit().putString("chat_sort_order", order.name).apply()
                                    sortMenuOpen = false
                                }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = order.fullLabel,
                                color = c.text,
                                fontSize = 15.5.sp
                            )
                            if (sortOrder == order) {
                                OmmeshIcon(OmmeshIcons.Check, tint = c.accent, size = 18.dp)
                            }
                        }
                    }
                }

                // Card 2: "Каналы сверху" toggle card (stays open when flipped, just like web!)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.panel)
                        .border(1.dp, c.border, RoundedCornerShape(12.dp))
                        .clickable {
                            channelsFirst = !channelsFirst
                            prefs.edit().putBoolean("chat_channels_first", channelsFirst).apply()
                        }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Каналы сверху",
                            color = c.text,
                            fontSize = 15.5.sp
                        )
                        Text(
                            text = if (channelsFirst) {
                                "Сначала каналы, потом личные чаты, в порядке выше"
                            } else {
                                "Один список, в порядке выше"
                            },
                            color = c.textMuted,
                            fontSize = 12.5.sp,
                            lineHeight = 16.sp
                        )
                    }
                    OmmeshSwitch(
                        checked = channelsFirst,
                        onCheckedChange = { next ->
                            channelsFirst = next
                            prefs.edit().putBoolean("chat_channels_first", next).apply()
                        }
                    )
                }
            }
        }
    }

    // Long-press chat actions sheet (full ChatList.tsx parity)
    val target = menuTarget
    if (target != null) {
        ModalBottomSheet(
            onDismissRequest = { menuTarget = null },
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
                    text = target.title,
                    color = c.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                HorizontalDivider(color = c.border)
                val isPinned = target.conversationId in pinnedIds
                val isMuted = target.conversationId in mutedIds

                if (target.unread > 0) {
                    ChatMenuSheetRow(
                        icon = OmmeshIcons.Check,
                        label = "Отметить прочитанным",
                        onClick = {
                            onMarkRead(target.conversationId)
                            menuTarget = null
                        }
                    )
                    HorizontalDivider(color = c.border)
                }
                ChatMenuSheetRow(
                    icon = if (isMuted) OmmeshIcons.Bell else OmmeshIcons.BellOff,
                    label = if (isMuted) "Включить уведомления" else "Без уведомлений…",
                    onClick = {
                        menuTarget = null
                        if (isMuted) {
                            onToggleMute(target.conversationId)
                            prefs.edit().remove("mute_until_${target.conversationId}").apply()
                            toastMsg = "Уведомления включены"
                        } else {
                            muteTarget = target
                        }
                    }
                )
                HorizontalDivider(color = c.border)
                ChatMenuSheetRow(
                    icon = OmmeshIcons.Pin,
                    label = if (isPinned) "Открепить" else "Закрепить",
                    onClick = {
                        onTogglePin(target.conversationId)
                        toastMsg = if (isPinned) "Откреплено" else "Закреплено"
                        menuTarget = null
                    }
                )
                if (target.isChannel) {
                    val chIdx = target.conversationId.removePrefix("ch:").toIntOrNull()
                    if (chIdx != null) {
                        HorizontalDivider(color = c.border)
                        ChatMenuSheetRow(
                            icon = OmmeshIcons.Settings,
                            label = "О канале",
                            onClick = {
                                menuTarget = null
                                onOpenChannelInfo(chIdx)
                            }
                        )
                    }
                } else if (target.conversationId.startsWith("c:")) {
                    HorizontalDivider(color = c.border)
                    ChatMenuSheetRow(
                        icon = OmmeshIcons.Person,
                        label = "Профиль",
                        onClick = {
                            val key = target.conversationId.removePrefix("c:")
                            menuTarget = null
                            onOpenProfile(key)
                        }
                    )
                }
                HorizontalDivider(color = c.border)
                ChatMenuSheetRow(
                    icon = OmmeshIcons.Copy,
                    label = if (target.isChannel) "Скопировать название" else "Скопировать имя",
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("name", target.title))
                        toastMsg = "Скопировано: ${target.title}"
                        menuTarget = null
                    }
                )
                HorizontalDivider(color = c.border)
                ChatMenuSheetRow(
                    icon = OmmeshIcons.Trash,
                    label = if (target.isChannel) "Очистить сообщения" else "Удалить чат",
                    danger = true,
                    onClick = {
                        menuTarget = null
                        deleteTarget = target
                    }
                )
            }
        }
    }

    // Mute duration picker (1h / 8h / 2d / Forever) matching ChatList.tsx
    val mTarget = muteTarget
    if (mTarget != null) {
        ModalBottomSheet(
            onDismissRequest = { muteTarget = null },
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
                    text = "Без уведомлений · ${mTarget.title}",
                    color = c.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                val options = listOf(
                    "На 1 час" to 3_600_000L,
                    "На 8 часов" to 28_800_000L,
                    "На 2 дня" to 172_800_000L,
                    "Навсегда" to Long.MAX_VALUE / 2
                )
                options.forEach { (label, durMs) ->
                    HorizontalDivider(color = c.border)
                    ChatMenuSheetRow(
                        icon = OmmeshIcons.BellOff,
                        label = label,
                        onClick = {
                            val until = if (durMs >= Long.MAX_VALUE / 2) durMs else System.currentTimeMillis() + durMs
                            prefs.edit().putLong("mute_until_${mTarget.conversationId}", until).apply()
                            if (mTarget.conversationId !in mutedIds) onToggleMute(mTarget.conversationId)
                            toastMsg = "Без уведомлений: ${label.lowercase()}"
                            muteTarget = null
                        }
                    )
                }
            }
        }
    }

    // Confirm clear / delete conversation dialog
    val toDelete = deleteTarget
    if (toDelete != null) {
        val isChannel = toDelete.isChannel
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = c.elevated,
            titleContentColor = c.text,
            textContentColor = c.textMuted,
            title = {
                Text(
                    text = if (isChannel) "Очистить «${toDelete.title}»?" else "Удалить чат «${toDelete.title}»?",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = if (isChannel) {
                        "Сообщения канала на этом телефоне будут скрыты. Сам канал останется на радио."
                    } else {
                        "Переписка исчезнет из списка чатов. Новые сообщения от этого контакта откроют чат снова."
                    },
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                OmmeshButton(
                    onClick = {
                        onDeleteConversation(toDelete.conversationId)
                        if (isChannel) {
                            clearedIds = clearedIds + toDelete.conversationId
                            onMarkRead(toDelete.conversationId)
                            toastMsg = "Сообщения очищены"
                        } else {
                            deletedDmIds = deletedDmIds + toDelete.conversationId
                            if (toDelete.conversationId in pinnedIds) onTogglePin(toDelete.conversationId)
                            onMarkRead(toDelete.conversationId)
                            toastMsg = "Чат удалён"
                        }
                        deleteTarget = null
                    },
                    variant = OmmeshButtonVariant.DANGER
                ) {
                    Text(if (isChannel) "Очистить" else "Удалить", color = c.danger, fontSize = 13.sp)
                }
            },
            dismissButton = {
                OmmeshButton(onClick = { deleteTarget = null }) {
                    Text("Отмена", color = c.text, fontSize = 13.sp)
                }
            }
        )
    }

    // QuietChip quick menu (matches QuietChip in ChatList.tsx)
    if (quietMenuOpen) {
        val forever = quietUntil >= Long.MAX_VALUE / 2
        ModalBottomSheet(
            onDismissRequest = { quietMenuOpen = false },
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
                    text = if (forever) "Не беспокоить · включено" else "Не беспокоить",
                    color = c.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                HorizontalDivider(color = c.border)
                ChatMenuSheetRow(
                    icon = OmmeshIcons.Bell,
                    label = "Выключить",
                    onClick = {
                        quietUntil = 0L
                        prefs.edit().putLong("quiet_until", 0L).apply()
                        quietMenuOpen = false
                    }
                )
                if (!forever) {
                    HorizontalDivider(color = c.border)
                    ChatMenuSheetRow(
                        icon = OmmeshIcons.Plus,
                        label = "Ещё на 1 час",
                        onClick = {
                            val next = maxOf(quietUntil, System.currentTimeMillis()) + 3_600_000L
                            quietUntil = next
                            prefs.edit().putLong("quiet_until", next).apply()
                            quietMenuOpen = false
                        }
                    )
                }
            }
        }
    }

    // Multi-step New Chat bottom sheet (exact NewChat.tsx parity)
    if (newChatOpen) {
        NewChatSheet(
            snapshot = snapshot,
            onDismiss = { newChatOpen = false },
            onOpenConversation = { convId ->
                deletedDmIds = deletedDmIds - convId
                onOpenConversation(convId)
            },
            onCreateChannel = onCreateChannel
        )
    }
}

@Composable
private fun ChatMenuSheetRow(
    icon: ImageVector,
    label: String,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OmmeshIcon(icon, tint = if (danger) c.danger else c.textMuted, size = 18.dp)
        Text(
            text = label,
            color = if (danger) c.danger else c.text,
            fontSize = 14.sp
        )
    }
}

/**
 * Exact `.swipe` / `.swipe-action` from `ChatList.tsx:489-561`:
 * Pulling left reveals an 88dp red "Очистить" / "Удалить" button behind the row.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SwipeableChatRow(
    item: ChatListItem,
    pinned: Boolean,
    muted: Boolean,
    draft: String? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onSwipeDelete: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val density = LocalDensity.current
    val actionWidthPx = with(density) { 88.dp.toPx() }
    val maxPullPx = with(density) { 112.dp.toPx() }
    val offsetX = remember(item.conversationId) { Animatable(0f) }
    val scope = rememberCoroutineScope()

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .background(c.bg)
    ) {
        // Revealed red action behind the row
        if (offsetX.value < -1f) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(88.dp)
                    .fillMaxHeight()
                    .background(c.danger)
                    .clickable {
                        scope.launch { offsetX.animateTo(0f, tween(160)) }
                        onSwipeDelete()
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (item.isChannel) "Очистить" else "Удалить",
                    color = c.onFill,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // Foreground sliding row
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .background(c.bg)
                .pointerInput(item.conversationId) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            scope.launch {
                                val target = if (offsetX.value < -actionWidthPx / 2f) -actionWidthPx else 0f
                                offsetX.animateTo(target, tween(180))
                            }
                        },
                        onDragCancel = {
                            scope.launch { offsetX.animateTo(0f, tween(180)) }
                        },
                        onHorizontalDrag = { _, dragAmount ->
                            scope.launch {
                                val next = (offsetX.value + dragAmount).coerceIn(-maxPullPx, 0f)
                                offsetX.snapTo(next)
                            }
                        }
                    )
                }
        ) {
            ChatRow(
                item = item,
                pinned = pinned,
                muted = muted,
                draft = draft,
                onClick = {
                    if (offsetX.value < -4f) {
                        scope.launch { offsetX.animateTo(0f, tween(160)) }
                    } else {
                        onClick()
                    }
                },
                onLongClick = onLongClick
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRow(
    item: ChatListItem,
    pinned: Boolean,
    muted: Boolean,
    draft: String? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OmmeshAvatar(
            name = item.title,
            size = 44.dp,
            nodeType = item.nodeType,
            channel = item.channelAccess
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = item.title,
                        color = c.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (item.isFavourite) {
                        OmmeshIcon(OmmeshIcons.StarFilled, tint = c.warning, size = 12.dp)
                    }
                    if (muted) {
                        OmmeshIcon(OmmeshIcons.BellOff, tint = c.textFaint, size = 13.dp)
                    }
                }
                if (item.lastTimestamp > 0L) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = formatAgo(item.lastTimestamp),
                        color = c.textMuted,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val draftTrimmed = draft?.trim().orEmpty()
                if (draftTrimmed.isNotEmpty()) {
                    Text(
                        text = buildAnnotatedString {
                            withStyle(SpanStyle(color = c.danger, fontWeight = FontWeight.Medium)) {
                                append("Черновик: ")
                            }
                            append(draftTrimmed)
                        },
                        color = c.textMuted,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Text(
                        text = item.preview,
                        color = c.textMuted,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (item.hasUnreadReaction) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(c.accentSubtle)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = "♥", color = c.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (item.unread > 0) {
                    Spacer(Modifier.width(8.dp))
                    OmmeshBadge(count = item.unread)
                } else if (!item.hasUnreadReaction && pinned) {
                    Spacer(Modifier.width(8.dp))
                    OmmeshIcon(OmmeshIcons.Pin, tint = c.textFaint, size = 13.dp)
                }
            }
        }
    }
}

private fun buildHighlightedSnippet(
    text: String,
    queryLower: String,
    highlightText: Color,
    highlightBg: Color
) = buildAnnotatedString {
    if (queryLower.isEmpty()) {
        append(text)
        return@buildAnnotatedString
    }
    val lower = text.lowercase()
    var cursor = 0
    while (cursor < text.length) {
        val idx = lower.indexOf(queryLower, cursor)
        if (idx < 0) {
            append(text.substring(cursor))
            break
        }
        if (idx > cursor) append(text.substring(cursor, idx))
        withStyle(SpanStyle(color = highlightText, background = highlightBg, fontWeight = FontWeight.SemiBold)) {
            append(text.substring(idx, idx + queryLower.length))
        }
        cursor = idx + queryLower.length
    }
}

@Composable
private fun ListGroupLabel(text: String) {
    val c = LocalOmmeshColors.current
    Text(
        text = text,
        color = c.textFaint,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.7.sp,
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 4.dp)
    )
}

private fun formatChatPreviewText(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return "Пока тихо."
    val shown = dev.cm4ker.meshnet.app.text.SharedDomainText.decodeLookalikes(trimmed)
    val place = parsePlaceCoords(shown)
    if (place != null) {
        return if (place.caption.isNotBlank()) "📍 Место · ${place.caption}" else "📍 Место"
    }
    return dev.cm4ker.meshnet.app.text.TextFormat.plainText(shown)
}
