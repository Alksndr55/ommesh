package dev.cm4ker.meshnet.app.ui.screens

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.text.SharedDomainText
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

private enum class NewChatStep {
    MENU, PEOPLE, KEY, PUBLIC, JOIN, CREATE
}

private fun randomSecretHex(): String {
    val bytes = ByteArray(16)
    SecureRandom().nextBytes(bytes)
    return bytes.joinToString("") { "%02x".format(it) }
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
    onAddContactByKey: (String, String, Int) -> Unit = { _, _, _ -> }
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    var step by remember { mutableStateOf(NewChatStep.MENU) }
    var peopleQuery by remember { mutableStateOf("") }
    var sharedSecret by remember { mutableStateOf("") }
    var sharedChannelName by remember { mutableStateOf("") }

    val usedSlots = remember(snapshot.channels) { snapshot.channels.map { it.index }.toSet() }
    val maxCh = snapshot.deviceInfo?.maxChannels ?: 8
    val freeSlot = remember(usedSlots, maxCh) { (1 until maxCh).firstOrNull { it !in usedSlots } }

    val title = when (step) {
        NewChatStep.MENU -> "Новый чат"
        NewChatStep.PEOPLE -> "Написать человеку"
        NewChatStep.KEY -> "Добавить по ключу"
        NewChatStep.PUBLIC -> "Вступить в открытый #канал"
        NewChatStep.JOIN -> "Вступить в закрытый канал"
        NewChatStep.CREATE -> "Создать канал"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.bg,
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
                        OmmeshIcon(OmmeshIcons.Back, tint = c.textMuted, size = 20.dp)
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
                    OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                }
            }

            if (step == NewChatStep.PEOPLE) {
                OmmeshSearchField(
                    value = peopleQuery,
                    onValueChange = { peopleQuery = it },
                    placeholder = "Найти",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                )
            }

            HorizontalDivider(color = c.border)

            when (step) {
                NewChatStep.MENU -> {
                    OmmeshGroup(title = "ЧЕЛОВЕК") {
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Person,
                            label = "Из услышанных",
                            hint = "Человек или комната, которых слышало радио",
                            onClick = { step = NewChatStep.PEOPLE }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Users,
                            label = "По ключу",
                            hint = "Ключ или ссылка, которые вам прислали",
                            onClick = { step = NewChatStep.KEY }
                        )
                    }
                    OmmeshGroup(title = "КАНАЛ") {
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Radio,
                            label = "Открытый #канал",
                            hint = "Нужно только название, например #berlin",
                            onClick = { step = NewChatStep.PUBLIC }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Lock,
                            label = "Закрытый, по ключу",
                            hint = "По названию и ключу, которые вам прислали",
                            onClick = {
                                sharedSecret = ""
                                sharedChannelName = ""
                                step = NewChatStep.JOIN
                            }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Plus,
                            label = "Создать",
                            hint = "С новым ключом — поделитесь им с теми, кого хотите позвать",
                            onClick = { step = NewChatStep.CREATE }
                        )
                    }
                }

                NewChatStep.PEOPLE -> {
                    val q = peopleQuery.trim().lowercase()
                    val people = remember(snapshot.contacts, q) {
                        snapshot.contacts
                            .filter { (it.type == 1 || it.type == 3) && (q.isEmpty() || it.name.lowercase().contains(q)) }
                            .sortedWith(
                                compareByDescending<dev.cm4ker.meshnet.app.model.ContactRecord> { (it.flags and 1) != 0 }
                                    .thenByDescending { it.lastAdvert }
                            )
                    }
                    if (people.isEmpty()) {
                        Text(
                            text = if (q.isNotEmpty()) "Никого с таким именем." else "Пока никого: люди появляются, когда радио слышит их анонсы.",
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
                                            text = contact.name.ifBlank { contact.publicKey.take(10) },
                                            color = c.text,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val route = routeLabelRu(contact.outPathLen) ?: "маршрут неизвестен"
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
                    val parsed = remember(keyText) { SharedDomainText.parsePastedKey(keyText) }
                    val clean = parsed?.keyHex.orEmpty()
                    val isOwn = clean.isNotEmpty() && snapshot.selfInfo?.publicKey?.equals(clean, ignoreCase = true) == true
                    val isChanKey = parsed?.isChannelSecret == true
                    val isNodeKey = parsed != null && !parsed.isChannelSecret
                    val known = remember(clean, isNodeKey, snapshot.contacts) {
                        if (isNodeKey) snapshot.contacts.find { it.publicKey.equals(clean, ignoreCase = true) } else null
                    }
                    LaunchedEffect(parsed?.name) {
                        val parsedName = parsed?.name
                        if (!parsedName.isNullOrBlank() && contactName.isBlank()) {
                            contactName = parsedName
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
                            Text("Ключ или ссылка", color = c.textMuted, fontSize = 12.5.sp)
                            OmmeshButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    val pasted = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                                    if (pasted.isNotEmpty()) keyText = pasted
                                },
                                size = OmmeshButtonSize.SM
                            ) {
                                Text("Вставить", color = c.text, fontSize = 12.sp)
                            }
                        }
                        OmmeshTextInput(
                            value = keyText,
                            onValueChange = { keyText = it },
                            placeholder = "64 hex-символа или ссылка meshcore://",
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (isNodeKey && !isOwn && known == null) {
                            OmmeshTextInput(
                                value = contactName,
                                onValueChange = { if (it.toByteArray(Charsets.UTF_8).size <= 31) contactName = it },
                                placeholder = "Имя контакта (необязательно)",
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (parsed?.name != null && isNodeKey && !isOwn) {
                            Text(
                                text = "Из ссылки: ${parsed.name} · ${clean.take(12)}…",
                                color = c.accent,
                                fontSize = 12.sp
                            )
                        }
                        val hasInput = keyText.trim().isNotEmpty()
                        val hintText = when {
                            isOwn -> "Это ключ вашего радио."
                            isChanKey -> "Это ключ закрытого канала, а не человека."
                            hasInput && !isNodeKey -> "Не похоже на ключ: открытый ключ — 64 знака 0–9 и a–f."
                            else -> "Открытый ключ — 64 знака 0–9 и a–f."
                        }
                        val isErr = isOwn || (hasInput && !isNodeKey && !isChanKey)
                        Text(
                            text = hintText,
                            color = if (isErr) c.danger else c.textFaint,
                            fontSize = 12.sp
                        )
                        if (isChanKey) {
                            OmmeshButton(
                                onClick = {
                                    sharedSecret = clean
                                    sharedChannelName = parsed?.name.orEmpty()
                                    step = NewChatStep.JOIN
                                },
                                variant = OmmeshButtonVariant.PRIMARY,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Вступить в канал", color = c.accentContrast, fontSize = 13.5.sp)
                            }
                        } else if (known != null) {
                            OmmeshButton(
                                onClick = {
                                    onDismiss()
                                    onOpenConversation(known.conversationId)
                                },
                                variant = OmmeshButtonVariant.PRIMARY,
                                size = OmmeshButtonSize.LG,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Открыть чат (${known.name})", color = c.accentContrast, fontSize = 14.sp)
                            }
                        } else if (isNodeKey && !isOwn) {
                            OmmeshButton(
                                onClick = {
                                    val chosenName = contactName.trim().ifBlank { parsed?.name?.trim().orEmpty() }
                                        .ifBlank { clean.take(8).uppercase() }
                                    val kind = parsed?.kind ?: 1
                                    onAddContactByKey(clean, chosenName, kind)
                                    onDismiss()
                                    onOpenConversation("c:$clean")
                                },
                                variant = OmmeshButtonVariant.PRIMARY,
                                size = OmmeshButtonSize.LG,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Добавить и открыть чат", color = c.accentContrast, fontSize = 14.sp)
                            }
                        }
                    }
                }

                NewChatStep.PUBLIC -> {
                    var name by remember { mutableStateOf("") }
                    val clean = name.trim().removePrefix("#")
                    val fullName = if (clean.isNotEmpty()) "#$clean" else ""
                    val derivedKey = remember(fullName) {
                        if (fullName.isNotEmpty()) SharedDomainText.hashtagChannelSecretHex(fullName) else ""
                    }
                    val existing = remember(derivedKey, snapshot.channels) {
                        if (derivedKey.isNotEmpty()) snapshot.channels.find { it.secret.equals(derivedKey, ignoreCase = true) } else null
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OmmeshTextInput(
                            value = name,
                            onValueChange = { if (it.toByteArray(Charsets.UTF_8).size <= 30) name = it },
                            placeholder = "#berlin",
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (derivedKey.isNotEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(c.panel)
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text("Ключ из названия", color = c.textFaint, fontSize = 11.sp)
                                Text(derivedKey, color = c.textMuted, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp)
                            }
                        }
                        Text(
                            text = when {
                                existing != null -> "Этот канал уже есть в радио."
                                freeSlot == null -> "Все слоты каналов в радио заняты. Сначала удалите один на странице канала."
                                else -> "Его может читать каждый, кто знает название."
                            },
                            color = if (freeSlot == null && existing == null) c.danger else c.textFaint,
                            fontSize = 12.sp
                        )
                        OmmeshButton(
                            onClick = {
                                if (existing != null) {
                                    onDismiss()
                                    onOpenConversation(existing.conversationId)
                                } else if (freeSlot != null && fullName.isNotEmpty()) {
                                    onCreateChannel(freeSlot, fullName, null)
                                    onDismiss()
                                    onOpenConversation("ch:$freeSlot")
                                }
                            },
                            variant = OmmeshButtonVariant.PRIMARY,
                            size = OmmeshButtonSize.LG,
                            enabled = fullName.isNotEmpty() && (existing != null || freeSlot != null),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (existing != null) "Открыть чат" else "Вступить",
                                color = c.accentContrast,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                NewChatStep.JOIN -> {
                    var name by remember(sharedChannelName) { mutableStateOf(sharedChannelName) }
                    var secret by remember(sharedSecret) { mutableStateOf(sharedSecret) }
                    val parsedJoin = remember(secret) { SharedDomainText.parsePastedKey(secret) }
                    val cleanSecret = if (parsedJoin?.isChannelSecret == true) parsedJoin.keyHex else ""
                    val validKey = cleanSecret.length == 32
                    LaunchedEffect(parsedJoin?.name) {
                        val pn = parsedJoin?.name
                        if (!pn.isNullOrBlank() && name.isBlank()) name = pn
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OmmeshTextInput(
                            value = name,
                            onValueChange = { if (it.toByteArray(Charsets.UTF_8).size <= 31) name = it },
                            placeholder = "Название канала",
                            modifier = Modifier.fillMaxWidth()
                        )
                        OmmeshTextInput(
                            value = secret,
                            onValueChange = { secret = it },
                            placeholder = "Ключ, 32 hex-цифры",
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = if (secret.isNotBlank() && !validKey) "Ключ — это 16 байт: 32 hex-цифры." else "Те же название и ключ, что у всех в канале.",
                            color = if (secret.isNotBlank() && !validKey) c.danger else c.textFaint,
                            fontSize = 12.sp
                        )
                        OmmeshButton(
                            onClick = {
                                if (freeSlot != null && name.trim().isNotEmpty() && validKey) {
                                    onCreateChannel(freeSlot, name.trim(), cleanSecret)
                                    onDismiss()
                                    onOpenConversation("ch:$freeSlot")
                                }
                            },
                            variant = OmmeshButtonVariant.PRIMARY,
                            size = OmmeshButtonSize.LG,
                            enabled = freeSlot != null && name.trim().isNotEmpty() && validKey,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Вступить", color = c.accentContrast, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                NewChatStep.CREATE -> {
                    var name by remember { mutableStateOf("") }
                    val secret = remember { randomSecretHex() }
                    var copied by remember { mutableStateOf(false) }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OmmeshTextInput(
                            value = name,
                            onValueChange = { if (it.toByteArray(Charsets.UTF_8).size <= 31) name = it },
                            placeholder = "Название канала",
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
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
                                Text(if (copied) "Ключ скопирован" else "Случайный ключ", color = if (copied) c.success else c.textFaint, fontSize = 11.sp)
                                Text(secret, color = c.textMuted, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp)
                            }
                            OmmeshIcon(OmmeshIcons.Copy, tint = c.textMuted, size = 16.dp)
                        }
                        Text(
                            text = if (freeSlot == null) "Все слоты каналов в радио заняты." else "Случайный ключ. Скопируйте его на странице канала, чтобы пригласить людей.",
                            color = if (freeSlot == null) c.danger else c.textFaint,
                            fontSize = 12.sp
                        )
                        OmmeshButton(
                            onClick = {
                                if (freeSlot != null && name.trim().isNotEmpty()) {
                                    onCreateChannel(freeSlot, name.trim(), secret)
                                    onDismiss()
                                    onOpenConversation("ch:$freeSlot")
                                }
                            },
                            variant = OmmeshButtonVariant.PRIMARY,
                            size = OmmeshButtonSize.LG,
                            enabled = freeSlot != null && name.trim().isNotEmpty(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Создать", color = c.accentContrast, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}
