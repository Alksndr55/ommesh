package dev.cm4ker.meshnet.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors

enum class WorkspaceTab(val title: String) {
    CHATS("Чаты"),
    NODES("Узлы"),
    RADIO("Радио")
}

@Composable
fun WorkspaceScreen(
    snapshot: SessionSnapshot,
    transportLabel: String?,
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onFocusConversation: (String?) -> Unit,
    onSendDirect: (String, String) -> Unit,
    onSendChannel: (Int, String) -> Unit,
    onSendAdvert: (Boolean) -> Unit,
    onRefreshBattery: () -> Unit,
    onDisconnect: () -> Unit
) {
    val c = LocalOmmeshColors.current
    var tab by rememberSaveable { mutableStateOf(WorkspaceTab.CHATS) }
    var activeConversation by rememberSaveable { mutableStateOf<String?>(null) }

    DisposableEffect(activeConversation) {
        onFocusConversation(activeConversation)
        onDispose {
            if (activeConversation != null) onFocusConversation(null)
        }
    }

    val openConv = activeConversation
    if (openConv != null) {
        BackHandler { activeConversation = null }
        ConversationScreen(
            conversationId = openConv,
            snapshot = snapshot,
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
        // Top Header
        Surface(color = c.panel, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val dotColor = when (snapshot.status) {
                    SessionStatus.READY -> c.success
                    SessionStatus.SYNCING, SessionStatus.CONNECTING -> c.warning
                    SessionStatus.DISCONNECTED -> c.danger
                }
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tab.title,
                        color = c.text,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = snapshot.selfInfo?.name ?: (transportLabel ?: "Ommesh"),
                        color = c.textFaint,
                        fontSize = 12.sp
                    )
                }
            }
        }
        HorizontalDivider(color = c.border, thickness = 0.5.dp)

        // Content
        Box(modifier = Modifier.weight(1f)) {
            when (tab) {
                WorkspaceTab.CHATS -> ChatsScreen(
                    snapshot = snapshot,
                    onOpenConversation = { activeConversation = it }
                )
                WorkspaceTab.NODES -> NodesScreen(
                    snapshot = snapshot,
                    onOpenContact = { contact ->
                        activeConversation = contact.conversationId
                    }
                )
                WorkspaceTab.RADIO -> RadioScreen(
                    snapshot = snapshot,
                    transportLabel = transportLabel,
                    darkTheme = darkTheme,
                    onToggleTheme = onToggleTheme,
                    onSendAdvert = onSendAdvert,
                    onRefreshBattery = onRefreshBattery,
                    onDisconnect = onDisconnect
                )
            }
        }

        // Bottom Navigation
        HorizontalDivider(color = c.border, thickness = 0.5.dp)
        NavigationBar(
            containerColor = c.panel,
            modifier = Modifier.navigationBarsPadding()
        ) {
            val itemColors = NavigationBarItemDefaults.colors(
                selectedIconColor = c.accent,
                selectedTextColor = c.accent,
                unselectedIconColor = c.textMuted,
                unselectedTextColor = c.textMuted,
                indicatorColor = c.accent.copy(alpha = 0.14f)
            )
            NavigationBarItem(
                selected = tab == WorkspaceTab.CHATS,
                onClick = { tab = WorkspaceTab.CHATS },
                colors = itemColors,
                label = { Text(WorkspaceTab.CHATS.title) },
                icon = {
                    BadgedBox(
                        badge = {
                            if (snapshot.totalUnread > 0) {
                                Badge(containerColor = c.accent, contentColor = c.accentContrast) {
                                    Text(snapshot.totalUnread.toString())
                                }
                            }
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Chat, contentDescription = null)
                    }
                }
            )
            NavigationBarItem(
                selected = tab == WorkspaceTab.NODES,
                onClick = { tab = WorkspaceTab.NODES },
                colors = itemColors,
                label = { Text(WorkspaceTab.NODES.title) },
                icon = { Icon(Icons.Rounded.Hub, contentDescription = null) }
            )
            NavigationBarItem(
                selected = tab == WorkspaceTab.RADIO,
                onClick = { tab = WorkspaceTab.RADIO },
                colors = itemColors,
                label = { Text(WorkspaceTab.RADIO.title) },
                icon = { Icon(Icons.Rounded.Router, contentDescription = null) }
            )
        }
    }
}
