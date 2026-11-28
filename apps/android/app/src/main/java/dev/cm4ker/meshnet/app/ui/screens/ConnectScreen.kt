package dev.cm4ker.meshnet.app.ui.screens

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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.radio.BleDeviceInfo
import dev.cm4ker.meshnet.app.ui.components.OmmeshAppIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonSize
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonVariant
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcons
import dev.cm4ker.meshnet.app.ui.components.OmmeshSegmentedControl
import dev.cm4ker.meshnet.app.ui.components.OmmeshSwitch
import dev.cm4ker.meshnet.app.ui.components.OmmeshTextInput
import dev.cm4ker.meshnet.app.ui.components.SegmentedTab
import dev.cm4ker.meshnet.app.ui.components.SignalBars
import dev.cm4ker.meshnet.app.ui.components.rssiToBars
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlinx.coroutines.delay

fun displayBleName(raw: String): String {
    val stripped = raw.removePrefix("MeshCore-").trim()
    return stripped.ifEmpty { raw }
}

data class LastRadioInfo(
    val kind: String, // "ble" | "tcp" | "demo"
    val name: String,
    val detail: String,
    val address: String? = null,
    val tcpHost: String? = null,
    val tcpPort: Int = 5000
)

/**
 * Validates `host` or `host:port` matching web `addressDevice()` in `transports/index.ts`.
 */
fun parseTcpAddress(raw: String): Pair<String, Int>? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
    val colonIdx = trimmed.lastIndexOf(':')
    if (colonIdx == 0) return null
    return if (colonIdx > 0) {
        val host = trimmed.substring(0, colonIdx).trim()
        val portStr = trimmed.substring(colonIdx + 1).trim()
        val port = portStr.toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) null else host to port
    } else {
        trimmed to 5000
    }
}

private fun splitErrorMessage(error: String): Pair<String, String> {
    val match = Regex("[.!?]\\s").find(error) ?: return error to ""
    val cut = match.range.first + 1
    return error.substring(0, cut).trim() to error.substring(cut).trim()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConnectScreen(
    status: SessionStatus,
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
    onCancelConnect: () -> Unit
) {
    val c = LocalOmmeshColors.current
    var activeTab by rememberSaveable { mutableStateOf(lastRadio?.kind ?: "ble") }
    var tcpInput by rememberSaveable { mutableStateOf("") }
    var showTip by remember { mutableStateOf(false) }
    var showErrorDetails by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    var scanSettled by remember { mutableStateOf(false) }
    var toastTitle by remember { mutableStateOf<String?>(null) }
    var toastBody by remember { mutableStateOf<String?>(null) }
    var forgetTcpTarget by remember { mutableStateOf<String?>(null) }

    val busy = status == SessionStatus.CONNECTING || status == SessionStatus.SYNCING

    // Auto-start BLE scan when Bluetooth tab is open and idle (matching ConnectorPanel.tsx)
    LaunchedEffect(activeTab, busy) {
        if (activeTab == "ble" && !busy && !scanning && bleDevices.isEmpty() && bleError == null) {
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

    val tabs = remember {
        listOf(
            SegmentedTab("ble", "Bluetooth", OmmeshIcons.Bluetooth),
            SegmentedTab("tcp", "Wi-Fi", OmmeshIcons.Wifi),
            SegmentedTab("demo", "Демо", OmmeshIcons.Play)
        )
    }

    val showCard = lastRadio != null || busy || !error.isNullOrBlank()
    val cardBleRssi = remember(lastRadio, bleDevices) {
        if (lastRadio?.kind == "ble" && lastRadio.address != null) {
            bleDevices.find { it.address.equals(lastRadio.address, ignoreCase = true) }?.rssi
        } else null
    }
    val showCardSignal = !busy && lastRadio?.kind == "ble" && activeTab == "ble" &&
        (cardBleRssi != null || scanSettled)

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
            // .connect-brand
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

            // .connect-card (RadioCard.tsx)
            if (showCard) {
                val cardName = when {
                    lastRadio == null -> "Радио"
                    lastRadio.kind == "ble" -> displayBleName(lastRadio.name)
                    else -> lastRadio.name
                }
                val cardDetail = lastRadio?.detail ?: ""
                val isFailed = !busy && !error.isNullOrBlank()
                val (errHeadline, errMore) = remember(error) {
                    if (error.isNullOrBlank()) "" to "" else splitErrorMessage(error)
                }
                val cardBorder = if (isFailed) c.danger.copy(alpha = 0.6f) else c.borderStrong
                val iconBg = if (isFailed) c.dangerSubtle else c.accentSubtle
                val iconTint = if (isFailed) c.danger else c.accent
                val cardIcon = when {
                    isFailed -> OmmeshIcons.Alert
                    lastRadio?.kind == "tcp" -> OmmeshIcons.Wifi
                    lastRadio?.kind == "demo" -> OmmeshIcons.Play
                    else -> OmmeshIcons.Bluetooth
                }

                Surface(
                    color = c.elevated,
                    shape = RoundedCornerShape(8.dp),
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
                                    .clip(RoundedCornerShape(8.dp))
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
                                Text(
                                    text = when {
                                        busy -> "Подключение…"
                                        isFailed -> errHeadline.ifBlank { "Не удалось подключиться" }
                                        else -> cardDetail
                                    },
                                    color = if (isFailed) c.danger else c.textMuted,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (showCardSignal) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            if (cardBleRssi == null) {
                                                toastTitle = "Радио не слышно"
                                                toastBody = "Оно выключено, далеко или подключено к другому телефону."
                                            } else {
                                                val bars = rssiToBars(cardBleRssi)
                                                toastTitle = "Bluetooth до радио: $cardBleRssi дБм"
                                                toastBody = "Сигнал: $bars из 4"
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

                        if (busy) {
                            // 3-segment .connect-steps-bar with sliding shimmer matching connect.css
                            val reached = if (status == SessionStatus.SYNCING) 1 else 0
                            val firstStepLabel = when (lastRadio?.kind) {
                                "demo" -> "Запуск демо"
                                "tcp" -> "Соединение с ${lastRadio.tcpHost ?: "радио"}"
                                else -> "Связь по Bluetooth"
                            }
                            val stepLabels = listOf(firstStepLabel, "Запрос к радио", "Открываются сохранённые чаты")
                            val slideAnim = rememberInfiniteTransition(label = "stepSlide")
                            val slideProgress by slideAnim.animateFloat(
                                initialValue = -0.45f,
                                targetValue = 1.05f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(1300, easing = EaseInOut),
                                    repeatMode = RepeatMode.Restart
                                ),
                                label = "slideProgress"
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    for (i in 0..2) {
                                        BoxWithConstraints(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(4.dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(if (i < reached) c.accent else c.borderStrong)
                                        ) {
                                            if (i == reached) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxHeight()
                                                        .width(maxWidth * 0.45f)
                                                        .offset(x = maxWidth * slideProgress)
                                                        .clip(RoundedCornerShape(2.dp))
                                                        .background(c.accent)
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
                                        text = stepLabels[reached.coerceIn(0, 2)],
                                        color = c.textMuted,
                                        fontSize = 12.sp
                                    )
                                    Text(
                                        text = "${reached + 1} / 3",
                                        color = c.textMuted,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                            OmmeshButton(
                                onClick = onCancelConnect,
                                size = OmmeshButtonSize.LG,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Отмена", color = c.text, fontSize = 15.sp)
                            }
                        } else if (isFailed) {
                            // Failure hint & expandable monospace details matching RadioCard.tsx
                            val hintText = when (lastRadio?.kind) {
                                "ble" -> "Радио включено и рядом? Оно не должно быть подключено к другому телефону или компьютеру."
                                "tcp" -> "Проверьте адрес и что радио в той же сети."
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
                            if (showErrorDetails && errMore.isNotEmpty()) {
                                Text(
                                    text = errMore,
                                    color = c.textFaint,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(4.dp))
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
                                    onClick = onConnectLast,
                                    variant = OmmeshButtonVariant.PRIMARY
                                ) {
                                    Text(
                                        text = "Повторить",
                                        color = c.accentContrast,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                if (errMore.isNotEmpty()) {
                                    Text(
                                        text = if (showErrorDetails) "Скрыть" else "Подробнее",
                                        color = c.accent,
                                        fontSize = 12.sp,
                                        modifier = Modifier.clickable { showErrorDetails = !showErrorDetails }
                                    )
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
                                    text = "Подключиться",
                                    color = c.accentContrast,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            if (lastRadio != null) {
                                HorizontalDivider(color = c.border, thickness = 1.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onAutoConnectChange(!autoConnect) }
                                        .padding(top = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Подключаться при запуске",
                                        color = c.textMuted,
                                        fontSize = 13.sp
                                    )
                                    OmmeshSwitch(
                                        checked = autoConnect,
                                        onCheckedChange = onAutoConnectChange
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
                        val hiddenAddr = if (showCard && lastRadio?.kind == "ble") lastRadio.address else null
                        val visibleDevices = bleDevices.filterNot {
                            hiddenAddr != null && it.address.equals(hiddenAddr, ignoreCase = true)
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
                                text = if (showCard) "ДРУГИЕ РАДИО РЯДОМ" else "РАДИО РЯДОМ",
                                color = c.textFaint,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.7.sp
                            )
                            if (!busy) {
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
                                                .clip(CircleShape)
                                                .background(c.accent)
                                        )
                                        Text(
                                            text = "поиск",
                                            color = c.textFaint,
                                            fontSize = 12.sp
                                        )
                                    }
                                } else {
                                    Text(
                                        text = "Искать снова",
                                        color = c.accent,
                                        fontSize = 12.sp,
                                        modifier = Modifier.clickable { onStartBleScan() }
                                    )
                                }
                            }
                        }

                        // .device-list
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .border(1.dp, c.border, RoundedCornerShape(4.dp))
                                .background(c.bg)
                        ) {
                            if (visibleDevices.isEmpty()) {
                                Text(
                                    text = if (scanning) {
                                        "Поиск… Включите радио и держите его рядом."
                                    } else {
                                        "Радио не найдено."
                                    },
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(12.dp)
                                )
                            } else {
                                visibleDevices.forEachIndexed { idx, dev ->
                                    if (idx > 0) HorizontalDivider(color = c.border, thickness = 1.dp)
                                    DeviceListRow(
                                        icon = OmmeshIcons.Bluetooth,
                                        name = displayBleName(dev.name),
                                        detail = dev.address,
                                        bars = dev.rssi?.let { rssiToBars(it) },
                                        faint = dev.rssi == null,
                                        onClick = { onConnectBle(dev) }
                                    )
                                }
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
                                text = if (showTip) "Скрыть подсказку" else "Не видно своего радио?",
                                color = c.accent,
                                fontSize = 12.sp,
                                modifier = Modifier.clickable { showTip = !showTip }
                            )
                            if (showTip) {
                                Text(
                                    text = "Радио включено, рядом и не подключено к другому телефону или компьютеру: подключённое к ним радио перестаёт себя показывать.",
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp
                                )
                            }
                        }
                    }

                    "tcp" -> {
                        val hiddenTcp = if (showCard && lastRadio?.kind == "tcp" && !lastRadio.tcpHost.isNullOrBlank()) {
                            "${lastRadio.tcpHost}:${lastRadio.tcpPort}"
                        } else null
                        val visibleTcp = rememberedTcp.filterNot { it.equals(hiddenTcp, ignoreCase = true) }
                        if (visibleTcp.isNotEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(4.dp))
                                    .border(1.dp, c.border, RoundedCornerShape(4.dp))
                                    .background(c.bg)
                            ) {
                                visibleTcp.forEachIndexed { idx, entry ->
                                    if (idx > 0) HorizontalDivider(color = c.border, thickness = 1.dp)
                                    val parsed = parseTcpAddress(entry)
                                    DeviceListRow(
                                        icon = OmmeshIcons.Wifi,
                                        name = entry,
                                        detail = "",
                                        bars = null,
                                        onClick = { parsed?.let { onConnectTcp(it.first, it.second) } },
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
                                placeholder = "192.168.1.50 или radio.local:5000",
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
                                enabled = parsedInput != null && !busy
                            ) {
                                Text(
                                    text = "Подключить",
                                    color = c.accentContrast,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                        Text(
                            text = "Радио в сети, по его адресу. Прошивка компаньона, собранная с Wi-Fi, слушает порт 5000.",
                            color = c.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }

                    "demo" -> {
                        // Hide MeshCore-demo row when Demo radio is already in the top card (ConnectView.tsx:45)
                        val demoInCard = showCard && lastRadio?.kind == "demo"
                        if (!demoInCard) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(4.dp))
                                    .border(1.dp, c.border, RoundedCornerShape(4.dp))
                                    .background(c.bg)
                            ) {
                                DeviceListRow(
                                    icon = OmmeshIcons.Play,
                                    name = "MeshCore-demo",
                                    detail = "без оборудования",
                                    bars = null,
                                    onClick = onConnectDemo
                                )
                            }
                        }
                        Text(
                            text = "Ненастоящее радио, чтобы осмотреться без оборудования.",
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
                    text = "Политика конфиденциальности",
                    color = c.textFaint,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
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
                shape = RoundedCornerShape(8.dp),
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

    if (forgetTcpTarget != null) {
        val target = forgetTcpTarget!!
        AlertDialog(
            onDismissRequest = { forgetTcpTarget = null },
            containerColor = c.elevated,
            titleContentColor = c.text,
            textContentColor = c.textMuted,
            title = { Text(target, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = { Text("Убрать этот адрес из списка сохранённых?", fontSize = 13.sp) },
            confirmButton = {
                OmmeshButton(
                    onClick = {
                        onForgetTcp(target)
                        forgetTcpTarget = null
                    },
                    variant = OmmeshButtonVariant.DANGER
                ) {
                    Text("Забыть", color = c.danger, fontSize = 13.sp)
                }
            },
            dismissButton = {
                OmmeshButton(onClick = { forgetTcpTarget = null }) {
                    Text("Отмена", color = c.text, fontSize = 13.sp)
                }
            }
        )
    }

    if (showPrivacy) {
        AlertDialog(
            onDismissRequest = { showPrivacy = false },
            containerColor = c.elevated,
            titleContentColor = c.text,
            textContentColor = c.textMuted,
            title = { Text("Политика конфиденциальности", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    text = "Ommesh работает напрямую с вашим LoRa-радио по Bluetooth LE или локальному Wi-Fi. История сообщений и контакты хранятся локально на устройстве в базе SQLite и не отправляются на сторонние серверы.",
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                OmmeshButton(onClick = { showPrivacy = false }, variant = OmmeshButtonVariant.PRIMARY) {
                    Text("Понятно", color = c.accentContrast, fontSize = 13.sp)
                }
            }
        )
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
            .padding(horizontal = 12.dp, vertical = 10.dp),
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
        if (bars != null && !faint) {
            SignalBars(bars = bars)
        }
    }
}
