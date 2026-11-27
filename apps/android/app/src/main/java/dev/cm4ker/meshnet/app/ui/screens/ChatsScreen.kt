package dev.cm4ker.meshnet.app.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.ui.components.ChannelAccess
import dev.cm4ker.meshnet.app.ui.components.OmmeshAvatar
import dev.cm4ker.meshnet.app.ui.components.OmmeshBadge
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIconButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcons
import dev.cm4ker.meshnet.app.ui.components.OmmeshRadioTag
import dev.cm4ker.meshnet.app.ui.components.OmmeshSearchField
import dev.cm4ker.meshnet.app.ui.components.formatAgo
import dev.cm4ker.meshnet.app.ui.components.nodeKindRu
import dev.cm4ker.meshnet.app.ui.components.pluralRu
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors

enum class ChatSortOrder(val shortLabel: String, val fullLabel: String) {
    RECENT("Недавние", "По последнему сообщению"),
    UNREAD("Непрочитанные", "Сначала непрочитанные"),
    NAME("По имени", "По алфавиту")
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
    val unread: Int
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
    onTogglePin: (String) -> Unit,
    onToggleMute: (String) -> Unit,
    onOpenConversation: (String) -> Unit,
    onOpenSettings: () -> Unit
) {
    val c = LocalOmmeshColors.current
    var query by rememberSaveable { mutableStateOf("") }
    var sortOrder by rememberSaveable { mutableStateOf(ChatSortOrder.RECENT) }
    var channelsFirst by rememberSaveable { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var newChatOpen by remember { mutableStateOf(false) }
    var menuTarget by remember { mutableStateOf<ChatListItem?>(null) }

    val allItems = remember(snapshot) {
        val list = mutableListOf<ChatListItem>()
        val included = mutableSetOf<String>()
        for (ch in snapshot.channels) {
            included.add(ch.conversationId)
            val msgs = snapshot.messages[ch.conversationId].orEmpty()
            val last = msgs.lastOrNull()
            val preview = when {
                last == null -> "Пока тихо."
                !last.senderName.isNullOrBlank() -> "${last.senderName}: ${last.text}"
                else -> last.text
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
                    channelAccess = null,
                    nodeType = contact.type,
                    isFavourite = (contact.flags and 1) != 0,
                    preview = last?.text ?: "Пока тихо.",
                    lastTimestamp = last?.timestamp ?: contact.lastAdvert,
                    unread = snapshot.unread[contact.conversationId] ?: 0
                )
            )
        }
        for ((convId, msgs) in snapshot.messages) {
            if (convId in included || msgs.isEmpty()) continue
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
                    preview = last.text,
                    lastTimestamp = last.timestamp,
                    unread = snapshot.unread[convId] ?: 0
                )
            )
        }
        list
    }

    val comparator = remember(sortOrder, channelsFirst) {
        val base = when (sortOrder) {
            ChatSortOrder.RECENT -> compareByDescending<ChatListItem> { it.lastTimestamp }.thenBy { it.title.lowercase() }
            ChatSortOrder.UNREAD -> compareByDescending<ChatListItem> { it.unread > 0 }.thenByDescending { it.lastTimestamp }
            ChatSortOrder.NAME -> compareBy<ChatListItem> { it.title.lowercase() }
        }
        if (channelsFirst) compareByDescending<ChatListItem> { it.isChannel }.then(base) else base
    }

    val q = query.trim().lowercase()
    val pinnedRows = remember(allItems, pinnedIds, comparator) {
        allItems.filter { it.conversationId in pinnedIds }.sortedWith(comparator)
    }
    val regularRows = remember(allItems, pinnedIds, comparator) {
        allItems.filter { it.conversationId !in pinnedIds }.sortedWith(comparator)
    }
    val unreadChatsCount = remember(allItems) { allItems.count { it.unread > 0 } }

    val matchedChats = remember(allItems, q, comparator) {
        if (q.isEmpty()) emptyList()
        else allItems.filter { it.title.lowercase().contains(q) }.sortedWith(comparator)
    }
    val matchedMessages = remember(snapshot.messages, allItems, q) {
        if (q.length < 2) emptyList()
        else {
            val byId = allItems.associateBy { it.conversationId }
            buildList {
                for ((convId, msgs) in snapshot.messages) {
                    val chat = byId[convId] ?: continue
                    for (m in msgs) {
                        if (m.text.lowercase().contains(q) || (m.senderName?.lowercase()?.contains(q) == true)) {
                            add(MessageSearchHit(m, chat))
                        }
                    }
                }
            }.sortedByDescending { it.message.timestamp }.take(40)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
    ) {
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
                    items(matchedChats, key = { "sc:${it.conversationId}" }) { item ->
                        ChatRow(
                            item = item,
                            pinned = item.conversationId in pinnedIds,
                            muted = item.conversationId in mutedIds,
                            onClick = { onOpenConversation(item.conversationId) },
                            onLongClick = { menuTarget = item }
                        )
                    }
                }
                if (matchedMessages.isNotEmpty()) {
                    item {
                        ListGroupLabel("СООБЩЕНИЯ · ${matchedMessages.size}")
                    }
                    items(matchedMessages, key = { "sm:${it.message.id}" }) { hit ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 64.dp)
                                .clickable { onOpenConversation(hit.chat.conversationId) }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OmmeshAvatar(
                                name = hit.chat.title,
                                size = 40.dp,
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
                                        fontSize = 13.5.sp,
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
                                Text(
                                    text = hit.message.text,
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
                            .padding(start = 16.dp, end = 8.dp, top = 2.dp),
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
                        Box {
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
                            DropdownMenu(
                                expanded = sortMenuOpen,
                                onDismissRequest = { sortMenuOpen = false },
                                containerColor = c.elevated
                            ) {
                                ChatSortOrder.entries.forEach { order ->
                                    DropdownMenuItem(
                                        text = {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Text(
                                                    text = order.fullLabel,
                                                    color = if (sortOrder == order) c.accent else c.text,
                                                    fontSize = 13.sp
                                                )
                                            }
                                        },
                                        onClick = {
                                            sortOrder = order
                                            sortMenuOpen = false
                                        }
                                    )
                                }
                                HorizontalDivider(color = c.border)
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (channelsFirst) "✓ Сначала каналы" else "Сначала каналы",
                                            color = if (channelsFirst) c.accent else c.text,
                                            fontSize = 13.sp
                                        )
                                    },
                                    onClick = {
                                        channelsFirst = !channelsFirst
                                        sortMenuOpen = false
                                    }
                                )
                            }
                        }
                    }
                }

                // Pinned group
                if (pinnedRows.isNotEmpty()) {
                    items(pinnedRows, key = { it.conversationId }) { item ->
                        ChatRow(
                            item = item,
                            pinned = true,
                            muted = item.conversationId in mutedIds,
                            onClick = { onOpenConversation(item.conversationId) },
                            onLongClick = { menuTarget = item }
                        )
                    }
                    if (regularRows.isNotEmpty()) {
                        item(key = "pinned-divider") {
                            HorizontalDivider(color = c.borderStrong, thickness = 1.dp)
                        }
                    }
                }

                // Regular chats
                items(regularRows, key = { it.conversationId }) { item ->
                    ChatRow(
                        item = item,
                        pinned = false,
                        muted = item.conversationId in mutedIds,
                        onClick = { onOpenConversation(item.conversationId) },
                        onLongClick = { menuTarget = item }
                    )
                }
            }
        }
    }

    // Long-press chat actions sheet (Pin / Unpin)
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable {
                            onTogglePin(target.conversationId)
                            menuTarget = null
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OmmeshIcon(OmmeshIcons.Pin, tint = c.textMuted, size = 18.dp)
                    Text(
                        text = if (isPinned) "Открепить" else "Закрепить сверху",
                        color = c.text,
                        fontSize = 14.sp
                    )
                }
                HorizontalDivider(color = c.border)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable {
                            onToggleMute(target.conversationId)
                            menuTarget = null
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OmmeshIcon(if (isMuted) OmmeshIcons.Bell else OmmeshIcons.BellOff, tint = c.textMuted, size = 18.dp)
                    Text(
                        text = if (isMuted) "Включить звук" else "Отключить звук",
                        color = c.text,
                        fontSize = 14.sp
                    )
                }
            }
        }
    }

    // New Chat bottom sheet (all contacts & channels)
    if (newChatOpen) {
        ModalBottomSheet(
            onDismissRequest = { newChatOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.elevated,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(top = 14.dp, bottom = 16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Новый чат",
                        color = c.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    OmmeshIconButton(onClick = { newChatOpen = false }) {
                        OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                    }
                }
                HorizontalDivider(color = c.border, modifier = Modifier.padding(top = 8.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
                    if (snapshot.channels.isNotEmpty()) {
                        item { ListGroupLabel("КАНАЛЫ") }
                        items(snapshot.channels, key = { "nc:${it.conversationId}" }) { ch ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        newChatOpen = false
                                        onOpenConversation(ch.conversationId)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                OmmeshAvatar(
                                    name = ch.name.ifBlank { "Канал ${ch.index}" },
                                    size = 36.dp,
                                    channel = if (ch.index == 0 || ch.name.startsWith("#")) ChannelAccess.PUBLIC else ChannelAccess.PRIVATE
                                )
                                Text(
                                    text = ch.name.ifBlank { "Канал ${ch.index}" },
                                    color = c.text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                    if (snapshot.contacts.isNotEmpty()) {
                        item { ListGroupLabel("КОНТАКТЫ") }
                        items(snapshot.contacts, key = { "np:${it.publicKey}" }) { contact ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        newChatOpen = false
                                        onOpenConversation(contact.conversationId)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                OmmeshAvatar(
                                    name = contact.name.ifBlank { contact.publicKey.take(8) },
                                    size = 36.dp,
                                    nodeType = contact.type
                                )
                                Column {
                                    Text(
                                        text = contact.name.ifBlank { contact.publicKey.take(8) },
                                        color = c.text,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = nodeKindRu(contact.type),
                                        color = c.textMuted,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRow(
    item: ChatListItem,
    pinned: Boolean,
    muted: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OmmeshAvatar(
            name = item.title,
            size = 42.dp,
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
                Text(
                    text = item.preview,
                    color = c.textMuted,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (item.unread > 0) {
                    Spacer(Modifier.width(8.dp))
                    OmmeshBadge(count = item.unread)
                } else if (pinned) {
                    Spacer(Modifier.width(8.dp))
                    OmmeshIcon(OmmeshIcons.Pin, tint = c.textFaint, size = 13.dp)
                }
            }
        }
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
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
    )
}
