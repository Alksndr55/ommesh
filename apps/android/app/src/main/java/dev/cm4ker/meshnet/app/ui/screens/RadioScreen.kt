package dev.cm4ker.meshnet.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.text.font.FontFamily
import dev.cm4ker.meshnet.app.session.LogEntry
import dev.cm4ker.meshnet.app.ui.components.pluralRu
import java.text.SimpleDateFormat
import java.util.Date
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.cm4ker.meshnet.app.attachments.AttachErrorCode
import dev.cm4ker.meshnet.app.attachments.AttachException
import dev.cm4ker.meshnet.app.attachments.AttachmentsEngine
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.BuildConfig
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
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
import dev.cm4ker.meshnet.app.ui.components.OmmeshScreenHead
import dev.cm4ker.meshnet.app.ui.components.OmmeshSearchField
import dev.cm4ker.meshnet.app.ui.components.OmmeshSwitch
import dev.cm4ker.meshnet.app.ui.components.OmmeshTextInput
import dev.cm4ker.meshnet.app.location.PhoneLocationStore
import dev.cm4ker.meshnet.app.ui.components.RegionSheet
import dev.cm4ker.meshnet.app.ui.components.formatAgo
import dev.cm4ker.meshnet.app.ui.components.hasValidPosition
import dev.cm4ker.meshnet.app.ui.theme.AllOmmeshThemes
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import dev.cm4ker.meshnet.app.ui.theme.findOmmeshTheme
import java.util.Locale

data class AppSettings(
    val notificationsEnabled: Boolean = true,
    val notifySound: Boolean = true,
    val notifyVibrate: Boolean = true,
    val homoglyphsEnabled: Boolean = true,
    val linkPreviewsEnabled: Boolean = false,
    val followSystemTheme: Boolean = false,
    val textScaleIdx: Int = 1,
    val largeEmoji: Boolean = true
) {
    fun textScale(): Float = listOf(0.85f, 1.0f, 1.15f, 1.30f)[textScaleIdx.coerceIn(0, 3)]
}

enum class SettingsSubPage(val title: String) {
    NAME("Имя"),
    FREQUENCY("Частота и мощность"),
    READINGS("Показания"),
    CONTACTS("Контакты"),
    PRIVACY("Приватность"),
    ADVANCED("Дополнительно"),
    CONSOLE("Консоль радио"),
    NOTIFICATIONS("Уведомления"),
    QUIET("Не беспокоить"),
    MESSAGES("Сообщения и маршруты"),
    ATTACHMENTS("Вложения"),
    ATTACHMENTS_SERVER("Сервер вложений"),
    BACKUP("Копия и перенос"),
    APPEARANCE("Оформление"),
    BACKGROUND("Фон чата"),
    CONNECTION("Подключение"),
    AIR("В эфире"),
    LOG("Журнал"),
    POWER("Перезагрузка, сброс, стирание"),
    ABOUT("О приложении")
}

private data class SettingsEntry(
    val id: String,
    val title: String,
    val value: String?,
    val icon: ImageVector,
    val danger: Boolean = false,
    val page: SettingsSubPage
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadioScreen(
    snapshot: SessionSnapshot,
    transportLabel: String?,
    themeId: String,
    chatBackdropEnabled: Boolean,
    appSettings: AppSettings,
    logs: List<LogEntry>,
    onSelectTheme: (String) -> Unit,
    onToggleChatBackdrop: (Boolean) -> Unit,
    onUpdateSettings: (AppSettings) -> Unit,
    onClearLogs: () -> Unit,
    onResetAppSettings: () -> Unit,
    onSendAdvert: (Boolean) -> Unit,
    onRefreshBattery: () -> Unit,
    onSetNodeName: (String) -> Unit = {},
    onSetRadioParams: (Int, Int, Int, Int) -> Unit = { _, _, _, _ -> },
    onSetTxPower: (Int) -> Unit = {},
    onSetPosition: (Double, Double) -> Unit = { _, _ -> },
    onRemoveContact: (String) -> Unit = {},
    onRunOwnCli: (String) -> Unit = {},
    onClearConsole: (String) -> Unit = {},
    onRebootRadio: () -> Unit = {},
    onDisconnect: () -> Unit,
    paritySubPage: SettingsSubPage? = null,
    paritySeq: Int = 0
) {
    val c = LocalOmmeshColors.current
    var subPage by rememberSaveable { mutableStateOf<SettingsSubPage?>(null) }
    androidx.compose.runtime.LaunchedEffect(paritySeq) {
        if (paritySeq > 0) subPage = paritySubPage
    }
    var searching by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var advertSheetOpen by remember { mutableStateOf(false) }

    val openPage = subPage
    if (openPage != null) {
        val goBack = {
            subPage = when (openPage) {
                SettingsSubPage.BACKGROUND -> SettingsSubPage.APPEARANCE
                SettingsSubPage.QUIET -> SettingsSubPage.NOTIFICATIONS
                SettingsSubPage.ATTACHMENTS_SERVER -> SettingsSubPage.ATTACHMENTS
                else -> null
            }
        }
        BackHandler(onBack = goBack)
        if (openPage == SettingsSubPage.CONSOLE) {
            val selfKey = snapshot.selfInfo?.publicKey?.lowercase().orEmpty()
            val fwVer = snapshot.deviceInfo?.firmwareVersion.orEmpty()
            NodeConsoleScreen(
                contact = null,
                selfName = snapshot.selfInfo?.name.orEmpty(),
                entries = if (selfKey.isNotEmpty()) snapshot.consoles[selfKey].orEmpty() else emptyList(),
                online = snapshot.status == SessionStatus.READY,
                isRs = fwVer.contains("-rs", ignoreCase = true) || fwVer.contains("-rust", ignoreCase = true),
                onSendCommand = onRunOwnCli,
                onClearHistory = { if (selfKey.isNotEmpty()) onClearConsole(selfKey) },
                onBack = goBack
            )
            return
        }
        SettingsSubPageView(
            page = openPage,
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
            onRemoveContact = onRemoveContact,
            onRebootRadio = onRebootRadio,
            onDisconnect = onDisconnect,
            onOpenSubPage = { subPage = it },
            onBack = goBack
        )
        return
    }

    val self = snapshot.selfInfo
    val dev = snapshot.deviceInfo
    val batt = snapshot.battery
    val online = snapshot.status == SessionStatus.READY
    val themeName = remember(themeId) { findOmmeshTheme(themeId).displayName }

    val freqSummary = remember(self) {
        if (self == null) null
        else {
            val preset = when {
                self.frequencyKhz == 869525L && self.bandwidthHz == 62500L -> "OMS"
                self.frequencyKhz == 869618L && self.bandwidthHz == 62500L -> "EU Narrow"
                else -> String.format(Locale.US, "%.3f", self.frequencyKhz / 1000.0)
            }
            "$preset · ${self.txPower} дБм"
        }
    }
    val contactsSummary = remember(snapshot.contacts.size, dev) {
        if (dev != null && dev.maxContacts > 0) "${snapshot.contacts.size} из ${dev.maxContacts}"
        else "${snapshot.contacts.size}"
    }
    val privacySummary = remember(self) {
        if (self != null && hasValidPosition(self.lat, self.lon)) "Место видно всем" else "Место скрыто"
    }
    val connectionSummary = remember(transportLabel) {
        when {
            transportLabel == null -> null
            transportLabel.contains("BLE", ignoreCase = true) || transportLabel.contains("Bluetooth", ignoreCase = true) -> "Bluetooth"
            transportLabel.contains("TCP", ignoreCase = true) || transportLabel.contains("Wi-Fi", ignoreCase = true) -> "Wi-Fi"
            else -> "Демо"
        }
    }
    val connectionIcon = when (connectionSummary) {
        "Bluetooth" -> OmmeshIcons.Bluetooth
        "Wi-Fi" -> OmmeshIcons.Wifi
        else -> OmmeshIcons.Radio
    }

    val radioEntries = listOf(
        SettingsEntry("name", "Имя", self?.name, OmmeshIcons.Person, page = SettingsSubPage.NAME),
        SettingsEntry("freq", "Частота и мощность", freqSummary, OmmeshIcons.Radio, page = SettingsSubPage.FREQUENCY),
        SettingsEntry("readings", "Показания", batt?.let { "${it.percent}%" }, OmmeshIcons.Gauge, page = SettingsSubPage.READINGS),
        SettingsEntry("contacts", "Контакты", contactsSummary, OmmeshIcons.Users, page = SettingsSubPage.CONTACTS),
        SettingsEntry("privacy", "Приватность", privacySummary, OmmeshIcons.Shield, page = SettingsSubPage.PRIVACY),
        SettingsEntry("advanced", "Дополнительно", null, OmmeshIcons.Sliders, page = SettingsSubPage.ADVANCED)
    )

    val radioContext = LocalContext.current
    remember(radioContext) { AttachmentsEngine.load(radioContext) }
    val attachSettings by AttachmentsEngine.settings.collectAsState()
    val attachmentsSummary = remember(attachSettings) {
        if (!attachSettings.enabled) "Выкл"
        else AttachmentsEngine.hostOf(attachSettings).ifBlank { "Вкл" }
    }

    val appEntries = listOf(
        SettingsEntry(
            "notifications",
            "Уведомления",
            if (appSettings.notificationsEnabled) "Вкл." else "Выкл.",
            OmmeshIcons.Bell,
            page = SettingsSubPage.NOTIFICATIONS
        ),
        SettingsEntry(
            "messages",
            "Сообщения и маршруты",
            if (appSettings.homoglyphsEnabled) "Похожие буквы" else "Обычный текст",
            OmmeshIcons.TextIcon,
            page = SettingsSubPage.MESSAGES
        ),
        SettingsEntry(
            "attachments",
            "Вложения",
            attachmentsSummary,
            OmmeshIcons.Attach,
            page = SettingsSubPage.ATTACHMENTS
        ),
        SettingsEntry("backup", "Копия и перенос", null, OmmeshIcons.FileIcon, page = SettingsSubPage.BACKUP),
        SettingsEntry("appearance", "Оформление", themeName, OmmeshIcons.Palette, page = SettingsSubPage.APPEARANCE),
        SettingsEntry("connection", "Подключение", connectionSummary, connectionIcon, page = SettingsSubPage.CONNECTION)
    )

    val logCountLabel = if (logs.isEmpty()) null else pluralRu(logs.size, "событие", "события", "событий")
    val extraEntries = listOf(
        SettingsEntry("air", "В эфире", "Слушать", OmmeshIcons.Waves, page = SettingsSubPage.AIR),
        SettingsEntry("log", "Журнал", logCountLabel, OmmeshIcons.Log, page = SettingsSubPage.LOG),
        SettingsEntry("power", "Перезагрузка, сброс, стирание", null, OmmeshIcons.Power, danger = true, page = SettingsSubPage.POWER),
        SettingsEntry("about", "О приложении", BuildConfig.VERSION_NAME, OmmeshIcons.Info, page = SettingsSubPage.ABOUT)
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
    ) {
        // Exact `.list-head` from RadioHome.tsx & ref_06_settings.png
        if (searching) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OmmeshSearchField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = "Найти настройку",
                    modifier = Modifier.weight(1f)
                )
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
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .heightIn(min = 52.dp)
                    .padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Настройки",
                    color = c.text,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.2).sp
                )
                Spacer(Modifier.weight(1f))
                if ((dev?.firmwareVerCode ?: 0) >= 14) {
                    OmmeshIconButton(onClick = { subPage = SettingsSubPage.CONSOLE }) {
                        OmmeshIcon(OmmeshIcons.Terminal, tint = c.textMuted, size = 18.dp)
                    }
                }
                OmmeshIconButton(onClick = onRefreshBattery) {
                    OmmeshIcon(OmmeshIcons.Refresh, tint = c.textMuted, size = 17.dp)
                }
                OmmeshIconButton(onClick = { searching = true }) {
                    OmmeshIcon(OmmeshIcons.Search, tint = c.textMuted, size = 18.dp)
                }
            }
        }

        val q = searchQuery.trim().lowercase()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (searching && q.isNotEmpty()) {
                val all = (radioEntries + appEntries + extraEntries).filter {
                    it.title.lowercase().contains(q) || (it.value?.lowercase()?.contains(q) == true)
                }
                if (all.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Ничего не нашлось", color = c.textMuted, fontSize = 14.sp)
                    }
                } else {
                    OmmeshGroup {
                        all.forEachIndexed { idx, entry ->
                            if (idx > 0) OmmeshRowDivider()
                            OmmeshLinkRow(
                                icon = entry.icon,
                                label = entry.title,
                                value = entry.value,
                                danger = entry.danger,
                                onClick = {
                                    searching = false
                                    searchQuery = ""
                                    subPage = entry.page
                                }
                            )
                        }
                    }
                }
            } else {
                // Exact `.radio-card` (radio.css & ref_06_settings.png)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, top = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.panel)
                ) {
                    // `.radio-card-head`
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OmmeshAvatar(
                            name = self?.name?.ifBlank { "Radio" } ?: "Radio",
                            size = 44.dp,
                            overrideIcon = OmmeshIcons.Radio
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            Text(
                                text = self?.name?.ifBlank { "Радио" } ?: "Радио",
                                color = c.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (!online) "Не на связи" else (transportLabel ?: "На связи"),
                                color = if (online) c.textMuted else c.danger,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Column(
                            horizontalAlignment = Alignment.End,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { subPage = SettingsSubPage.READINGS }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        ) {
                            if (batt != null) {
                                val low = batt.percent <= 20
                                Text(
                                    text = "${batt.percent}%",
                                    color = if (low) c.warning else c.text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = String.format(Locale.US, "%.2f В", batt.batteryMv / 1000.0),
                                    color = c.textFaint,
                                    fontSize = 11.sp
                                )
                            } else {
                                Text("—", color = c.textMuted, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    // `.radio-card-actions`
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OmmeshButton(
                            onClick = { advertSheetOpen = true },
                            variant = OmmeshButtonVariant.PRIMARY,
                            size = OmmeshButtonSize.LG,
                            enabled = online,
                            modifier = Modifier.weight(1f)
                        ) {
                            OmmeshIcon(OmmeshIcons.Air, tint = c.accentContrast, size = 17.dp)
                            Text(
                                text = "Анонсировать",
                                color = c.accentContrast,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                        OmmeshButton(
                            onClick = onDisconnect,
                            variant = OmmeshButtonVariant.DEFAULT,
                            size = OmmeshButtonSize.LG,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = "Отключить",
                                color = c.text,
                                fontSize = 14.sp,
                                maxLines = 1
                            )
                        }
                    }
                }

                // Group 1: ЭТО РАДИО
                OmmeshGroup(title = "ЭТО РАДИО") {
                    radioEntries.forEachIndexed { idx, entry ->
                        if (idx > 0) OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = entry.icon,
                            label = entry.title,
                            value = entry.value,
                            onClick = { subPage = entry.page }
                        )
                    }
                }

                // Group 2: ЭТО ПРИЛОЖЕНИЕ
                OmmeshGroup(title = "ЭТО ПРИЛОЖЕНИЕ") {
                    appEntries.forEachIndexed { idx, entry ->
                        if (idx > 0) OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = entry.icon,
                            label = entry.title,
                            value = entry.value,
                            onClick = { subPage = entry.page }
                        )
                    }
                }

                // Group 3: untitled bottom group
                OmmeshGroup {
                    extraEntries.forEachIndexed { idx, entry ->
                        if (idx > 0) OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = entry.icon,
                            label = entry.title,
                            value = entry.value,
                            danger = entry.danger,
                            onClick = { subPage = entry.page }
                        )
                    }
                }
            }
        }
    }

    // Advertise action sheet (matches advertise() in RadioHome.tsx)
    if (advertSheetOpen) {
        ModalBottomSheet(
            onDismissRequest = { advertSheetOpen = false },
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
                        text = "Анонсировать",
                        color = c.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    OmmeshIconButton(onClick = { advertSheetOpen = false }) {
                        OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                    }
                }
                OmmeshGroup {
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Radio,
                        label = "Рядом (zero-hop)",
                        hint = "Услышат только те, кто в прямой видимости",
                        showChevron = false,
                        onClick = {
                            onSendAdvert(false)
                            advertSheetOpen = false
                        }
                    )
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Waves,
                        label = "На всю сеть (flood)",
                        hint = "Ретрансляторы разнесут маяк по всей сети",
                        showChevron = false,
                        onClick = {
                            onSendAdvert(true)
                            advertSheetOpen = false
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsSubPageView(
    page: SettingsSubPage,
    snapshot: SessionSnapshot,
    transportLabel: String?,
    themeId: String,
    chatBackdropEnabled: Boolean,
    appSettings: AppSettings,
    logs: List<LogEntry>,
    onSelectTheme: (String) -> Unit,
    onToggleChatBackdrop: (Boolean) -> Unit,
    onUpdateSettings: (AppSettings) -> Unit,
    onClearLogs: () -> Unit,
    onResetAppSettings: () -> Unit,
    onSendAdvert: (Boolean) -> Unit,
    onRefreshBattery: () -> Unit,
    onSetNodeName: (String) -> Unit,
    onSetRadioParams: (Int, Int, Int, Int) -> Unit,
    onSetTxPower: (Int) -> Unit,
    onSetPosition: (Double, Double) -> Unit,
    onRemoveContact: (String) -> Unit,
    onRebootRadio: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenSubPage: (SettingsSubPage) -> Unit,
    onBack: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val self = snapshot.selfInfo
    val dev = snapshot.deviceInfo
    val batt = snapshot.battery
    var confirmReset by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
    ) {
        OmmeshScreenHead(title = page.title, onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            when (page) {
                SettingsSubPage.NAME -> {
                    var nameDraft by remember(self?.name) { mutableStateOf(self?.name ?: "") }
                    val canSave = nameDraft.trim().isNotEmpty() && nameDraft.trim() != (self?.name ?: "")
                    OmmeshGroup(title = "ИМЯ УЗЛА") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OmmeshTextInput(
                                value = nameDraft,
                                onValueChange = { if (it.toByteArray(Charsets.UTF_8).size <= 31) nameDraft = it },
                                placeholder = "Имя радио",
                                modifier = Modifier.fillMaxWidth()
                            )
                            OmmeshButton(
                                onClick = { onSetNodeName(nameDraft.trim()) },
                                variant = OmmeshButtonVariant.PRIMARY,
                                enabled = canSave,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Сохранить в радио", color = c.accentContrast, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                        if (self != null) {
                            OmmeshRowDivider()
                            OmmeshLinkRow(
                                icon = OmmeshIcons.Copy,
                                label = "Публичный ключ",
                                value = self.publicKey.take(16).uppercase() + "…",
                                showChevron = false,
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("pubkey", self.publicKey))
                                }
                            )
                        }
                    }
                }

                SettingsSubPage.FREQUENCY -> {
                    if (self != null) {
                        var powerVal by remember(self.txPower) { mutableStateOf(self.txPower) }
                        val maxPow = self.maxTxPower.coerceAtLeast(10)
                        OmmeshGroup(title = "ТЕКУЩИЕ ПАРАМЕТРЫ LORA") {
                            OmmeshLinkRow(
                                label = "Частота",
                                value = String.format(Locale.US, "%.3f МГц", self.frequencyKhz / 1000.0),
                                showChevron = false
                            )
                            OmmeshRowDivider()
                            OmmeshLinkRow(
                                label = "Полоса",
                                value = String.format(Locale.US, "%.1f кГц", self.bandwidthHz / 1000.0),
                                showChevron = false
                            )
                            OmmeshRowDivider()
                            OmmeshLinkRow(label = "Spreading Factor", value = "SF${self.spreadingFactor}", showChevron = false)
                            OmmeshRowDivider()
                            OmmeshLinkRow(label = "Coding Rate", value = "4/${self.codingRate}", showChevron = false)
                        }

                        OmmeshGroup(title = "ПРЕСЕТЫ РЕГИОНОВ") {
                            data class LoraPreset(val title: String, val freqKhz: Int, val bwHz: Int, val sf: Int, val cr: Int)
                            val presets = listOf(
                                LoraPreset("OMS (869.525 · 62.5 кГц · SF11)", 869_525, 62_500, 11, 5),
                                LoraPreset("EU/UK Narrow (869.618 · 62.5 кГц · SF8)", 869_618, 62_500, 8, 8),
                                LoraPreset("EU/UK Long (869.525 · 250 кГц · SF11)", 869_525, 250_000, 11, 5),
                                LoraPreset("US/CA (910.525 · 62.5 кГц · SF7)", 910_525, 62_500, 7, 5)
                            )
                            presets.forEachIndexed { idx, p ->
                                if (idx > 0) OmmeshRowDivider()
                                val active = self.frequencyKhz.toInt() == p.freqKhz && self.bandwidthHz.toInt() == p.bwHz && self.spreadingFactor == p.sf
                                OmmeshLinkRow(
                                    label = p.title,
                                    value = if (active) "✓" else null,
                                    showChevron = false,
                                    onClick = { onSetRadioParams(p.freqKhz, p.bwHz, p.sf, p.cr) }
                                )
                            }
                        }

                        OmmeshGroup(title = "МОЩНОСТЬ ПЕРЕДАТЧИКА") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Мощность", color = c.text, fontSize = 13.5.sp)
                                    Text("$powerVal дБм (макс. $maxPow)", color = c.accent, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                }
                                androidx.compose.material3.Slider(
                                    value = powerVal.toFloat().coerceIn(1f, maxPow.toFloat()),
                                    onValueChange = { powerVal = it.toInt() },
                                    onValueChangeFinished = { onSetTxPower(powerVal) },
                                    valueRange = 1f..maxPow.toFloat(),
                                    colors = androidx.compose.material3.SliderDefaults.colors(
                                        thumbColor = c.accent,
                                        activeTrackColor = c.accent,
                                        inactiveTrackColor = c.borderStrong
                                    )
                                )
                            }
                        }

                        val freqPrefs = remember { context.getSharedPreferences("ommesh_prefs", Context.MODE_PRIVATE) }
                        var radioRegion by rememberSaveable { mutableStateOf(freqPrefs.getString("radio_region", "") ?: "") }
                        var regionSheetOpen by remember { mutableStateOf(false) }
                        var pathHashSize by rememberSaveable { mutableStateOf(freqPrefs.getInt("path_hash_size", 1).coerceIn(1, 3)) }
                        var repeatEnabled by rememberSaveable { mutableStateOf(freqPrefs.getBoolean("radio_repeat_enabled", false)) }
                        OmmeshGroup(title = "СЕТЬ И РЕГИОН") {
                            OmmeshLinkRow(
                                icon = OmmeshIcons.Location,
                                label = "Регион радио",
                                value = radioRegion.ifBlank { "Вся сеть" },
                                onClick = { regionSheetOpen = true }
                            )
                            OmmeshRowDivider()
                            OmmeshLinkRow(
                                label = "Длина хеша маршрута",
                                hint = "Байт на один хоп в заголовке пакета",
                                value = "$pathHashSize Б",
                                showChevron = false,
                                onClick = {
                                    val next = if (pathHashSize >= 3) 1 else pathHashSize + 1
                                    pathHashSize = next
                                    freqPrefs.edit().putInt("path_hash_size", next).apply()
                                }
                            )
                            OmmeshRowDivider()
                            SettingsSwitchRow(
                                title = "Ретрансляция",
                                hint = "Помогать сети пересылать чужие пакеты",
                                checked = repeatEnabled,
                                onCheckedChange = {
                                    repeatEnabled = it
                                    freqPrefs.edit().putBoolean("radio_repeat_enabled", it).apply()
                                }
                            )
                        }
                        if (regionSheetOpen) {
                            RegionSheet(
                                title = "Регион радио",
                                prefKey = "radio_region",
                                currentRegion = radioRegion,
                                onSelect = { radioRegion = it },
                                onDismiss = { regionSheetOpen = false }
                            )
                        }
                    }
                }

                SettingsSubPage.READINGS -> {
                    val prefs = remember { context.getSharedPreferences("ommesh_prefs", Context.MODE_PRIVATE) }
                    var chemistry by rememberSaveable {
                        mutableStateOf(prefs.getString("battery_chemistry", "li-ion") ?: "li-ion")
                    }
                    val chemistries = remember {
                        listOf(
                            "li-ion" to "Li-Ion (3.0–4.2 В)",
                            "lifepo4" to "LiFePO4 (2.8–3.65 В)",
                            "na-ion" to "Na-Ion (2.0–3.95 В)",
                            "lto" to "LTO (1.8–2.7 В)",
                            "none" to "Без АКБ (только В)"
                        )
                    }
                    val computedPct = remember(batt?.batteryMv, batt?.percent, chemistry) {
                        val mv = batt?.batteryMv ?: return@remember null
                        when (chemistry) {
                            "none" -> null
                            "lifepo4" -> (((mv - 2800).toFloat() / (3650 - 2800)) * 100f).toInt().coerceIn(0, 100)
                            "na-ion" -> (((mv - 2000).toFloat() / (3950 - 2000)) * 100f).toInt().coerceIn(0, 100)
                            "lto" -> (((mv - 1800).toFloat() / (2700 - 1800)) * 100f).toInt().coerceIn(0, 100)
                            else -> batt.percent
                        }
                    }
                    OmmeshGroup(title = "ПИТАНИЕ И ПАМЯТЬ") {
                        if (batt != null) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Заряд батареи", color = c.text, fontSize = 14.sp)
                                    val voltStr = String.format(Locale.US, "%.2f В", batt.batteryMv / 1000.0)
                                    Text(
                                        text = if (computedPct != null) "$computedPct% ($voltStr)" else voltStr,
                                        color = if ((computedPct ?: 100) <= 20) c.warning else c.success,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                if (computedPct != null) {
                                    LinearProgressIndicator(
                                        progress = { computedPct / 100f },
                                        color = if (computedPct <= 20) c.warning else c.success,
                                        trackColor = c.chrome,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                    )
                                }
                            }
                            OmmeshRowDivider()
                            OmmeshLinkRow(
                                label = "Память радио",
                                value = "${batt.storageUsedKb} / ${batt.storageTotalKb} КБ",
                                showChevron = false
                            )
                        }
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Refresh,
                            label = "Обновить показания",
                            showChevron = false,
                            onClick = onRefreshBattery
                        )
                    }
                    OmmeshGroup(title = "ТИП АККУМУЛЯТОРА") {
                        chemistries.forEachIndexed { idx, (id, label) ->
                            if (idx > 0) OmmeshRowDivider()
                            OmmeshLinkRow(
                                label = label,
                                value = if (chemistry == id) "✓" else null,
                                showChevron = false,
                                onClick = {
                                    chemistry = id
                                    prefs.edit().putString("battery_chemistry", id).apply()
                                }
                            )
                        }
                    }
                }

                SettingsSubPage.CONTACTS -> {
                    val prefs = remember { context.getSharedPreferences("ommesh_prefs", Context.MODE_PRIVATE) }
                    var autoAdd by rememberSaveable { mutableStateOf(prefs.getBoolean("auto_add_contacts", true)) }
                    var staleDays by rememberSaveable { mutableStateOf(14) }
                    var selectedForCleanup by remember { mutableStateOf<Set<String>>(emptySet()) }
                    val maxCt = dev?.maxContacts?.takeIf { it > 0 } ?: 100
                    val fillFrac = (snapshot.contacts.size.toFloat() / maxCt).coerceIn(0f, 1f)
                    val fillColor = when {
                        fillFrac >= 0.90f -> c.danger
                        fillFrac >= 0.75f -> c.warning
                        else -> c.accent
                    }
                    val nowSec = System.currentTimeMillis() / 1000L
                    val staleCandidates = remember(snapshot.contacts, staleDays) {
                        val cutoff = if (staleDays > 0) nowSec - staleDays * 86_400L else Long.MAX_VALUE
                        snapshot.contacts
                            .filter { (it.flags and 1) == 0 && (staleDays == 0 || it.lastAdvert == 0L || it.lastAdvert < cutoff) }
                            .sortedBy { it.lastAdvert }
                    }

                    OmmeshGroup(title = "КОНТАКТЫ В РАДИО") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Память контактов", color = c.text, fontSize = 14.sp)
                                Text(
                                    text = "${snapshot.contacts.size} из $maxCt",
                                    color = fillColor,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            LinearProgressIndicator(
                                progress = { fillFrac },
                                color = fillColor,
                                trackColor = c.chrome,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                            )
                        }
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "Каналы",
                            value = if (dev != null) "${snapshot.channels.size} из ${dev.maxChannels}" else "${snapshot.channels.size}",
                            showChevron = false
                        )
                        OmmeshRowDivider()
                        SettingsSwitchRow(
                            title = "Добавлять услышанных",
                            hint = "Сохранять новые узлы из эфира автоматически",
                            checked = autoAdd,
                            onCheckedChange = {
                                autoAdd = it
                                prefs.edit().putBoolean("auto_add_contacts", it).apply()
                            }
                        )
                    }

                    OmmeshGroup(title = "УБОРКА ПАМЯТИ") {
                        val dayOpts = listOf(7 to "Старше 7 дней", 14 to "Старше 14 дней", 30 to "Старше 30 дней", 0 to "Все не избранные")
                        val curDayLabel = dayOpts.find { it.first == staleDays }?.second ?: "Старше 14 дней"
                        OmmeshLinkRow(
                            label = "Отбор узлов",
                            value = curDayLabel,
                            showChevron = false,
                            onClick = {
                                val idx = dayOpts.indexOfFirst { it.first == staleDays }.coerceAtLeast(0)
                                staleDays = dayOpts[(idx + 1) % dayOpts.size].first
                                selectedForCleanup = emptySet()
                            }
                        )
                        if (staleCandidates.isEmpty()) {
                            OmmeshRowDivider()
                            Text(
                                text = "Подходящих старых узлов нет.",
                                color = c.textMuted,
                                fontSize = 12.5.sp,
                                modifier = Modifier.padding(12.dp)
                            )
                        } else {
                            staleCandidates.take(25).forEach { ct ->
                                val picked = ct.publicKey in selectedForCleanup
                                OmmeshRowDivider()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedForCleanup = if (picked) selectedForCleanup - ct.publicKey else selectedForCleanup + ct.publicKey
                                        }
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = if (picked) "☑" else "☐",
                                        color = if (picked) c.accent else c.textMuted,
                                        fontSize = 15.sp
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = ct.name.ifBlank { ct.publicKey.take(10) },
                                            color = c.text,
                                            fontSize = 13.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (ct.lastAdvert > 0) formatAgo(ct.lastAdvert) else "давно",
                                            color = c.textFaint,
                                            fontSize = 11.5.sp
                                        )
                                    }
                                }
                            }
                            OmmeshRowDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OmmeshButton(
                                    onClick = {
                                        val allKeys = staleCandidates.map { it.publicKey }.toSet()
                                        selectedForCleanup = if (selectedForCleanup.size == allKeys.size) emptySet() else allKeys
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        text = if (selectedForCleanup.size == staleCandidates.size) "Снять все" else "Выбрать все (${staleCandidates.size})",
                                        color = c.text,
                                        fontSize = 12.5.sp
                                    )
                                }
                                OmmeshButton(
                                    onClick = {
                                        val toRemove = selectedForCleanup.toList()
                                        selectedForCleanup = emptySet()
                                        toRemove.forEach { onRemoveContact(it) }
                                    },
                                    variant = OmmeshButtonVariant.DANGER,
                                    enabled = selectedForCleanup.isNotEmpty(),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Удалить (${selectedForCleanup.size})", color = c.danger, fontSize = 12.5.sp)
                                }
                            }
                        }
                    }
                }

                SettingsSubPage.PRIVACY -> {
                    val hasPos = self != null && hasValidPosition(self.lat, self.lon)
                    var latText by remember(self?.lat) { mutableStateOf(if (hasPos) String.format(Locale.US, "%.5f", self!!.lat) else "") }
                    var lonText by remember(self?.lon) { mutableStateOf(if (hasPos) String.format(Locale.US, "%.5f", self!!.lon) else "") }
                    val phoneLoc by PhoneLocationStore.state.collectAsState()
                    val locScope = rememberCoroutineScope()
                    OmmeshGroup(title = "МЕСТОПОЛОЖЕНИЕ") {
                        OmmeshLinkRow(
                            label = "Статус",
                            value = if (hasPos) "Место видно всем" else "Место скрыто",
                            showChevron = false
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Location,
                            label = "Взять с телефона (GPS)",
                            hint = phoneLoc.fix?.let { String.format(Locale.US, "%.5f, %.5f (±%d м)", it.lat, it.lon, it.accuracy.toInt()) }
                                ?: "Обновить координаты радио по GPS телефона",
                            showChevron = false,
                            onClick = {
                                val fix = phoneLoc.fix ?: PhoneLocationStore.seedLastKnown(context)
                                if (fix != null) {
                                    latText = String.format(Locale.US, "%.5f", fix.lat)
                                    lonText = String.format(Locale.US, "%.5f", fix.lon)
                                    onSetPosition(fix.lat, fix.lon)
                                } else {
                                    locScope.launch {
                                        PhoneLocationStore.locateOnce(context).onSuccess { fresh ->
                                            latText = String.format(Locale.US, "%.5f", fresh.lat)
                                            lonText = String.format(Locale.US, "%.5f", fresh.lon)
                                            onSetPosition(fresh.lat, fresh.lon)
                                        }
                                    }
                                }
                            }
                        )
                        OmmeshRowDivider()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OmmeshTextInput(
                                    value = latText,
                                    onValueChange = { latText = it },
                                    placeholder = "Широта (55.000)",
                                    modifier = Modifier.weight(1f)
                                )
                                OmmeshTextInput(
                                    value = lonText,
                                    onValueChange = { lonText = it },
                                    placeholder = "Долгота (73.368)",
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val latV = latText.trim().replace(',', '.').toDoubleOrNull()
                                val lonV = lonText.trim().replace(',', '.').toDoubleOrNull()
                                val validCoords = latV != null && lonV != null && latV in -90.0..90.0 && lonV in -180.0..180.0
                                OmmeshButton(
                                    onClick = { if (validCoords) onSetPosition(latV!!, lonV!!) },
                                    variant = OmmeshButtonVariant.PRIMARY,
                                    enabled = validCoords,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Задать", color = c.accentContrast, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                                if (hasPos) {
                                    OmmeshButton(
                                        onClick = { onSetPosition(0.0, 0.0) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Скрыть (0, 0)", color = c.text, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                }

                SettingsSubPage.ADVANCED -> {
                    var copiedKey by remember { mutableStateOf(false) }
                    if ((dev?.firmwareVerCode ?: 0) >= 14) {
                        OmmeshGroup {
                            OmmeshLinkRow(
                                icon = OmmeshIcons.Terminal,
                                label = "Консоль радио",
                                hint = "Команды прямо этому радио",
                                onClick = { onOpenSubPage(SettingsSubPage.CONSOLE) }
                            )
                        }
                    }
                    OmmeshGroup(title = "УСТРОЙСТВО") {
                        if (dev != null) {
                            OmmeshLinkRow(label = "Железо", value = dev.manufacturer, showChevron = false)
                            OmmeshRowDivider()
                            OmmeshLinkRow(label = "Прошивка", value = dev.firmwareVersion, showChevron = false)
                            OmmeshRowDivider()
                            OmmeshLinkRow(label = "Дата сборки", value = dev.buildDate, showChevron = false)
                        }
                    }
                    if (self != null && self.publicKey.isNotBlank()) {
                        OmmeshGroup(title = "КЛЮЧ РАДИО") {
                            OmmeshLinkRow(
                                icon = OmmeshIcons.Copy,
                                label = if (copiedKey) "Ключ скопирован" else "Скопировать публичный ключ",
                                hint = self.publicKey.take(24) + "…",
                                showChevron = false,
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("pubkey", self.publicKey))
                                    copiedKey = true
                                }
                            )
                            OmmeshRowDivider()
                            OmmeshLinkRow(
                                icon = OmmeshIcons.Share,
                                label = "Поделиться ссылкой контакта",
                                hint = "meshcore://contact?public_key=…",
                                showChevron = false,
                                onClick = {
                                    val uri = "meshcore://contact?public_key=${self.publicKey}&name=${android.net.Uri.encode(self.name)}"
                                    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(android.content.Intent.EXTRA_TEXT, uri)
                                    }
                                    runCatching { context.startActivity(android.content.Intent.createChooser(intent, "Поделиться контактом")) }
                                }
                            )
                        }
                    }
                }

                SettingsSubPage.APPEARANCE -> {
                    val prefs = remember { context.getSharedPreferences("ommesh_prefs", Context.MODE_PRIVATE) }
                    var pressureUnit by rememberSaveable {
                        mutableStateOf(prefs.getString("unit_pressure", "мм рт. ст.") ?: "мм рт. ст.")
                    }
                    var tempUnit by rememberSaveable {
                        mutableStateOf(prefs.getString("unit_temp", "°C") ?: "°C")
                    }
                    val followSystem = appSettings.followSystemTheme
                    val textSteps = remember { listOf(0.85f, 1.0f, 1.15f, 1.30f) }
                    val textStepIdx = appSettings.textScaleIdx.coerceIn(0, 3)
                    val largeEmoji = appSettings.largeEmoji

                    // Group 1: Language & Units (matches AppearancePage in RadioPages.tsx)
                    OmmeshGroup {
                        OmmeshLinkRow(
                            label = "Язык",
                            value = "Русский",
                            showChevron = false,
                            onClick = {}
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "Давление",
                            value = pressureUnit,
                            showChevron = false,
                            onClick = {
                                val next = if (pressureUnit == "мм рт. ст.") "гПа" else "мм рт. ст."
                                pressureUnit = next
                                prefs.edit().putString("unit_pressure", next).apply()
                            }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "Температура",
                            value = tempUnit,
                            showChevron = false,
                            onClick = {
                                val next = if (tempUnit == "°C") "°F" else "°C"
                                tempUnit = next
                                prefs.edit().putString("unit_temp", next).apply()
                            }
                        )
                    }

                    // Group 2: Theme — Follow system + 3x4 bubble-preview swatches (exact themes.css) + Chat background
                    OmmeshGroup(title = "ТЕМА") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable {
                                    onUpdateSettings(appSettings.copy(followSystemTheme = !followSystem))
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Как в системе", color = c.text, fontSize = 14.sp)
                                Text(
                                    "One Light или One Dark, как в системе",
                                    color = c.textFaint,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp
                                )
                            }
                            OmmeshSwitch(
                                checked = followSystem,
                                onCheckedChange = {
                                    onUpdateSettings(appSettings.copy(followSystemTheme = it))
                                }
                            )
                        }
                        OmmeshRowDivider()
                        val sortedThemes = remember {
                            AllOmmeshThemes.sortedBy {
                                val first = it.displayName.firstOrNull()?.code ?: 0
                                val group = if (first in 0x0400..0x04FF) "0_" else "1_"
                                group + it.displayName.lowercase(Locale.forLanguageTag("ru"))
                            }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            sortedThemes.chunked(3).forEach { rowThemes ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    rowThemes.forEach { t ->
                                        val selected = !followSystem && t.id == themeId
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable {
                                                    if (followSystem) {
                                                        onUpdateSettings(appSettings.copy(followSystemTheme = false))
                                                    }
                                                    onSelectTheme(t.id)
                                                },
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            // Exact `.theme-swatch` from themes.css: 48dp tall, 10dp radius,
                                            // two 9dp x 62% mini-bubbles (`--swatch-in` left, `--swatch-out` right),
                                            // 2dp accent outline with 2dp offset when selected.
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .then(
                                                        if (selected) {
                                                            Modifier
                                                                .border(2.dp, c.accent, RoundedCornerShape(12.dp))
                                                                .padding(3.dp)
                                                        } else {
                                                            Modifier.padding(3.dp)
                                                        }
                                                    )
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(48.dp)
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(t.bg)
                                                        .border(1.dp, t.border, RoundedCornerShape(10.dp))
                                                        .padding(horizontal = 10.dp),
                                                    verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxWidth(0.62f)
                                                            .height(9.dp)
                                                            .clip(RoundedCornerShape(5.dp))
                                                            .background(t.bubbleIn)
                                                    )
                                                    Box(
                                                        modifier = Modifier
                                                            .align(Alignment.End)
                                                            .fillMaxWidth(0.62f)
                                                            .height(9.dp)
                                                            .clip(RoundedCornerShape(5.dp))
                                                            .background(t.bubbleOut)
                                                    )
                                                }
                                            }
                                            Text(
                                                text = t.displayName,
                                                color = if (selected) c.text else c.textMuted,
                                                fontSize = 12.sp,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    repeat(3 - rowThemes.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "Фон чата",
                            value = if (chatBackdropEnabled) "Узор" else "Без фона",
                            onClick = { onOpenSubPage(SettingsSubPage.BACKGROUND) }
                        )
                    }

                    // Group 3: Text Size slider + live chat sample + Large Emoji switch (matches RadioPages.tsx:1270-1314)
                    val scale = textSteps[textStepIdx]
                    val pctText = "${(scale * 100).toInt()}%"
                    OmmeshGroup(title = "РАЗМЕР ТЕКСТА") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("A", color = c.textMuted, fontSize = 12.sp)
                            androidx.compose.material3.Slider(
                                value = textStepIdx.toFloat(),
                                onValueChange = { v ->
                                    val idx = v.toInt().coerceIn(0, textSteps.lastIndex)
                                    onUpdateSettings(appSettings.copy(textScaleIdx = idx))
                                },
                                valueRange = 0f..textSteps.lastIndex.toFloat(),
                                steps = textSteps.size - 2,
                                colors = androidx.compose.material3.SliderDefaults.colors(
                                    thumbColor = c.accent,
                                    activeTrackColor = c.accent,
                                    inactiveTrackColor = c.borderStrong
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            Text("A", color = c.textMuted, fontSize = 20.sp)
                            Text(pctText, color = c.textMuted, fontSize = 12.sp)
                        }

                        // Live chat sample preview (`.text-sample`) — automatically scaled by OmmeshTheme density
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(c.bg)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val msgSp = 14.sp
                            val metaSp = 11.sp
                            // Incoming sample message
                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OmmeshAvatar(name = "Ridge", size = 28.dp)
                                Column(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(c.bubbleIn)
                                        .padding(horizontal = 11.dp, vertical = 6.dp)
                                ) {
                                    Text("Ridge", color = c.accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                    Row(
                                        verticalAlignment = Alignment.Bottom,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text("Как слышно с хребта?", color = c.bubbleText, fontSize = msgSp)
                                        Text("18:04", color = c.bubbleTextFaint, fontSize = metaSp)
                                    }
                                }
                            }
                            // Outgoing sample message
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(c.bubbleOut)
                                        .padding(horizontal = 11.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text("Отлично, +8 дБ напрямую", color = c.bubbleText, fontSize = msgSp)
                                    Text("18:05", color = c.bubbleTextFaint, fontSize = metaSp)
                                }
                            }
                            // Emoji sample (jumbo vs bubble)
                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OmmeshAvatar(name = "Ridge", size = 28.dp)
                                if (largeEmoji) {
                                    Column {
                                        Text("Ridge", color = c.accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                        Text("👍", fontSize = (38f * scale).sp)
                                        Text("18:05", color = c.textFaint, fontSize = metaSp)
                                    }
                                } else {
                                    Column(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(c.bubbleIn)
                                            .padding(horizontal = 11.dp, vertical = 6.dp)
                                    ) {
                                        Text("Ridge", color = c.accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                        Row(
                                            verticalAlignment = Alignment.Bottom,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text("👍", fontSize = msgSp)
                                            Text("18:05", color = c.bubbleTextFaint, fontSize = metaSp)
                                        }
                                    }
                                }
                            }
                        }

                        OmmeshRowDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable {
                                    onUpdateSettings(appSettings.copy(largeEmoji = !largeEmoji))
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Крупные эмодзи", color = c.text, fontSize = 14.sp)
                                Text(
                                    "Одно–три эмодзи без текста рисуются крупнее, без пузыря",
                                    color = c.textFaint,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp
                                )
                            }
                            OmmeshSwitch(
                                checked = largeEmoji,
                                onCheckedChange = {
                                    onUpdateSettings(appSettings.copy(largeEmoji = it))
                                }
                            )
                        }
                    }
                }

                SettingsSubPage.BACKGROUND -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .height(170.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(c.bg)
                            .border(1.dp, c.borderStrong, RoundedCornerShape(12.dp))
                    ) {
                        if (chatBackdropEnabled) {
                            TiledChatBackdrop(isDark = c.isDark)
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)
                        ) {
                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OmmeshAvatar(name = "Alice", size = 28.dp)
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(c.bubbleIn)
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text("Как слышно с хребта?", color = c.bubbleText, fontSize = 13.5.sp)
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(c.bubbleOut)
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text("Отлично, +8 дБ напрямую", color = c.bubbleText, fontSize = 13.5.sp)
                                }
                            }
                        }
                    }

                    OmmeshGroup(title = "ФОН ЧАТА") {
                        OmmeshLinkRow(
                            label = "Узор Ommesh",
                            value = if (chatBackdropEnabled) "✓" else null,
                            showChevron = false,
                            onClick = { onToggleChatBackdrop(true) }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "Без фона",
                            value = if (!chatBackdropEnabled) "✓" else null,
                            showChevron = false,
                            onClick = { onToggleChatBackdrop(false) }
                        )
                    }
                }

                SettingsSubPage.CONNECTION -> {
                    OmmeshGroup(title = "АКТИВНОЕ ПОДКЛЮЧЕНИЕ") {
                        OmmeshLinkRow(label = "Транспорт", value = transportLabel ?: "—", showChevron = false)
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "Статус",
                            value = if (snapshot.status == SessionStatus.READY) "Подключено" else snapshot.status.name,
                            showChevron = false
                        )
                    }
                    OmmeshGroup {
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Power,
                            label = "Отключить радио",
                            danger = true,
                            showChevron = false,
                            onClick = onDisconnect
                        )
                    }
                }

                SettingsSubPage.NOTIFICATIONS -> {
                    val prefs = remember { context.getSharedPreferences("ommesh_prefs", Context.MODE_PRIVATE) }
                    val quietUntil = prefs.getLong("quiet_until", 0L)
                    val quietActive = quietUntil > System.currentTimeMillis()
                    val quietLabel = when {
                        !quietActive -> "Выкл"
                        quietUntil >= Long.MAX_VALUE / 2 -> "Вкл"
                        else -> "До " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(quietUntil))
                    }
                    OmmeshGroup(title = "ОПОВЕЩЕНИЯ") {
                        SettingsSwitchRow(
                            title = "Уведомления",
                            hint = "Показывать новые сообщения из сети",
                            checked = appSettings.notificationsEnabled,
                            onCheckedChange = { onUpdateSettings(appSettings.copy(notificationsEnabled = it)) }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.BellOff,
                            label = "Не беспокоить",
                            value = quietLabel,
                            onClick = { onOpenSubPage(SettingsSubPage.QUIET) }
                        )
                        OmmeshRowDivider()
                        SettingsSwitchRow(
                            title = "Звук",
                            checked = appSettings.notifySound,
                            onCheckedChange = { onUpdateSettings(appSettings.copy(notifySound = it)) }
                        )
                        if (appSettings.notifySound) {
                            var soundTone by rememberSaveable {
                                mutableStateOf(prefs.getString("notify_sound_tone", "chirp") ?: "chirp")
                            }
                            val tones = listOf("chirp" to "Чирп", "ack" to "Принято", "hop" to "Хоп", "sonar" to "Сонар")
                            val curToneLabel = tones.find { it.first == soundTone }?.second ?: "Чирп"
                            OmmeshRowDivider()
                            OmmeshLinkRow(
                                icon = OmmeshIcons.Speaker,
                                label = "Мелодия",
                                value = curToneLabel,
                                showChevron = false,
                                onClick = {
                                    val idx = tones.indexOfFirst { it.first == soundTone }.coerceAtLeast(0)
                                    val next = tones[(idx + 1) % tones.size].first
                                    soundTone = next
                                    prefs.edit().putString("notify_sound_tone", next).apply()
                                }
                            )
                        }
                        OmmeshRowDivider()
                        SettingsSwitchRow(
                            title = "Вибрация",
                            checked = appSettings.notifyVibrate,
                            onCheckedChange = { onUpdateSettings(appSettings.copy(notifyVibrate = it)) }
                        )
                    }
                }

                SettingsSubPage.QUIET -> {
                    val prefs = remember { context.getSharedPreferences("ommesh_prefs", Context.MODE_PRIVATE) }
                    var quietUntil by remember { mutableStateOf(prefs.getLong("quiet_until", 0L)) }
                    val now = System.currentTimeMillis()
                    val isForever = quietUntil >= Long.MAX_VALUE / 2
                    val isActive = quietUntil > now
                    fun setQuiet(until: Long) {
                        quietUntil = until
                        prefs.edit().putLong("quiet_until", until).apply()
                    }
                    OmmeshGroup(title = "ВКЛЮЧИТЬ") {
                        OmmeshLinkRow(
                            label = "Выкл",
                            value = if (!isActive) "✓" else null,
                            showChevron = false,
                            onClick = { setQuiet(0L) }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "На 1 час",
                            value = if (isActive && !isForever && (quietUntil - now) <= 3_700_000L) "✓" else null,
                            showChevron = false,
                            onClick = { setQuiet(System.currentTimeMillis() + 3_600_000L) }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "На 8 часов",
                            value = if (isActive && !isForever && (quietUntil - now) > 3_700_000L) "✓" else null,
                            showChevron = false,
                            onClick = { setQuiet(System.currentTimeMillis() + 8 * 3_600_000L) }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "Навсегда",
                            value = if (isForever) "✓" else null,
                            showChevron = false,
                            onClick = { setQuiet(Long.MAX_VALUE) }
                        )
                    }
                }

                SettingsSubPage.MESSAGES -> {
                    val prefs = remember { context.getSharedPreferences("ommesh_prefs", Context.MODE_PRIVATE) }
                    var homoglyphLevel by rememberSaveable {
                        mutableStateOf(
                            prefs.getString("homoglyphs_level", if (appSettings.homoglyphsEnabled) "exact" else "off")
                                ?: if (appSettings.homoglyphsEnabled) "exact" else "off"
                        )
                    }
                    var readCyrillic by rememberSaveable {
                        mutableStateOf(prefs.getBoolean("read_cyrillic", false))
                    }
                    var previewMode by rememberSaveable {
                        mutableStateOf(
                            prefs.getString("preview_mode", if (appSettings.linkPreviewsEnabled) "auto" else "tap")
                                ?: if (appSettings.linkPreviewsEnabled) "auto" else "tap"
                        )
                    }
                    OmmeshGroup(title = "ПОХОЖИЕ БУКВЫ В LORA") {
                        listOf(
                            Triple("off", "Выключено", "Отправлять кириллицу как есть (2 байта на букву)"),
                            Triple("exact", "Обычные", "Менять а, е, о, р, с, х, і на латинские двойники"),
                            Triple("cursive", "Как в рукописном", "Ещё т → m, п → n, и → u, у → y")
                        ).forEachIndexed { idx, (id, lbl, hint) ->
                            if (idx > 0) OmmeshRowDivider()
                            OmmeshLinkRow(
                                label = lbl,
                                hint = hint,
                                value = if (homoglyphLevel == id) "✓" else null,
                                showChevron = false,
                                onClick = {
                                    homoglyphLevel = id
                                    prefs.edit().putString("homoglyphs_level", id).apply()
                                    onUpdateSettings(appSettings.copy(homoglyphsEnabled = id != "off"))
                                }
                            )
                        }
                        OmmeshRowDivider()
                        SettingsSwitchRow(
                            title = "Читать русскими буквами",
                            hint = "Восстанавливать кириллицу во входящих сообщениях",
                            checked = readCyrillic,
                            onCheckedChange = {
                                readCyrillic = it
                                prefs.edit().putBoolean("read_cyrillic", it).apply()
                            }
                        )
                    }
                    OmmeshGroup(title = "ПРЕДПРОСМОТР ССЫЛОК") {
                        listOf(
                            Triple("off", "Выключено", "Не обращаться к preview.ommesh.ru"),
                            Triple("tap", "По нажатию", "Кнопка «Показать превью» под ссылкой"),
                            Triple("auto", "Сразу", "Загружать карточки ссылок автоматически")
                        ).forEachIndexed { idx, (id, lbl, hint) ->
                            if (idx > 0) OmmeshRowDivider()
                            OmmeshLinkRow(
                                label = lbl,
                                hint = hint,
                                value = if (previewMode == id) "✓" else null,
                                showChevron = false,
                                onClick = {
                                    previewMode = id
                                    prefs.edit().putString("preview_mode", id).apply()
                                    onUpdateSettings(appSettings.copy(linkPreviewsEnabled = id == "auto"))
                                }
                            )
                        }
                    }
                }

                SettingsSubPage.ATTACHMENTS -> {
                    remember(context) { AttachmentsEngine.load(context) }
                    val attach by AttachmentsEngine.settings.collectAsState()
                    val ready = AttachmentsEngine.attachmentsReady(attach)
                    val host = AttachmentsEngine.hostOf(attach)
                    OmmeshGroup(
                        note = "Секрет остаётся на этом устройстве: в резервную копию он не входит и на другие устройства не пересылается. Подпись загрузки считается здесь же."
                    ) {
                        SettingsSwitchRow(
                            title = "Фото и файлы",
                            hint = "Кнопка появляется в поле сообщения. В эфир уходит только ссылка, файлы — в вашу корзину.",
                            checked = attach.enabled,
                            onCheckedChange = { on -> AttachmentsEngine.update(context) { it.copy(enabled = on) } }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "Сервер",
                            value = host.ifBlank { null },
                            onClick = { onOpenSubPage(SettingsSubPage.ATTACHMENTS_SERVER) }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "Файлы",
                            value = "до 25 МБ",
                            showChevron = false
                        )
                    }
                    if (attach.enabled && !ready) {
                        Text(
                            text = "Корзина заполнена не до конца: пока нет адреса, бакета, региона, ключа и секрета, отправка остаётся выключенной.",
                            color = c.warning,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                    }
                }

                SettingsSubPage.ATTACHMENTS_SERVER -> {
                    remember(context) { AttachmentsEngine.load(context) }
                    val attach by AttachmentsEngine.settings.collectAsState()
                    val scope = rememberCoroutineScope()
                    var endpoint by remember(attach.endpoint) { mutableStateOf(attach.endpoint) }
                    var bucket by remember(attach.bucket) { mutableStateOf(attach.bucket) }
                    var region by remember(attach.region) { mutableStateOf(attach.region) }
                    var accessKey by remember(attach.accessKey) { mutableStateOf(attach.accessKey) }
                    var secretKey by remember(attach.secretKey) { mutableStateOf(attach.secretKey) }
                    var publicBase by remember(attach.publicBase) { mutableStateOf(attach.publicBase) }
                    var testing by remember { mutableStateOf(false) }
                    var testMsg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

                    val draftSettings = attach.copy(
                        endpoint = endpoint.trim(),
                        bucket = bucket.trim(),
                        region = region.trim(),
                        accessKey = accessKey.trim(),
                        secretKey = secretKey.trim(),
                        publicBase = publicBase.trim()
                    )
                    val fieldsReady = AttachmentsEngine.attachmentsReady(draftSettings.copy(enabled = true))

                    fun saveFields() {
                        AttachmentsEngine.update(context) {
                            it.copy(
                                endpoint = endpoint.trim(),
                                bucket = bucket.trim(),
                                region = region.trim(),
                                accessKey = accessKey.trim(),
                                secretKey = secretKey.trim(),
                                publicBase = publicBase.trim()
                            )
                        }
                    }

                    OmmeshGroup(note = "Любое S3-совместимое хранилище: MinIO, Garage, Cloudflare R2, Selectel.") {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("Адрес", color = c.textMuted, fontSize = 12.sp)
                            OmmeshTextInput(
                                value = endpoint,
                                onValueChange = { endpoint = it; saveFields() },
                                placeholder = "https://s3.example.ru",
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text("Бакет", color = c.textMuted, fontSize = 12.sp)
                            OmmeshTextInput(
                                value = bucket,
                                onValueChange = { bucket = it; saveFields() },
                                placeholder = "my-bucket",
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text("Регион", color = c.textMuted, fontSize = 12.sp)
                            OmmeshTextInput(
                                value = region,
                                onValueChange = { region = it; saveFields() },
                                placeholder = "us-east-1 / auto / ru-1",
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text("Ключ доступа", color = c.textMuted, fontSize = 12.sp)
                            OmmeshTextInput(
                                value = accessKey,
                                onValueChange = { accessKey = it; saveFields() },
                                placeholder = "Access Key ID",
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                "Как логин: по нему сервер узнаёт, кто загружает. Показывать не страшно — без секрета он ничего не даёт.",
                                color = c.textFaint,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp
                            )
                            Text("Секрет", color = c.textMuted, fontSize = 12.sp)
                            OmmeshTextInput(
                                value = secretKey,
                                onValueChange = { secretKey = it; saveFields() },
                                placeholder = "Secret Access Key",
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                "Как пароль: им подписывается каждая загрузка. Сервер показывает его один раз, при создании ключа.",
                                color = c.textFaint,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp
                            )
                            Text("Публичный адрес", color = c.textMuted, fontSize = 12.sp)
                            OmmeshTextInput(
                                value = publicBase,
                                onValueChange = { publicBase = it; saveFields() },
                                placeholder = "https://i.example.ru (необязательно)",
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                "Отсюда строится ссылка. Пусто — берётся адрес и бакет.",
                                color = c.textFaint,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }

                    OmmeshGroup(note = "Это для корзины вроде MinIO за своим прокси. Обычное облако оставьте как есть.") {
                        SettingsSwitchRow(
                            title = "Корзина в пути",
                            hint = "Адрес выглядит как сервер/корзина/файл, а не корзина.сервер/файл.",
                            checked = attach.pathStyle ?: AttachmentsEngine.autoPathStyle(draftSettings),
                            onCheckedChange = { on -> AttachmentsEngine.update(context) { it.copy(pathStyle = on) } }
                        )
                    }

                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OmmeshButton(
                            onClick = {
                                saveFields()
                                testing = true
                                testMsg = null
                                scope.launch {
                                    val result = runCatching { AttachmentsEngine.testBucket(draftSettings) }
                                    testing = false
                                    testMsg = result.fold(
                                        onSuccess = { ms -> "Запись и чтение работают · $ms мс" to false },
                                        onFailure = { err ->
                                            val reason = if (err is AttachException) {
                                                when (err.code) {
                                                    AttachErrorCode.REFUSED -> if (err.status == 403) "сервер не принял ключ или секрет" else "сервер ответил ${err.status}"
                                                    AttachErrorCode.NETWORK -> "нет ответа: адрес, сеть или CORS"
                                                    AttachErrorCode.READ -> "файл записался, но не читается: проверьте публичный адрес"
                                                    else -> "что-то другое"
                                                }
                                            } else "что-то другое"
                                            "Не вышло: $reason" to true
                                        }
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            variant = OmmeshButtonVariant.PRIMARY,
                            enabled = fieldsReady && !testing
                        ) {
                            Text(if (testing) "Проверяю…" else "Проверить")
                        }
                        testMsg?.let { (msg, isErr) ->
                            Text(
                                text = msg,
                                color = if (isErr) c.danger else c.success,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp
                            )
                        }
                        if (fieldsReady) {
                            Text(
                                text = "Ссылка выйдет такой: ${AttachmentsEngine.publicBase(draftSettings)}/p/6f3a91c2.jpg",
                                color = c.textFaint,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                    }
                }

                SettingsSubPage.BACKUP -> {
                    val totalMsgs = snapshot.messages.values.sumOf { it.size }
                    var backupStatus by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

                    val exportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                        contract = androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")
                    ) { uri ->
                        if (uri == null) return@rememberLauncherForActivityResult
                        runCatching {
                            val root = org.json.JSONObject().apply {
                                put("app", "ommesh-native")
                                put("version", BuildConfig.VERSION_NAME)
                                put("exportedAt", System.currentTimeMillis())
                                put("themeId", themeId)
                                put("chatBackdropEnabled", chatBackdropEnabled)
                                put(
                                    "settings",
                                    org.json.JSONObject().apply {
                                        put("notificationsEnabled", appSettings.notificationsEnabled)
                                        put("notifySound", appSettings.notifySound)
                                        put("notifyVibrate", appSettings.notifyVibrate)
                                        put("homoglyphsEnabled", appSettings.homoglyphsEnabled)
                                        put("linkPreviewsEnabled", appSettings.linkPreviewsEnabled)
                                        put("followSystemTheme", appSettings.followSystemTheme)
                                        put("textScaleIdx", appSettings.textScaleIdx)
                                        put("largeEmoji", appSettings.largeEmoji)
                                    }
                                )
                                if (self != null) {
                                    put("nodeName", self.name)
                                    put("publicKey", self.publicKey)
                                }
                                put(
                                    "channels",
                                    org.json.JSONArray().apply {
                                        snapshot.channels.forEach { ch ->
                                            put(
                                                org.json.JSONObject().apply {
                                                    put("index", ch.index)
                                                    put("name", ch.name)
                                                    put("secret", ch.secret)
                                                }
                                            )
                                        }
                                    }
                                )
                                put(
                                    "contacts",
                                    org.json.JSONArray().apply {
                                        snapshot.contacts.forEach { ct ->
                                            put(
                                                org.json.JSONObject().apply {
                                                    put("name", ct.name)
                                                    put("publicKey", ct.publicKey)
                                                    put("type", ct.type)
                                                    put("lat", ct.lat)
                                                    put("lon", ct.lon)
                                                }
                                            )
                                        }
                                    }
                                )
                            }
                            context.contentResolver.openOutputStream(uri)?.use { out ->
                                out.write(root.toString(2).toByteArray(Charsets.UTF_8))
                            } ?: error("Cannot open output stream")
                        }.onSuccess {
                            backupStatus = "Резервная копия сохранена" to false
                        }.onFailure { err ->
                            backupStatus = "Ошибка сохранения: ${err.message}" to true
                        }
                    }

                    val importLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                        contract = androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
                    ) { uri ->
                        if (uri == null) return@rememberLauncherForActivityResult
                        runCatching {
                            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                                ?: error("Cannot read file")
                            val root = org.json.JSONObject(raw)
                            root.optString("themeId", "").ifBlank { null }?.let { onSelectTheme(it) }
                            if (root.has("chatBackdropEnabled")) {
                                onToggleChatBackdrop(root.optBoolean("chatBackdropEnabled", true))
                            }
                            root.optJSONObject("settings")?.let { s ->
                                onUpdateSettings(
                                    appSettings.copy(
                                        notificationsEnabled = s.optBoolean("notificationsEnabled", appSettings.notificationsEnabled),
                                        notifySound = s.optBoolean("notifySound", appSettings.notifySound),
                                        notifyVibrate = s.optBoolean("notifyVibrate", appSettings.notifyVibrate),
                                        homoglyphsEnabled = s.optBoolean("homoglyphsEnabled", appSettings.homoglyphsEnabled),
                                        linkPreviewsEnabled = s.optBoolean("linkPreviewsEnabled", appSettings.linkPreviewsEnabled),
                                        followSystemTheme = s.optBoolean("followSystemTheme", appSettings.followSystemTheme),
                                        textScaleIdx = s.optInt("textScaleIdx", appSettings.textScaleIdx).coerceIn(0, 3),
                                        largeEmoji = s.optBoolean("largeEmoji", appSettings.largeEmoji)
                                    )
                                )
                            }
                            val chCount = root.optJSONArray("channels")?.length() ?: 0
                            val ctCount = root.optJSONArray("contacts")?.length() ?: 0
                            "Настройки восстановлены (в файле: $chCount кан., $ctCount конт.)"
                        }.onSuccess { msg ->
                            backupStatus = msg to false
                        }.onFailure { err ->
                            backupStatus = "Не удалось прочитать файл: ${err.message}" to true
                        }
                    }

                    OmmeshGroup(title = "ЛОКАЛЬНЫЕ ДАННЫЕ") {
                        OmmeshLinkRow(label = "Контакты", value = "${snapshot.contacts.size}", showChevron = false)
                        OmmeshRowDivider()
                        OmmeshLinkRow(label = "Каналы", value = "${snapshot.channels.size}", showChevron = false)
                        OmmeshRowDivider()
                        OmmeshLinkRow(label = "Сообщения в сессии", value = "$totalMsgs", showChevron = false)
                    }
                    OmmeshGroup(title = "РЕЗЕРВНАЯ КОПИЯ") {
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Share,
                            label = "Сохранить копию в JSON",
                            hint = "Настройки, тема, список каналов и контактов (без S3-секрета)",
                            showChevron = false,
                            onClick = {
                                val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                                exportLauncher.launch("ommesh-backup-$stamp.json")
                            }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Refresh,
                            label = "Восстановить из JSON",
                            hint = "Применить сохранённые настройки и оформление из файла",
                            showChevron = false,
                            onClick = { importLauncher.launch(arrayOf("application/json", "text/plain")) }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Copy,
                            label = "Скопировать сводку узла",
                            hint = "Имя, публичный ключ и список каналов",
                            showChevron = false,
                            onClick = {
                                val summary = buildString {
                                    appendLine("Ommesh node: ${self?.name ?: "—"} (${self?.publicKey ?: "—"})")
                                    appendLine("Contacts: ${snapshot.contacts.size}, Channels: ${snapshot.channels.size}")
                                    snapshot.channels.forEach { appendLine("  #${it.index}: ${it.name}") }
                                }
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("ommesh-backup", summary))
                                backupStatus = "Сводка скопирована" to false
                            }
                        )
                    }
                    backupStatus?.let { (msg, isErr) ->
                        Text(
                            text = msg,
                            color = if (isErr) c.danger else c.success,
                            fontSize = 12.5.sp,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                    }
                }

                SettingsSubPage.AIR -> {
                    OmmeshGroup(title = "ПРИЁМ И ПЕРЕДАЧА") {
                        OmmeshLinkRow(
                            label = "Режим",
                            value = if (snapshot.status == SessionStatus.READY) "Слушает эфир" else "Не подключено",
                            showChevron = false
                        )
                        if (self != null) {
                            OmmeshRowDivider()
                            OmmeshLinkRow(
                                label = "Частота",
                                value = String.format(Locale.US, "%.3f МГц · SF%d", self.frequencyKhz / 1000.0, self.spreadingFactor),
                                showChevron = false
                            )
                        }
                    }
                    OmmeshGroup(title = "МАЯК") {
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Radio,
                            label = "Анонсировать рядом (zero-hop)",
                            showChevron = false,
                            onClick = { onSendAdvert(false) }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Waves,
                            label = "Анонсировать на всю сеть (flood)",
                            showChevron = false,
                            onClick = { onSendAdvert(true) }
                        )
                    }
                }

                SettingsSubPage.LOG -> {
                    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                    OmmeshGroup {
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Copy,
                            label = "Скопировать журнал",
                            value = pluralRu(logs.size, "событие", "события", "событий"),
                            showChevron = false,
                            onClick = {
                                val dump = logs.joinToString("\n") { "[${fmt.format(Date(it.timestampMs))}] ${it.line}" }
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("ommesh-log", dump))
                            }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Close,
                            label = "Очистить журнал",
                            danger = true,
                            showChevron = false,
                            onClick = onClearLogs
                        )
                    }
                    OmmeshGroup(title = "СОБЫТИЯ") {
                        if (logs.isEmpty()) {
                            Text(
                                text = "Событий пока нет",
                                color = c.textMuted,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(12.dp)
                            )
                        } else {
                            logs.asReversed().take(80).forEachIndexed { idx, entry ->
                                if (idx > 0) OmmeshRowDivider()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = fmt.format(Date(entry.timestampMs)),
                                        color = c.textFaint,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        text = entry.line,
                                        color = c.text,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }

                SettingsSubPage.POWER -> {
                    var confirmReboot by remember { mutableStateOf(false) }
                    OmmeshGroup(title = "УПРАВЛЕНИЕ") {
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Refresh,
                            label = "Перезагрузить радио",
                            hint = "Отправить команду перезагрузки в подключённое радио",
                            danger = true,
                            showChevron = false,
                            onClick = { confirmReboot = true }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Power,
                            label = "Отключить радио",
                            hint = "Завершить текущее соединение и вернуться к выбору радио",
                            danger = true,
                            showChevron = false,
                            onClick = onDisconnect
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Close,
                            label = "Очистить журнал событий",
                            showChevron = false,
                            onClick = onClearLogs
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Alert,
                            label = "Сбросить настройки приложения",
                            hint = "Тема, фон чата, закреплённые чаты и уведомления",
                            danger = true,
                            showChevron = false,
                            onClick = { confirmReset = true }
                        )
                    }
                    if (confirmReboot) {
                        AlertDialog(
                            onDismissRequest = { confirmReboot = false },
                            containerColor = c.elevated,
                            titleContentColor = c.text,
                            textContentColor = c.textMuted,
                            title = { Text("Перезагрузить радио?", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
                            text = { Text("Связь с радио прервётся на несколько секунд.", fontSize = 13.sp) },
                            confirmButton = {
                                OmmeshButton(
                                    onClick = {
                                        confirmReboot = false
                                        onRebootRadio()
                                    },
                                    variant = OmmeshButtonVariant.DANGER
                                ) {
                                    Text("Перезагрузить", color = c.danger, fontSize = 13.sp)
                                }
                            },
                            dismissButton = {
                                OmmeshButton(onClick = { confirmReboot = false }, variant = OmmeshButtonVariant.GHOST) {
                                    Text("Отмена", color = c.textMuted, fontSize = 13.sp)
                                }
                            }
                        )
                    }
                }

                SettingsSubPage.CONSOLE -> Unit

                SettingsSubPage.ABOUT -> {
                    OmmeshGroup(title = "OMMESH NATIVE") {
                        OmmeshLinkRow(label = "Версия", value = BuildConfig.VERSION_NAME, showChevron = false)
                        OmmeshRowDivider()
                        OmmeshLinkRow(label = "Ядро", value = "Rust meshcore-core (UniFFI)", showChevron = false)
                        OmmeshRowDivider()
                        OmmeshLinkRow(label = "Протокол", value = "MeshCore v1.18", showChevron = false)
                    }
                    OmmeshGroup(title = "ССЫЛКИ") {
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Info,
                            label = "Сайт Ommesh",
                            value = "ommesh.ru",
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://ommesh.ru"))
                                    )
                                }
                            }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Alert,
                            label = "Сообщить о проблеме",
                            value = "GitHub",
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/cm4ker/meshnet/issues"))
                                    )
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = c.elevated,
            titleContentColor = c.text,
            textContentColor = c.textMuted,
            title = { Text("Сбросить настройки?", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    text = "Тема, фон чата, закреплённые чаты и настройки уведомлений вернутся к значениям по умолчанию.",
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                OmmeshButton(
                    onClick = {
                        confirmReset = false
                        onResetAppSettings()
                    },
                    variant = OmmeshButtonVariant.DANGER
                ) {
                    Text("Сбросить", color = c.danger, fontSize = 13.sp)
                }
            },
            dismissButton = {
                OmmeshButton(onClick = { confirmReset = false }, variant = OmmeshButtonVariant.GHOST) {
                    Text("Отмена", color = c.textMuted, fontSize = 13.sp)
                }
            }
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    hint: String? = null
) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = c.text, fontSize = 14.sp)
            if (!hint.isNullOrBlank()) {
                Text(hint, color = c.textFaint, fontSize = 12.sp, lineHeight = 16.sp)
            }
        }
        OmmeshSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
