package dev.cm4ker.meshnet.app.ui.screens

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.DomainHelpers
import dev.cm4ker.meshnet.app.model.ParsedPastedKey
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.text.SharedDomainText
import dev.cm4ker.meshnet.app.text.i18n
import dev.cm4ker.meshnet.app.ui.components.OmmeshAvatar
import dev.cm4ker.meshnet.app.ui.components.OmmeshButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonSize
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonVariant
import dev.cm4ker.meshnet.app.ui.components.OmmeshGroup
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIconButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcons
import dev.cm4ker.meshnet.app.ui.components.OmmeshLinkRow
import dev.cm4ker.meshnet.app.ui.components.OmmeshRowDivider
import dev.cm4ker.meshnet.app.ui.components.OmmeshSearchField
import dev.cm4ker.meshnet.app.ui.components.OmmeshTextInput
import dev.cm4ker.meshnet.app.ui.components.copyToClipboard
import dev.cm4ker.meshnet.app.ui.components.nodeKindRu
import dev.cm4ker.meshnet.app.ui.components.routeLabelRu
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import java.security.SecureRandom
import java.util.Locale

private enum class NewChatStep {
    MENU, PEOPLE, KEY, PUBLIC, JOIN, CREATE
}

private const val MAX_CONTACT_NAME_BYTES = 31
private val SECRET_STRIP_REGEX = Regex("[\\s-]+")
private val HEX_32_REGEX = Regex("^[0-9a-f]{32}$")
private val WHITESPACE_REGEX = Regex("\\s+")

private fun randomSecretHex(): String {
    val bytes = ByteArray(16)
    SecureRandom().nextBytes(bytes)
    return bytes.joinToString("") { "%02x".format(it) }
}

internal fun isConversationNodeType(kind: Int): Boolean = kind == 1 || kind == 3

/**
 * Port of `hashtagName` in `apps/web/src/lib/channels.ts`:
 * one leading `#`, lower case, no spaces; empty string when nothing is left.
 */
internal fun normalizeHashtagChannelName(raw: String): String {
    val bare = raw.trim().trimStart('#').replace(WHITESPACE_REGEX, "").lowercase(Locale.ROOT)
    return if (bare.isEmpty()) "" else "#$bare"
}

/**
 * Port of `freeChannelIndex` in `apps/web/src/lib/channels.ts`:
 * - Reuses an existing channel slot on the radio when [secretHex] matches it.
 * - Otherwise picks the first free slot (`0 until maxChannels`) that has no prior message history,
 *   falling back to the first free slot, or `-1` when every slot is taken.
 */
internal fun freeChannelIndex(
    snapshot: SessionSnapshot,
    secretHex: String? = null
): Int {
    val normSecret = secretHex?.trim()?.lowercase(Locale.ROOT)?.takeIf { HEX_32_REGEX.matches(it) }
    if (normSecret != null) {
        snapshot.channels.firstOrNull { it.secret.equals(normSecret, ignoreCase = true) }?.let {
            return it.index
        }
    }
    val used = snapshot.channels.mapTo(HashSet()) { it.index }
    val maxCh = (snapshot.deviceInfo?.maxChannels ?: 8).coerceAtLeast(1)
    val free = (0 until maxCh).filter { it !in used }
    if (free.isEmpty()) return -1
    val written = snapshot.messages.filterValues { it.isNotEmpty() }.keys
    return free.firstOrNull { "ch:$it" !in written } ?: free.first()
}

/**
 * Parses either a `meshcore://channel/add?...` link (via `DomainHelpers.parsePastedKey`)
 * or a raw 32-hex-digit channel secret (with optional spaces/hyphens).
 */
internal fun parseChannelSecretInput(raw: String): Pair<String, String?>? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val parsed = DomainHelpers.parsePastedKey(trimmed)
    if (parsed is ParsedPastedKey.Channel) {
        return parsed.secretHex to parsed.name.ifBlank { null }
    }
    val stripped = trimmed.replace(SECRET_STRIP_REGEX, "").lowercase(Locale.ROOT)
    return if (HEX_32_REGEX.matches(stripped)) stripped to null else null
}

/**
 * Exact multi-step `NewChat` sheet matching `apps/web/src/components/NewChat.tsx`:
 * Menu (Person: Heard / By Key; Channel: Public #channel / Private by key / Create) -> sub-steps.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewChatSheet(
    snapshot: SessionSnapshot,
    onDismiss: () -> Unit,
    onOpenConversation: (String) -> Unit,
    onCreateChannel: (Int, String, String?) -> Unit,
    onAddContactByKey: (String, String, Int) -> Unit = { _, _, _ -> },
    onAddContactByKeyFull: ((key: String, name: String, kind: Int, lat: Double?, lon: Double?) -> Unit)? = null,
    onOpenProfile: ((String) -> Unit)? = null,
    online: Boolean = true
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    var step by remember { mutableStateOf(NewChatStep.MENU) }
    var peopleQuery by remember { mutableStateOf("") }
    var sharedSecret by remember { mutableStateOf("") }
    var sharedChannelName by remember { mutableStateOf("") }

    val title = when (step) {
        NewChatStep.MENU -> i18n("chats.newChat.title")
        NewChatStep.PEOPLE -> i18n("chats.newChat.people")
        NewChatStep.KEY -> i18n("chats.newChat.byKeyTitle")
        NewChatStep.PUBLIC -> i18n("chats.newChat.public")
        NewChatStep.JOIN -> i18n("chats.newChat.private")
        NewChatStep.CREATE -> i18n("chats.newChat.create")
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.bg,
        shape = c.shape(18.dp),
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(top = 12.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Sheet header with Back (on sub-steps) + Title + Close
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (step != NewChatStep.MENU) {
                    OmmeshIconButton(onClick = { step = NewChatStep.MENU }) {
                        OmmeshIcon(
                            OmmeshIcons.Back,
                            tint = c.textMuted,
                            size = 20.dp,
                            contentDescription = i18n("common.back")
                        )
                    }
                } else {
                    Spacer(Modifier.padding(start = 8.dp))
                }
                Text(
                    text = title,
                    color = c.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                OmmeshIconButton(onClick = onDismiss) {
                    OmmeshIcon(
                        OmmeshIcons.Close,
                        tint = c.textMuted,
                        size = 18.dp,
                        contentDescription = i18n("common.close")
                    )
                }
            }

            if (step == NewChatStep.PEOPLE) {
                OmmeshSearchField(
                    value = peopleQuery,
                    onValueChange = { peopleQuery = it },
                    placeholder = i18n("chats.list.find"),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                )
            }

            HorizontalDivider(color = c.border)

            when (step) {
                NewChatStep.MENU -> {
                    OmmeshGroup(title = i18n("chats.newChat.person")) {
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Person,
                            label = i18n("chats.newChat.heard"),
                            hint = i18n("chats.newChat.peopleHint"),
                            onClick = { step = NewChatStep.PEOPLE }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.PersonAdd,
                            label = i18n("chats.newChat.byKey"),
                            hint = i18n("chats.newChat.byKeyHint"),
                            onClick = { step = NewChatStep.KEY }
                        )
                    }
                    OmmeshGroup(title = i18n("chats.newChat.channel")) {
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Hash,
                            label = i18n("chats.newChat.publicShort"),
                            hint = i18n("chats.newChat.publicHint"),
                            onClick = { step = NewChatStep.PUBLIC }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Lock,
                            label = i18n("chats.newChat.privateShort"),
                            hint = i18n("chats.newChat.privateHint"),
                            onClick = {
                                sharedSecret = ""
                                sharedChannelName = ""
                                step = NewChatStep.JOIN
                            }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Plus,
                            label = i18n("chats.newChat.createShort"),
                            hint = i18n("chats.newChat.createHint"),
                            onClick = { step = NewChatStep.CREATE }
                        )
                    }
                }

                NewChatStep.PEOPLE -> {
                    val q = peopleQuery.trim().lowercase(Locale.ROOT)
                    val people = remember(snapshot.contacts, q) {
                        snapshot.contacts
                            .filter { isConversationNodeType(it.type) && (q.isEmpty() || it.name.lowercase(Locale.ROOT).contains(q)) }
                            .sortedWith(
                                compareByDescending<ContactRecord> { (it.flags and 1) != 0 }
                                    .thenByDescending { it.heardAtSecs }
                            )
                    }
                    if (people.isEmpty()) {
                        Text(
                            text = if (q.isNotEmpty()) i18n("chats.newChat.nobodyNamed") else i18n("chats.newChat.nobodyYet"),
                            color = c.textMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 380.dp)) {
                            items(people, key = { it.publicKey }) { contact ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onDismiss()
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
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = contact.name.ifBlank { contact.publicKey.take(12) },
                                            color = c.text,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val route = routeLabelRu(contact.outPathLen) ?: i18n("chats.details.routeUnknown")
                                        Text(
                                            text = "${nodeKindRu(contact.type)} · $route",
                                            color = c.textMuted,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                NewChatStep.KEY -> {
                    var keyText by remember { mutableStateOf("") }
                    var contactName by remember { mutableStateOf("") }
                    val parsed = remember(keyText) { DomainHelpers.parsePastedKey(keyText) }
                    val contactParsed = parsed as? ParsedPastedKey.Contact
                    val channelParsed = parsed as? ParsedPastedKey.Channel
                    val isPrivateKey = parsed is ParsedPastedKey.PrivateKey
                    val cleanKey = contactParsed?.publicKey.orEmpty()
                    val isOwn = cleanKey.isNotEmpty() &&
                        snapshot.selfInfo?.publicKey?.equals(cleanKey, ignoreCase = true) == true
                    val known = remember(cleanKey, snapshot.contacts) {
                        if (cleanKey.isNotEmpty()) {
                            snapshot.contacts.find { it.publicKey.equals(cleanKey, ignoreCase = true) }
                        } else null
                    }
                    val resolvedKind = known?.type ?: contactParsed?.kind ?: 1
                    val isConvType = isConversationNodeType(resolvedKind)
                    val nameTooLong = contactName.trim().toByteArray(Charsets.UTF_8).size > MAX_CONTACT_NAME_BYTES

                    fun takeInput(value: String) {
                        keyText = value
                        val read = DomainHelpers.parsePastedKey(value)
                        contactName = (read as? ParsedPastedKey.Contact)?.name.orEmpty()
                    }

                    fun openAddedOrKnown(key: String, kind: Int) {
                        onDismiss()
                        if (isConversationNodeType(kind)) {
                            onOpenConversation("c:${key.lowercase(Locale.ROOT)}")
                        } else if (onOpenProfile != null) {
                            onOpenProfile(key.lowercase(Locale.ROOT))
                        } else {
                            onOpenConversation("c:${key.lowercase(Locale.ROOT)}")
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(i18n("chats.newChat.keyOrLink"), color = c.textMuted, fontSize = 12.5.sp)
                            OmmeshButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    val pasted = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                                    if (pasted.isNotEmpty()) takeInput(pasted)
                                },
                                size = OmmeshButtonSize.SM
                            ) {
                                Text(i18n("radio.key.pasteButton"), color = c.text, fontSize = 12.sp)
                            }
                        }
                        OmmeshTextInput(
                            value = keyText,
                            onValueChange = { takeInput(it) },
                            placeholder = i18n("chats.newChat.keyPlaceholder"),
                            modifier = Modifier.fillMaxWidth()
                        )
                        val hasInput = keyText.trim().isNotEmpty()
                        val faultText = when {
                            isPrivateKey -> i18n("chats.newChat.keyPrivate")
                            isOwn -> i18n("chats.newChat.keyOwn")
                            hasInput && parsed == null -> i18n("chats.newChat.keyUnknown")
                            else -> null
                        }
                        val hintText = faultText ?: when {
                            channelParsed != null -> i18n("chats.newChat.keyChannel")
                            else -> i18n("chats.newChat.keyHint")
                        }
                        Text(
                            text = hintText,
                            color = if (faultText != null) c.danger else c.textFaint,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )

                        if (channelParsed != null) {
                            OmmeshButton(
                                onClick = {
                                    sharedSecret = channelParsed.secretHex
                                    sharedChannelName = channelParsed.name
                                    step = NewChatStep.JOIN
                                },
                                variant = OmmeshButtonVariant.PRIMARY,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OmmeshIcon(OmmeshIcons.Lock, tint = c.accentContrast, size = 15.dp)
                                Text(i18n("chats.newChat.joinChannel"), color = c.accentContrast, fontSize = 13.5.sp)
                            }
                        } else if (contactParsed != null && !isOwn) {
                            val displayName = known?.name?.ifBlank { null }
                                ?: contactName.trim().ifBlank { null }
                                ?: contactParsed.name?.ifBlank { null }
                                ?: cleanKey.take(12)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(c.shape(8.dp))
                                    .background(c.panel)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                OmmeshAvatar(
                                    name = displayName,
                                    size = 36.dp,
                                    nodeType = resolvedKind
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = displayName,
                                        color = c.text,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val subRoute = if (known != null) {
                                        routeLabelRu(known.outPathLen) ?: i18n("chats.details.routeUnknown")
                                    } else {
                                        i18n("chats.newChat.notHeard")
                                    }
                                    Text(
                                        text = "${nodeKindRu(resolvedKind)} · $subRoute",
                                        color = c.textMuted,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            if (known == null) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(i18n("chats.newChat.nameIt"), color = c.textMuted, fontSize = 12.sp)
                                    OmmeshTextInput(
                                        value = contactName,
                                        onValueChange = { contactName = it },
                                        placeholder = i18n("chats.newChat.nameIt"),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Text(
                                        text = if (nameTooLong) {
                                            i18n("chats.newChat.nameTooLong", "max" to MAX_CONTACT_NAME_BYTES)
                                        } else {
                                            i18n("chats.newChat.nameHint")
                                        },
                                        color = if (nameTooLong) c.danger else c.textFaint,
                                        fontSize = 12.sp
                                    )
                                }
                            }

                            val buttonLabel = when {
                                known != null -> if (isConvType) i18n("chats.newChat.openChat") else i18n("common.open")
                                isConvType -> i18n("chats.newChat.addAndWrite")
                                else -> i18n("chats.newChat.add")
                            }
                            OmmeshButton(
                                onClick = {
                                    if (known != null) {
                                        openAddedOrKnown(known.publicKey, known.type)
                                    } else {
                                        val chosenName = contactName.trim()
                                            .ifBlank { contactParsed.name?.trim().orEmpty() }
                                            .ifBlank { cleanKey.take(8).uppercase(Locale.ROOT) }
                                        val kind = contactParsed.kind ?: 1
                                        if (onAddContactByKeyFull != null) {
                                            onAddContactByKeyFull(
                                                cleanKey,
                                                chosenName,
                                                kind,
                                                contactParsed.lat,
                                                contactParsed.lon
                                            )
                                        } else {
                                            onAddContactByKey(cleanKey, chosenName, kind)
                                        }
                                        openAddedOrKnown(cleanKey, kind)
                                    }
                                },
                                variant = OmmeshButtonVariant.PRIMARY,
                                size = OmmeshButtonSize.LG,
                                enabled = !nameTooLong && (known != null || online),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(buttonLabel, color = c.accentContrast, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }

                NewChatStep.PUBLIC -> {
                    var name by remember { mutableStateOf("") }
                    val fullName = remember(name) { normalizeHashtagChannelName(name) }
                    val derivedKey = remember(fullName) {
                        if (fullName.isNotEmpty()) SharedDomainText.hashtagChannelSecretHex(fullName) else ""
                    }
                    val existing = remember(derivedKey, fullName, snapshot.channels) {
                        if (fullName.isEmpty()) null
                        else snapshot.channels.find {
                            (derivedKey.isNotEmpty() && it.secret.equals(derivedKey, ignoreCase = true)) ||
                                it.name.equals(fullName, ignoreCase = true)
                        }
                    }
                    val slot = remember(snapshot, derivedKey) {
                        freeChannelIndex(snapshot, derivedKey.ifEmpty { null })
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (slot < 0 && existing == null) {
                            Text(
                                text = i18n("chats.newChat.slotsFull"),
                                color = c.danger,
                                fontSize = 13.sp,
                                lineHeight = 18.sp
                            )
                        } else {
                            Text(i18n("chats.channel.name"), color = c.textMuted, fontSize = 12.sp)
                            OmmeshTextInput(
                                value = name.trimStart('#'),
                                onValueChange = { next ->
                                    val clean = next.trimStart('#')
                                    if (clean.toByteArray(Charsets.UTF_8).size <= 30) name = clean
                                },
                                placeholder = "berlin",
                                prefix = "#",
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (derivedKey.isNotEmpty()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(c.shape(6.dp))
                                        .background(c.panel)
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(i18n("chats.newChat.keyFromName"), color = c.textFaint, fontSize = 11.sp)
                                    Text(
                                        text = derivedKey.chunked(4).joinToString(" "),
                                        color = c.textMuted,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.5.sp
                                    )
                                }
                            }
                            Text(
                                text = if (existing != null) i18n("chats.newChat.alreadyHas") else i18n("chats.newChat.anyoneReads"),
                                color = c.textFaint,
                                fontSize = 12.sp
                            )
                            OmmeshButton(
                                onClick = {
                                    if (existing != null) {
                                        onDismiss()
                                        onOpenConversation(existing.conversationId)
                                    } else if (slot >= 0 && fullName.isNotEmpty()) {
                                        onCreateChannel(slot, fullName, null)
                                        onDismiss()
                                        onOpenConversation("ch:$slot")
                                    }
                                },
                                variant = OmmeshButtonVariant.PRIMARY,
                                size = OmmeshButtonSize.LG,
                                enabled = fullName.isNotEmpty() && (existing != null || (slot >= 0 && online)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = if (existing != null) i18n("common.open") else i18n("chats.newChat.join"),
                                    color = c.accentContrast,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                NewChatStep.JOIN -> {
                    var name by remember(sharedChannelName) { mutableStateOf(sharedChannelName) }
                    var secret by remember(sharedSecret) { mutableStateOf(sharedSecret) }
                    val parsedJoin = remember(secret) { parseChannelSecretInput(secret) }
                    val cleanSecret = parsedJoin?.first.orEmpty()
                    val validKey = cleanSecret.length == 32
                    val slot = remember(snapshot, cleanSecret) {
                        freeChannelIndex(snapshot, cleanSecret.ifEmpty { null })
                    }
                    LaunchedEffect(parsedJoin?.second) {
                        val pn = parsedJoin?.second
                        if (!pn.isNullOrBlank() && name.isBlank()) name = pn
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (slot < 0) {
                            Text(
                                text = i18n("chats.newChat.slotsFull"),
                                color = c.danger,
                                fontSize = 13.sp,
                                lineHeight = 18.sp
                            )
                        } else {
                            Text(i18n("chats.channel.name"), color = c.textMuted, fontSize = 12.sp)
                            OmmeshTextInput(
                                value = name,
                                onValueChange = { if (it.toByteArray(Charsets.UTF_8).size <= MAX_CONTACT_NAME_BYTES) name = it },
                                placeholder = i18n("chats.channel.nameLabel"),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(i18n("chats.newChat.key"), color = c.textMuted, fontSize = 12.sp)
                            OmmeshTextInput(
                                value = secret,
                                onValueChange = { secret = it },
                                placeholder = i18n("chats.newChat.keyPlaceholder"),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = if (secret.isNotBlank() && !validKey) i18n("chats.newChat.keyInvalid") else i18n("chats.newChat.keySame"),
                                color = if (secret.isNotBlank() && !validKey) c.danger else c.textFaint,
                                fontSize = 12.sp
                            )
                            OmmeshButton(
                                onClick = {
                                    if (slot >= 0 && name.trim().isNotEmpty() && validKey) {
                                        onCreateChannel(slot, name.trim(), cleanSecret)
                                        onDismiss()
                                        onOpenConversation("ch:$slot")
                                    }
                                },
                                variant = OmmeshButtonVariant.PRIMARY,
                                size = OmmeshButtonSize.LG,
                                enabled = online && slot >= 0 && name.trim().isNotEmpty() && validKey,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(i18n("chats.newChat.join"), color = c.accentContrast, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }

                NewChatStep.CREATE -> {
                    var name by remember { mutableStateOf("") }
                    val secret = remember { randomSecretHex() }
                    var copied by remember { mutableStateOf(false) }
                    val slot = remember(snapshot, secret) {
                        freeChannelIndex(snapshot, secret)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (slot < 0) {
                            Text(
                                text = i18n("chats.newChat.slotsFull"),
                                color = c.danger,
                                fontSize = 13.sp,
                                lineHeight = 18.sp
                            )
                        } else {
                            Text(i18n("chats.channel.name"), color = c.textMuted, fontSize = 12.sp)
                            OmmeshTextInput(
                                value = name,
                                onValueChange = { if (it.toByteArray(Charsets.UTF_8).size <= MAX_CONTACT_NAME_BYTES) name = it },
                                placeholder = i18n("chats.channel.nameLabel"),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(c.shape(6.dp))
                                    .background(c.panel)
                                    .clickable {
                                        copyToClipboard(context, "channel-key", secret)
                                        copied = true
                                    }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (copied) i18n("chats.channel.keyCopied") else i18n("chats.newChat.key"),
                                        color = if (copied) c.success else c.textFaint,
                                        fontSize = 11.sp
                                    )
                                    Text(
                                        text = secret,
                                        color = c.textMuted,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.5.sp
                                    )
                                }
                                OmmeshIcon(OmmeshIcons.Copy, tint = c.textMuted, size = 16.dp)
                            }
                            Text(
                                text = i18n("chats.newChat.keyRandom"),
                                color = c.textFaint,
                                fontSize = 12.sp
                            )
                            OmmeshButton(
                                onClick = {
                                    if (slot >= 0 && name.trim().isNotEmpty()) {
                                        onCreateChannel(slot, name.trim(), secret)
                                        onDismiss()
                                        onOpenConversation("ch:$slot")
                                    }
                                },
                                variant = OmmeshButtonVariant.PRIMARY,
                                size = OmmeshButtonSize.LG,
                                enabled = online && slot >= 0 && name.trim().isNotEmpty(),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(i18n("chats.newChat.createButton"), color = c.accentContrast, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }
    }
}
