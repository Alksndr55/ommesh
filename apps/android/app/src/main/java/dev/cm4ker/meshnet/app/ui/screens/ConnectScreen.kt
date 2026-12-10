package dev.cm4ker.meshnet.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.text.HtmlCompat
import dev.cm4ker.meshnet.app.model.ConnectStage
import dev.cm4ker.meshnet.app.model.LinkReconnectState
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.radio.BleDeviceInfo
import dev.cm4ker.meshnet.app.radio.BleDeviceRole
import dev.cm4ker.meshnet.app.radio.BleScanner
import dev.cm4ker.meshnet.app.session.AppSettingsStore
import dev.cm4ker.meshnet.app.session.RememberedRadio
import dev.cm4ker.meshnet.app.session.RememberedTcp
import dev.cm4ker.meshnet.app.text.LocalOmmeshLang
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.text.i18n
import dev.cm4ker.meshnet.app.ui.components.OmmeshAppIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonSize
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonVariant
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIconButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcons
import dev.cm4ker.meshnet.app.ui.components.OmmeshSegmentedControl
import dev.cm4ker.meshnet.app.ui.components.OmmeshSwitch
import dev.cm4ker.meshnet.app.ui.components.OmmeshTextInput
import dev.cm4ker.meshnet.app.ui.components.SegmentedTab
import dev.cm4ker.meshnet.app.ui.components.SignalBars
import dev.cm4ker.meshnet.app.ui.components.rssiToBars
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val OMMESH_PHONE_REGEX = Regex("^Ommesh(?: (.+))?$", RegexOption.IGNORE_CASE)
private val HTML_BODY_REGEX = Regex("<body[^>]*>(.*)</body>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
private val MULTI_NEWLINE_REGEX = Regex("\n{3,}")

fun displayBleName(raw: String): String {
    val stripped = raw.removePrefix("MeshCore-").trim()
    return stripped.ifEmpty { raw }
}

internal fun shownBlePhoneName(raw: String): String =
    if (OMMESH_PHONE_REGEX.matches(raw.trim())) "iPhone" else raw.trim().ifEmpty { raw }

internal fun sharedBleRadioName(raw: String): String? =
    OMMESH_PHONE_REGEX.matchEntire(raw.trim())?.groupValues?.getOrNull(1)?.trim()?.ifEmpty { null }

data class LastRadioInfo(
    val kind: String, // "ble" | "tcp" | "demo"
    val name: String,
    val detail: String,
    val address: String? = null,
    val tcpHost: String? = null,
    val tcpPort: Int = 5000,
    val isRelay: Boolean = false
)

/**
 * Validates `host`, `host:port`, `[::1]:5000`, or bare IPv6 matching `AppSettingsStore.parseTcpAddress`
 * and web `transports/tcp.ts`.
 */
fun parseTcpAddress(raw: String): Pair<String, Int>? =
    AppSettingsStore.parseTcpAddress(raw)?.let { it.host to it.port }

private fun formatHostPort(host: String, port: Int): String {
    val clean = host.trim().removeSurrounding("[", "]")
    return if (clean.contains(':')) "[$clean]:$port" else "$clean:$port"
}

private fun splitErrorMessage(error: String): Pair<String, String> {
    val match = Regex("[.!?]\\s").find(error) ?: return error to ""
    val cut = match.range.first + 1
    return error.substring(0, cut).trim() to error.substring(cut).trim()
}

internal data class MergedBleEntry(
    val device: BleDeviceInfo,
    val heard: Boolean,
    val remembered: Boolean,
    val role: BleDeviceRole
)

internal fun mergeBleDevicesForDisplay(
    liveDevices: List<BleDeviceInfo>,
    rememberedBle: List<RememberedRadio>,
    hiddenAddress: String?
): Pair<List<MergedBleEntry>, List<MergedBleEntry>> {
    val shown = LinkedHashMap<String, MergedBleEntry>()
    for (rem in rememberedBle.take(AppSettingsStore.REMEMBERED_LIMIT)) {
        val addrKey = rem.address.trim().uppercase()
        if (addrKey.isEmpty()) continue
        val role = when {
            rem.isRelay -> BleDeviceRole.PHONE
            !rem.radioKey.isNullOrBlank() -> BleDeviceRole.RADIO
            else -> BleScanner.detectDeviceRole(rem.name)
        }
        shown[addrKey] = MergedBleEntry(
            device = BleDeviceInfo(
                address = rem.address.trim(),
                name = rem.name.ifBlank { rem.address.trim() },
                rssi = null,
                bonded = false,
                role = role,
                connected = false,
                seenAtMs = 0L
            ),
            heard = false,
            remembered = true,
            role = role
        )
    }
    for (live in liveDevices) {
        val addrKey = live.address.trim().uppercase()
        if (addrKey.isEmpty()) continue
        val prev = shown[addrKey]
        val isHeard = live.rssi != null || live.connected
        val resolvedName = live.name.ifBlank { prev?.device?.name ?: live.address }
        val resolvedRole = if (prev?.role == BleDeviceRole.PHONE && live.name.isBlank()) {
            BleDeviceRole.PHONE
        } else {
            live.role
        }
        val merged = live.copy(
            name = resolvedName,
            bonded = live.bonded || (prev?.device?.bonded == true),
            role = resolvedRole
        )
        shown[addrKey] = MergedBleEntry(
            device = merged,
            heard = isHeard,
            remembered = prev?.remembered == true,
            role = resolvedRole
        )
    }

    val all = shown.values.filterNot { entry ->
        !hiddenAddress.isNullOrBlank() && entry.device.address.equals(hiddenAddress, ignoreCase = true)
    }
    val order = compareByDescending<MergedBleEntry> { it.heard }
        .thenByDescending { it.device.rssi ?: -999 }
    val radios = all.filter { it.role == BleDeviceRole.RADIO }.sortedWith(order)
    val phones = all.filter { it.role == BleDeviceRole.PHONE }.sortedWith(order)
    return radios to phones
}

internal data class TcpDisplayEntry(
    val id: String,
    val host: String,
    val port: Int,
    val title: String,
    val subtitle: String,
    val forgetKey: String,
    val fromStore: Boolean
)

internal fun mergeTcpEntriesForDisplay(
    storeEntries: List<RememberedTcp>,
    legacyEntries: List<String>,
    hiddenHost: String?,
    hiddenPort: Int
): List<TcpDisplayEntry> {
    val hiddenId = hiddenHost?.takeIf { it.isNotBlank() }
        ?.let { AppSettingsStore.formatTcpAddress(it, hiddenPort) }
    val seenIds = HashSet<String>()
    val out = ArrayList<TcpDisplayEntry>(storeEntries.size + legacyEntries.size)

    fun addEntry(host: String, port: Int, rawName: String?, forgetKey: String, fromStore: Boolean) {
        val id = AppSettingsStore.formatTcpAddress(host, port)
        val normKey = id.lowercase()
        if (hiddenId != null && id.equals(hiddenId, ignoreCase = true)) return
        if (!seenIds.add(normKey)) return
        val hostPort = formatHostPort(host, port)
        val cleanName = rawName?.trim().orEmpty()
        val hasSeparateName = cleanName.isNotEmpty() &&
            !cleanName.equals(id, ignoreCase = true) &&
            !cleanName.equals(hostPort, ignoreCase = true) &&
            !cleanName.equals(host, ignoreCase = true)
        out.add(
            TcpDisplayEntry(
                id = id,
                host = host,
                port = port,
                title = if (hasSeparateName) cleanName else id,
                subtitle = if (hasSeparateName) hostPort else "",
                forgetKey = forgetKey,
                fromStore = fromStore
            )
        )
    }

    // Newest-first from RememberedTcp
    for (entry in storeEntries) {
        addEntry(entry.host, entry.port, entry.name, entry.id, fromStore = true)
    }
    for (raw in legacyEntries) {
        val parsed = AppSettingsStore.parseTcpAddress(raw) ?: continue
        addEntry(parsed.host, parsed.port, null, raw, fromStore = false)
    }
    return out
}

private fun loadPrivacyPlainText(context: Context, fallback: String): String {
    val html = runCatching {
        context.assets.open("info/privacy.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
    }.getOrNull() ?: return fallback
    val bodyHtml = HTML_BODY_REGEX.find(html)?.groupValues?.getOrNull(1) ?: html
    return runCatching {
        HtmlCompat.fromHtml(bodyHtml, HtmlCompat.FROM_HTML_MODE_COMPACT)
            .toString()
            .replace(MULTI_NEWLINE_REGEX, "\n\n")
            .trim()
    }.getOrNull()?.takeIf { it.isNotEmpty() } ?: fallback
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConnectScreen(
    status: SessionStatus,
    connectStage: ConnectStage = when (status) {
        SessionStatus.CONNECTING -> ConnectStage.TRANSPORT
        SessionStatus.SYNCING -> ConnectStage.HELLO
        SessionStatus.READY -> ConnectStage.DONE
        SessionStatus.DISCONNECTED -> ConnectStage.IDLE
    },
    answeredName: String? = null,
    error: String?,
    bleDevices: List<BleDeviceInfo>,
    scanning: Boolean,
    bleError: String?,
    lastRadio: LastRadioInfo?,
    rememberedTcp: List<String> = emptyList(),
    autoConnect: Boolean,
    onAutoConnectChange: (Boolean) -> Unit,
    onStartBleScan: () -> Unit,
    onStopBleScan: () -> Unit,
    onConnectBle: (BleDeviceInfo) -> Unit,
    onConnectTcp: (String, Int) -> Unit,
    onForgetTcp: (String) -> Unit = {},
    onConnectDemo: () -> Unit,
    onConnectLast: () -> Unit,
    onCancelConnect: () -> Unit,
    linkState: LinkReconnectState = LinkReconnectState(),
    activeTargetLabel: String? = null,
    rememberedBle: List<RememberedRadio> = emptyList(),
    rememberedTcpEntries: List<RememberedTcp> = emptyList(),
    onForgetBle: (String) -> Unit = {},
    onConnectDemoPhone: () -> Unit = onConnectDemo,
    onCloseTarget: () -> Unit = {},
    locationDisabled: Boolean = false,
    onAllowBleConnection: () -> Unit = {},
    permissionActionKey: String = "connect.permission.allowBluetooth",
    addMode: Boolean = false,
    onCancelAdd: (() -> Unit)? = null,
    connectedBleAddresses: Set<String> = emptySet(),
    connectedTcpIds: Set<String> = emptySet(),
    connectedDemo: Boolean = false,
    connectedRadiosSummary: String? = null
) {
    if (addMode && onCancelAdd != null) {
        BackHandler(onBack = onCancelAdd)
    }
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val context = LocalContext.current
    LaunchedEffect(context) {
        AppSettingsStore.currentOrLoad(context)
    }
    val appPrefs by AppSettingsStore.prefs.collectAsState()

    var activeTab by rememberSaveable { mutableStateOf(lastRadio?.kind ?: "ble") }
    var tcpInput by rememberSaveable { mutableStateOf("") }
    var showTip by remember { mutableStateOf(false) }
    var showMorePhones by remember { mutableStateOf(false) }
    var showErrorDetails by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    var privacyText by remember { mutableStateOf<String?>(null) }
    var scanSettled by remember { mutableStateOf(false) }
    var toastTitle by remember { mutableStateOf<String?>(null) }
    var toastBody by remember { mutableStateOf<String?>(null) }
    var forgetTcpTarget by remember { mutableStateOf<TcpDisplayEntry?>(null) }
    var forgetBleTarget by remember { mutableStateOf<BleDeviceInfo?>(null) }

    val isDone = connectStage == ConnectStage.DONE || connectStage == ConnectStage.READY
    val busy = connectStage.isBusy || (connectStage == ConnectStage.IDLE &&
        (status == SessionStatus.CONNECTING || status == SessionStatus.SYNCING))
    val showProgress = busy || isDone
    val effectiveError = error?.takeIf { it.isNotBlank() } ?: linkState.lastError?.takeIf { it.isNotBlank() }
    val isFailed = !showProgress && (effectiveError != null || linkState.btOff || linkState.needsPairing || linkState.needsBluetoothPermission)

    // Determine whether the top card is showing a transient target different from `lastRadio` (RadioCard.tsx:31-42)
    val hasActiveTarget = !activeTargetLabel.isNullOrBlank() && (showProgress || isFailed)
    val targetMatchesLast = remember(hasActiveTarget, activeTargetLabel, lastRadio) {
        if (!hasActiveTarget || lastRadio == null) {
            false
        } else {
            val t = activeTargetLabel!!.trim()
            val formattedTcp = lastRadio.tcpHost?.let { AppSettingsStore.formatTcpAddress(it, lastRadio.tcpPort) }
            val hostPortTcp = lastRadio.tcpHost?.let { formatHostPort(it, lastRadio.tcpPort) }
            t.equals(lastRadio.name, ignoreCase = true) ||
                t.equals(displayBleName(lastRadio.name), ignoreCase = true) ||
                (!lastRadio.address.isNullOrBlank() && t.equals(lastRadio.address, ignoreCase = true)) ||
                (!lastRadio.tcpHost.isNullOrBlank() && (
                    t.equals(lastRadio.tcpHost, ignoreCase = true) ||
                        t.equals(formattedTcp, ignoreCase = true) ||
                        t.equals(hostPortTcp, ignoreCase = true)
                    ))
        }
    }
    val isTransientTarget = hasActiveTarget && !targetMatchesLast
    val cardKind = remember(isTransientTarget, activeTargetLabel, lastRadio, activeTab) {
        when {
            !isTransientTarget && lastRadio != null -> lastRadio.kind
            !activeTargetLabel.isNullOrBlank() -> {
                val t = activeTargetLabel.trim()
                when {
                    t.startsWith("TCP ", ignoreCase = true) -> "tcp"
                    t.equals("MeshCore-demo", ignoreCase = true) ||
                        t.equals("Ommesh demo", ignoreCase = true) ||
                        t.equals("Demo", ignoreCase = true) -> "demo"
                    t.startsWith("BLE ", ignoreCase = true) -> "ble"
                    AppSettingsStore.parseTcpAddress(t) != null && activeTab == "tcp" -> "tcp"
                    else -> activeTab
                }
            }
            else -> lastRadio?.kind ?: activeTab
        }
    }

    // Auto-start BLE scan when Bluetooth tab is open and idle (matching ConnectorPanel.tsx)
    LaunchedEffect(activeTab, showProgress) {
        if (activeTab == "ble" && !showProgress && !scanning && bleDevices.isEmpty() && bleError == null) {
            onStartBleScan()
        }
    }

    // 2s quiet settle timer matching QUIET_MS in ConnectorPanel.tsx
    LaunchedEffect(activeTab, scanning) {
        if (activeTab == "ble" && scanning) {
            scanSettled = false
            delay(2_000)
            scanSettled = true
        } else if (activeTab == "ble" && !scanning) {
            scanSettled = true
        }
    }

    // Auto-dismiss signal toast after 3.2s
    LaunchedEffect(toastTitle, toastBody) {
        if (toastTitle != null) {
            delay(3_200)
            toastTitle = null
            toastBody = null
        }
    }

    // Load bundled privacy policy off the UI thread when opened
    val privacyFallback = i18n("radio.about.note")
    LaunchedEffect(showPrivacy, privacyFallback) {
        if (showPrivacy && privacyText == null) {
            privacyText = withContext(Dispatchers.IO) {
                loadPrivacyPlainText(context, privacyFallback)
            }
        }
    }

    val tabs = remember(lang) {
        listOf(
            SegmentedTab("ble", OmmeshI18n.t("connect.transport.bluetooth", lang = lang), OmmeshIcons.Bluetooth),
            SegmentedTab("tcp", OmmeshI18n.t("connect.transport.wifi", lang = lang), OmmeshIcons.Wifi),
            SegmentedTab("demo", OmmeshI18n.t("connect.transport.demo", lang = lang), OmmeshIcons.Play)
        )
    }

    val showCard = (!addMode && lastRadio != null) || showProgress || isFailed
    val cardBleAddress = if (!isTransientTarget && lastRadio?.kind == "ble") lastRadio.address else null
    val cardBleRssi = remember(cardBleAddress, bleDevices) {
        if (cardBleAddress != null) {
            bleDevices.find { it.address.equals(cardBleAddress, ignoreCase = true) }?.rssi
        } else null
    }
    val showCardSignal = !showProgress && !isTransientTarget && lastRadio?.kind == "ble" && activeTab == "ble" &&
        (cardBleRssi != null || scanSettled)

    val effectiveRememberedBle = remember(rememberedBle, appPrefs.rememberedBle) {
        if (rememberedBle.isNotEmpty()) rememberedBle else appPrefs.rememberedBle
    }
    val effectiveStoreTcp = remember(rememberedTcpEntries, appPrefs.rememberedTcp) {
        if (rememberedTcpEntries.isNotEmpty()) rememberedTcpEntries else appPrefs.rememberedTcp
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            // .connect-brand (or Add Radio back header)
            if (addMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OmmeshIconButton(onClick = { onCancelAdd?.invoke() }) {
                        OmmeshIcon(
                            imageVector = OmmeshIcons.Back,
                            tint = c.text,
                            size = 20.dp,
                            contentDescription = i18n("common.back")
                        )
                    }
                    Text(
                        text = i18n("connect.multi.addTitle"),
                        color = c.text,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (!connectedRadiosSummary.isNullOrBlank()) {
                    val stripShape = c.shape(10.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(stripShape)
                            .background(c.accentSubtle)
                            .border(1.dp, c.accent.copy(alpha = 0.30f), stripShape)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(c.shape(999.dp))
                                .background(c.success)
                        )
                        Text(
                            text = i18n("connect.multi.stayConnected", "names" to connectedRadiosSummary),
                            color = c.text,
                            fontSize = 12.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OmmeshAppIcon(size = 28.dp)
                    Text(
                        text = "Ommesh",
                        color = c.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // .connect-card (RadioCard.tsx)
            if (showCard) {
                val fallbackRadioTitle = i18n("connect.rail.theRadio")
                val cardName = when {
                    !answeredName.isNullOrBlank() && (connectStage == ConnectStage.HISTORY || isDone) -> answeredName
                    isTransientTarget -> {
                        val cleaned = activeTargetLabel!!.removePrefix("BLE ").removePrefix("TCP ").trim()
                        if (cardKind == "ble") displayBleName(cleaned) else cleaned
                    }
                    lastRadio == null -> fallbackRadioTitle
                    lastRadio.kind == "ble" -> displayBleName(lastRadio.name)
                    else -> lastRadio.name
                }
                val cardDetail = when {
                    isTransientTarget -> ""
                    lastRadio?.kind == "demo" -> "${i18n("connect.transport.demo")} · ${i18n("connect.device.noHardware")}"
                    lastRadio?.kind == "demo_phone" -> i18n("connect.device.sharesRadio", "name" to "demo")
                    else -> lastRadio?.detail.orEmpty()
                }
                val (errHeadline, errMore) = remember(effectiveError) {
                    if (effectiveError.isNullOrBlank()) "" to "" else splitErrorMessage(effectiveError)
                }
                val cardBorder = when {
                    isFailed -> c.danger.copy(alpha = 0.6f)
                    isDone -> c.success.copy(alpha = 0.6f)
                    else -> c.borderStrong
                }
                val iconBg = when {
                    isFailed -> c.dangerSubtle
                    isDone -> c.successSubtle
                    else -> c.accentSubtle
                }
                val iconTint = when {
                    isFailed -> c.danger
                    isDone -> c.success
                    else -> c.accent
                }
                val cardIcon = when {
                    isFailed && linkState.needsPairing -> OmmeshIcons.Lock
                    isFailed -> OmmeshIcons.Alert
                    isDone -> OmmeshIcons.Check
                    cardKind == "tcp" -> OmmeshIcons.Wifi
                    cardKind == "demo" -> {
                        if (cardName.equals("Ommesh demo", ignoreCase = true)) OmmeshIcons.Phone else OmmeshIcons.Play
                    }
                    else -> OmmeshIcons.Bluetooth
                }
                val busySubtitle = when {
                    linkState.reconnecting && linkState.attempt > 0 ->
                        i18n("connect.status.reconnectingAttempt", "attempt" to linkState.attempt)
                    linkState.connectTry > 1 ->
                        i18n(
                            "connect.card.attempt",
                            "attempt" to linkState.connectTry,
                            "tries" to linkState.connectMaxTries.coerceAtLeast(1)
                        )
                    else -> i18n("connect.card.connecting")
                }
                val failedHeadline = when {
                    errHeadline.isNotBlank() -> errHeadline
                    linkState.needsBluetoothPermission -> i18n("connect.error.blePermission")
                    linkState.btOff -> i18n("connect.error.bluetoothOff")
                    linkState.needsPairing -> i18n("connect.pair.cardTitle")
                    else -> i18n("connect.status.disconnected")
                }

                Surface(
                    color = c.elevated,
                    shape = c.shape(8.dp),
                    border = BorderStroke(1.dp, cardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // .connect-card-top
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(c.shape(8.dp))
                                    .background(iconBg),
                                contentAlignment = Alignment.Center
                            ) {
                                OmmeshIcon(cardIcon, tint = iconTint, size = 20.dp)
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(1.dp)
                            ) {
                                Text(
                                    text = cardName,
                                    color = c.text,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val subText = when {
                                    isDone -> i18n("connect.card.connected")
                                    busy -> busySubtitle
                                    isFailed -> failedHeadline
                                    else -> cardDetail
                                }
                                if (subText.isNotBlank()) {
                                    Text(
                                        text = subText,
                                        color = when {
                                            isFailed -> c.danger
                                            isDone -> c.success
                                            else -> c.textMuted
                                        },
                                        fontSize = 12.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (showCardSignal) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(c.shape(8.dp))
                                        .clickable {
                                            if (cardBleRssi == null) {
                                                toastTitle = OmmeshI18n.t("connect.signal.quiet", lang = lang)
                                                toastBody = OmmeshI18n.t("connect.signal.quietWhy", lang = lang)
                                            } else {
                                                val bars = rssiToBars(cardBleRssi)
                                                toastTitle = OmmeshI18n.t("connect.signal.card", "value" to cardBleRssi, lang = lang)
                                                toastBody = OmmeshI18n.t("connect.signal.bars", "level" to bars, lang = lang)
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    SignalBars(
                                        bars = cardBleRssi?.let { rssiToBars(it) } ?: 0,
                                        large = true,
                                        quiet = cardBleRssi == null
                                    )
                                }
                            }
                        }

                        if (showProgress) {
                            val reached = when (connectStage) {
                                ConnectStage.TRANSPORT -> 0
                                ConnectStage.HELLO -> 1
                                ConnectStage.HISTORY -> 2
                                ConnectStage.DONE, ConnectStage.READY -> 3
                                ConnectStage.IDLE -> if (status == SessionStatus.SYNCING) 1 else 0
                            }
                            val firstStepLabel = when (cardKind) {
                                "demo" -> i18n("connect.step.demo")
                                "tcp" -> i18n(
                                    "connect.step.tcp",
                                    "address" to (
                                        if (isTransientTarget) cardName
                                        else lastRadio?.tcpHost ?: i18n("connect.rail.theRadio")
                                        )
                                )
                                else -> i18n("connect.step.ble")
                            }
                            val stepLabel = when (reached) {
                                0 -> firstStepLabel
                                1 -> i18n("connect.step.hello")
                                2 -> i18n("connect.step.history")
                                else -> i18n("connect.step.done")
                            }
                            val stepCounter = if (!isDone && linkState.connectTry > 1) {
                                i18n(
                                    "connect.card.attempt",
                                    "attempt" to linkState.connectTry,
                                    "tries" to linkState.connectMaxTries.coerceAtLeast(1)
                                )
                            } else {
                                i18n("connect.step.count", "step" to (reached + 1).coerceAtMost(3))
                            }
                            ConnectStepsBar(
                                reached = reached,
                                done = isDone,
                                stepLabel = stepLabel,
                                stepCounter = stepCounter
                            )
                            OmmeshButton(
                                onClick = onCancelConnect,
                                enabled = !isDone,
                                size = OmmeshButtonSize.LG,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = i18n("connect.card.cancel"),
                                    color = if (isDone) c.textFaint else c.text,
                                    fontSize = 15.sp
                                )
                            }
                        } else if (isFailed) {
                            // Dedicated Bluetooth-off / Needs-pairing hints, else generic connector hint (RadioCard.tsx)
                            when {
                                linkState.btOff -> {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(c.shape(6.dp))
                                            .background(c.panel)
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OmmeshIcon(OmmeshIcons.Bluetooth, tint = c.warning, size = 16.dp)
                                        Text(
                                            text = i18n("connect.error.bluetoothOff"),
                                            color = c.textMuted,
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp
                                        )
                                    }
                                }
                                linkState.needsPairing -> {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(c.shape(6.dp))
                                            .background(c.panel)
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OmmeshIcon(
                                            OmmeshIcons.Lock,
                                            tint = c.warning,
                                            size = 16.dp,
                                            modifier = Modifier.padding(top = 1.dp)
                                        )
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                text = i18n("connect.pair.cardTitle"),
                                                color = c.text,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Text(
                                                text = "${i18n("connect.pair.cardLabel")} · ${i18n("connect.pair.once")}",
                                                color = c.textMuted,
                                                fontSize = 12.sp,
                                                lineHeight = 17.sp
                                            )
                                        }
                                    }
                                }
                                else -> {
                                    val hintText = when (cardKind) {
                                        "ble" -> i18n("connect.hint.ble")
                                        "tcp" -> i18n("connect.hint.tcp")
                                        else -> null
                                    }
                                    if (errMore.isEmpty() && hintText != null) {
                                        Text(
                                            text = hintText,
                                            color = c.textMuted,
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp
                                        )
                                    }
                                }
                            }
                            if (showErrorDetails && errMore.isNotEmpty()) {
                                Text(
                                    text = errMore,
                                    color = c.textFaint,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(c.shape(4.dp))
                                        .background(c.panel)
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                OmmeshButton(
                                    onClick = if (linkState.needsBluetoothPermission) onAllowBleConnection else onConnectLast,
                                    variant = OmmeshButtonVariant.PRIMARY
                                ) {
                                    Text(
                                        text = i18n(if (linkState.needsBluetoothPermission) permissionActionKey else "connect.card.retry"),
                                        color = c.accentContrast,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    if (errMore.isNotEmpty()) {
                                        Text(
                                            text = if (showErrorDetails) i18n("connect.card.less") else i18n("connect.card.more"),
                                            color = c.accent,
                                            fontSize = 12.sp,
                                            modifier = Modifier.clickable { showErrorDetails = !showErrorDetails }
                                        )
                                    }
                                    if (isTransientTarget || lastRadio == null) {
                                        Text(
                                            text = i18n("connect.card.close"),
                                            color = c.accent,
                                            fontSize = 12.sp,
                                            modifier = Modifier.clickable {
                                                showErrorDetails = false
                                                onCloseTarget()
                                            }
                                        )
                                    }
                                }
                            }
                        } else {
                            OmmeshButton(
                                onClick = onConnectLast,
                                variant = OmmeshButtonVariant.PRIMARY,
                                size = OmmeshButtonSize.LG,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = i18n("connect.card.connect"),
                                    color = c.accentContrast,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            if (lastRadio != null && !isTransientTarget) {
                                HorizontalDivider(color = c.border, thickness = 1.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .toggleable(autoConnect, role = Role.Switch, onValueChange = onAutoConnectChange)
                                        .padding(top = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = i18n("connect.autoConnect"),
                                        color = c.textMuted,
                                        fontSize = 13.sp
                                    )
                                    OmmeshSwitch(
                                        checked = autoConnect,
                                        onCheckedChange = null
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // .connect-ways
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OmmeshSegmentedControl(
                    tabs = tabs,
                    selectedId = activeTab,
                    onSelect = { activeTab = it }
                )

                when (activeTab) {
                    "ble" -> {
                        val hiddenAddr = if (showCard && cardKind == "ble") cardBleAddress else null
                        val (radioRows, phoneRows) = remember(bleDevices, effectiveRememberedBle, hiddenAddr) {
                            mergeBleDevicesForDisplay(bleDevices, effectiveRememberedBle, hiddenAddr)
                        }
                        // .connect-panel-head
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = (if (showCard) i18n("connect.list.otherNearby") else i18n("connect.list.nearby")).uppercase(),
                                color = c.textFaint,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.7.sp
                            )
                            if (!showProgress) {
                                if (scanning) {
                                    val pulse = rememberInfiniteTransition(label = "scanDot")
                                    val dotAlpha by pulse.animateFloat(
                                        initialValue = 1f,
                                        targetValue = 0.25f,
                                        animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
                                        label = "dotAlpha"
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.clickable { onStopBleScan() }
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .alpha(dotAlpha)
                                                .clip(c.shape(3.dp))
                                                .background(c.accent)
                                        )
                                        Text(
                                            text = i18n("connect.list.looking"),
                                            color = c.textFaint,
                                            fontSize = 12.sp
                                        )
                                    }
                                } else {
                                    Text(
                                        text = i18n("connect.scan.again"),
                                        color = c.accent,
                                        fontSize = 12.sp,
                                        modifier = Modifier.clickable { onStartBleScan() }
                                    )
                                }
                            }
                        }

                        // .device-list
                        val listShape = c.shape(4.dp)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(listShape)
                                .border(1.dp, c.border, listShape)
                                .background(c.bg)
                        ) {
                            if (radioRows.isEmpty()) {
                                Text(
                                    text = if (scanning) {
                                        i18n("connect.list.empty")
                                    } else {
                                        i18n("connect.scan.none")
                                    },
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(12.dp)
                                )
                            } else {
                                radioRows.forEachIndexed { idx, item ->
                                    if (idx > 0) HorizontalDivider(color = c.border, thickness = 1.dp)
                                    val dev = item.device
                                    val detail = if (dev.connected && dev.rssi == null) {
                                        "${dev.address} · ${i18n("connect.device.connectedToPhone")}"
                                    } else {
                                        dev.address
                                    }
                                    val canForget = item.remembered && !dev.bonded
                                    val isAlreadyConnected = dev.address.trim().uppercase() in connectedBleAddresses
                                    DeviceListRow(
                                        icon = OmmeshIcons.Bluetooth,
                                        name = displayBleName(dev.name),
                                        detail = detail,
                                        bars = if (item.heard) dev.rssi?.let { rssiToBars(it) } else null,
                                        faint = !item.heard && !isAlreadyConnected,
                                        connectedBadge = isAlreadyConnected,
                                        onClick = { onConnectBle(dev) },
                                        onLongClick = if (canForget) { { forgetBleTarget = dev } } else null
                                    )
                                }
                            }

                            // Collapsible "N more" section for phones sharing a radio (ConnectorPanel.tsx:193-209)
                            if (phoneRows.isNotEmpty()) {
                                HorizontalDivider(color = c.border, thickness = 1.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { showMorePhones = !showMorePhones }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Box(modifier = Modifier.width(20.dp), contentAlignment = Alignment.Center) {
                                        OmmeshIcon(OmmeshIcons.Plus, tint = c.textMuted, size = 16.dp)
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = i18n("connect.list.more", count = phoneRows.size),
                                            color = c.textMuted,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = i18n("connect.list.morePhones"),
                                            color = c.textMuted,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    OmmeshIcon(
                                        imageVector = OmmeshIcons.ChevronDown,
                                        tint = c.textFaint,
                                        size = 16.dp,
                                        modifier = Modifier.graphicsLayer {
                                            rotationZ = if (showMorePhones) 180f else 0f
                                        }
                                    )
                                }
                                if (showMorePhones) {
                                    phoneRows.forEach { item ->
                                        HorizontalDivider(color = c.border, thickness = 1.dp)
                                        val dev = item.device
                                        val shared = sharedBleRadioName(dev.name)
                                        val subtitle = if (shared != null) {
                                            i18n("connect.device.sharesRadio", "name" to shared)
                                        } else {
                                            i18n("connect.device.phoneShares")
                                        }
                                        val canForget = item.remembered && !dev.bonded
                                        DeviceListRow(
                                            icon = OmmeshIcons.Phone,
                                            name = shownBlePhoneName(dev.name),
                                            detail = subtitle,
                                            bars = if (item.heard) dev.rssi?.let { rssiToBars(it) } else null,
                                            faint = !item.heard,
                                            nested = true,
                                            onClick = { onConnectBle(dev) },
                                            onLongClick = if (canForget) { { forgetBleTarget = dev } } else null
                                        )
                                    }
                                }
                            }
                        }

                        // Location-off warning when BLE scan finished empty and Android Location is disabled
                        if (bleDevices.isEmpty() && !scanning && locationDisabled) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(c.shape(6.dp))
                                    .background(c.warningSubtle)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OmmeshIcon(OmmeshIcons.Location, tint = c.warning, size = 16.dp)
                                Text(
                                    text = i18n("connect.error.locationOff"),
                                    color = c.text,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp
                                )
                            }
                        }

                        if (!bleError.isNullOrBlank()) {
                            Text(
                                text = bleError,
                                color = c.danger,
                                fontSize = 12.sp
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = if (showTip) i18n("connect.tips.close") else i18n("connect.tips.open"),
                                color = c.accent,
                                fontSize = 12.sp,
                                modifier = Modifier.clickable { showTip = !showTip }
                            )
                            if (showTip) {
                                Text(
                                    text = i18n("connect.tips.ble"),
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp
                                )
                            }
                        }
                    }

                    "tcp" -> {
                        val visibleTcp = remember(effectiveStoreTcp, rememberedTcp, showCard, cardKind, lastRadio) {
                            val hiddenHost = if (showCard && cardKind == "tcp" && !isTransientTarget) lastRadio?.tcpHost else null
                            val hiddenPort = lastRadio?.tcpPort ?: AppSettingsStore.DEFAULT_TCP_PORT
                            mergeTcpEntriesForDisplay(effectiveStoreTcp, rememberedTcp, hiddenHost, hiddenPort)
                        }
                        if (visibleTcp.isNotEmpty()) {
                            val listShape = c.shape(4.dp)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(listShape)
                                    .border(1.dp, c.border, listShape)
                                    .background(c.bg)
                            ) {
                                visibleTcp.forEachIndexed { idx, entry ->
                                    if (idx > 0) HorizontalDivider(color = c.border, thickness = 1.dp)
                                    val isAlreadyConnected = entry.id.lowercase() in connectedTcpIds
                                    DeviceListRow(
                                        icon = OmmeshIcons.Wifi,
                                        name = entry.title,
                                        detail = entry.subtitle,
                                        bars = null,
                                        connectedBadge = isAlreadyConnected,
                                        onClick = { onConnectTcp(entry.host, entry.port) },
                                        onLongClick = { forgetTcpTarget = entry }
                                    )
                                }
                            }
                        }

                        val parsedInput = remember(tcpInput) { parseTcpAddress(tcpInput) }
                        val submitTcp = {
                            parsedInput?.let { (host, port) -> onConnectTcp(host, port) }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OmmeshTextInput(
                                value = tcpInput,
                                onValueChange = { tcpInput = it },
                                placeholder = i18n("connect.address.placeholder"),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Go
                                ),
                                keyboardActions = KeyboardActions(onGo = { submitTcp() }),
                                modifier = Modifier.weight(1f)
                            )
                            OmmeshButton(
                                onClick = { submitTcp() },
                                variant = OmmeshButtonVariant.PRIMARY,
                                enabled = parsedInput != null && !showProgress
                            ) {
                                Text(
                                    text = i18n("connect.address.connect"),
                                    color = c.accentContrast,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                        Text(
                            text = i18n("connect.describe.tcp"),
                            color = c.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }

                    "demo" -> {
                        val cardDemoName = when {
                            !showCard || cardKind != "demo" -> null
                            isTransientTarget -> activeTargetLabel?.trim()
                            else -> lastRadio?.name
                        }
                        val hideDirectDemo = cardDemoName != null &&
                            !cardDemoName.equals("Ommesh demo", ignoreCase = true)
                        val hidePhoneDemo = cardDemoName != null &&
                            cardDemoName.equals("Ommesh demo", ignoreCase = true)

                        if (!hideDirectDemo || !hidePhoneDemo) {
                            val listShape = c.shape(4.dp)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(listShape)
                                    .border(1.dp, c.border, listShape)
                                    .background(c.bg)
                            ) {
                                if (!hideDirectDemo) {
                                    DeviceListRow(
                                        icon = OmmeshIcons.Play,
                                        name = "MeshCore-demo",
                                        detail = i18n("connect.device.noHardware"),
                                        bars = rssiToBars(-42),
                                        connectedBadge = connectedDemo,
                                        onClick = onConnectDemo
                                    )
                                }
                                if (!hideDirectDemo && !hidePhoneDemo) {
                                    HorizontalDivider(color = c.border, thickness = 1.dp)
                                }
                                if (!hidePhoneDemo) {
                                    DeviceListRow(
                                        icon = OmmeshIcons.Phone,
                                        name = "Ommesh demo",
                                        detail = i18n("connect.device.sharesRadio", "name" to "demo"),
                                        bars = rssiToBars(-55),
                                        onClick = onConnectDemoPhone
                                    )
                                }
                            }
                        }
                        Text(
                            text = i18n("connect.describe.demo"),
                            color = c.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            // .connect-foot
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = i18n("app.privacy.title"),
                    color = c.textFaint,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(c.shape(4.dp))
                        .clickable { showPrivacy = true }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        // ToastHost for CardSignalBars tap
        AnimatedVisibility(
            visible = toastTitle != null,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(200)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 20.dp)
        ) {
            Surface(
                color = c.elevated,
                shape = c.shape(8.dp),
                border = BorderStroke(1.dp, c.borderStrong),
                shadowElevation = 6.dp
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = toastTitle.orEmpty(),
                        color = c.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    if (!toastBody.isNullOrBlank()) {
                        Text(
                            text = toastBody.orEmpty(),
                            color = c.textMuted,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
    }

    // Forget remembered BLE radio confirmation dialog
    val bleToForget = forgetBleTarget
    if (bleToForget != null) {
        val label = if (bleToForget.role == BleDeviceRole.PHONE) {
            shownBlePhoneName(bleToForget.name)
        } else {
            displayBleName(bleToForget.name)
        }
        AlertDialog(
            onDismissRequest = { forgetBleTarget = null },
            shape = c.shape(12.dp),
            containerColor = c.elevated,
            titleContentColor = c.text,
            textContentColor = c.textMuted,
            title = { Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = { Text(bleToForget.address, fontFamily = FontFamily.Monospace, fontSize = 12.5.sp) },
            confirmButton = {
                OmmeshButton(
                    onClick = {
                        onForgetBle(bleToForget.address)
                        if (rememberedBle.isEmpty()) {
                            AppSettingsStore.forgetBle(bleToForget.address)
                        }
                        forgetBleTarget = null
                    },
                    variant = OmmeshButtonVariant.DANGER
                ) {
                    Text(i18n("connect.list.forget"), color = c.danger, fontSize = 13.sp)
                }
            },
            dismissButton = {
                OmmeshButton(onClick = { forgetBleTarget = null }) {
                    Text(i18n("common.cancel"), color = c.text, fontSize = 13.sp)
                }
            }
        )
    }

    // Forget remembered TCP address confirmation dialog
    val tcpToForget = forgetTcpTarget
    if (tcpToForget != null) {
        AlertDialog(
            onDismissRequest = { forgetTcpTarget = null },
            shape = c.shape(12.dp),
            containerColor = c.elevated,
            titleContentColor = c.text,
            textContentColor = c.textMuted,
            title = { Text(tcpToForget.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    text = tcpToForget.subtitle.ifBlank { tcpToForget.id },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.5.sp
                )
            },
            confirmButton = {
                OmmeshButton(
                    onClick = {
                        onForgetTcp(tcpToForget.forgetKey)
                        if (tcpToForget.fromStore && rememberedTcpEntries.isEmpty()) {
                            AppSettingsStore.forgetTcp(tcpToForget.id)
                        }
                        forgetTcpTarget = null
                    },
                    variant = OmmeshButtonVariant.DANGER
                ) {
                    Text(i18n("connect.list.forget"), color = c.danger, fontSize = 13.sp)
                }
            },
            dismissButton = {
                OmmeshButton(onClick = { forgetTcpTarget = null }) {
                    Text(i18n("common.cancel"), color = c.text, fontSize = 13.sp)
                }
            }
        )
    }

    if (showPrivacy) {
        AlertDialog(
            onDismissRequest = { showPrivacy = false },
            shape = c.shape(12.dp),
            containerColor = c.elevated,
            titleContentColor = c.text,
            textContentColor = c.textMuted,
            title = { Text(i18n("app.privacy.title"), fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = privacyText ?: i18n("common.loading"),
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }
            },
            confirmButton = {
                OmmeshButton(onClick = { showPrivacy = false }, variant = OmmeshButtonVariant.PRIMARY) {
                    Text(i18n("common.close"), color = c.accentContrast, fontSize = 13.sp)
                }
            }
        )
    }
}

@Composable
private fun ConnectStepsBar(
    reached: Int,
    done: Boolean,
    stepLabel: String,
    stepCounter: String
) {
    val c = LocalOmmeshColors.current
    // Keyed by `reached` so each new active segment begins its shimmer smoothly from the left edge,
    // matching CSS `.connect-steps-bar i.now::after` (apps/web/src/styles/connect.css).
    val slideState = if (!done) {
        key(reached) {
            val slideAnim = rememberInfiniteTransition(label = "stepSlide")
            slideAnim.animateFloat(
                initialValue = -0.45f,
                targetValue = 1.05f,
                animationSpec = infiniteRepeatable(
                    animation = tween(1300, easing = EaseInOut),
                    repeatMode = RepeatMode.Restart
                ),
                label = "slideProgress"
            )
        }
    } else {
        null
    }
    val clipSegmentPath = remember { Path() }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
        ) {
            val gapPx = 4.dp.toPx()
            val radiusPx = if (c.isSquareLook) 0f else 2.dp.toPx()
            val corner = CornerRadius(radiusPx, radiusPx)
            val segW = ((size.width - gapPx * 2f) / 3f).coerceAtLeast(0f)
            val segH = size.height
            val slide = slideState?.value ?: 0f

            for (i in 0..2) {
                val left = i * (segW + gapPx)
                val trackColor = when {
                    done -> c.success
                    i < reached -> c.accent
                    else -> c.borderStrong
                }
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(left, 0f),
                    size = Size(segW, segH),
                    cornerRadius = corner
                )
                if (!done && i == reached && segW > 0f) {
                    val pillW = segW * 0.45f
                    val pillLeft = left + segW * slide
                    clipSegmentPath.reset()
                    clipSegmentPath.addRoundRect(
                        RoundRect(
                            left = left,
                            top = 0f,
                            right = left + segW,
                            bottom = segH,
                            cornerRadius = corner
                        )
                    )
                    clipPath(clipSegmentPath) {
                        drawRoundRect(
                            color = c.accent,
                            topLeft = Offset(pillLeft, 0f),
                            size = Size(pillW, segH),
                            cornerRadius = corner
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stepLabel,
                color = c.textMuted,
                fontSize = 12.sp
            )
            Text(
                text = stepCounter,
                color = c.textMuted,
                fontSize = 12.sp
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeviceListRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    name: String,
    detail: String,
    bars: Int?,
    faint: Boolean = false,
    nested: Boolean = false,
    connectedBadge: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .let { m ->
                if (onLongClick != null) {
                    m.combinedClickable(onClick = onClick, onLongClick = onLongClick)
                } else {
                    m.clickable(onClick = onClick)
                }
            }
            .padding(
                start = if (nested) 28.dp else 12.dp,
                end = 12.dp,
                top = 10.dp,
                bottom = 10.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(modifier = Modifier.width(20.dp), contentAlignment = Alignment.Center) {
            OmmeshIcon(icon, tint = c.textMuted, size = 16.dp)
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .alpha(if (faint) 0.7f else 1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = name,
                color = c.text,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    color = c.textMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (connectedBadge) {
            val badgeShape = c.shape(999.dp)
            Surface(
                color = c.successSubtle,
                shape = badgeShape,
                border = BorderStroke(1.dp, c.success.copy(alpha = 0.4f))
            ) {
                Text(
                    text = i18n("connect.multi.connectedBadge"),
                    color = c.success,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        } else if (bars != null && !faint) {
            SignalBars(bars = bars)
        }
    }
}
