package dev.cm4ker.meshnet.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.ChannelRecord
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.MessageDirection
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.ui.components.ChannelAccess
import dev.cm4ker.meshnet.app.ui.components.OmmeshAvatar
import dev.cm4ker.meshnet.app.ui.components.OmmeshButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonVariant
import dev.cm4ker.meshnet.app.ui.components.OmmeshGroup
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcons
import dev.cm4ker.meshnet.app.ui.components.OmmeshLinkRow
import dev.cm4ker.meshnet.app.ui.components.OmmeshRowDivider
import dev.cm4ker.meshnet.app.ui.components.OmmeshScreenHead
import dev.cm4ker.meshnet.app.ui.components.OmmeshSearchField
import dev.cm4ker.meshnet.app.ui.components.OmmeshTextInput
import dev.cm4ker.meshnet.app.ui.components.formatAgo
import dev.cm4ker.meshnet.app.ui.components.nodeKindRu
import dev.cm4ker.meshnet.app.ui.components.pluralRu
import dev.cm4ker.meshnet.app.ui.components.routeLabelRu
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlinx.coroutines.delay

private data class ChannelWriterSummary(
    val name: String,
    val mine: Boolean,
    val count: Int,
    val lastAtSec: Long,
    val lastHops: Int?
)

private val NOTICE_LEVELS = listOf(
    "default" to "По умолчанию (Все)",
    "all" to "Все",
    "mentions" to "Упоминания",
    "off" to "Выкл"
)

private val SOUND_OPTIONS = listOf(
    "default" to "По умолчанию (Чирп)",
    "chirp" to "Чирп",
    "roger" to "Принято",
    "hop" to "Хоп",
    "sonar" to "Сонар",
    "none" to "Без звука"
)

private val BG_OPTIONS = listOf(
    "default" to "По умолчанию",
    "doodles" to "Рисунки",
    "none" to "Без фона"
)

/**
 * Full-screen `ChannelView` + `ChatNotices` + `ChannelWriters` matching
 * `apps/web/src/components/ChannelView.tsx`, `ChatNotices.tsx`, and `ChannelWriters.tsx`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelInfoScreen(
    channel: ChannelRecord,
    messages: List<MessageRecord>,
    contacts: List<ContactRecord> = emptyList(),
    selfName: String? = null,
    muted: Boolean,
    onToggleMute: () -> Unit,
    onRenameChannel: (Int, String, String) -> Unit,
    onRemoveChannel: (Int) -> Unit,
    onOpenContactProfile: (String) -> Unit = {},
    onOpenDirectChat: (String) -> Unit = {},
    onMentionInChannel: (String) -> Unit = {},
    onBack: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val prefs = remember(context) { context.getSharedPreferences("ommesh_chat_prefs", Context.MODE_PRIVATE) }
    val convId = channel.conversationId

    var nameDraft by remember(channel.name) { mutableStateOf(channel.name) }
    var writersOpen by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var toastMsg by remember { mutableStateOf<String?>(null) }

    var noticeLevel by remember(convId, muted) {
        mutableStateOf(
            prefs.getString("notice_$convId", null) ?: if (muted) "off" else "default"
        )
    }
    var soundId by remember(convId) {
        mutableStateOf(prefs.getString("sound_$convId", "default") ?: "default")
    }
    var bgId by remember(convId) {
        mutableStateOf(prefs.getString("bg_$convId", "default") ?: "default")
    }
    var pickerKind by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(toastMsg) {
        if (toastMsg != null) {
            delay(2_000)
            toastMsg = null
        }
    }

    val access = if (channel.index == 0 || channel.name.equals("Public", ignoreCase = true) || channel.name.startsWith("#")) {
        ChannelAccess.PUBLIC
    } else {
        ChannelAccess.PRIVATE
    }
    val displayTitle = channel.name.ifBlank { "Канал ${channel.index}" }

    val writers = remember(messages, selfName) {
        val grouped = LinkedHashMap<Pair<Boolean, String>, ChannelWriterSummary>()
        for (m in messages) {
            val mine = m.direction == MessageDirection.OUT
            val who = if (mine) (selfName?.ifBlank { null } ?: "Вы") else (m.senderName?.ifBlank { null } ?: continue)
            val key = mine to who
            val prev = grouped[key]
            val ts = m.timestamp
            if (prev == null) {
                grouped[key] = ChannelWriterSummary(name = who, mine = mine, count = 1, lastAtSec = ts, lastHops = m.hops)
            } else {
                grouped[key] = prev.copy(
                    count = prev.count + 1,
                    lastAtSec = maxOf(prev.lastAtSec, ts),
                    lastHops = if (ts >= prev.lastAtSec) m.hops else prev.lastHops
                )
            }
        }
        grouped.values.sortedByDescending { it.lastAtSec }
    }

    if (writersOpen) {
        BackHandler { writersOpen = false }
        ChannelWritersScreen(
            writers = writers,
            contacts = contacts,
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
            onBack = { writersOpen = false }
        )
        return
    }

    fun commitRename() {
        val next = nameDraft.trim()
        if (next.isEmpty() || next == channel.name) {
            nameDraft = channel.name
            return
        }
        onRenameChannel(channel.index, next, channel.secret)
        toastMsg = "Переименовано"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            OmmeshScreenHead(title = "Канал", onBack = onBack)

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Centered 68dp Hero (matches .hero in ChannelView.tsx)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OmmeshAvatar(name = displayTitle, size = 68.dp, channel = access)
                    Text(
                        text = displayTitle,
                        color = c.text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("channel", displayTitle))
                                toastMsg = "Скопировано"
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    Text(
                        text = "Канал ${channel.index} в радио",
                        color = c.textMuted,
                        fontSize = 12.5.sp
                    )
                }

                // Exact `ChatNotices` group: Уведомления / Звук / Фон (ChatNotices.tsx)
                OmmeshGroup {
                    val noticeLabel = NOTICE_LEVELS.firstOrNull { it.first == noticeLevel }?.second ?: "По умолчанию (Все)"
                    OmmeshLinkRow(
                        icon = if (noticeLevel == "off") OmmeshIcons.BellOff else OmmeshIcons.Bell,
                        label = "Уведомления",
                        hint = if (noticeLevel == "mentions") "Только когда кто-то пишет ваше имя." else null,
                        value = noticeLabel,
                        onClick = { pickerKind = "notice" }
                    )
                    if (noticeLevel != "off") {
                        OmmeshRowDivider()
                        val soundLabel = SOUND_OPTIONS.firstOrNull { it.first == soundId }?.second ?: "По умолчанию (Чирп)"
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Speaker,
                            label = "Звук",
                            value = soundLabel,
                            onClick = { pickerKind = "sound" }
                        )
                    }
                    OmmeshRowDivider()
                    val bgLabel = BG_OPTIONS.firstOrNull { it.first == bgId }?.second ?: "По умолчанию"
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Picture,
                        label = "Фон",
                        value = bgLabel,
                        onClick = { pickerKind = "bg" }
                    )
                    OmmeshRowDivider()
                    var regionTag by remember(channel.conversationId) {
                        mutableStateOf(prefs.getString("region_${channel.conversationId}", "") ?: "")
                    }
                    var regionSheetOpen by remember { mutableStateOf(false) }
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Location,
                        label = "Регион",
                        value = regionTag.ifBlank { "Вся сеть" },
                        onClick = { regionSheetOpen = true }
                    )
                    if (regionSheetOpen) {
                        dev.cm4ker.meshnet.app.ui.components.RegionSheet(
                            title = "Регион канала",
                            prefKey = "region_${channel.conversationId}",
                            currentRegion = regionTag,
                            onSelect = { regionTag = it },
                            onDismiss = { regionSheetOpen = false }
                        )
                    }
                }

                // Writers row with overlapping 22dp mini-avatars -> opens full ChannelWriters screen
                if (writers.isNotEmpty()) {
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
                            Text("Кто писал", color = c.text, fontSize = 14.sp)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row {
                                    writers.take(3).forEachIndexed { idx, w ->
                                        Box(modifier = Modifier.offset(x = (-idx * 5).dp)) {
                                            OmmeshAvatar(name = w.name, size = 22.dp)
                                        }
                                    }
                                }
                                Text("${writers.size}", color = c.textMuted, fontSize = 13.5.sp)
                                OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textFaint, size = 14.dp)
                            }
                        }
                    }
                }

                // Editable channel name
                OmmeshGroup(title = "НАЗВАНИЕ") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val canSave = nameDraft.trim().isNotEmpty() && nameDraft.trim() != channel.name
                        OmmeshTextInput(
                            value = nameDraft,
                            onValueChange = { if (it.toByteArray(Charsets.UTF_8).size <= 31) nameDraft = it },
                            placeholder = "Название канала",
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
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Сохранить", color = c.accentContrast, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }

                // Channel secret key (copyable)
                OmmeshGroup(
                    title = "КЛЮЧ",
                    note = "Канал читает каждый, у кого есть этот ключ. Отправьте его тем, кого хотите позвать."
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("channel-key", channel.secret))
                                toastMsg = "Ключ скопирован"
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
                        text = "Первый канал остаётся в радио.",
                        color = c.textFaint,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )
                } else {
                    OmmeshGroup {
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Trash,
                            label = "Удалить канал",
                            danger = true,
                            showChevron = false,
                            onClick = { confirmRemove = true }
                        )
                    }
                }
            }
        }

        // Toast
        AnimatedVisibility(
            visible = toastMsg != null,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(200)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 18.dp)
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

    // Select picker bottom sheet (Уведомления / Звук / Фон)
    val activePicker = pickerKind
    if (activePicker != null) {
        val (sheetTitle, options, current) = when (activePicker) {
            "notice" -> Triple("Уведомления", NOTICE_LEVELS, noticeLevel)
            "sound" -> Triple("Звук", SOUND_OPTIONS, soundId)
            else -> Triple("Фон", BG_OPTIONS, bgId)
        }
        ModalBottomSheet(
            onDismissRequest = { pickerKind = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.elevated,
            dragHandle = {
                Box(
                    modifier = Modifier
                        .padding(top = 10.dp, bottom = 4.dp)
                        .width(36.dp)
                        .heightIn(min = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(c.borderStrong)
                )
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 18.dp)
            ) {
                Text(
                    text = sheetTitle,
                    color = c.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
                options.forEach { (id, label) ->
                    val selected = id == current
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable {
                                when (activePicker) {
                                    "notice" -> {
                                        val wasOff = noticeLevel == "off"
                                        val nowOff = id == "off"
                                        noticeLevel = id
                                        prefs.edit().putString("notice_$convId", id).apply()
                                        if (wasOff != nowOff) onToggleMute()
                                    }
                                    "sound" -> {
                                        soundId = id
                                        prefs.edit().putString("sound_$convId", id).apply()
                                    }
                                    else -> {
                                        bgId = id
                                        prefs.edit().putString("bg_$convId", id).apply()
                                    }
                                }
                                pickerKind = null
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = label,
                            color = if (selected) c.accent else c.text,
                            fontSize = 15.sp,
                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
                        )
                        if (selected) {
                            OmmeshIcon(OmmeshIcons.Check, tint = c.accent, size = 18.dp)
                        }
                    }
                }
            }
        }
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            containerColor = c.elevated,
            titleContentColor = c.text,
            textContentColor = c.textMuted,
            title = { Text("Удалить $displayTitle?", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    text = "Радио перестанет его слушать. Сообщения останутся на этом устройстве.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                OmmeshButton(
                    onClick = {
                        confirmRemove = false
                        onRemoveChannel(channel.index)
                    },
                    variant = OmmeshButtonVariant.DANGER
                ) {
                    Text("Удалить", color = c.danger, fontSize = 13.sp)
                }
            },
            dismissButton = {
                OmmeshButton(onClick = { confirmRemove = false }) {
                    Text("Отмена", color = c.text, fontSize = 13.sp)
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelWritersScreen(
    writers: List<ChannelWriterSummary>,
    contacts: List<ContactRecord>,
    onOpenProfile: (String) -> Unit,
    onOpenDirect: (String) -> Unit,
    onMention: (String) -> Unit,
    onBack: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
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
        OmmeshScreenHead(title = "Кто писал", onBack = onBack)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            OmmeshSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Найти по имени",
                trailingNote = if (q.isNotEmpty()) "${shown.size} из ${writers.size}" else pluralRu(writers.size, "человек", "человека", "человек"),
                noteHighlighted = q.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (shown.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                Text(
                    text = if (writers.isEmpty()) "Здесь ещё никто не писал." else "Никого с таким именем.",
                    color = c.textMuted,
                    fontSize = 13.5.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .navigationBarsPadding()
            ) {
                items(shown, key = { "${it.mine}:${it.name}" }) { w ->
                    val sub = buildString {
                        if (w.mine) append("вы · ")
                        if (w.lastAtSec > 0) {
                            append(formatAgo(w.lastAtSec))
                            append(" · ")
                        }
                        append(pluralRu(w.count, "сообщение", "сообщения", "сообщений"))
                    }
                    val hopsText = when (val h = w.lastHops) {
                        null -> null
                        0 -> "напрямую"
                        else -> pluralRu(h, "хоп", "хопа", "хопов")
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !w.mine) { menuWriter = w }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OmmeshAvatar(name = w.name, size = 34.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = w.name,
                                color = c.text,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = sub,
                                color = c.textMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (hopsText != null) {
                            Text(text = hopsText, color = c.textFaint, fontSize = 12.sp)
                        }
                    }
                    OmmeshRowDivider()
                }
                item {
                    Text(
                        text = "Здесь только те, кто писал, по сообщениям на этом устройстве. Кто канал только читает, ничего не шлёт, и его не видно.",
                        color = c.textFaint,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                    )
                }
            }
        }
    }

    // Writer action menu (matches writerMenu in ChannelWriters.tsx)
    val w = menuWriter
    if (w != null) {
        val found = remember(w.name, contacts) {
            contacts.filter { it.name.equals(w.name, ignoreCase = true) }
        }
        val one = found.singleOrNull()
        ModalBottomSheet(
            onDismissRequest = { menuWriter = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.elevated,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(top = 14.dp, bottom = 18.dp)
            ) {
                Text(
                    text = w.name,
                    color = c.textMuted,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
                OmmeshLinkRow(
                    icon = OmmeshIcons.Person,
                    label = "Профиль",
                    hint = when {
                        found.isEmpty() -> "Анонса ещё не слышно"
                        one != null -> "${nodeKindRu(one.type)} · ${routeLabelRu(one.outPathLen)}"
                        else -> "${found.size} узла с именем ${w.name}"
                    },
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
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Reply,
                        label = "Написать лично",
                        showChevron = false,
                        onClick = {
                            menuWriter = null
                            onOpenDirect(one.publicKey)
                        }
                    )
                }
                OmmeshLinkRow(
                    icon = OmmeshIcons.At,
                    label = "Упомянуть в канале",
                    showChevron = false,
                    onClick = {
                        menuWriter = null
                        onMention(w.name)
                    }
                )
                OmmeshLinkRow(
                    icon = OmmeshIcons.Copy,
                    label = "Копировать имя",
                    showChevron = false,
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("name", w.name))
                        menuWriter = null
                    }
                )
            }
        }
    }

    val matches = pickMatches
    if (matches != null) {
        ModalBottomSheet(
            onDismissRequest = { pickMatches = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.elevated,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(top = 14.dp, bottom = 18.dp)
            ) {
                Text(
                    text = "${matches.second.size} узла с именем ${matches.first}",
                    color = c.textMuted,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
                matches.second.forEach { contact ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                pickMatches = null
                                onOpenProfile(contact.publicKey)
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OmmeshAvatar(name = contact.name, size = 30.dp, nodeType = contact.type)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(contact.name, color = c.text, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = "${nodeKindRu(contact.type)} · ${routeLabelRu(contact.outPathLen)}",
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
