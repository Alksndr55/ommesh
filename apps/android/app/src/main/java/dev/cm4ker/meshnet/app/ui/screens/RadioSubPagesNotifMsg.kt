package dev.cm4ker.meshnet.app.ui.screens

import android.os.Build
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import dev.cm4ker.meshnet.app.attachments.AttachErrorCode
import dev.cm4ker.meshnet.app.attachments.AttachException
import dev.cm4ker.meshnet.app.attachments.AttachmentsEngine
import dev.cm4ker.meshnet.app.attachments.AttachmentsSettings
import dev.cm4ker.meshnet.app.miniapps.MiniAppsStore
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.routing.ROUTE_LIMIT_OPTIONS
import dev.cm4ker.meshnet.app.routing.limitLabelRu
import dev.cm4ker.meshnet.app.service.MessageNotifier
import dev.cm4ker.meshnet.app.session.AppSettingsStore
import dev.cm4ker.meshnet.app.session.OmmeshAppPrefs
import dev.cm4ker.meshnet.app.session.OmmeshController
import dev.cm4ker.meshnet.app.text.LocalOmmeshLang
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.text.i18n
import dev.cm4ker.meshnet.app.text.tr
import dev.cm4ker.meshnet.app.ui.components.OmmeshActionRow
import dev.cm4ker.meshnet.app.ui.components.OmmeshAvatar
import dev.cm4ker.meshnet.app.ui.components.OmmeshButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonSize
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonVariant
import dev.cm4ker.meshnet.app.ui.components.OmmeshChoiceRow
import dev.cm4ker.meshnet.app.ui.components.OmmeshField
import dev.cm4ker.meshnet.app.ui.components.OmmeshGroup
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIconButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcons
import dev.cm4ker.meshnet.app.ui.components.OmmeshInfoRow
import dev.cm4ker.meshnet.app.ui.components.OmmeshLinkRow
import dev.cm4ker.meshnet.app.ui.components.OmmeshRowDivider
import dev.cm4ker.meshnet.app.ui.components.OmmeshSelectOption
import dev.cm4ker.meshnet.app.ui.components.OmmeshSelectRow
import dev.cm4ker.meshnet.app.ui.components.OmmeshStepperRow
import dev.cm4ker.meshnet.app.ui.components.OmmeshSwitchRow
import dev.cm4ker.meshnet.app.ui.components.OmmeshTextInput
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

// =========================================================================
// 1. NOTIFICATIONS SUBPAGE
// =========================================================================

@Composable
internal fun NotificationsSubPage(
    snapshot: SessionSnapshot,
    appSettings: AppSettings,
    onUpdateSettings: (AppSettings) -> Unit,
    onOpenQuiet: () -> Unit,
    onOpenSound: () -> Unit,
    onShowToast: (String) -> Unit
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val context = LocalContext.current
    val prefs by AppSettingsStore.prefs.collectAsState()
    val miniAppsState by MiniAppsStore.state.collectAsState()
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        MiniAppsStore.ensureLoaded(context)
        while (true) {
            delay(30_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val androidChannels = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    val owner = LocalLifecycleOwner.current
    var channelRevision by remember { mutableLongStateOf(0L) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) channelRevision++
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val channelSettings = remember(context, channelRevision, nowMs, prefs) {
        MessageNotifier.channelVibrations(context)
    }
    val systemBlocked = remember(context, channelRevision, nowMs) {
        !NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    if (systemBlocked) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .clip(c.shape(10.dp))
                .background(c.warningSubtle)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = i18n("radio.notifications.blocked"),
                color = c.text,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        }
    }

    // Quiet (Do Not Disturb) entry — concise status matching Web QuietRow
    val quietEnds = prefs.quietEndsAt(nowMs)
    val quietValue = when {
        quietEnds == null -> i18n("radio.quiet.off")
        quietEnds >= OmmeshAppPrefs.QUIET_FOREVER -> i18n("common.on")
        else -> i18n("radio.quiet.untilTime", "time" to formatTimeHHmm(quietEnds))
    }
    OmmeshGroup {
        Box(modifier = Modifier.settingFlashTarget("quiet")) {
            OmmeshLinkRow(
                icon = OmmeshIcons.Moon,
                label = i18n("radio.titles.quiet"),
                value = quietValue,
                onClick = onOpenQuiet
            )
        }
    }

    // Messages group: Direct + Channels & rooms
    val selfName = snapshot.selfInfo?.name?.takeIf { it.isNotBlank() }
        ?: i18n("radio.notifications.yourName")
    val chatsHint = when (prefs.channelsLevel) {
        OmmeshAppPrefs.LEVEL_ALL -> i18n("radio.notifications.chatsAll")
        OmmeshAppPrefs.LEVEL_MENTIONS -> i18n("radio.notifications.chatsMentions", "name" to selfName)
        else -> i18n("radio.notifications.quiet")
    }

    OmmeshGroup(title = i18n("radio.notifications.messages")) {
        Box(modifier = Modifier.settingFlashTarget("notifications.direct")) {
            OmmeshSwitchRow(
                label = i18n("radio.notifications.direct"),
                hint = i18n("radio.notifications.directHint"),
                checked = prefs.directEnabled,
                onCheckedChange = { on ->
                    val updated = AppSettingsStore.update {
                        it.copy(
                            directEnabled = on,
                            notificationsEnabled = on || it.channelsLevel != OmmeshAppPrefs.LEVEL_OFF || it.nodesLevel != OmmeshAppPrefs.NODE_LEVEL_OFF
                        )
                    }
                    onUpdateSettings(appSettings.copy(notificationsEnabled = updated.notificationsEnabled))
                }
            )
        }
        OmmeshRowDivider()
        val channelLevelOptions = remember(lang) {
            listOf(
                OmmeshSelectOption(OmmeshAppPrefs.LEVEL_ALL, OmmeshI18n.t("radio.notifications.all", lang = lang)),
                OmmeshSelectOption(OmmeshAppPrefs.LEVEL_MENTIONS, OmmeshI18n.t("radio.notifications.mentions", lang = lang)),
                OmmeshSelectOption(OmmeshAppPrefs.LEVEL_OFF, OmmeshI18n.t("common.off", lang = lang))
            )
        }
        Box(modifier = Modifier.settingFlashTarget("notifications.chats")) {
            OmmeshSelectRow(
                label = i18n("radio.notifications.chats"),
                hint = chatsHint,
                value = prefs.channelsLevel,
                options = channelLevelOptions,
                onSelect = { lvl ->
                    val updated = AppSettingsStore.update {
                        it.copy(
                            channelsLevel = lvl,
                            notificationsEnabled = it.directEnabled || lvl != OmmeshAppPrefs.LEVEL_OFF || it.nodesLevel != OmmeshAppPrefs.NODE_LEVEL_OFF
                        )
                    }
                    onUpdateSettings(appSettings.copy(notificationsEnabled = updated.notificationsEnabled))
                }
            )
        }
    }

    // Mesh group: New nodes
    val nodesHint = when (prefs.nodesLevel) {
        OmmeshAppPrefs.NODE_LEVEL_PEOPLE -> i18n("radio.notifications.nodesPeople")
        OmmeshAppPrefs.NODE_LEVEL_ALL -> i18n("radio.notifications.nodesAll")
        else -> i18n("radio.notifications.quiet")
    }
    val nodeLevelOptions = remember(lang) {
        listOf(
            OmmeshSelectOption(OmmeshAppPrefs.NODE_LEVEL_PEOPLE, OmmeshI18n.t("radio.notifications.people", lang = lang)),
            OmmeshSelectOption(OmmeshAppPrefs.NODE_LEVEL_ALL, OmmeshI18n.t("radio.notifications.all", lang = lang)),
            OmmeshSelectOption(OmmeshAppPrefs.NODE_LEVEL_OFF, OmmeshI18n.t("common.off", lang = lang))
        )
    }
    OmmeshGroup(title = i18n("radio.notifications.mesh")) {
        Box(modifier = Modifier.settingFlashTarget("notifications.nodes")) {
            OmmeshSelectRow(
                label = i18n("radio.notifications.nodes"),
                hint = nodesHint,
                value = prefs.nodesLevel,
                options = nodeLevelOptions,
                onSelect = { lvl ->
                    AppSettingsStore.update { it.copy(nodesLevel = lvl) }
                }
            )
        }
    }

    // Mini-apps group (global + per-installed app)
    val notifApps = remember(miniAppsState.installed) {
        miniAppsState.installed.values
            .filter { "notifications" in it.permissions }
            .sortedBy { it.name.lowercase(Locale.ROOT) }
    }
    val appLevelOptions = remember(lang) {
        listOf(
            OmmeshSelectOption(OmmeshAppPrefs.APP_LEVEL_INHERIT, OmmeshI18n.t("radio.notifications.appLevelInherit", lang = lang)),
            OmmeshSelectOption(OmmeshAppPrefs.APP_LEVEL_ALL, OmmeshI18n.t("radio.notifications.appLevelAll", lang = lang)),
            OmmeshSelectOption(OmmeshAppPrefs.APP_LEVEL_SILENT, OmmeshI18n.t("radio.notifications.appLevelSilent", lang = lang)),
            OmmeshSelectOption(OmmeshAppPrefs.APP_LEVEL_OFF, OmmeshI18n.t("radio.notifications.appLevelOff", lang = lang))
        )
    }
    OmmeshGroup(title = i18n("radio.notifications.appsGroup")) {
        Box(modifier = Modifier.settingFlashTarget("notifications.apps")) {
            OmmeshSwitchRow(
                label = i18n("radio.notifications.apps"),
                hint = i18n("radio.notifications.appsHint"),
                checked = prefs.appsEnabled,
                onCheckedChange = { on ->
                    AppSettingsStore.update { it.copy(appsEnabled = on) }
                }
            )
        }
        if (notifApps.isNotEmpty()) {
            notifApps.forEach { app ->
                OmmeshRowDivider()
                val cur = prefs.perAppNoticeLevel[app.id] ?: OmmeshAppPrefs.APP_LEVEL_INHERIT
                OmmeshSelectRow(
                    label = app.name,
                    value = cur,
                    options = appLevelOptions,
                    onSelect = { lvl -> AppSettingsStore.setPerAppNoticeLevel(app.id, lvl) }
                )
            }
        }
    }

    // Pop-ups group: Sound, Vibration & System settings (matches Web RadioPages.tsx:910-927)
    OmmeshGroup(
        title = i18n("radio.notifications.popups"),
        note = i18n("radio.notifications.popupsNote")
    ) {
        OmmeshLinkRow(
            label = i18n("radio.titles.sound"),
            value = soundSummaryText(prefs, lang),
            onClick = onOpenSound
        )
        OmmeshRowDivider()
        OmmeshSwitchRow(
            label = if (androidChannels) tr("Вибрация для новых каналов", "Vibration for new channels")
                else tr("Вибрация", "Vibration"),
            hint = if (androidChannels) tr("Для существующих каналов выберите канал ниже.",
                "Select an existing channel below to change its Android setting.") else null,
            checked = prefs.notifyVibrate,
            onCheckedChange = { on ->
                AppSettingsStore.update { it.copy(notifyVibrate = on) }
                onUpdateSettings(appSettings.copy(notifyVibrate = on))
            }
        )
        for (channel in channelSettings) {
            OmmeshRowDivider()
            OmmeshLinkRow(label = channel.name,
                value = when {
                    systemBlocked || channel.blocked -> tr("Уведомления отключены", "Notifications off")
                    channel.vibration -> tr("Вибрация включена", "Vibration on")
                    else -> tr("Без вибрации", "Vibration off")
                },
                onClick = {
                    if (!MessageNotifier.openChannelSettings(context, channel.id))
                        onShowToast(OmmeshI18n.t("radio.notifications.settingsFailed"))
                })
        }
        OmmeshRowDivider()
        Box(modifier = Modifier.settingFlashTarget("notifications.system")) {
            OmmeshLinkRow(
                label = i18n("radio.notifications.systemSettings"),
                hint = i18n("radio.notifications.settingsPhoneHint"),
                onClick = {
                    val ok = MessageNotifier.openSystemNotificationSettings(context)
                    if (!ok) onShowToast(OmmeshI18n.t("radio.notifications.settingsFailed"))
                }
            )
        }
    }
}

// =========================================================================
// 2. QUIET (DO NOT DISTURB) SUBPAGE
// =========================================================================

@Composable
internal fun QuietSubPage(
    snapshot: SessionSnapshot
) {
    val c = LocalOmmeshColors.current
    val prefs by AppSettingsStore.prefs.collectAsState()
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val endsAt = prefs.quietEndsAt(nowMs)
    val isQuietNow = endsAt != null
    val isForever = endsAt != null && endsAt >= OmmeshAppPrefs.QUIET_FOREVER
    val morningMs = prefs.morningAt(nowMs)
    val selfName = snapshot.selfInfo?.name?.takeIf { it.isNotBlank() }
        ?: i18n("radio.notifications.yourName")

    // Active DND banner (matches Web QuietPage.tsx:65-74, with clean +1h extend row)
    if (isQuietNow) {
        val statusLabel = if (isForever) {
            i18n("radio.quiet.statusAlways")
        } else {
            i18n("radio.quiet.statusUntil", "time" to formatTimeHHmm(endsAt!!))
        }
        OmmeshGroup {
            OmmeshInfoRow(
                icon = OmmeshIcons.Moon,
                label = statusLabel,
                trailing = {
                    OmmeshButton(
                        size = OmmeshButtonSize.SM,
                        onClick = { AppSettingsStore.setQuietOff(nowMs) }
                    ) {
                        OmmeshIcon(OmmeshIcons.Bell, tint = c.text, size = 14.dp)
                        Text(i18n("radio.quiet.turnOff"), maxLines = 1)
                    }
                }
            )
            if (!isForever) {
                OmmeshRowDivider()
                OmmeshActionRow(
                    label = i18n("radio.quiet.more"),
                    onClick = { AppSettingsStore.extendQuietOneHour(nowMs) }
                )
            }
        }
    }

    // Manual quiet options
    val manualMode = prefs.quietManualMode
    val manualActive = prefs.quietManualUntil == OmmeshAppPrefs.QUIET_MANUAL_FOREVER ||
        prefs.quietManualUntil > nowMs
    val is8h = manualActive &&
        manualMode == OmmeshAppPrefs.QUIET_HAND_HOUR &&
        (prefs.quietManualUntil - nowMs) > 2L * OmmeshAppPrefs.HOUR_MS
    val is1h = manualActive && manualMode == OmmeshAppPrefs.QUIET_HAND_HOUR && !is8h
    val isMorning = manualActive && manualMode == OmmeshAppPrefs.QUIET_HAND_MORNING

    OmmeshGroup(title = i18n("radio.quiet.turnOn")) {
        OmmeshChoiceRow(
            label = if (prefs.quietNightEnabled) i18n("radio.quiet.onlyNights") else i18n("radio.quiet.off"),
            checked = !manualActive,
            onSelect = { AppSettingsStore.setQuietOff(nowMs) }
        )
        OmmeshRowDivider()
        OmmeshChoiceRow(
            label = i18n("radio.quiet.hour"),
            hint = if (is1h) i18n("radio.quiet.untilTime", "time" to formatTimeHHmm(prefs.quietManualUntil)) else null,
            checked = is1h,
            onSelect = { AppSettingsStore.setQuietForHour(nowMs) }
        )
        OmmeshRowDivider()
        OmmeshChoiceRow(
            label = i18n("chats.row.muteHours"),
            hint = if (is8h) i18n("radio.quiet.untilTime", "time" to formatTimeHHmm(prefs.quietManualUntil)) else null,
            checked = is8h,
            onSelect = { AppSettingsStore.setQuietManualUntil(nowMs + 8L * OmmeshAppPrefs.HOUR_MS) }
        )
        OmmeshRowDivider()
        OmmeshChoiceRow(
            label = i18n("radio.quiet.morning"),
            value = formatTimeHHmm(if (isMorning) prefs.quietManualUntil else morningMs),
            checked = isMorning,
            onSelect = { AppSettingsStore.setQuietUntilMorning(nowMs) }
        )
        OmmeshRowDivider()
        OmmeshChoiceRow(
            label = i18n("radio.quiet.forever"),
            checked = isForever,
            onSelect = { AppSettingsStore.setQuietForever() }
        )
    }

    // Nightly schedule — uniform OmmeshSelectRow for From, To, and Days
    val halfHourOptions = remember {
        (0 until 48).map { slot ->
            val mins = slot * 30
            OmmeshSelectOption(mins, formatClockMinutes(mins))
        }
    }
    OmmeshGroup(title = i18n("radio.quiet.schedule")) {
        Box(modifier = Modifier.settingFlashTarget("quiet.nightly")) {
            OmmeshSwitchRow(
                label = i18n("radio.quiet.nightly"),
                hint = i18n(
                    "radio.quiet.nightlyHint",
                    "from" to formatClockMinutes(prefs.quietNightFromMin),
                    "to" to formatClockMinutes(prefs.quietNightToMin)
                ),
                checked = prefs.quietNightEnabled,
                onCheckedChange = { on -> AppSettingsStore.setQuietNightSchedule(enabled = on) }
            )
        }
        if (prefs.quietNightEnabled) {
            OmmeshRowDivider()
            Box(modifier = Modifier.settingFlashTarget("quiet.from")) {
                OmmeshSelectRow(
                    label = i18n("radio.quiet.from"),
                    value = prefs.quietNightFromMin,
                    options = halfHourOptions,
                    onSelect = { mins -> AppSettingsStore.setQuietNightSchedule(fromMin = mins) }
                )
            }
            OmmeshRowDivider()
            Box(modifier = Modifier.settingFlashTarget("quiet.to")) {
                OmmeshSelectRow(
                    label = i18n("radio.quiet.to"),
                    value = prefs.quietNightToMin,
                    options = halfHourOptions,
                    onSelect = { mins -> AppSettingsStore.setQuietNightSchedule(toMin = mins) }
                )
            }
            OmmeshRowDivider()
            val quietLang = LocalOmmeshLang.current
            val quietDayOptions = remember(quietLang) {
                listOf(
                    OmmeshSelectOption(OmmeshAppPrefs.QUIET_DAYS_ALL, OmmeshI18n.t("radio.quiet.everyDay", lang = quietLang)),
                    OmmeshSelectOption(OmmeshAppPrefs.QUIET_DAYS_WEEKDAYS, OmmeshI18n.t("radio.quiet.weekdays", lang = quietLang)),
                    OmmeshSelectOption(OmmeshAppPrefs.QUIET_DAYS_WEEKENDS, OmmeshI18n.t("radio.quiet.weekends", lang = quietLang))
                )
            }
            Box(modifier = Modifier.settingFlashTarget("quiet.days")) {
                OmmeshSelectRow(
                    label = i18n("radio.quiet.days"),
                    value = prefs.quietNightDays,
                    options = quietDayOptions,
                    onSelect = { id -> AppSettingsStore.setQuietNightSchedule(days = id) }
                )
            }
        }
    }

    // Allow through DND (with quiet note here, matching Web QuietPage.tsx:103)
    OmmeshGroup(
        title = i18n("radio.quiet.through"),
        note = i18n("radio.quiet.note")
    ) {
        Box(modifier = Modifier.settingFlashTarget("quiet.favourites")) {
            OmmeshSwitchRow(
                label = i18n("radio.quiet.favourites"),
                hint = i18n("radio.quiet.favouritesHint"),
                checked = prefs.quietAllowFavourites,
                onCheckedChange = { on -> AppSettingsStore.setQuietBypass(allowFavourites = on) }
            )
        }
        OmmeshRowDivider()
        Box(modifier = Modifier.settingFlashTarget("quiet.mentions")) {
            OmmeshSwitchRow(
                label = i18n("radio.quiet.mentions"),
                hint = i18n("radio.quiet.mentionsHint", "name" to selfName),
                checked = prefs.quietAllowMentions,
                onCheckedChange = { on -> AppSettingsStore.setQuietBypass(allowMentions = on) }
            )
        }
    }
}

// =========================================================================
// 3. SOUND & PER-KIND SOUND SUBPAGES
// =========================================================================

@Composable
internal fun SoundSubPage(
    snapshot: SessionSnapshot,
    onOpenKind: (SettingsSubPage) -> Unit
) {
    val lang = LocalOmmeshLang.current
    val context = LocalContext.current
    val prefs by AppSettingsStore.prefs.collectAsState()

    DisposableEffect(Unit) {
        onDispose { MessageNotifier.stopPreview() }
    }

    OmmeshGroup(note = i18n("radio.sound.android")) {
        OmmeshLinkRow(
            label = i18n("radio.notifications.direct"),
            value = signalName(prefs.soundDirect, lang),
            onClick = { onOpenKind(SettingsSubPage.SOUND_DIRECT) }
        )
        OmmeshRowDivider()
        OmmeshLinkRow(
            label = i18n("radio.notifications.chats"),
            value = signalName(prefs.soundChats, lang),
            onClick = { onOpenKind(SettingsSubPage.SOUND_CHATS) }
        )
        OmmeshRowDivider()
        OmmeshLinkRow(
            label = i18n("radio.notifications.nodes"),
            value = signalName(prefs.soundNodes, lang),
            onClick = { onOpenKind(SettingsSubPage.SOUND_NODES) }
        )
        OmmeshRowDivider()
        OmmeshLinkRow(
            label = i18n("radio.notifications.apps"),
            value = signalName(prefs.soundApps, lang),
            onClick = { onOpenKind(SettingsSubPage.SOUND_APPS) }
        )
    }

    // Chats with their own sound overrides — uniform OmmeshSelectRow matching Web ChatSoundRow
    val soundRadioKey = snapshot.selfInfo?.publicKey
    val radioSounds = remember(prefs.perChatSound, soundRadioKey) {
        prefs.perChatSoundsForRadio(soundRadioKey)
    }
    if (radioSounds.isNotEmpty()) {
        val entries = remember(radioSounds, snapshot.channels, snapshot.contacts, lang) {
            radioSounds.entries.map { (convId, soundId) ->
                val title = resolveConvLabel(snapshot, convId, lang)
                Triple(convId, title, soundId)
            }.sortedBy { it.second.lowercase(Locale.ROOT) }
        }
        OmmeshGroup(title = i18n("radio.sound.chats")) {
            entries.forEachIndexed { idx, (convId, title, soundId) ->
                if (idx > 0) OmmeshRowDivider()
                val isDirect = convId.startsWith("c:") && snapshot.contacts.find {
                    it.publicKey.equals(convId.removePrefix("c:"), ignoreCase = true)
                }?.type != 3
                val defaultSound = if (isDirect) prefs.soundDirect else prefs.soundChats
                val options = remember(defaultSound, lang) {
                    listOf(
                        OmmeshSelectOption<String?>(
                            value = null,
                            label = OmmeshI18n.t("chats.notices.soundDefault", "sound" to signalName(defaultSound, lang), lang = lang)
                        )
                    ) + OmmeshAppPrefs.VALID_SIGNALS.map { sig ->
                        OmmeshSelectOption<String?>(
                            value = sig,
                            label = signalName(sig, lang),
                            hint = signalHint(sig, lang)
                        )
                    }
                }
                OmmeshSelectRow(
                    label = title,
                    value = soundId,
                    options = options,
                    onSelect = { picked ->
                        val previewSig = picked ?: defaultSound
                        if (previewSig != OmmeshAppPrefs.SIGNAL_NONE) {
                            MessageNotifier.previewSignal(context, previewSig)
                        } else {
                            MessageNotifier.stopPreview()
                        }
                        val updated = AppSettingsStore.setPerChatSound(convId, picked, radioKey = soundRadioKey)
                        MessageNotifier.syncChannels(context, updated)
                    }
                )
            }
        }
    }
}

@Composable
internal fun KindSoundSubPage(
    kind: String, // "direct" | "chats" | "nodes" | "apps"
    appSettings: AppSettings,
    onUpdateSettings: (AppSettings) -> Unit
) {
    val lang = LocalOmmeshLang.current
    val context = LocalContext.current
    val prefs by AppSettingsStore.prefs.collectAsState()

    DisposableEffect(Unit) {
        onDispose { MessageNotifier.stopPreview() }
    }

    val current = when (kind) {
        "direct" -> prefs.soundDirect
        "chats" -> prefs.soundChats
        "nodes" -> prefs.soundNodes
        else -> prefs.soundApps
    }

    OmmeshGroup {
        OmmeshAppPrefs.VALID_SIGNALS.forEachIndexed { idx, sig ->
            if (idx > 0) OmmeshRowDivider()
            OmmeshChoiceRow(
                label = signalName(sig, lang),
                hint = signalHint(sig, lang),
                checked = current == sig,
                onSelect = {
                    if (sig != OmmeshAppPrefs.SIGNAL_NONE) {
                        MessageNotifier.previewSignal(context, sig)
                    } else {
                        MessageNotifier.stopPreview()
                    }
                    val updated = AppSettingsStore.update { p ->
                        when (kind) {
                            "direct" -> p.copy(soundDirect = sig)
                            "chats" -> p.copy(soundChats = sig)
                            "nodes" -> p.copy(soundNodes = sig)
                            else -> p.copy(soundApps = sig)
                        }
                    }
                    val anySound = updated.soundDirect != OmmeshAppPrefs.SIGNAL_NONE ||
                        updated.soundChats != OmmeshAppPrefs.SIGNAL_NONE ||
                        updated.soundNodes != OmmeshAppPrefs.SIGNAL_NONE
                    onUpdateSettings(appSettings.copy(notifySound = anySound))
                    MessageNotifier.syncChannels(context, updated)
                }
            )
        }
    }
}

private fun resolveConvLabel(snapshot: SessionSnapshot, convId: String, lang: String): String = when {
    convId.startsWith("ch:") -> {
        val idx = convId.removePrefix("ch:").toIntOrNull() ?: 0
        snapshot.channels.find { it.index == idx }?.name?.ifBlank {
            OmmeshI18n.t("chats.conversation.channel", "index" to idx, lang = lang)
        } ?: OmmeshI18n.t("chats.conversation.channel", "index" to idx, lang = lang)
    }
    convId.startsWith("c:") -> {
        val key = convId.removePrefix("c:")
        snapshot.contacts.find { it.publicKey.equals(key, ignoreCase = true) }?.name?.ifBlank { key.take(8) }
            ?: key.take(8)
    }
    else -> convId.take(12)
}

// =========================================================================
// 4. MESSAGES & ROUTES + BLOCKED SUBPAGES
// =========================================================================

@Composable
internal fun MessagesSubPage(
    snapshot: SessionSnapshot,
    controller: OmmeshController?,
    appSettings: AppSettings,
    onUpdateSettings: (AppSettings) -> Unit,
    onSetRoutingDefaults: (Int?, Boolean) -> Unit,
    onOpenBlocked: () -> Unit
) {
    val lang = LocalOmmeshLang.current
    val prefs by AppSettingsStore.prefs.collectAsState()
    val online = snapshot.status == SessionStatus.READY

    // Group 1: Reading & Blocked (aligned iconless rows matching Web RadioPages.tsx:1144-1152)
    OmmeshGroup {
        Box(modifier = Modifier.settingFlashTarget("messages.openAtUnread")) {
            OmmeshSwitchRow(
                label = i18n("radio.messages.openAtUnread"),
                hint = i18n("radio.messages.openAtUnreadHint"),
                checked = prefs.openAtUnread,
                onCheckedChange = { on -> AppSettingsStore.setOpenAtUnread(on) }
            )
        }
        OmmeshRowDivider()
        val blockedCount = prefs.globalBlockedSenders.size
        Box(modifier = Modifier.settingFlashTarget("blocked")) {
            OmmeshLinkRow(
                label = i18n("radio.messages.blocked"),
                value = blockedCount.takeIf { it > 0 }?.toString(),
                onClick = onOpenBlocked
            )
        }
    }

    // Group 2: Lookalikes (outgoing)
    OmmeshGroup {
        Box(modifier = Modifier.settingFlashTarget("messages.lookalikes")) {
            OmmeshSwitchRow(
                label = i18n("radio.messages.lookalikes"),
                hint = i18n("radio.messages.lookalikesHint"),
                checked = prefs.lookalikesExact,
                onCheckedChange = { on ->
                    AppSettingsStore.setLookalikes(exact = on)
                    onUpdateSettings(appSettings.copy(homoglyphsEnabled = on))
                }
            )
        }
        if (prefs.lookalikesExact) {
            OmmeshRowDivider()
            Box(modifier = Modifier.settingFlashTarget("messages.near")) {
                OmmeshSwitchRow(
                    label = i18n("radio.messages.near"),
                    hint = i18n("radio.messages.nearHint"),
                    checked = prefs.lookalikesNear,
                    onCheckedChange = { on -> AppSettingsStore.setLookalikes(near = on) }
                )
            }
            OmmeshRowDivider()
            Box(modifier = Modifier.settingFlashTarget("messages.cursive")) {
                OmmeshSwitchRow(
                    label = i18n("radio.messages.cursive"),
                    hint = i18n("radio.messages.cursiveHint"),
                    checked = prefs.lookalikesCursive,
                    onCheckedChange = { on -> AppSettingsStore.setLookalikes(cursive = on) }
                )
            }
        }
    }

    // Group 3: Read as Cyrillic (incoming — separate group matching Web RadioPages.tsx:1167-1169)
    OmmeshGroup {
        Box(modifier = Modifier.settingFlashTarget("messages.readCyrillic")) {
            OmmeshSwitchRow(
                label = i18n("radio.messages.readCyrillic"),
                hint = i18n("radio.messages.readCyrillicHint"),
                checked = prefs.readCyrillic,
                onCheckedChange = { on -> AppSettingsStore.setLookalikes(readCyrillic = on) }
            )
        }
    }

    // Group 4: Link previews
    OmmeshGroup(
        title = i18n("radio.messages.previews"),
        note = i18n("radio.messages.previewsNote")
    ) {
        Column(modifier = Modifier.fillMaxWidth().settingFlashTarget("messages.previews")) {
            listOf(
                Triple(OmmeshAppPrefs.PREVIEW_OFF, "radio.messages.previewsOff", "radio.messages.previewsOffHint"),
                Triple(OmmeshAppPrefs.PREVIEW_TAP, "radio.messages.previewsTap", "radio.messages.previewsTapHint"),
                Triple(OmmeshAppPrefs.PREVIEW_AUTO, "radio.messages.previewsAuto", "radio.messages.previewsAutoHint")
            ).forEachIndexed { idx, (mode, lblKey, hintKey) ->
                if (idx > 0) OmmeshRowDivider()
                OmmeshChoiceRow(
                    label = i18n(lblKey),
                    hint = i18n(hintKey),
                    checked = prefs.previewMode == mode,
                    onSelect = {
                        AppSettingsStore.setPreviewMode(mode)
                        onUpdateSettings(appSettings.copy(linkPreviewsEnabled = mode != OmmeshAppPrefs.PREVIEW_OFF))
                    }
                )
            }
        }
    }

    // Group 5: Send tries stepper (1..8)
    val tries = prefs.sendTries.coerceIn(OmmeshAppPrefs.SEND_TRIES_MIN, OmmeshAppPrefs.SEND_TRIES_MAX)
    OmmeshGroup(note = i18n("radio.messages.triesNote")) {
        Box(modifier = Modifier.settingFlashTarget("messages.sendTries")) {
            OmmeshStepperRow(
                label = i18n("radio.messages.sendTries"),
                hint = triesPhrase(tries, lang),
                value = tries,
                min = OmmeshAppPrefs.SEND_TRIES_MIN,
                max = OmmeshAppPrefs.SEND_TRIES_MAX,
                format = { n -> if (n == 1) OmmeshI18n.t("radio.messages.once", lang = lang) else n.toString() },
                onValueChange = { next ->
                    AppSettingsStore.setSendTries(next)
                    controller?.setSendTries(next)
                }
            )
        }
    }

    // Group 6: Auto-reset learned routes
    val resetMin = snapshot.routing.resetAfterMin
    val nodesToo = snapshot.routing.nodesToo
    OmmeshGroup(
        note = if (online) i18n("radio.messages.routesNote") else i18n("radio.messages.routesOffline")
    ) {
        val routeLimitOptions = remember(lang) {
            ROUTE_LIMIT_OPTIONS.map { mins ->
                OmmeshSelectOption(mins, limitLabelRu(mins))
            }
        }
        Box(modifier = Modifier.settingFlashTarget("messages.forgetRoutes")) {
            OmmeshSelectRow(
                label = i18n("radio.messages.forgetRoutes"),
                value = resetMin,
                options = routeLimitOptions,
                disabled = !online,
                onSelect = { mins -> onSetRoutingDefaults(mins, nodesToo) }
            )
        }
        if (resetMin != null) {
            OmmeshRowDivider()
            Box(modifier = Modifier.settingFlashTarget("messages.routesNodes")) {
                OmmeshSwitchRow(
                    label = i18n("radio.messages.routesNodes"),
                    hint = i18n("radio.messages.routesNodesHint"),
                    checked = nodesToo,
                    disabled = !online,
                    onCheckedChange = { on -> onSetRoutingDefaults(resetMin, on) }
                )
            }
        }
    }
}

@Composable
internal fun BlockedSubPage(
    snapshot: SessionSnapshot,
    onShowToast: (String, String?, (() -> Unit)?) -> Unit
) {
    val c = LocalOmmeshColors.current
    val prefs by AppSettingsStore.prefs.collectAsState()

    val blockedIds = remember(prefs.globalBlockedSenders, prefs.blockedSenderMeta) {
        prefs.globalBlockedSenders.sortedWith(
            compareByDescending<String> { prefs.blockedSenderMeta[it]?.at ?: 0L }
                .thenBy { it }
        )
    }
    if (blockedIds.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 40.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = i18n("radio.blockedPage.empty"),
                color = c.textMuted,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center
            )
        }
        return
    }

    // Count hidden messages per blocked sender key ("n:<name>" for channels, "k:<prefix>" for rooms)
    val hiddenCounts = remember(snapshot.messages, blockedIds) {
        val counts = HashMap<String, Int>()
        for ((convId, msgs) in snapshot.messages) {
            val isChannel = convId.startsWith("ch:")
            for (m in msgs) {
                val sn = m.senderName?.trim().orEmpty()
                if (sn.isEmpty()) continue
                val candidateKey = if (isChannel) "n:$sn" else "k:${sn.lowercase(Locale.ROOT)}"
                if (candidateKey in prefs.globalBlockedSenders) {
                    counts[candidateKey] = (counts[candidateKey] ?: 0) + 1
                } else if (sn in prefs.globalBlockedSenders) {
                    counts[sn] = (counts[sn] ?: 0) + 1
                }
            }
        }
        counts
    }

    val channelBlocked = blockedIds.filter { !it.startsWith("k:") }
    val roomBlocked = blockedIds.filter { it.startsWith("k:") }

    if (channelBlocked.isNotEmpty()) {
        OmmeshGroup(title = i18n("radio.blockedPage.channels")) {
            channelBlocked.forEachIndexed { idx, id ->
                if (idx > 0) OmmeshRowDivider()
                val meta = prefs.blockedSenderMeta[id]
                val displayName = meta?.name?.takeIf { it.isNotBlank() } ?: id.removePrefix("n:")
                val hidden = hiddenCounts[id] ?: 0
                BlockedRow(
                    name = displayName,
                    hint = i18n("radio.blockedPage.byName", "count" to hidden),
                    onUnblock = {
                        AppSettingsStore.unblockSender(id)
                        onShowToast(
                            OmmeshI18n.t("chats.blocked.unblocked", "name" to displayName),
                            OmmeshI18n.t("common.undo")
                        ) {
                            AppSettingsStore.blockSender(id, displayName)
                        }
                    }
                )
            }
        }
    }

    if (roomBlocked.isNotEmpty()) {
        OmmeshGroup(title = i18n("radio.blockedPage.rooms")) {
            roomBlocked.forEachIndexed { idx, id ->
                if (idx > 0) OmmeshRowDivider()
                val meta = prefs.blockedSenderMeta[id]
                val rawKey = id.removePrefix("k:")
                val contactName = snapshot.contacts.find {
                    it.publicKey.startsWith(rawKey, ignoreCase = true)
                }?.name
                val displayName = meta?.name?.takeIf { it.isNotBlank() } ?: contactName ?: rawKey
                val hidden = hiddenCounts[id] ?: 0
                BlockedRow(
                    name = displayName,
                    hint = i18n("radio.blockedPage.byKey", "count" to hidden),
                    onUnblock = {
                        AppSettingsStore.unblockSender(id)
                        onShowToast(
                            OmmeshI18n.t("chats.blocked.unblocked", "name" to displayName),
                            OmmeshI18n.t("common.undo")
                        ) {
                            AppSettingsStore.blockSender(id, displayName)
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun BlockedRow(
    name: String,
    hint: String,
    onUnblock: () -> Unit
) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OmmeshAvatar(name = name, size = 32.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                color = c.text,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = hint,
                color = c.textFaint,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        OmmeshButton(
            size = OmmeshButtonSize.SM,
            onClick = onUnblock
        ) {
            OmmeshIcon(OmmeshIcons.Unlock, tint = c.text, size = 14.dp)
            Text(i18n("radio.blockedPage.unblock"), maxLines = 1)
        }
    }
}

// =========================================================================
// 5. ATTACHMENTS & ATTACHMENTS SERVER SUBPAGES
// =========================================================================

private val HTTP_URL_REGEX = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)

@Composable
internal fun AttachmentsSubPage(
    onOpenServer: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    LaunchedEffect(context) { AttachmentsEngine.load(context) }
    val settings by AttachmentsEngine.settings.collectAsState()
    val complete = AttachmentsEngine.attachmentsReady(settings.copy(enabled = true))
    val host = AttachmentsEngine.hostOf(settings).ifBlank { null }

    OmmeshGroup(note = i18n("radio.attachments.note")) {
        Box(modifier = Modifier.settingFlashTarget("attachments.enabled")) {
            OmmeshSwitchRow(
                label = i18n("radio.attachments.enabled"),
                hint = i18n("radio.attachments.enabledHint"),
                checked = settings.enabled,
                onCheckedChange = { on ->
                    AttachmentsEngine.update(context) { it.copy(enabled = on) }
                }
            )
        }
        OmmeshRowDivider()
        OmmeshLinkRow(
            label = i18n("radio.attachments.server"),
            value = host,
            onClick = onOpenServer
        )
        OmmeshRowDivider()
        OmmeshInfoRow(
            label = i18n("radio.attachments.files"),
            value = i18n("radio.attachments.filesValue")
        )
    }

    if (settings.enabled && !complete) {
        Text(
            text = i18n("radio.attachments.incomplete"),
            color = c.warning,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(horizontal = 24.dp)
        )
    }
}

@Composable
internal fun AttachmentsServerSubPage() {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(context) { AttachmentsEngine.load(context) }
    val settings by AttachmentsEngine.settings.collectAsState()

    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var touched by remember { mutableStateOf(false) }
    var secretShown by remember { mutableStateOf(false) }

    fun patch(transform: (AttachmentsSettings) -> AttachmentsSettings) {
        testResult = null
        AttachmentsEngine.update(context, transform)
    }

    val ep = settings.endpoint.trim()
    val pub = settings.publicBase.trim()
    val epErr = when {
        touched && ep.isEmpty() -> i18n("radio.attachments.required")
        ep.isNotEmpty() && !HTTP_URL_REGEX.matches(ep) -> i18n("radio.attachments.addressBad")
        else -> null
    }
    val pubErr = if (pub.isNotEmpty() && !HTTP_URL_REGEX.matches(pub)) {
        i18n("radio.attachments.addressBad")
    } else null
    val bucketErr = if (touched && settings.bucket.trim().isEmpty()) i18n("radio.attachments.required") else null
    val regionErr = if (touched && settings.region.trim().isEmpty()) i18n("radio.attachments.required") else null
    val accessErr = if (touched && settings.accessKey.trim().isEmpty()) i18n("radio.attachments.required") else null
    val secretErr = if (touched && settings.secretKey.trim().isEmpty()) i18n("radio.attachments.required") else null

    val ready = AttachmentsEngine.attachmentsReady(settings.copy(enabled = true)) &&
        HTTP_URL_REGEX.matches(ep) &&
        (pub.isEmpty() || HTTP_URL_REGEX.matches(pub))

    val sampleLink = if (ready) {
        AttachmentsEngine.linkFor("p/6f3a91c2.jpg", settings)
    } else null

    // Group 1: Divider-separated monospace S3 fields (matching Web RadioPages.tsx:1113-1120)
    OmmeshGroup(note = i18n("radio.attachments.serverNote")) {
        ValidatedFieldBlock(
            label = i18n("radio.attachments.address"),
            error = epErr
        ) {
            OmmeshTextInput(
                value = settings.endpoint,
                onValueChange = { v -> patch { it.copy(endpoint = v) } },
                placeholder = "https://s3.example.com",
                mono = true,
                isError = epErr != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth()
            )
        }
        OmmeshRowDivider()
        ValidatedFieldBlock(
            label = i18n("radio.attachments.bucket"),
            error = bucketErr
        ) {
            OmmeshTextInput(
                value = settings.bucket,
                onValueChange = { v -> patch { it.copy(bucket = v) } },
                placeholder = "ommesh-files",
                mono = true,
                isError = bucketErr != null,
                modifier = Modifier.fillMaxWidth()
            )
        }
        OmmeshRowDivider()
        ValidatedFieldBlock(
            label = i18n("radio.attachments.region"),
            error = regionErr
        ) {
            OmmeshTextInput(
                value = settings.region,
                onValueChange = { v -> patch { it.copy(region = v) } },
                placeholder = "auto",
                mono = true,
                isError = regionErr != null,
                modifier = Modifier.fillMaxWidth()
            )
        }
        OmmeshRowDivider()
        ValidatedFieldBlock(
            label = i18n("radio.attachments.access"),
            hint = i18n("radio.attachments.accessHint"),
            error = accessErr
        ) {
            OmmeshTextInput(
                value = settings.accessKey,
                onValueChange = { v -> patch { it.copy(accessKey = v) } },
                placeholder = "AKIA…",
                mono = true,
                isError = accessErr != null,
                modifier = Modifier.fillMaxWidth()
            )
        }
        OmmeshRowDivider()
        ValidatedFieldBlock(
            label = i18n("radio.attachments.secret"),
            hint = i18n("radio.attachments.secretHint"),
            error = secretErr
        ) {
            OmmeshTextInput(
                value = settings.secretKey,
                onValueChange = { v -> patch { it.copy(secretKey = v) } },
                placeholder = "••••••••",
                mono = true,
                isError = secretErr != null,
                visualTransformation = if (secretShown) VisualTransformation.None else PasswordVisualTransformation(),
                trailing = {
                    OmmeshIconButton(
                        onClick = { secretShown = !secretShown },
                        size = 32.dp
                    ) {
                        OmmeshIcon(
                            imageVector = if (secretShown) OmmeshIcons.EyeOff else OmmeshIcons.Eye,
                            tint = if (secretShown) c.accent else c.textFaint,
                            size = 18.dp
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
        OmmeshRowDivider()
        ValidatedFieldBlock(
            label = i18n("radio.attachments.public"),
            hint = i18n("radio.attachments.publicHint"),
            error = pubErr
        ) {
            OmmeshTextInput(
                value = settings.publicBase,
                onValueChange = { v -> patch { it.copy(publicBase = v) } },
                placeholder = "https://files.example.com",
                mono = true,
                isError = pubErr != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    // Group 2: Path style with its own note
    val effectivePathStyle = settings.pathStyle ?: AttachmentsEngine.autoPathStyle(settings)
    OmmeshGroup(note = i18n("radio.attachments.pathNote")) {
        OmmeshSwitchRow(
            label = i18n("radio.attachments.pathStyle"),
            hint = i18n("radio.attachments.pathStyleHint"),
            checked = effectivePathStyle,
            onCheckedChange = { on -> patch { it.copy(pathStyle = on) } }
        )
    }

    // Group 3: Test CTA (PRIMARY LG) with CORS note + inline test result
    OmmeshGroup(note = i18n("radio.attachments.corsNote")) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OmmeshButton(
                variant = OmmeshButtonVariant.PRIMARY,
                size = OmmeshButtonSize.LG,
                busy = testing,
                enabled = !testing,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    touched = true
                    if (!ready) return@OmmeshButton
                    testing = true
                    testResult = null
                    scope.launch {
                        try {
                            val ms = AttachmentsEngine.testBucket(settings)
                            testResult = true to OmmeshI18n.t("radio.attachments.testOk", "ms" to ms)
                        } catch (e: AttachException) {
                            val why = when (e.code) {
                                AttachErrorCode.REFUSED -> if (e.status == 401 || e.status == 403) {
                                    OmmeshI18n.t("radio.attachments.whyForbidden")
                                } else {
                                    OmmeshI18n.t("radio.attachments.whyStatus", "status" to e.status)
                                }
                                AttachErrorCode.NETWORK -> OmmeshI18n.t("radio.attachments.whyNetwork")
                                AttachErrorCode.READ -> OmmeshI18n.t("radio.attachments.whyRead")
                                else -> OmmeshI18n.t("radio.attachments.whyOther")
                            }
                            testResult = false to OmmeshI18n.t("radio.attachments.testFail", "reason" to why)
                        } catch (_: Throwable) {
                            testResult = false to OmmeshI18n.t(
                                "radio.attachments.testFail",
                                "reason" to OmmeshI18n.t("radio.attachments.whyOther")
                            )
                        } finally {
                            testing = false
                        }
                    }
                }
            ) {
                Text(i18n("radio.attachments.test"))
            }
            testResult?.let { (ok, msg) ->
                Text(
                    text = msg,
                    color = if (ok) c.success else c.danger,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }
        }
    }

    // Sample link separately below when configured
    if (sampleLink != null) {
        Text(
            text = i18n("radio.attachments.linkNote", "link" to sampleLink),
            color = c.textFaint,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(horizontal = 24.dp)
        )
    }
}

@Composable
private fun ValidatedFieldBlock(
    label: String,
    hint: String? = null,
    error: String? = null,
    content: @Composable () -> Unit
) {
    val c = LocalOmmeshColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        OmmeshField(label = label, hint = if (error == null) hint else null, content = content)
        if (error != null) {
            Text(text = error, color = c.danger, fontSize = 11.5.sp, lineHeight = 15.sp)
        }
    }
}
