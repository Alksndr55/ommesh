package dev.cm4ker.meshnet.app.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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

@Composable
fun ConnectScreen(
    status: SessionStatus,
    error: String?,
    bleDevices: List<BleDeviceInfo>,
    scanning: Boolean,
    bleError: String?,
    lastRadio: LastRadioInfo?,
    autoConnect: Boolean,
    onAutoConnectChange: (Boolean) -> Unit,
    onStartBleScan: () -> Unit,
    onStopBleScan: () -> Unit,
    onConnectBle: (BleDeviceInfo) -> Unit,
    onConnectTcp: (String, Int) -> Unit,
    onConnectDemo: () -> Unit,
    onConnectLast: () -> Unit,
    onCancelConnect: () -> Unit
) {
    val c = LocalOmmeshColors.current
    var activeTab by rememberSaveable { mutableStateOf(lastRadio?.kind ?: "ble") }
    var tcpInput by rememberSaveable { mutableStateOf("") }
    var showTip by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }

    val busy = status == SessionStatus.CONNECTING || status == SessionStatus.SYNCING

    // Match web ConnectorPanel: auto-start BLE scan when Bluetooth tab is open and idle
    LaunchedEffect(activeTab, busy) {
        if (activeTab == "ble" && !busy && !scanning && bleDevices.isEmpty() && bleError == null) {
            onStartBleScan()
        }
    }

    val tabs = remember {
        listOf(
            SegmentedTab("ble", "Bluetooth", OmmeshIcons.Bluetooth),
            SegmentedTab("tcp", "Wi-Fi", OmmeshIcons.Wifi),
            SegmentedTab("demo", "Демо", OmmeshIcons.Play)
        )
    }

    val cardSignal = remember(lastRadio, bleDevices) {
        if (lastRadio?.kind == "ble" && lastRadio.address != null) {
            bleDevices.find { it.address.equals(lastRadio.address, ignoreCase = true) }?.rssi
        } else null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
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

        // .connect-card (shown when we have a remembered radio, or while connecting / on error)
        val showCard = lastRadio != null || busy || !error.isNullOrBlank()
        if (showCard) {
            val cardName = when {
                lastRadio == null -> "Радио"
                lastRadio.kind == "ble" -> displayBleName(lastRadio.name)
                else -> lastRadio.name
            }
            val cardDetail = lastRadio?.detail ?: ""
            val isFailed = !busy && !error.isNullOrBlank()
            val cardBorder = when {
                isFailed -> c.danger.copy(alpha = 0.6f)
                else -> c.borderStrong
            }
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
                                    busy -> if (status == SessionStatus.SYNCING) "Синхронизация…" else "Подключение…"
                                    isFailed -> error ?: "Не удалось подключиться"
                                    else -> cardDetail
                                },
                                color = if (isFailed) c.danger else c.textMuted,
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!busy && cardSignal != null) {
                            SignalBars(bars = rssiToBars(cardSignal), large = true)
                        }
                    }

                    if (busy) {
                        // 3-segment .connect-steps-bar
                        val reached = if (status == SessionStatus.SYNCING) 1 else 0
                        val pulse = rememberInfiniteTransition(label = "step")
                        val pulseAlpha by pulse.animateFloat(
                            initialValue = 0.35f,
                            targetValue = 1f,
                            animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
                            label = "stepAlpha"
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                for (i in 0..2) {
                                    val barColor = when {
                                        i < reached -> c.accent
                                        i == reached -> c.accent.copy(alpha = pulseAlpha)
                                        else -> c.borderStrong
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(4.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(barColor)
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (status == SessionStatus.SYNCING) "Знакомство с радио…" else "Подключение…",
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
                    } else {
                        OmmeshButton(
                            onClick = onConnectLast,
                            variant = OmmeshButtonVariant.PRIMARY,
                            size = OmmeshButtonSize.LG,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (isFailed) "Попробовать снова" else "Подключиться",
                                color = c.accentContrast,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        if (lastRadio != null && !isFailed) {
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
                                    "Ищем радио рядом по Bluetooth…"
                                } else {
                                    "Рядом пока ничего не нашлось. Включите радио и нажмите «Искать снова»."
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
                            text = if (showTip) "Скрыть подсказку" else "Не видно радио?",
                            color = c.accent,
                            fontSize = 12.sp,
                            modifier = Modifier.clickable { showTip = !showTip }
                        )
                        if (showTip) {
                            Text(
                                text = "Убедитесь, что на радио прошивка компаньона (BLE) и Bluetooth на телефоне включён. Радио уже подключённое к другому телефону не видно в поиске.",
                                color = c.textMuted,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                    }
                }

                "tcp" -> {
                    val submitTcp = {
                        val raw = tcpInput.trim().ifEmpty { "192.168.4.1" }
                        val parts = raw.split(":")
                        val host = parts[0].trim()
                        val port = parts.getOrNull(1)?.toIntOrNull() ?: 5000
                        if (host.isNotEmpty()) onConnectTcp(host, port)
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
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { submitTcp() }),
                            modifier = Modifier.weight(1f)
                        )
                        OmmeshButton(
                            onClick = submitTcp,
                            variant = OmmeshButtonVariant.PRIMARY,
                            enabled = tcpInput.isNotBlank() && !busy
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
                            bars = 4,
                            onClick = onConnectDemo
                        )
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

@Composable
private fun DeviceListRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    name: String,
    detail: String,
    bars: Int?,
    onClick: () -> Unit
) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(modifier = Modifier.width(20.dp), contentAlignment = Alignment.Center) {
            OmmeshIcon(icon, tint = c.textMuted, size = 16.dp)
        }
        Column(
            modifier = Modifier.weight(1f),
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
        if (bars != null) {
            SignalBars(bars = bars)
        }
    }
}
