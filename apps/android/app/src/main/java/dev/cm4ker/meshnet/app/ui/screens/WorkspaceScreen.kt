package dev.cm4ker.meshnet.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.session.LogEntry
import dev.cm4ker.meshnet.app.ui.components.OmmeshBadge
import dev.cm4ker.meshnet.app.ui.components.OmmeshChatTabIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcons
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors

enum class WorkspaceTab(val title: String) {
    CHATS("Чаты"),
    MESH("Сеть"),
    SETTINGS("Настройки")
}

data class ParityRoute(
    val seq: Int,
    val tab: WorkspaceTab,
    val conversation: String? = null,
    val settingsSubPage: SettingsSubPage? = null
)

@Composable
fun WorkspaceScreen(
    snapshot: SessionSnapshot,
    transportLabel: String?,
    themeId: String,
    chatBackdropEnabled: Boolean,
    appSettings: AppSettings,
    logs: List<LogEntry>,
    pinnedIds: Set<String>,
    mutedIds: Set<String>,
    onTogglePin: (String) -> Unit,
    onToggleMute: (String) -> Unit,
    onSelectTheme: (String) -> Unit,
    onToggleChatBackdrop: (Boolean) -> Unit,
    onUpdateSettings: (AppSettings) -> Unit,
    onClearLogs: () -> Unit,
    onResetAppSettings: () -> Unit,
    onFocusConversation: (String?) -> Unit,
    onSendDirect: (String, String) -> Unit,
    onSendChannel: (Int, String) -> Unit,
    onSendAdvert: (Boolean) -> Unit,
    onRefreshBattery: () -> Unit,
    onSetNodeName: (String) -> Unit = {},
    onSetRadioParams: (Int, Int, Int, Int) -> Unit = { _, _, _, _ -> },
    onSetTxPower: (Int) -> Unit = {},
    onSetPosition: (Double, Double) -> Unit = { _, _ -> },
    onResetContactPath: (String) -> Unit = {},
    onRemoveContact: (String) -> Unit = {},
    onSetChannel: (Int, String, String?) -> Unit = { _, _, _ -> },
    onDeleteConversation: (String) -> Unit = {},
    onRebootRadio: () -> Unit = {},
    onDisconnect: () -> Unit,
    parityRoute: ParityRoute? = null,
    openConversationRequest: Pair<Int, String>? = null
) {
    val c = LocalOmmeshColors.current
    var tab by rememberSaveable { mutableStateOf(WorkspaceTab.CHATS) }
    var activeConversation by rememberSaveable { mutableStateOf<String?>(null) }
    var openChannelInfoIdx by rememberSaveable { mutableStateOf<Int?>(null) }
    var openProfileKey by rememberSaveable { mutableStateOf<String?>(null) }
    var drafts by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var internalSubPageReq by remember { mutableStateOf<Pair<Int, SettingsSubPage>?>(null) }

    androidx.compose.runtime.LaunchedEffect(parityRoute?.seq) {
        if (parityRoute != null) {
            tab = parityRoute.tab
            activeConversation = parityRoute.conversation
        }
    }

    androidx.compose.runtime.LaunchedEffect(openConversationRequest?.first) {
        val conv = openConversationRequest?.second
        if (!conv.isNullOrBlank()) {
            tab = WorkspaceTab.CHATS
            activeConversation = conv
        }
    }

    DisposableEffect(activeConversation) {
        onFocusConversation(activeConversation)
        onDispose {
            if (activeConversation != null) onFocusConversation(null)
        }
    }

    val chInfoIdx = openChannelInfoIdx
    if (chInfoIdx != null) {
        val ch = snapshot.channels.find { it.index == chInfoIdx }
        if (ch != null) {
            BackHandler { openChannelInfoIdx = null }
            ChannelInfoScreen(
                channel = ch,
                messages = snapshot.messages[ch.conversationId].orEmpty(),
                contacts = snapshot.contacts,
                selfName = snapshot.selfInfo?.name,
                muted = ch.conversationId in mutedIds,
                onToggleMute = { onToggleMute(ch.conversationId) },
                onRenameChannel = { idx, newName, secret -> onSetChannel(idx, newName, secret) },
                onRemoveChannel = { idx ->
                    onSetChannel(idx, "", "00000000000000000000000000000000")
                    openChannelInfoIdx = null
                    activeConversation = null
                },
                onOpenContactProfile = { key ->
                    openChannelInfoIdx = null
                    openProfileKey = key
                },
                onOpenDirectChat = { key ->
                    openChannelInfoIdx = null
                    activeConversation = "c:$key"
                },
                onMentionInChannel = { name ->
                    val conv = ch.conversationId
                    val tag = "@[$name] "
                    val cur = drafts[conv].orEmpty()
                    if (!cur.startsWith(tag)) {
                        drafts = drafts + (conv to (tag + cur))
                    }
                    openChannelInfoIdx = null
                    activeConversation = conv
                },
                onBack = { openChannelInfoIdx = null }
            )
            return
        } else {
            openChannelInfoIdx = null
        }
    }

    val profileKey = openProfileKey
    if (profileKey != null) {
        val contact = snapshot.contacts.find { it.publicKey.equals(profileKey, ignoreCase = true) }
        if (contact != null) {
            BackHandler { openProfileKey = null }
            NodeProfileScreen(
                contact = contact,
                selfInfo = snapshot.selfInfo,
                muted = contact.conversationId in mutedIds,
                onToggleMute = { onToggleMute(contact.conversationId) },
                onOpenChat = {
                    val conv = contact.conversationId
                    openProfileKey = null
                    activeConversation = conv
                },
                onShowOnMap = {
                    openProfileKey = null
                    activeConversation = null
                    tab = WorkspaceTab.MESH
                },
                onResetPath = { onResetContactPath(contact.publicKey) },
                onRemoveContact = {
                    onRemoveContact(contact.publicKey)
                    openProfileKey = null
                    if (activeConversation == contact.conversationId) activeConversation = null
                },
                onBack = { openProfileKey = null }
            )
            return
        } else {
            openProfileKey = null
        }
    }

    val openConv = activeConversation
    if (openConv != null) {
        BackHandler { activeConversation = null }
        ConversationScreen(
            conversationId = openConv,
            snapshot = snapshot,
            backdropEnabled = chatBackdropEnabled,
            largeEmoji = appSettings.largeEmoji,
            homoglyphsEnabled = appSettings.homoglyphsEnabled,
            linkPreviewsEnabled = appSettings.linkPreviewsEnabled,
            initialDraft = drafts[openConv].orEmpty(),
            onDraftChange = { next ->
                drafts = if (next.isBlank()) drafts - openConv else drafts + (openConv to next)
            },
            onOpenChannelInfo = { idx -> openChannelInfoIdx = idx },
            onOpenContactProfile = { key -> openProfileKey = key },
            onOpenAttachmentsSettings = {
                activeConversation = null
                tab = WorkspaceTab.SETTINGS
                val nextSeq = (internalSubPageReq?.first ?: 0) + 1
                internalSubPageReq = nextSeq to SettingsSubPage.ATTACHMENTS
            },
            onShowOnMeshMap = { _, _ ->
                activeConversation = null
                tab = WorkspaceTab.MESH
            },
            onSendAdvert = onSendAdvert,
            onBack = { activeConversation = null },
            onSend = { text ->
                when {
                    openConv.startsWith("ch:") -> {
                        val idx = openConv.removePrefix("ch:").toIntOrNull() ?: 0
                        onSendChannel(idx, text)
                    }
                    openConv.startsWith("c:") -> {
                        onSendDirect(openConv.removePrefix("c:"), text)
                    }
                    openConv.startsWith("p:") -> {
                        onSendDirect(openConv.removePrefix("p:"), text)
                    }
                }
            }
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
    ) {
        // Content — each section draws its own exact Ommesh header/layout
        Box(modifier = Modifier.weight(1f)) {
            when (tab) {
                WorkspaceTab.CHATS -> ChatsScreen(
                    snapshot = snapshot,
                    pinnedIds = pinnedIds,
                    mutedIds = mutedIds,
                    drafts = drafts,
                    onTogglePin = onTogglePin,
                    onToggleMute = onToggleMute,
                    onMarkRead = { convId ->
                        onFocusConversation(convId)
                        onFocusConversation(null)
                    },
                    onDeleteConversation = onDeleteConversation,
                    onCreateChannel = onSetChannel,
                    onOpenConversation = { activeConversation = it },
                    onOpenProfile = { openProfileKey = it },
                    onOpenChannelInfo = { openChannelInfoIdx = it },
                    onOpenSettings = { tab = WorkspaceTab.SETTINGS }
                )
                WorkspaceTab.MESH -> NodesScreen(
                    snapshot = snapshot,
                    onOpenConversation = { activeConversation = it },
                    onOpenProfile = { openProfileKey = it },
                    onResetContactPath = onResetContactPath,
                    onRemoveContact = onRemoveContact,
                    onSetPosition = onSetPosition,
                    onSendAdvert = onSendAdvert
                )
                WorkspaceTab.SETTINGS -> RadioScreen(
                    snapshot = snapshot,
                    transportLabel = transportLabel,
                    themeId = themeId,
                    chatBackdropEnabled = chatBackdropEnabled,
                    appSettings = appSettings,
                    logs = logs,
                    onSelectTheme = onSelectTheme,
                    onToggleChatBackdrop = onToggleChatBackdrop,
                    onUpdateSettings = onUpdateSettings,
                    onClearLogs = onClearLogs,
                    onResetAppSettings = onResetAppSettings,
                    onSendAdvert = onSendAdvert,
                    onRefreshBattery = onRefreshBattery,
                    onSetNodeName = onSetNodeName,
                    onSetRadioParams = onSetRadioParams,
                    onSetTxPower = onSetTxPower,
                    onSetPosition = onSetPosition,
                    onRebootRadio = onRebootRadio,
                    onDisconnect = onDisconnect,
                    paritySubPage = internalSubPageReq?.second ?: parityRoute?.settingsSubPage,
                    paritySeq = (parityRoute?.seq ?: 0) * 1000 + (internalSubPageReq?.first ?: 0)
                )
            }
        }

        // Exact Ommesh `.tabbar` (workspace.css: --chrome bg, 1px --border top, 52px height, no M3 pill)
        HorizontalDivider(color = c.border, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.chrome)
                .navigationBarsPadding()
                .height(52.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TabBarItem(
                label = WorkspaceTab.CHATS.title,
                selected = tab == WorkspaceTab.CHATS,
                badgeCount = snapshot.totalUnread,
                showErrorDot = false,
                onClick = { tab = WorkspaceTab.CHATS },
                modifier = Modifier.weight(1f)
            ) { tint, selected ->
                OmmeshChatTabIcon(
                    tint = tint,
                    apexColor = c.success,
                    active = selected,
                    size = 22.dp
                )
            }
            TabBarItem(
                label = WorkspaceTab.MESH.title,
                selected = tab == WorkspaceTab.MESH,
                badgeCount = 0,
                showErrorDot = false,
                onClick = { tab = WorkspaceTab.MESH },
                modifier = Modifier.weight(1f)
            ) { tint, _ ->
                OmmeshIcon(OmmeshIcons.Nodes, tint = tint, size = 22.dp)
            }
            TabBarItem(
                label = WorkspaceTab.SETTINGS.title,
                selected = tab == WorkspaceTab.SETTINGS,
                badgeCount = 0,
                showErrorDot = snapshot.status != SessionStatus.READY,
                onClick = { tab = WorkspaceTab.SETTINGS },
                modifier = Modifier.weight(1f)
            ) { tint, _ ->
                OmmeshIcon(OmmeshIcons.Settings, tint = tint, size = 22.dp)
            }
        }
    }
}

@Composable
private fun TabBarItem(
    label: String,
    selected: Boolean,
    badgeCount: Int,
    showErrorDot: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (tint: androidx.compose.ui.graphics.Color, selected: Boolean) -> Unit
) {
    val c = LocalOmmeshColors.current
    val tint = if (selected) c.accent else c.textMuted

    Box(
        modifier = modifier
            .fillMaxHeight()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                icon(tint, selected)
                if (badgeCount > 0) {
                    OmmeshBadge(
                        count = badgeCount,
                        compact = true,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 12.dp, y = (-4).dp)
                    )
                } else if (showErrorDot) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 4.dp, y = (-2).dp)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(c.danger)
                    )
                }
            }
            Text(
                text = label,
                color = tint,
                fontSize = 11.sp,
                lineHeight = 13.sp,
                maxLines = 1
            )
        }
    }
}
