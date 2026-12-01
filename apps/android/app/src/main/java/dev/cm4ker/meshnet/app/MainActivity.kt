package dev.cm4ker.meshnet.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.radio.BleDeviceInfo
import dev.cm4ker.meshnet.app.session.OmmeshController
import dev.cm4ker.meshnet.app.ui.screens.AppSettings
import dev.cm4ker.meshnet.app.ui.screens.ConnectScreen
import dev.cm4ker.meshnet.app.ui.screens.LastRadioInfo
import dev.cm4ker.meshnet.app.ui.screens.ParityRoute
import dev.cm4ker.meshnet.app.ui.screens.SettingsSubPage
import dev.cm4ker.meshnet.app.ui.screens.WorkspaceScreen
import dev.cm4ker.meshnet.app.ui.screens.WorkspaceTab
import dev.cm4ker.meshnet.app.ui.screens.displayBleName
import dev.cm4ker.meshnet.app.ui.theme.OmmeshTheme
import dev.cm4ker.meshnet.app.ui.theme.findOmmeshTheme
import kotlinx.coroutines.flow.MutableStateFlow

private data class ParityRequest(
    val seq: Int,
    val screen: String?,
    val theme: String?,
    val stressBurst: Int = 0,
    val consoleCmd: String? = null
)

class MainActivity : ComponentActivity() {
    private lateinit var controller: OmmeshController
    private val parityRequests = MutableStateFlow<ParityRequest?>(null)
    private val deepLinkConversation = MutableStateFlow<Pair<Int, String>?>(null)
    private val incomingShareText = MutableStateFlow<Pair<Int, String>?>(null)
    private var paritySeq = 0

    private fun handleParityIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            if (shared.isNotEmpty()) {
                paritySeq += 1
                incomingShareText.value = paritySeq to shared
            }
        }
        val openConv = intent.getStringExtra("open_conversation")
        if (!openConv.isNullOrBlank()) {
            paritySeq += 1
            deepLinkConversation.value = paritySeq to openConv
        }
        if (!BuildConfig.DEBUG) return
        val screen = intent.getStringExtra("parity_screen")
        val theme = intent.getStringExtra("parity_theme")
        val stressBurst = intent.getIntExtra("stress_burst", 0)
        val consoleCmd = intent.getStringExtra("console_cmd")
        if (screen != null || theme != null || stressBurst > 0 || consoleCmd != null) {
            paritySeq += 1
            parityRequests.value = ParityRequest(paritySeq, screen, theme, stressBurst, consoleCmd)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleParityIntent(intent)
    }

    private val blePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted.values.all { it }) {
            controller.startBleScan()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        preferFastestRefresh()

        controller = (application as OmmeshApp).controller
        val prefs = getSharedPreferences("ommesh_prefs", Context.MODE_PRIVATE)
        handleParityIntent(intent)

        setContent {
            var themeId by remember {
                mutableStateOf(prefs.getString("theme_id", "one-dark") ?: "one-dark")
            }
            var chatBackdropEnabled by remember {
                mutableStateOf(prefs.getBoolean("chat_backdrop", true))
            }
            var autoConnect by remember {
                mutableStateOf(prefs.getBoolean("auto_connect", false))
            }
            var lastRadio by remember {
                mutableStateOf(loadLastRadio(prefs))
            }
            var rememberedTcp by remember {
                mutableStateOf(
                    prefs.getStringSet("remembered_tcp", emptySet())?.toList()?.sorted().orEmpty()
                )
            }
            var pinnedIds by remember {
                mutableStateOf(
                    if (prefs.getBoolean("pins_init", false)) {
                        prefs.getStringSet("pinned_chats", emptySet())?.toSet().orEmpty()
                    } else {
                        setOf("ch:0")
                    }
                )
            }
            var mutedIds by remember {
                mutableStateOf(prefs.getStringSet("muted_chats", emptySet())?.toSet().orEmpty())
            }
            var appSettings by remember {
                mutableStateOf(
                    AppSettings(
                        notificationsEnabled = prefs.getBoolean("set_notif", true),
                        notifySound = prefs.getBoolean("set_sound", true),
                        notifyVibrate = prefs.getBoolean("set_vibrate", true),
                        homoglyphsEnabled = prefs.getBoolean("set_homoglyphs", true),
                        linkPreviewsEnabled = prefs.getBoolean("set_previews", false),
                        followSystemTheme = prefs.getBoolean("theme_follow_system", false),
                        textScaleIdx = prefs.getInt("text_scale_idx", 1).coerceIn(0, 3),
                        largeEmoji = prefs.getBoolean("large_emoji", true)
                    )
                )
            }
            var autoConnectAttempted by rememberSaveable { mutableStateOf(false) }

            fun saveLast(info: LastRadioInfo) {
                lastRadio = info
                prefs.edit()
                    .putString("last_kind", info.kind)
                    .putString("last_name", info.name)
                    .putString("last_detail", info.detail)
                    .putString("last_addr", info.address)
                    .putString("last_host", info.tcpHost)
                    .putInt("last_port", info.tcpPort)
                    .apply()
            }

            fun connectToLast(last: LastRadioInfo?) {
                when (last?.kind) {
                    "ble" -> if (!last.address.isNullOrBlank()) {
                        controller.connectBle(
                            BleDeviceInfo(
                                address = last.address,
                                name = last.name,
                                rssi = null
                            )
                        )
                    }
                    "tcp" -> if (!last.tcpHost.isNullOrBlank()) {
                        controller.connectTcp(last.tcpHost, last.tcpPort)
                    }
                    "demo" -> controller.connectDemo()
                }
            }

            val snapshot by controller.snapshot.collectAsState()
            val transportLabel by controller.transportLabel.collectAsState()
            val connecting by controller.connecting.collectAsState()
            val bleDevices by controller.bleDevices.collectAsState()
            val scanning by controller.scanning.collectAsState()
            val bleError by controller.bleError.collectAsState()
            val logs by controller.logs.collectAsState()
            val parityReq by parityRequests.collectAsState()
            val notifConv by deepLinkConversation.collectAsState()
            var parityRoute by remember { mutableStateOf<ParityRoute?>(null) }

            val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
            val effectiveThemeId = if (appSettings.followSystemTheme) {
                if (systemDark) "one-dark" else "one-light"
            } else {
                themeId
            }
            val palette = remember(effectiveThemeId) { findOmmeshTheme(effectiveThemeId) }

            OmmeshTheme(palette = palette, textScale = appSettings.textScale()) {
                val connected = snapshot.status == SessionStatus.READY ||
                    (snapshot.status == SessionStatus.SYNCING && snapshot.selfInfo != null)

                var handledBurstSeq by remember { mutableStateOf(0) }
                LaunchedEffect(parityReq?.seq, connected, snapshot.status, snapshot.contacts.size) {
                    val req = parityReq ?: return@LaunchedEffect
                    if (req.theme != null && req.theme != themeId) {
                        themeId = req.theme
                        prefs.edit().putString("theme_id", req.theme).apply()
                    }
                    if (req.screen != null && chatBackdropEnabled) {
                        chatBackdropEnabled = false
                        prefs.edit().putBoolean("chat_backdrop", false).apply()
                    }
                    val screen = req.screen
                    if (screen == "connect") {
                        if (connected || connecting) controller.disconnect(null)
                        parityRoute = null
                        return@LaunchedEffect
                    }
                    if (!connected && !connecting &&
                        snapshot.status != SessionStatus.CONNECTING &&
                        snapshot.status != SessionStatus.SYNCING
                    ) {
                        controller.connectDemo()
                        return@LaunchedEffect
                    }
                    if (!connected) return@LaunchedEffect
                    if (req.stressBurst > 0 && handledBurstSeq != req.seq) {
                        if (snapshot.status != SessionStatus.READY) return@LaunchedEffect
                        if (!appSettings.linkPreviewsEnabled) {
                            appSettings = appSettings.copy(linkPreviewsEnabled = true)
                            prefs.edit().putBoolean("set_previews", true).apply()
                        }
                        handledBurstSeq = req.seq
                        controller.injectStressBurst(req.stressBurst, channelIndex = 0)
                    }
                    if (!req.consoleCmd.isNullOrBlank() && handledBurstSeq != req.seq) {
                        if (snapshot.status != SessionStatus.READY) return@LaunchedEffect
                        handledBurstSeq = req.seq
                        if (screen == "console_node") {
                            val rep = snapshot.contacts.firstOrNull { it.type == 2 }
                            if (rep != null) controller.sendCli(rep.publicKey, req.consoleCmd)
                        } else {
                            controller.runOwnCli(req.consoleCmd)
                        }
                    }
                    if (screen == null) return@LaunchedEffect
                    parityRoute = when (screen) {
                        "chats" -> ParityRoute(req.seq, WorkspaceTab.CHATS)
                        "chat_public" -> ParityRoute(req.seq, WorkspaceTab.CHATS, conversation = "ch:0")
                        "chat_alice" -> {
                            val alice = snapshot.contacts.firstOrNull { it.name == "Alice" }
                            ParityRoute(req.seq, WorkspaceTab.CHATS, conversation = alice?.let { "c:${it.publicKey}" } ?: "ch:0")
                        }
                        "mesh" -> ParityRoute(req.seq, WorkspaceTab.MESH)
                        "settings" -> ParityRoute(req.seq, WorkspaceTab.SETTINGS)
                        "settings_appearance" -> ParityRoute(req.seq, WorkspaceTab.SETTINGS, settingsSubPage = SettingsSubPage.APPEARANCE)
                        "settings_background" -> ParityRoute(req.seq, WorkspaceTab.SETTINGS, settingsSubPage = SettingsSubPage.BACKGROUND)
                        "settings_name" -> ParityRoute(req.seq, WorkspaceTab.SETTINGS, settingsSubPage = SettingsSubPage.NAME)
                        "settings_frequency" -> ParityRoute(req.seq, WorkspaceTab.SETTINGS, settingsSubPage = SettingsSubPage.FREQUENCY)
                        "settings_notifications" -> ParityRoute(req.seq, WorkspaceTab.SETTINGS, settingsSubPage = SettingsSubPage.NOTIFICATIONS)
                        "settings_messages" -> ParityRoute(req.seq, WorkspaceTab.SETTINGS, settingsSubPage = SettingsSubPage.MESSAGES)
                        "settings_log" -> ParityRoute(req.seq, WorkspaceTab.SETTINGS, settingsSubPage = SettingsSubPage.LOG)
                        "settings_about" -> ParityRoute(req.seq, WorkspaceTab.SETTINGS, settingsSubPage = SettingsSubPage.ABOUT)
                        "console_radio" -> ParityRoute(req.seq, WorkspaceTab.SETTINGS, settingsSubPage = SettingsSubPage.CONSOLE)
                        "console_node" -> {
                            val rep = snapshot.contacts.firstOrNull { it.type == 2 }
                            ParityRoute(req.seq, WorkspaceTab.MESH, consoleNodeKey = rep?.publicKey)
                        }
                        else -> ParityRoute(req.seq, WorkspaceTab.CHATS)
                    }
                }

                LaunchedEffect(Unit) {
                    if (!autoConnectAttempted && autoConnect && lastRadio != null && !connected && !connecting) {
                        autoConnectAttempted = true
                        connectToLast(lastRadio)
                    }
                }

                if (!connected) {
                    val effectiveStatus = if (connecting && snapshot.status == SessionStatus.DISCONNECTED) {
                        SessionStatus.CONNECTING
                    } else {
                        snapshot.status
                    }
                    ConnectScreen(
                        status = effectiveStatus,
                        error = snapshot.error,
                        bleDevices = bleDevices,
                        scanning = scanning,
                        bleError = bleError,
                        lastRadio = lastRadio,
                        rememberedTcp = rememberedTcp,
                        autoConnect = autoConnect,
                        onAutoConnectChange = {
                            autoConnect = it
                            prefs.edit().putBoolean("auto_connect", it).apply()
                        },
                        onStartBleScan = { requestBleAndScan() },
                        onStopBleScan = { controller.stopBleScan() },
                        onConnectBle = { dev ->
                            val cleanName = displayBleName(dev.name)
                            saveLast(
                                LastRadioInfo(
                                    kind = "ble",
                                    name = cleanName,
                                    detail = "Bluetooth · ${dev.address}",
                                    address = dev.address
                                )
                            )
                            controller.connectBle(dev)
                        },
                        onConnectTcp = { host, port ->
                            val entry = "$host:$port"
                            if (entry !in rememberedTcp) {
                                val next = (rememberedTcp + entry).sorted()
                                rememberedTcp = next
                                prefs.edit().putStringSet("remembered_tcp", next.toSet()).apply()
                            }
                            saveLast(
                                LastRadioInfo(
                                    kind = "tcp",
                                    name = host,
                                    detail = "Wi-Fi · $entry",
                                    tcpHost = host,
                                    tcpPort = port
                                )
                            )
                            controller.connectTcp(host, port)
                        },
                        onForgetTcp = { entry ->
                            val next = rememberedTcp.filterNot { it == entry }
                            rememberedTcp = next
                            prefs.edit().putStringSet("remembered_tcp", next.toSet()).apply()
                        },
                        onConnectDemo = {
                            saveLast(
                                LastRadioInfo(
                                    kind = "demo",
                                    name = "Demo radio",
                                    detail = "Демо · без оборудования"
                                )
                            )
                            controller.connectDemo()
                        },
                        onConnectLast = { connectToLast(lastRadio) },
                        onCancelConnect = { controller.disconnect(null) }
                    )
                } else {
                    LaunchedEffect(snapshot.status) {
                        while (snapshot.status == SessionStatus.READY) {
                            kotlinx.coroutines.delay(30_000L)
                            controller.sweepStaleRoutes()
                        }
                    }
                    WorkspaceScreen(
                        snapshot = snapshot,
                        messagesFlowProvider = { convId -> controller.messagesFlow(convId) },
                        routingEngine = controller.routing,
                        transportLabel = transportLabel,
                        themeId = themeId,
                        chatBackdropEnabled = chatBackdropEnabled,
                        appSettings = appSettings,
                        logs = logs,
                        pinnedIds = pinnedIds,
                        mutedIds = mutedIds,
                        onTogglePin = { id ->
                            val next = if (id in pinnedIds) pinnedIds - id else pinnedIds + id
                            pinnedIds = next
                            prefs.edit()
                                .putBoolean("pins_init", true)
                                .putStringSet("pinned_chats", next)
                                .apply()
                        },
                        onToggleMute = { id ->
                            val next = if (id in mutedIds) mutedIds - id else mutedIds + id
                            mutedIds = next
                            prefs.edit().putStringSet("muted_chats", next).apply()
                        },
                        onSelectTheme = { id ->
                            themeId = id
                            prefs.edit().putString("theme_id", id).apply()
                        },
                        onToggleChatBackdrop = { enabled ->
                            chatBackdropEnabled = enabled
                            prefs.edit().putBoolean("chat_backdrop", enabled).apply()
                        },
                        onUpdateSettings = { next ->
                            appSettings = next
                            prefs.edit()
                                .putBoolean("set_notif", next.notificationsEnabled)
                                .putBoolean("set_sound", next.notifySound)
                                .putBoolean("set_vibrate", next.notifyVibrate)
                                .putBoolean("set_homoglyphs", next.homoglyphsEnabled)
                                .putBoolean("set_previews", next.linkPreviewsEnabled)
                                .putBoolean("theme_follow_system", next.followSystemTheme)
                                .putInt("text_scale_idx", next.textScaleIdx)
                                .putBoolean("large_emoji", next.largeEmoji)
                                .apply()
                        },
                        onClearLogs = { controller.clearLogs() },
                        onResetAppSettings = {
                            themeId = "one-dark"
                            chatBackdropEnabled = true
                            pinnedIds = setOf("ch:0")
                            mutedIds = emptySet()
                            appSettings = AppSettings()
                            prefs.edit()
                                .putString("theme_id", "one-dark")
                                .putBoolean("chat_backdrop", true)
                                .putBoolean("pins_init", false)
                                .remove("pinned_chats")
                                .remove("muted_chats")
                                .putBoolean("set_notif", true)
                                .putBoolean("set_sound", true)
                                .putBoolean("set_vibrate", true)
                                .putBoolean("set_homoglyphs", true)
                                .putBoolean("set_previews", false)
                                .apply()
                        },
                        onFocusConversation = { controller.focus(it) },
                        onSendDirect = { key, text -> controller.sendDirect(key, text) },
                        onSendChannel = { idx, text -> controller.sendChannel(idx, text) },
                        onSendReaction = { convId, msgId, emoji -> controller.sendReaction(convId, msgId, emoji) },
                        onClearUnreadReactions = { convId -> controller.clearUnreadReactions(convId) },
                        onDeleteMessage = { convId, msgId -> controller.deleteMessage(convId, msgId) },
                        onRetryMessage = { convId, msgId, flood -> controller.retryMessage(convId, msgId, flood) },
                        onSendAdvert = { flood -> controller.sendAdvert(flood) },
                        onRefreshBattery = { controller.refreshBattery() },
                        onRefreshOwnReadings = { controller.refreshOwnReadings() },
                        onSetNodeName = { name -> controller.setAdvertName(name) },
                        onSetRadioParams = { freq, bw, sf, cr, repeat -> controller.setRadioParams(freq, bw, sf, cr, repeat) },
                        onSetTxPower = { dbm -> controller.setTxPower(dbm) },
                        onSetPathHashMode = { mode -> controller.setPathHashMode(mode) },
                        onSetDefaultFloodScope = { region -> controller.setDefaultFloodScope(region) },
                        onSetPosition = { lat, lon -> controller.setAdvertLatLon(lat, lon) },
                        onSetDevicePin = { pin -> controller.setDevicePin(pin) },
                        onResync = { controller.resync() },
                        onAddContactByKey = { key, name, kind -> controller.addContactByKey(key, name, kind) },
                        onSetContactFavourite = { key, fav -> controller.setContactFavourite(key, fav) },
                        onRenameContact = { key, name -> controller.renameContact(key, name) },
                        onShareContactOverRadio = { key -> controller.shareContact(key) },
                        onResetContactPath = { key -> controller.resetContactPath(key) },
                        onRemoveContact = { key -> controller.removeContact(key) },
                        onSetChannel = { idx, name, secret -> controller.setChannel(idx, name, secret) },
                        onDeleteConversation = { convId -> controller.deleteConversation(convId) },
                        onSendLogin = { key, pwd -> controller.sendLogin(key, pwd) },
                        onLogout = { key -> controller.logout(key) },
                        onSendTelemetryReq = { key -> controller.sendTelemetryReq(key) },
                        onSendStatusReq = { key -> controller.sendStatusReq(key) },
                        onSendNodeDiscover = { filter -> controller.sendNodeDiscover(filter) },
                        onStopNodeDiscover = { controller.stopNodeDiscover() },
                        onSendCli = { key, cmd -> controller.sendCli(key, cmd) },
                        onRunOwnCli = { cmd -> controller.runOwnCli(cmd) },
                        onClearConsole = { key -> controller.clearConsole(key) },
                        onRebootRadio = { controller.rebootRadio() },
                        onExportHistoryJson = { cb -> controller.exportHistoryJson(cb) },
                        onRestoreBackupJson = { json, cb -> controller.restoreBackupJson(json, cb) },
                        peerDataPackets = controller.peerDataPackets,
                        peerDataDeliveries = controller.peerDataDeliveries,
                        onSendPeerData = { peerPrefix, appId, payload, options, onResult ->
                            controller.sendPeerData(peerPrefix, appId, payload, options, onResult)
                        },
                        onCancelPeerData = { peerPrefix, appId, replaceKey ->
                            controller.cancelPeerData(peerPrefix, appId, replaceKey)
                        },
                        onPeerDataRouteStatus = { peerPrefix ->
                            controller.peerDataRouteStatus(peerPrefix)
                        },
                        onDisconnect = {
                            autoConnectAttempted = true
                            controller.disconnect(null)
                        },
                        parityRoute = parityRoute,
                        openConversationRequest = notifConv,
                        incomingShare = incomingShareText.collectAsState().value,
                        onConsumeIncomingShare = { incomingShareText.value = null }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            controller.stopBleScan()
        }
        super.onDestroy()
    }

    private fun loadLastRadio(prefs: android.content.SharedPreferences): LastRadioInfo? {
        val kind = prefs.getString("last_kind", null) ?: return null
        val name = prefs.getString("last_name", null) ?: return null
        val detail = prefs.getString("last_detail", "") ?: ""
        return LastRadioInfo(
            kind = kind,
            name = name,
            detail = detail,
            address = prefs.getString("last_addr", null),
            tcpHost = prefs.getString("last_host", null),
            tcpPort = prefs.getInt("last_port", 5000)
        )
    }

    private fun requestBleAndScan() {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            controller.startBleScan()
        } else {
            blePermissionLauncher.launch(missing.toTypedArray())
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        preferFastestRefresh()
    }

    @Suppress("DEPRECATION")
    private fun preferFastestRefresh() {
        val display: Display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display ?: return
        } else {
            windowManager.defaultDisplay
        }
        val current = display.mode
        var best = current
        for (mode in display.supportedModes) {
            if (mode.physicalWidth == current.physicalWidth &&
                mode.physicalHeight == current.physicalHeight &&
                mode.refreshRate > best.refreshRate
            ) {
                best = mode
            }
        }
        val params = window.attributes
        params.preferredDisplayModeId = best.modeId
        params.preferredRefreshRate = best.refreshRate
        window.attributes = params
    }
}
