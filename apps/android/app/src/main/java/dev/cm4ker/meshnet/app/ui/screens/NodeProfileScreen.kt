package dev.cm4ker.meshnet.app.ui.screens

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.location.toLinkRadio
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.SelfInfo
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.routing.MeasuredLeg
import dev.cm4ker.meshnet.app.routing.RoutingEngine
import dev.cm4ker.meshnet.app.ui.components.LosEnd
import dev.cm4ker.meshnet.app.ui.components.MuteDurationSheet
import dev.cm4ker.meshnet.app.ui.components.OmmeshAvatar
import dev.cm4ker.meshnet.app.ui.components.OmmeshButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonVariant
import dev.cm4ker.meshnet.app.ui.components.OmmeshGroup
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcons
import dev.cm4ker.meshnet.app.ui.components.OmmeshLinkRow
import dev.cm4ker.meshnet.app.ui.components.OmmeshRowDivider
import dev.cm4ker.meshnet.app.ui.components.OmmeshScreenHead
import dev.cm4ker.meshnet.app.ui.components.OmmeshTextInput
import dev.cm4ker.meshnet.app.ui.components.RouteRow
import dev.cm4ker.meshnet.app.ui.components.copyToClipboard
import dev.cm4ker.meshnet.app.ui.components.formatAgo
import dev.cm4ker.meshnet.app.ui.components.formatDistanceBearingRu
import dev.cm4ker.meshnet.app.ui.components.hasValidPosition
import dev.cm4ker.meshnet.app.ui.components.nodeKindRu
import dev.cm4ker.meshnet.app.ui.components.openExternalMaps
import dev.cm4ker.meshnet.app.ui.components.routeLabelRu
import dev.cm4ker.meshnet.app.ui.components.sharePlainText
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import java.util.Locale

/**
 * Full-screen Node/Contact Profile matching `apps/web/src/components/Profile.tsx`:
 * 68dp Hero Avatar, quick hero action pills, mute switch, route + reset,
 * coordinates -> maps, copyable full pubkey, share, and confirmed remove.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeProfileScreen(
    contact: ContactRecord,
    selfInfo: SelfInfo?,
    snapshot: SessionSnapshot? = null,
    routingEngine: RoutingEngine? = null,
    login: dev.cm4ker.meshnet.app.model.LoginRecord? = null,
    online: Boolean = true,
    muted: Boolean,
    sheetMode: Boolean = false,
    mapBeside: Boolean = false,
    scrollState: androidx.compose.foundation.ScrollState = rememberScrollState(),
    scrollModifier: Modifier = Modifier,
    onToggleMute: () -> Unit,
    onOpenChat: () -> Unit,
    onShowOnMap: (() -> Unit)? = null,
    onOpenRoute: (() -> Unit)? = null,
    onOpenSpan: (() -> Unit)? = null,
    onOpenNeighbours: (() -> Unit)? = null,
    onSendLogin: ((String) -> Unit)? = null,
    onLogout: (() -> Unit)? = null,
    onSendTelemetryReq: (() -> Unit)? = null,
    onSendStatusReq: (() -> Unit)? = null,
    onSetFavourite: ((Boolean) -> Unit)? = null,
    onRenameContact: ((String) -> Unit)? = null,
    onShareContactOverRadio: (() -> Unit)? = null,
    onSendCli: ((String) -> Unit)? = null,
    onOpenConsole: (() -> Unit)? = null,
    onResetPath: () -> Unit,
    onRemoveContact: () -> Unit,
    onBack: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("ommesh_prefs", Context.MODE_PRIVATE) }
    var keyCopied by remember { mutableStateOf(false) }
    var nameCopied by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }
    var moreMenuOpen by remember { mutableStateOf(false) }
    var muteSheetOpen by remember { mutableStateOf(false) }
    var soundSheetOpen by remember { mutableStateOf(false) }
    var losOpen by remember { mutableStateOf(false) }
    var customLosPair by remember { mutableStateOf<Triple<LosEnd, LosEnd, MeasuredLeg?>?>(null) }
    var signInOpen by remember { mutableStateOf(false) }
    val isNode = contact.type == 2 || contact.type == 3 || contact.type == 4
    val signedIn = login?.ok == true
    val isFav = (contact.flags and 1) != 0
    val remoteTelem = snapshot?.telemetry?.get(contact.publicKey.lowercase())
    var soundChoice by remember(contact.conversationId) {
        mutableStateOf(prefs.getString("chat_sound_${contact.conversationId}", "default") ?: "default")
    }
    var muteUntil by remember(contact.conversationId) {
        mutableStateOf(prefs.getLong("mute_until_${contact.conversationId}", 0L))
    }

    LaunchedEffect(keyCopied) {
        if (keyCopied) {
            delay(1_800)
            keyCopied = false
        }
    }
    LaunchedEffect(nameCopied) {
        if (nameCopied) {
            delay(1_800)
            nameCopied = false
        }
    }

    val displayName = contact.name.ifBlank { contact.publicKey.take(10) }
    val isConversation = contact.type == 1 || contact.type == 3
    val placed = hasValidPosition(contact.lat, contact.lon)
    val selfHasPos = selfInfo != null && hasValidPosition(selfInfo.lat, selfInfo.lon)
    val whereLine = when {
        placed && selfHasPos -> "${formatDistanceBearingRu(selfInfo!!.lat, selfInfo.lon, contact.lat, contact.lon)} от вас"
        placed -> String.format(Locale.US, "%.4f, %.4f", contact.lat, contact.lon)
        else -> "Без координат"
    }

    val soundLabel = when (soundChoice) {
        "chirp" -> "Чирп"
        "ack" -> "Принято"
        "hop" -> "Хоп"
        "sonar" -> "Сонар"
        "none" -> "Без звука"
        else -> "Как в настройках"
    }
    val noticeLabel = when {
        !muted -> "Включены"
        muteUntil >= Long.MAX_VALUE / 2 || muteUntil == 0L -> "Выключены"
        muteUntil > System.currentTimeMillis() -> {
            val hhmm = java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(java.util.Date(muteUntil))
            "Выкл. до $hhmm"
        }
        else -> "Выключены"
    }

    fun openMaps() = openExternalMaps(context, contact.lat, contact.lon, displayName)

    fun shareContactLink() {
        val shareText = "meshcore://contact?public_key=${contact.publicKey}&name=${Uri.encode(displayName)}"
        sharePlainText(context, shareText, "Поделиться контактом")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
    ) {
        if (!sheetMode) {
            OmmeshScreenHead(
                title = "Профиль",
                onBack = onBack,
                actions = {
                    dev.cm4ker.meshnet.app.ui.components.OmmeshIconButton(
                        onClick = { onSetFavourite?.invoke(!isFav) },
                        enabled = onSetFavourite != null && online
                    ) {
                        OmmeshIcon(
                            if (isFav) OmmeshIcons.StarFilled else OmmeshIcons.Star,
                            tint = if (isFav) c.warning else c.textMuted,
                            size = 19.dp
                        )
                    }
                }
            )
        }

        Column(
            modifier = scrollModifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .then(if (sheetMode) Modifier else Modifier.navigationBarsPadding())
                .padding(top = if (sheetMode) 4.dp else 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (sheetMode) {
                // Exact `.hero.side` in a PullSheet (Profile.tsx:373-383): 44dp avatar left, text stack middle, star right
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OmmeshAvatar(name = displayName, size = 44.dp, nodeType = contact.type)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        Text(
                            text = if (nameCopied) "$displayName · скопировано" else displayName,
                            color = c.text,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .clickable {
                                    copyToClipboard(context, "name", displayName)
                                    nameCopied = true
                                }
                        )
                        Text(
                            text = buildString {
                                append(nodeKindRu(contact.type))
                                if (contact.lastAdvert > 0) {
                                    append(" · ")
                                    append(formatAgo(contact.lastAdvert))
                                }
                            },
                            color = c.textMuted,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (whereLine.isNotEmpty()) {
                            Text(
                                text = whereLine,
                                color = c.textFaint,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    dev.cm4ker.meshnet.app.ui.components.OmmeshIconButton(
                        onClick = { onSetFavourite?.invoke(!isFav) },
                        enabled = onSetFavourite != null && online
                    ) {
                        OmmeshIcon(
                            if (isFav) OmmeshIcons.StarFilled else OmmeshIcons.Star,
                            tint = if (isFav) c.warning else c.textMuted,
                            size = 19.dp
                        )
                    }
                }
            } else {
                // Centered 68dp Hero (matches Profile.tsx Hero)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    OmmeshAvatar(name = displayName, size = 68.dp, nodeType = contact.type)
                    Text(
                        text = if (nameCopied) "$displayName · скопировано" else displayName,
                        color = c.text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .clickable {
                                copyToClipboard(context, "name", displayName)
                                nameCopied = true
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    Text(
                        text = buildString {
                            append(nodeKindRu(contact.type))
                            if (contact.lastAdvert > 0) {
                                append(" · ")
                                append(formatAgo(contact.lastAdvert))
                            }
                        },
                        color = c.textMuted,
                        fontSize = 12.5.sp
                    )
                    Text(
                        text = whereLine,
                        color = c.textFaint,
                        fontSize = 12.sp
                    )
                }
            }

            // .hero-actions row (Write / SignIn / On Map / More — exact Profile.tsx)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isConversation) {
                    HeroActionTile(
                        icon = OmmeshIcons.Send,
                        label = "Написать",
                        primary = true,
                        onClick = onOpenChat,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (isNode && onSendLogin != null) {
                    HeroActionTile(
                        icon = if (signedIn) OmmeshIcons.Check else OmmeshIcons.Lock,
                        label = if (signedIn) aclRoleNameRu(login?.role) else "Войти",
                        primary = !isConversation && !signedIn,
                        onClick = { signInOpen = true },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (placed && !mapBeside) {
                    HeroActionTile(
                        icon = OmmeshIcons.Location,
                        label = "На карте",
                        primary = !isConversation && !(isNode && onSendLogin != null && !signedIn),
                        onClick = { if (onShowOnMap != null) onShowOnMap() else openMaps() },
                        modifier = Modifier.weight(1f)
                    )
                }
                HeroActionTile(
                    icon = OmmeshIcons.More,
                    label = "Ещё",
                    primary = false,
                    onClick = { moreMenuOpen = true },
                    modifier = Modifier.weight(1f)
                )
            }

            // Route row + Quick Ping (1-to-1 with Profile.tsx:231-233)
            if (routingEngine != null && snapshot != null && onOpenRoute != null) {
                OmmeshGroup {
                    RouteRow(
                        contact = contact,
                        snapshot = snapshot,
                        routingEngine = routingEngine,
                        onOpenRoute = onOpenRoute,
                        onOpenLos = { a, b, measured ->
                            customLosPair = Triple(a, b, measured)
                        }
                    )
                    if (contact.type == 2 && onOpenSpan != null) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Radio,
                            label = "Проверить отсюда до…",
                            hint = "Как этот репитер и выбранный на карте слышат друг друга",
                            onClick = onOpenSpan
                        )
                    }
                }
            }

            // ChatNotices group (Notifications + Sound — exact Profile.tsx:235)
            if (isConversation) {
                OmmeshGroup(title = "УВЕДОМЛЕНИЯ") {
                    OmmeshLinkRow(
                        icon = if (muted) OmmeshIcons.BellOff else OmmeshIcons.Bell,
                        label = "Уведомления",
                        value = noticeLabel,
                        onClick = { muteSheetOpen = true }
                    )
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Speaker,
                        label = "Звук",
                        value = soundLabel,
                        onClick = { soundSheetOpen = true }
                    )
                }
            }

            // P5 + P6: Remote node management (Console, Status, Telemetry, Neighbours, Clock, Logout)
            if (isNode && onOpenConsole != null) {
                OmmeshGroup(
                    title = "УПРАВЛЕНИЕ УЗЛОМ",
                    note = if (signedIn) "Вход выполнен (${aclRoleNameRu(login?.role)})." else "Войдите с паролем администратора, чтобы выполнять команды."
                ) {
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Info,
                        label = "Консоль CLI",
                        hint = "Команды, подсказки и история ответов",
                        onClick = onOpenConsole
                    )
                    if (onSendStatusReq != null || onSendCli != null) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Radio,
                            label = "Запросить статус",
                            showChevron = false,
                            onClick = {
                                if (onSendStatusReq != null) {
                                    onSendStatusReq()
                                } else {
                                    onSendCli?.invoke("stats")
                                    onOpenConsole()
                                }
                            }
                        )
                    }
                    if (onSendTelemetryReq != null) {
                        val telemHint = remember(remoteTelem) {
                            remoteTelem?.readings?.takeIf { it.isNotEmpty() }?.take(3)?.mapNotNull { r ->
                                when (r.type) {
                                    "voltage" -> r.value?.let { String.format(Locale.US, "%.2f В", it) }
                                    "temperature" -> r.value?.let { String.format(Locale.US, "%.1f °C", it) }
                                    "humidity" -> r.value?.let { String.format(Locale.US, "%.0f%%", it) }
                                    "barometer" -> r.value?.let { String.format(Locale.US, "%.0f гПа", it) }
                                    else -> null
                                }
                            }?.joinToString(" · ")?.ifBlank { null }
                        }
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Gauge,
                            label = "Запросить показания",
                            hint = telemHint,
                            value = remoteTelem?.atMs?.takeIf { it > 0L }?.let { formatAgo(it / 1000L) },
                            showChevron = false,
                            onClick = if (online) onSendTelemetryReq else null
                        )
                    }
                    if (contact.type == 2 && (onOpenNeighbours != null || onSendCli != null)) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Users,
                            label = "Соседи репитера",
                            hint = if (onOpenNeighbours != null) "Список и граф на карте" else null,
                            showChevron = onOpenNeighbours != null,
                            onClick = {
                                if (onOpenNeighbours != null) {
                                    onOpenNeighbours()
                                } else {
                                    onSendCli?.invoke("neighbors")
                                    onOpenConsole()
                                }
                            }
                        )
                    }
                    if (onSendCli != null) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Clock,
                            label = "Проверить часы (clock)",
                            showChevron = false,
                            onClick = {
                                onSendCli("clock")
                                onOpenConsole()
                            }
                        )
                    }
                    if (signedIn && onLogout != null) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Power,
                            label = "Выйти с узла",
                            danger = true,
                            showChevron = false,
                            onClick = onLogout
                        )
                    }
                }
            }

            // Details group
            OmmeshGroup(title = "СВЕДЕНИЯ") {
                if (routingEngine == null || snapshot == null || onOpenRoute == null) {
                    val routeStr = routeLabelRu(contact.outPathLen) ?: "маршрут неизвестен"
                    OmmeshLinkRow(label = "Маршрут", value = routeStr, showChevron = false)
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Refresh,
                        label = "Сбросить маршрут",
                        hint = "Радио заново найдёт путь при следующей отправке",
                        showChevron = false,
                        onClick = onResetPath
                    )
                    if (placed) OmmeshRowDivider()
                }
                if (placed) {
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Location,
                        label = "Координаты",
                        value = String.format(Locale.US, "%.4f, %.4f", contact.lat, contact.lon),
                        onClick = { openMaps() }
                    )
                    if (selfHasPos) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Radio,
                            label = "Прямая видимость (рельеф)",
                            hint = "Профиль высот и зона Френеля",
                            onClick = { losOpen = true }
                        )
                    }
                } else if (routingEngine != null && snapshot != null && onOpenRoute != null) {
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Location,
                        label = "Координаты",
                        value = "Не указаны",
                        showChevron = false
                    )
                }
            }

            // Full public key
            OmmeshGroup(title = "ПУБЛИЧНЫЙ КЛЮЧ") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            copyToClipboard(context, "pubkey", contact.publicKey)
                            keyCopied = true
                        }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = if (keyCopied) "Скопировано · ${contact.publicKey}" else contact.publicKey,
                        color = if (keyCopied) c.success else c.text,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                        modifier = Modifier.weight(1f)
                    )
                    OmmeshIcon(OmmeshIcons.Copy, tint = c.textFaint, size = 15.dp)
                }
            }

            // Danger action
            OmmeshGroup {
                OmmeshLinkRow(
                    icon = OmmeshIcons.Trash,
                    label = "Удалить контакт",
                    danger = true,
                    showChevron = false,
                    onClick = { confirmRemove = true }
                )
            }
        }
    }

    if (moreMenuOpen) {
        ModalBottomSheet(
            onDismissRequest = { moreMenuOpen = false },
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
                    text = displayName,
                    color = c.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                HorizontalDivider(color = c.border)
                OmmeshLinkRow(
                    icon = OmmeshIcons.Copy,
                    label = "Скопировать ключ",
                    showChevron = false,
                    onClick = {
                        copyToClipboard(context, "pubkey", contact.publicKey)
                        keyCopied = true
                        moreMenuOpen = false
                    }
                )
                if (onRenameContact != null) {
                    HorizontalDivider(color = c.border)
                    OmmeshLinkRow(
                        icon = OmmeshIcons.TextIcon,
                        label = "Переименовать",
                        showChevron = false,
                        onClick = {
                            moreMenuOpen = false
                            renameOpen = true
                        }
                    )
                }
                HorizontalDivider(color = c.border)
                OmmeshLinkRow(
                    icon = OmmeshIcons.Share,
                    label = "Поделиться ссылкой контакта",
                    showChevron = false,
                    onClick = {
                        moreMenuOpen = false
                        shareContactLink()
                    }
                )
                if (onShareContactOverRadio != null && online) {
                    HorizontalDivider(color = c.border)
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Radio,
                        label = "Передать контакт в эфир",
                        showChevron = false,
                        onClick = {
                            moreMenuOpen = false
                            onShareContactOverRadio()
                        }
                    )
                }
                if (placed) {
                    HorizontalDivider(color = c.border)
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Location,
                        label = "Открыть во внешних картах",
                        showChevron = false,
                        onClick = {
                            moreMenuOpen = false
                            openMaps()
                        }
                    )
                }
                HorizontalDivider(color = c.border)
                OmmeshLinkRow(
                    icon = OmmeshIcons.Refresh,
                    label = "Сбросить маршрут",
                    showChevron = false,
                    onClick = {
                        moreMenuOpen = false
                        onResetPath()
                    }
                )
                HorizontalDivider(color = c.border)
                OmmeshLinkRow(
                    icon = OmmeshIcons.Trash,
                    label = "Удалить контакт",
                    danger = true,
                    showChevron = false,
                    onClick = {
                        moreMenuOpen = false
                        confirmRemove = true
                    }
                )
            }
        }
    }

    if (muteSheetOpen) {
        MuteDurationSheet(
            title = "Уведомления · $displayName",
            muted = muted,
            onUnmute = {
                muteUntil = 0L
                prefs.edit().remove("mute_until_${contact.conversationId}").apply()
                onToggleMute()
            },
            onMuteForMs = { dur ->
                val until = if (dur >= Long.MAX_VALUE / 2) dur else System.currentTimeMillis() + dur
                muteUntil = until
                prefs.edit().putLong("mute_until_${contact.conversationId}", until).apply()
                if (!muted) onToggleMute()
            },
            onDismiss = { muteSheetOpen = false }
        )
    }

    if (soundSheetOpen) {
        ModalBottomSheet(
            onDismissRequest = { soundSheetOpen = false },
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
                    text = "Звук уведомлений",
                    color = c.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                listOf(
                    "default" to "Как в настройках",
                    "chirp" to "Чирп",
                    "ack" to "Принято",
                    "hop" to "Хоп",
                    "sonar" to "Сонар",
                    "none" to "Без звука"
                ).forEach { (id, lbl) ->
                    HorizontalDivider(color = c.border)
                    OmmeshLinkRow(
                        label = if (soundChoice == id) "✓ $lbl" else lbl,
                        showChevron = false,
                        onClick = {
                            soundChoice = id
                            prefs.edit().putString("chat_sound_${contact.conversationId}", id).apply()
                            soundSheetOpen = false
                        }
                    )
                }
            }
        }
    }

    val activeCustomLos = customLosPair
    if (activeCustomLos != null && selfInfo != null) {
        dev.cm4ker.meshnet.app.ui.components.LosViewSheet(
            from = activeCustomLos.first,
            to = activeCustomLos.second,
            radio = selfInfo.toLinkRadio(),
            onDismiss = { customLosPair = null }
        )
    }

    if (losOpen && placed && selfInfo != null && selfHasPos) {
        dev.cm4ker.meshnet.app.ui.components.LosViewSheet(
            from = dev.cm4ker.meshnet.app.ui.components.LosEnd(
                name = selfInfo.name.ifBlank { "Вы" },
                lat = selfInfo.lat,
                lon = selfInfo.lon,
                key = "self",
                defaultHeightM = 2.0
            ),
            to = dev.cm4ker.meshnet.app.ui.components.LosEnd(
                name = displayName,
                lat = contact.lat,
                lon = contact.lon,
                key = contact.publicKey,
                defaultHeightM = if (contact.type == 2) 15.0 else 2.0
            ),
            radio = selfInfo.toLinkRadio(),
            onDismiss = { losOpen = false }
        )
    }

    if (renameOpen && onRenameContact != null) {
        var nextName by remember(contact.publicKey, contact.name) { mutableStateOf(contact.name) }
        AlertDialog(
            onDismissRequest = { renameOpen = false },
            containerColor = c.elevated,
            titleContentColor = c.text,
            textContentColor = c.textMuted,
            title = { Text("Переименовать контакт", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                OmmeshTextInput(
                    value = nextName,
                    onValueChange = { if (it.toByteArray(Charsets.UTF_8).size <= 31) nextName = it },
                    placeholder = "Имя контакта",
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                OmmeshButton(
                    onClick = {
                        val trimmed = nextName.trim()
                        if (trimmed.isNotEmpty() && trimmed != contact.name) {
                            onRenameContact(trimmed)
                        }
                        renameOpen = false
                    },
                    variant = OmmeshButtonVariant.PRIMARY,
                    enabled = nextName.trim().isNotEmpty()
                ) {
                    Text("Сохранить", color = c.accentContrast, fontSize = 13.sp)
                }
            },
            dismissButton = {
                OmmeshButton(onClick = { renameOpen = false }) {
                    Text("Отмена", color = c.text, fontSize = 13.sp)
                }
            }
        )
    }

    if (signInOpen && onSendLogin != null) {
        NodeSignInSheet(
            contact = contact,
            login = login,
            online = online,
            onSendLogin = onSendLogin,
            onDismiss = { signInOpen = false }
        )
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            containerColor = c.elevated,
            titleContentColor = c.text,
            textContentColor = c.textMuted,
            title = { Text("Удалить $displayName?", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    text = "Контакт будет удалён из памяти радио вместе с историей чата на этом устройстве.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                OmmeshButton(
                    onClick = {
                        confirmRemove = false
                        onRemoveContact()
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

@Composable
private fun HeroActionTile(
    icon: ImageVector,
    label: String,
    primary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (primary) c.accent else c.panel)
            .let { m -> if (!primary) m.border(1.dp, c.border, RoundedCornerShape(10.dp)) else m }
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        OmmeshIcon(icon, tint = if (primary) c.accentContrast else c.textMuted, size = 18.dp)
        Text(
            text = label,
            color = if (primary) c.accentContrast else c.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
