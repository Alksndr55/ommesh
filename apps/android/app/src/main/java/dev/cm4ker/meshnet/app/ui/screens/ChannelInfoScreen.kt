package dev.cm4ker.meshnet.app.ui.screens

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.ChannelRecord
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.DomainHelpers
import dev.cm4ker.meshnet.app.model.MessageDirection
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.session.AppSettingsStore
import dev.cm4ker.meshnet.app.text.LocalOmmeshLang
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.text.i18n
import dev.cm4ker.meshnet.app.ui.components.ChannelAccess
import dev.cm4ker.meshnet.app.ui.components.OmmeshAvatar
import dev.cm4ker.meshnet.app.ui.components.OmmeshButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonVariant
import dev.cm4ker.meshnet.app.ui.components.OmmeshChatTabIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshConfirmDialog
import dev.cm4ker.meshnet.app.ui.components.OmmeshGroup
import dev.cm4ker.meshnet.app.ui.components.OmmeshHeroName
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcons
import dev.cm4ker.meshnet.app.ui.components.OmmeshLinkRow
import dev.cm4ker.meshnet.app.ui.components.OmmeshRowDivider
import dev.cm4ker.meshnet.app.ui.components.OmmeshScreenHead
import dev.cm4ker.meshnet.app.ui.components.OmmeshSearchField
import dev.cm4ker.meshnet.app.ui.components.OmmeshSheetGrab
import dev.cm4ker.meshnet.app.ui.components.OmmeshSwitch
import dev.cm4ker.meshnet.app.ui.components.OmmeshTextInput
import dev.cm4ker.meshnet.app.ui.components.OmmeshToastBanner
import dev.cm4ker.meshnet.app.ui.components.RegionSheet
import dev.cm4ker.meshnet.app.ui.components.RegionTarget
import dev.cm4ker.meshnet.app.ui.components.channelAccessOf
import dev.cm4ker.meshnet.app.ui.components.copyToClipboard
import dev.cm4ker.meshnet.app.ui.components.formatAgoPhrase
import dev.cm4ker.meshnet.app.ui.components.nodeKindRu
import dev.cm4ker.meshnet.app.ui.components.routeLabelRu
import dev.cm4ker.meshnet.app.ui.components.sheetShape
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlinx.coroutines.delay

private const val KEYLESS_CHANNEL_INDEX_ANDROID = 255
private const val KEYLESS_CHANNEL_INDEX_WEB = -1

private data class ChannelWriterSummary(
    val name: String,
    val mine: Boolean,
    val count: Int,
    val lastAtSec: Long,
    val lastMsg: MessageRecord
)

internal fun isKeylessChannel(channel: ChannelRecord): Boolean =
    channel.index == KEYLESS_CHANNEL_INDEX_ANDROID ||
        channel.index == KEYLESS_CHANNEL_INDEX_WEB ||
        (channel.secret.isNotEmpty() && channel.secret.all { it == '0' } && channel.name.isBlank())

/** Exact port of `wayOf` (`apps/web/src/components/ChannelWriters.tsx:77-84`). */
internal fun writerWayOf(
    lastMsg: MessageRecord,
    contacts: List<ContactRecord>,
    lang: String = OmmeshI18n.currentLang
): String? {
    val hops = lastMsg.hops ?: return null
    if (hops == 0) return OmmeshI18n.t("chats.chat.direct", lang = lang)
    val count = OmmeshI18n.t("chats.chat.hops", count = hops, lang = lang)
    val firstEcho = lastMsg.echoes.firstOrNull { it.path.isNotEmpty() || it.pathHex.length >= 2 || !it.byName.isNullOrBlank() }
    val firstHash = firstEcho?.path?.firstOrNull()?.takeIf { it.isNotBlank() }
        ?: firstEcho?.pathHex?.take(2)?.takeIf { it.length == 2 }
    val relayName = when {
        firstHash != null -> {
            val low = firstHash.lowercase()
            contacts.firstOrNull { it.publicKey.lowercase().startsWith(low) }?.name?.ifBlank { null }
                ?: firstEcho?.byName?.ifBlank { null }
                ?: firstHash.uppercase()
        }
        !firstEcho?.byName.isNullOrBlank() -> firstEcho!!.byName!!
        else -> null
    }
    return if (relayName != null) {
        OmmeshI18n.t("chats.writers.via", "hops" to count, "name" to relayName, lang = lang)
    } else {
        count
    }
}

/** Exact port of `nodeLine` (`apps/web/src/components/ChannelWriters.tsx:140-143`). */
private fun writerNodeLine(contact: ContactRecord, lang: String): String {
    val heardMs = computeHeardAtMs(contact)
    val heard = if (heardMs != null) {
        OmmeshI18n.t("chats.chat.heardAgo", "time" to formatAgoPhrase(heardMs), lang = lang)
    } else {
        OmmeshI18n.t("chats.chat.neverHeard", lang = lang)
    }
    val hops = routeLabelRu(contact.outPathLen) ?: OmmeshI18n.t("chats.chat.flood", lang = lang)
    return listOf(nodeKindRu(contact.type), heard, hops).joinToString(" · ")
}

/**
 * Full-screen `ChannelView` + `KeylessView` + `ChatNotices` + `ChannelWriters` matching
 * `apps/web/src/components/ChannelView.tsx`, `ChatNotices.tsx`, and `ChannelWriters.tsx`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelInfoScreen(
    channel: ChannelRecord,
    snapshot: SessionSnapshot,
    messages: List<MessageRecord>,
    contacts: List<ContactRecord> = emptyList(),
    selfName: String? = null,
    muted: Boolean,
    onToggleMute: () -> Unit,
    onSetChannelRegion: (Int, String?) -> Unit = { _, _ -> },
    onStartRegionSurvey: () -> Unit = {},
    onClearRegionSurvey: () -> Unit = {},
    onRenameChannel: (Int, String, String) -> Unit,
    onRemoveChannel: (Int, Boolean) -> Unit,
    onOpenContactProfile: (String) -> Unit = {},
    onOpenDirectChat: (String) -> Unit = {},
    onMentionInChannel: (String) -> Unit = {},
    onBack: () -> Unit,
    onFilterSender: ((name: String, mine: Boolean) -> Unit)? = null,
    onDeleteConversation: (() -> Unit)? = null
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val convId = channel.conversationId
    val online = snapshot.status == SessionStatus.READY
    val keyless = isKeylessChannel(channel)

    var nameDraft by remember(channel.name) { mutableStateOf(channel.name) }
    var writersOpen by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var toastMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(toastMsg) {
        if (toastMsg != null) {
            delay(2_200)
            toastMsg = null
        }
    }

    val access = if (keyless) ChannelAccess.KEYLESS else channelAccessOf(channel.index, channel.name)
    val displayTitle = when {
        keyless -> i18n("chats.conversation.keyless")
        channel.name.isNotBlank() -> channel.name
        else -> i18n("chats.conversation.channel", "index" to channel.index)
    }

    val writers = remember(messages, selfName, lang) {
        val grouped = LinkedHashMap<Pair<Boolean, String>, ChannelWriterSummary>()
        val fallbackSelf = OmmeshI18n.t("chats.details.you", lang = lang)
        for (m in messages) {
            val mine = m.direction == MessageDirection.OUT
            val who = if (mine) (selfName?.ifBlank { null } ?: fallbackSelf) else (m.senderName?.ifBlank { null } ?: continue)
            val key = mine to who
            val prev = grouped[key]
            val ts = m.timestamp
            if (prev == null) {
                grouped[key] = ChannelWriterSummary(name = who, mine = mine, count = 1, lastAtSec = ts, lastMsg = m)
            } else {
                grouped[key] = prev.copy(
                    count = prev.count + 1,
                    lastAtSec = maxOf(prev.lastAtSec, ts),
                    lastMsg = if (ts >= prev.lastAtSec) m else prev.lastMsg
                )
            }
        }
        grouped.values.sortedByDescending { it.lastAtSec }
    }

    val hasBottomBar = workspaceHasBottomBar()
    val scrollState = rememberScrollState()
    LaunchedEffect(convId) {
        scrollState.scrollTo(0)
    }

    fun commitRename() {
        if (!online) return
        val next = nameDraft.trim()
        if (next.isEmpty() || next == channel.name) {
            nameDraft = channel.name
            return
        }
        onRenameChannel(channel.index, next, channel.secret)
        toastMsg = OmmeshI18n.t("chats.channel.renamed", lang = lang)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
    ) {
        if (writersOpen) {
            BackHandler { writersOpen = false }
            ChannelWritersScreen(
                writers = writers,
                contacts = contacts,
                hasBottomBar = hasBottomBar,
                onOpenProfile = { key ->
                    writersOpen = false
                    onOpenContactProfile(key)
                },
                onOpenDirect = { key ->
                    writersOpen = false
                    onOpenDirectChat(key)
                },
                onMention = { name ->
                    writersOpen = false
                    onMentionInChannel(name)
                },
                onFilterSender = if (onFilterSender != null) {
                    { name, mine ->
                        writersOpen = false
                        onFilterSender(name, mine)
                    }
                } else null,
                onShowToast = { toastMsg = it },
                onBack = { writersOpen = false }
            )
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                OmmeshScreenHead(
                    title = i18n(if (keyless) "chats.keyless.head" else "chats.channel.title"),
                    onBack = onBack
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .let { m -> if (!hasBottomBar) m.navigationBarsPadding() else m }
                        .padding(top = 20.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Centered 68dp Hero (matches .hero in ChannelView.tsx / KeylessView)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OmmeshAvatar(name = displayTitle, size = 68.dp, channel = access)
                        if (keyless) {
                            Text(
                                text = displayTitle,
                                color = c.text,
                                fontSize = 22.sp,
                                lineHeight = 28.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = (-0.22).sp,
                                textAlign = TextAlign.Center
                            )
                        } else {
                            OmmeshHeroName(
                                name = displayTitle,
                                centered = true,
                                onCopy = { copied ->
                                    copyToClipboard(context, "channel", copied)
                                    toastMsg = OmmeshI18n.t("common.copied", lang = lang)
                                }
                            )
                        }
                        Text(
                            text = if (keyless) {
                                i18n("chats.keyless.subtitle")
                            } else {
                                i18n("chats.channel.slot", "index" to channel.index)
                            },
                            color = c.textMuted,
                            fontSize = 12.5.sp,
                            textAlign = TextAlign.Center
                        )
                    }

                    if (keyless) {
                        Text(
                            text = i18n("chats.keyless.about"),
                            color = c.textFaint,
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier.padding(horizontal = 24.dp)
                        )
                    }

                    // Shared ChatNotices + Sound + 9 Chat Backgrounds (`ChatNotices.tsx`)
                    ChatNoticesGroup(
                        convId = convId,
                        displayName = displayTitle,
                        kind = "channel",
                        radioKey = snapshot.selfInfo?.publicKey,
                        mutedFallback = muted,
                        onSyncLegacyMute = { nextMuted ->
                            if (nextMuted != muted) onToggleMute()
                        }
                    )

                    // Channel's own flood region (not shown for keyless)
                    if (!keyless && DomainHelpers.regionSupport(snapshot.deviceInfo).channel) {
                        var regionSheetOpen by remember { mutableStateOf(false) }
                        val ownRegion = snapshot.channelRegions[channel.secret.lowercase()]
                        OmmeshGroup {
                            OmmeshLinkRow(
                                icon = OmmeshIcons.Map,
                                label = i18n("chats.channel.region"),
                                value = DomainHelpers.regionLabelRu(
                                    region = ownRegion,
                                    radio = snapshot.floodRegion,
                                    channel = true
                                ),
                                onClick = { regionSheetOpen = true }
                            )
                        }
                        if (regionSheetOpen) {
                            RegionSheet(
                                snapshot = snapshot,
                                target = RegionTarget.Channel(channel.index),
                                onSetRadioRegion = {},
                                onSetChannelRegion = onSetChannelRegion,
                                onAskRegions = onStartRegionSurvey,
                                onClearSurvey = onClearRegionSurvey,
                                onDismiss = { regionSheetOpen = false }
                            )
                        }
                    }

                    // Writers row with overlapping 22dp mini-avatars & 2dp separator rings -> opens ChannelWriters
                    if (writers.isNotEmpty()) {
                        val preview = writers.take(3)
                        OmmeshGroup {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable { writersOpen = true }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(i18n("chats.channel.writers"), color = c.text, fontSize = 14.sp)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(contentAlignment = Alignment.CenterStart) {
                                        preview.forEachIndexed { idx, w ->
                                            Box(
                                                modifier = Modifier
                                                    .padding(start = (idx * 16).dp)
                                                    .size(26.dp)
                                                    .clip(c.shape(999.dp))
                                                    .background(c.panel),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                OmmeshAvatar(name = w.name, size = 22.dp)
                                            }
                                        }
                                    }
                                    Text(
                                        text = "${writers.size}",
                                        color = c.textMuted,
                                        fontSize = 13.5.sp,
                                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                                    )
                                    OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textFaint, size = 14.dp)
                                }
                            }
                        }
                    }

                    if (keyless) {
                        OmmeshGroup {
                            OmmeshLinkRow(
                                icon = OmmeshIcons.Trash,
                                label = i18n("chats.row.deleteChat"),
                                danger = true,
                                showChevron = false,
                                onClick = { confirmRemove = true }
                            )
                        }
                    } else {
                        // Editable channel name (gated on `online`)
                        OmmeshGroup(title = i18n("chats.channel.name")) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val canSave = online && nameDraft.trim().isNotEmpty() && nameDraft.trim() != channel.name
                                OmmeshTextInput(
                                    value = nameDraft,
                                    onValueChange = { if (it.toByteArray(Charsets.UTF_8).size <= 31) nameDraft = it },
                                    placeholder = i18n("chats.channel.nameLabel"),
                                    enabled = online,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = {
                                        focusManager.clearFocus()
                                        commitRename()
                                    }),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                if (canSave) {
                                    OmmeshButton(
                                        onClick = {
                                            focusManager.clearFocus()
                                            commitRename()
                                        },
                                        variant = OmmeshButtonVariant.PRIMARY,
                                        enabled = online,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(i18n("common.save"), color = c.accentContrast, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                        }

                        // Channel secret key (copyable)
                        OmmeshGroup(
                            title = i18n("chats.channel.key"),
                            note = i18n("chats.channel.keyNote")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable {
                                        copyToClipboard(context, "channel-key", channel.secret)
                                        toastMsg = OmmeshI18n.t("chats.channel.keyCopied", lang = lang)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = channel.secret,
                                    color = c.text,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                OmmeshIcon(OmmeshIcons.Copy, tint = c.textFaint, size = 15.dp)
                            }
                        }

                        if (channel.index == 0) {
                            Text(
                                text = i18n("chats.channel.firstStays"),
                                color = c.textFaint,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 24.dp)
                            )
                        } else {
                            OmmeshGroup {
                                OmmeshLinkRow(
                                    icon = OmmeshIcons.Trash,
                                    label = i18n("chats.channel.remove"),
                                    danger = true,
                                    showChevron = false,
                                    disabled = !online,
                                    onClick = { confirmRemove = true }
                                )
                            }
                        }
                    }
                }
            }
        }

        OmmeshToastBanner(
            text = toastMsg,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .let { m -> if (!hasBottomBar) m.navigationBarsPadding() else m }
                .padding(bottom = 18.dp)
        )
    }

    if (confirmRemove) {
        if (keyless) {
            OmmeshConfirmDialog(
                title = i18n("chats.list.dropTitle", "name" to displayTitle),
                body = i18n("chats.list.dropBody"),
                confirmLabel = i18n("common.delete"),
                confirmVariant = OmmeshButtonVariant.DANGER,
                onConfirm = {
                    confirmRemove = false
                    onDeleteConversation?.invoke()
                },
                onDismiss = { confirmRemove = false }
            )
        } else {
            RemoveChannelConfirmDialog(
                channel = channel,
                hasMessages = messages.isNotEmpty(),
                onConfirm = { dropMessages ->
                    confirmRemove = false
                    onRemoveChannel(channel.index, dropMessages)
                },
                onDismiss = { confirmRemove = false }
            )
        }
    }
}

/**
 * Confirmation to take a channel off the radio, shared by `ChatsScreen` and
 * `ChannelInfoScreen` (#147). Mirrors `RemoveChannelConfirm` in
 * `apps/web/src/components/ChannelView.tsx`.
 */
@Composable
fun RemoveChannelConfirmDialog(
    channel: ChannelRecord,
    hasMessages: Boolean,
    onConfirm: (dropMessages: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val c = LocalOmmeshColors.current
    var dropMessages by remember(channel.index) { mutableStateOf(true) }
    val fallbackName = i18n("chats.channel.fallbackName", "index" to channel.index)
    val removeName = channel.name.ifBlank { fallbackName }
    OmmeshConfirmDialog(
        title = i18n("chats.channel.removeTitle", "name" to removeName),
        body = i18n("chats.channel.removeBody"),
        bodyContent = if (hasMessages) {
            {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(dropMessages, role = Role.Switch) { dropMessages = it }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = i18n("chats.channel.removeMessages"),
                        color = c.text,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f)
                    )
                    OmmeshSwitch(
                        checked = dropMessages,
                        onCheckedChange = null
                    )
                }
            }
        } else null,
        confirmLabel = i18n("chats.channel.removeConfirm"),
        confirmVariant = OmmeshButtonVariant.DANGER,
        onConfirm = { onConfirm(hasMessages && dropMessages) },
        onDismiss = onDismiss
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelWritersScreen(
    writers: List<ChannelWriterSummary>,
    contacts: List<ContactRecord>,
    hasBottomBar: Boolean,
    onOpenProfile: (String) -> Unit,
    onOpenDirect: (String) -> Unit,
    onMention: (String) -> Unit,
    onFilterSender: ((name: String, mine: Boolean) -> Unit)?,
    onShowToast: (String) -> Unit,
    onBack: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val context = LocalContext.current
    val appPrefs by AppSettingsStore.prefs.collectAsState()
    var query by remember { mutableStateOf("") }
    var menuWriter by remember { mutableStateOf<ChannelWriterSummary?>(null) }
    var pickMatches by remember { mutableStateOf<Pair<String, List<ContactRecord>>?>(null) }

    val q = query.trim().lowercase()
    val shown = remember(writers, q) {
        if (q.isEmpty()) writers else writers.filter { it.name.lowercase().contains(q) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
    ) {
        OmmeshScreenHead(title = i18n("chats.writers.title"), onBack = onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .let { m -> if (!hasBottomBar) m.navigationBarsPadding() else m }
                .padding(top = 10.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
            ) {
                OmmeshSearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = i18n("chats.writers.find"),
                    trailingNote = if (q.isNotEmpty()) {
                        i18n("chats.writers.shown", "shown" to shown.size, "count" to writers.size)
                    } else {
                        i18n("chats.writers.count", count = writers.size)
                    },
                    noteHighlighted = q.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (shown.isEmpty()) {
                Text(
                    text = i18n(if (writers.isEmpty()) "chats.writers.none" else "chats.writers.noMatch"),
                    color = c.textFaint,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp)
                )
            } else {
                OmmeshGroup(note = if (writers.isNotEmpty()) i18n("chats.writers.note") else null) {
                    shown.forEachIndexed { idx, w ->
                        if (idx > 0) OmmeshRowDivider()
                        val blockId = if (!w.mine) AppSettingsStore.channelBlockId(w.name) else null
                        val blocked = blockId != null && blockId in appPrefs.globalBlockedSenders
                        val parts = buildList {
                            if (w.mine) add(OmmeshI18n.t("chats.writers.you", lang = lang))
                            if (blocked) add(OmmeshI18n.t("chats.writers.blocked", lang = lang))
                            if (w.lastAtSec > 0L) add(formatAgoPhrase(w.lastAtSec * 1000L))
                            add(OmmeshI18n.t("chats.writers.messages", count = w.count, lang = lang))
                        }
                        val hopsText = when (val h = w.lastMsg.hops) {
                            null -> null
                            0 -> i18n("chats.chat.direct")
                            else -> i18n("chats.chat.hops", count = h)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable(enabled = !w.mine || onFilterSender != null) {
                                    if (w.mine) {
                                        onFilterSender?.invoke(w.name, true)
                                    } else {
                                        menuWriter = w
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OmmeshAvatar(name = w.name, size = 32.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = w.name,
                                    color = c.text,
                                    fontSize = 14.sp,
                                    lineHeight = 18.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = parts.joinToString(" · "),
                                    color = c.textFaint,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (hopsText != null) {
                                Text(text = hopsText, color = c.textMuted, fontSize = 13.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }

            if (shown.isEmpty() && writers.isNotEmpty()) {
                Text(
                    text = i18n("chats.writers.note"),
                    color = c.textFaint,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 24.dp)
                )
            }
        }
    }

    // Writer action menu (matches writerMenu in ChannelWriters.tsx & sheets.css)
    val w = menuWriter
    if (w != null) {
        val found = remember(w.name, contacts) {
            contacts.filter { it.name.equals(w.name, ignoreCase = true) }
        }
        val one = found.singleOrNull()
        val blockId = AppSettingsStore.channelBlockId(w.name)
        val blocked = blockId != null && blockId in appPrefs.globalBlockedSenders
        val way = remember(w.lastMsg, contacts, lang) { writerWayOf(w.lastMsg, contacts, lang) }
        ModalBottomSheet(
            onDismissRequest = { menuWriter = null },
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
                Text(
                    text = if (way != null) "${w.name} · $way" else w.name,
                    color = c.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp)
                )
                OmmeshGroup(onSheet = true) {
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Person,
                        label = i18n("chats.writers.profile"),
                        hint = when {
                            found.isEmpty() -> i18n("chats.writers.noAdvert")
                            one != null -> writerNodeLine(one, lang)
                            else -> i18n("chats.chat.sameName", "count" to found.size, "name" to w.name)
                        },
                        disabled = found.isEmpty(),
                        showChevron = false,
                        onClick = {
                            menuWriter = null
                            when {
                                one != null -> onOpenProfile(one.publicKey)
                                found.size > 1 -> pickMatches = w.name to found
                            }
                        }
                    )
                    if (one != null && (one.type == 1 || one.type == 3)) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            leading = {
                                Box(modifier = Modifier.width(20.dp), contentAlignment = Alignment.Center) {
                                    OmmeshChatTabIcon(
                                        tint = c.textMuted,
                                        apexColor = c.textMuted,
                                        active = false,
                                        size = 17.dp
                                    )
                                }
                            },
                            label = i18n("chats.writers.write"),
                            showChevron = false,
                            onClick = {
                                menuWriter = null
                                onOpenDirect(one.publicKey)
                            }
                        )
                    }
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.At,
                        label = i18n("chats.writers.mention"),
                        showChevron = false,
                        onClick = {
                            menuWriter = null
                            onMention(w.name)
                        }
                    )
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Copy,
                        label = i18n("common.copyName"),
                        showChevron = false,
                        onClick = {
                            copyToClipboard(context, "name", w.name)
                            onShowToast(OmmeshI18n.t("common.copied", lang = lang))
                            menuWriter = null
                        }
                    )
                    if (!blocked && onFilterSender != null) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Search,
                            label = i18n("chats.writers.theirs"),
                            hint = i18n("chats.writers.messages", count = w.count),
                            showChevron = false,
                            onClick = {
                                menuWriter = null
                                onFilterSender(w.name, false)
                            }
                        )
                    }
                }
                if (blockId != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    OmmeshGroup(onSheet = true) {
                        if (blocked) {
                            OmmeshLinkRow(
                                icon = OmmeshIcons.Block,
                                label = i18n("chats.blocked.unblock", "name" to w.name),
                                showChevron = false,
                                onClick = {
                                    AppSettingsStore.unblockSender(blockId)
                                    onShowToast(OmmeshI18n.t("chats.blocked.unblocked", "name" to w.name, lang = lang))
                                    menuWriter = null
                                }
                            )
                        } else {
                            OmmeshLinkRow(
                                icon = OmmeshIcons.Block,
                                label = i18n("chats.blocked.block", "name" to w.name),
                                hint = i18n("chats.blocked.byName"),
                                danger = true,
                                showChevron = false,
                                onClick = {
                                    AppSettingsStore.blockChannelSender(w.name)
                                    onShowToast(OmmeshI18n.t("chats.blocked.blocked", "name" to w.name, lang = lang))
                                    menuWriter = null
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    val matches = pickMatches
    if (matches != null) {
        ModalBottomSheet(
            onDismissRequest = { pickMatches = null },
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
                Text(
                    text = i18n("chats.chat.sameName", "count" to matches.second.size, "name" to matches.first),
                    color = c.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp)
                )
                OmmeshGroup(onSheet = true) {
                    matches.second.forEachIndexed { idx, contact ->
                        if (idx > 0) OmmeshRowDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable {
                                    pickMatches = null
                                    onOpenProfile(contact.publicKey)
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OmmeshAvatar(name = contact.name, size = 28.dp, nodeType = contact.type)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = contact.name,
                                    color = c.text,
                                    fontSize = 14.sp,
                                    lineHeight = 18.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = writerNodeLine(contact, lang),
                                    color = c.textFaint,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
