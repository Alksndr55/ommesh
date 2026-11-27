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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
    val linkPreviewsEnabled: Boolean = false
)

private enum class SettingsSubPage(val title: String) {
    NAME("Имя"),
    FREQUENCY("Частота и мощность"),
    READINGS("Показания"),
    CONTACTS("Контакты"),
    PRIVACY("Приватность"),
    ADVANCED("Дополнительно"),
    NOTIFICATIONS("Уведомления"),
    MESSAGES("Сообщения и маршруты"),
    ATTACHMENTS("Вложения"),
    BACKUP("Копия и перенос"),
    APPEARANCE("Оформление"),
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
    onDisconnect: () -> Unit
) {
    val c = LocalOmmeshColors.current
    var subPage by rememberSaveable { mutableStateOf<SettingsSubPage?>(null) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var advertSheetOpen by remember { mutableStateOf(false) }

    val openPage = subPage
    if (openPage != null) {
        BackHandler { subPage = null }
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
            onDisconnect = onDisconnect,
            onBack = { subPage = null }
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
            val mhz = String.format(Locale.US, "%.3f", self.frequencyKhz / 1000.0)
            "$mhz · ${self.txPower} дБм"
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
            if (appSettings.linkPreviewsEnabled) "preview.ommesh.ru" else "Выкл.",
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
                OmmeshIconButton(onClick = { subPage = SettingsSubPage.LOG }) {
                    OmmeshIcon(OmmeshIcons.Terminal, tint = c.textMuted, size = 18.dp)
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
                        .padding(start = 12.dp, end = 12.dp, top = 8.dp)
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
    onDisconnect: () -> Unit,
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
                    OmmeshGroup(title = "ИМЯ УЗЛА") {
                        OmmeshLinkRow(label = "Имя", value = self?.name ?: "—", showChevron = false)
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
                    OmmeshGroup(title = "ПАРАМЕТРЫ LORA") {
                        if (self != null) {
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
                            OmmeshRowDivider()
                            OmmeshLinkRow(label = "Мощность передатчика", value = "${self.txPower} дБм (макс. ${self.maxTxPower})", showChevron = false)
                        }
                    }
                }

                SettingsSubPage.READINGS -> {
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
                                    Text(
                                        text = "${batt.percent}% (${String.format(Locale.US, "%.2f В", batt.batteryMv / 1000.0)})",
                                        color = if (batt.percent <= 20) c.warning else c.success,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { batt.percent / 100f },
                                    color = if (batt.percent <= 20) c.warning else c.success,
                                    trackColor = c.chrome,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                )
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
                }

                SettingsSubPage.CONTACTS -> {
                    OmmeshGroup(title = "КОНТАКТЫ В РАДИО") {
                        OmmeshLinkRow(
                            label = "Занято",
                            value = if (dev != null) "${snapshot.contacts.size} из ${dev.maxContacts}" else "${snapshot.contacts.size}",
                            showChevron = false
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "Каналы",
                            value = if (dev != null) "${snapshot.channels.size} из ${dev.maxChannels}" else "${snapshot.channels.size}",
                            showChevron = false
                        )
                    }
                }

                SettingsSubPage.PRIVACY -> {
                    OmmeshGroup(title = "МЕСТОПОЛОЖЕНИЕ") {
                        val hasPos = self != null && hasValidPosition(self.lat, self.lon)
                        OmmeshLinkRow(
                            label = "Статус",
                            value = if (hasPos) "Место видно всем" else "Место скрыто",
                            showChevron = false
                        )
                        if (hasPos) {
                            OmmeshRowDivider()
                            OmmeshLinkRow(
                                label = "Координаты",
                                value = String.format(Locale.US, "%.4f, %.4f", self!!.lat, self.lon),
                                showChevron = false
                            )
                        }
                    }
                }

                SettingsSubPage.ADVANCED -> {
                    OmmeshGroup(title = "УСТРОЙСТВО") {
                        if (dev != null) {
                            OmmeshLinkRow(label = "Железо", value = dev.manufacturer, showChevron = false)
                            OmmeshRowDivider()
                            OmmeshLinkRow(label = "Прошивка", value = dev.firmwareVersion, showChevron = false)
                            OmmeshRowDivider()
                            OmmeshLinkRow(label = "Дата сборки", value = dev.buildDate, showChevron = false)
                        }
                    }
                }

                SettingsSubPage.APPEARANCE -> {
                    OmmeshGroup(title = "ФОН ЧАТА") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { onToggleChatBackdrop(!chatBackdropEnabled) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text("Узор на фоне чата", color = c.text, fontSize = 14.sp)
                                Text("Doodles (как в Ommesh)", color = c.textFaint, fontSize = 12.sp)
                            }
                            OmmeshSwitch(
                                checked = chatBackdropEnabled,
                                onCheckedChange = onToggleChatBackdrop
                            )
                        }
                    }

                    OmmeshGroup(title = "ТЕМА") {
                        AllOmmeshThemes.forEachIndexed { idx, t ->
                            if (idx > 0) OmmeshRowDivider()
                            val selected = t.id == themeId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable { onSelectTheme(t.id) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                // Live color swatch (bg + accent dot)
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(t.bg)
                                        .border(1.5.dp, t.borderStrong, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(11.dp)
                                            .clip(CircleShape)
                                            .background(t.accent)
                                    )
                                }
                                Text(
                                    text = t.displayName,
                                    color = if (selected) c.accent else c.text,
                                    fontSize = 14.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f)
                                )
                                if (selected) {
                                    OmmeshIcon(OmmeshIcons.Check, tint = c.accent, size = 16.dp)
                                }
                            }
                        }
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
                    OmmeshGroup(title = "ОПОВЕЩЕНИЯ") {
                        SettingsSwitchRow(
                            title = "Уведомления",
                            hint = "Показывать новые сообщения из сети",
                            checked = appSettings.notificationsEnabled,
                            onCheckedChange = { onUpdateSettings(appSettings.copy(notificationsEnabled = it)) }
                        )
                        OmmeshRowDivider()
                        SettingsSwitchRow(
                            title = "Звук",
                            checked = appSettings.notifySound,
                            onCheckedChange = { onUpdateSettings(appSettings.copy(notifySound = it)) }
                        )
                        OmmeshRowDivider()
                        SettingsSwitchRow(
                            title = "Вибрация",
                            checked = appSettings.notifyVibrate,
                            onCheckedChange = { onUpdateSettings(appSettings.copy(notifyVibrate = it)) }
                        )
                    }
                }

                SettingsSubPage.MESSAGES -> {
                    OmmeshGroup(title = "ПЕРЕДАЧА ПО LORA") {
                        SettingsSwitchRow(
                            title = "Похожие буквы",
                            hint = "Заменять кириллические буквы на латинские двойники для экономии байт в LoRa-пакете",
                            checked = appSettings.homoglyphsEnabled,
                            onCheckedChange = { onUpdateSettings(appSettings.copy(homoglyphsEnabled = it)) }
                        )
                    }
                }

                SettingsSubPage.ATTACHMENTS -> {
                    OmmeshGroup(title = "ПРЕДПРОСМОТР ССЫЛОК") {
                        SettingsSwitchRow(
                            title = "Превью через preview.ommesh.ru",
                            hint = "Показывать карточки ссылок в переписке",
                            checked = appSettings.linkPreviewsEnabled,
                            onCheckedChange = { onUpdateSettings(appSettings.copy(linkPreviewsEnabled = it)) }
                        )
                    }
                }

                SettingsSubPage.BACKUP -> {
                    val totalMsgs = snapshot.messages.values.sumOf { it.size }
                    OmmeshGroup(title = "ЛОКАЛЬНЫЕ ДАННЫЕ") {
                        OmmeshLinkRow(label = "Контакты", value = "${snapshot.contacts.size}", showChevron = false)
                        OmmeshRowDivider()
                        OmmeshLinkRow(label = "Каналы", value = "${snapshot.channels.size}", showChevron = false)
                        OmmeshRowDivider()
                        OmmeshLinkRow(label = "Сообщения в сессии", value = "$totalMsgs", showChevron = false)
                    }
                    OmmeshGroup {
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
                            }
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
                    OmmeshGroup(title = "УПРАВЛЕНИЕ") {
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
                }

                SettingsSubPage.ABOUT -> {
                    OmmeshGroup(title = "OMMESH NATIVE") {
                        OmmeshLinkRow(label = "Версия", value = BuildConfig.VERSION_NAME, showChevron = false)
                        OmmeshRowDivider()
                        OmmeshLinkRow(label = "Ядро", value = "Rust meshcore-core (UniFFI)", showChevron = false)
                        OmmeshRowDivider()
                        OmmeshLinkRow(label = "Протокол", value = "MeshCore v1.18", showChevron = false)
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
