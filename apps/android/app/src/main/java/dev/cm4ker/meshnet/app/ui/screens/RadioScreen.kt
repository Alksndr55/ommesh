package dev.cm4ker.meshnet.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import java.util.Locale

@Composable
fun RadioScreen(
    snapshot: SessionSnapshot,
    transportLabel: String?,
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onSendAdvert: (Boolean) -> Unit,
    onRefreshBattery: () -> Unit,
    onDisconnect: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val self = snapshot.selfInfo
    val dev = snapshot.deviceInfo
    val batt = snapshot.battery

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Self Info group (matches apps/web/src/styles/rows.css .group / .group-title / .group-body)
        SettingsGroup(title = "РАДИО") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = self?.name ?: "Радио",
                    color = c.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (!transportLabel.isNullOrBlank()) {
                    Text(text = transportLabel, color = c.accent, fontSize = 12.sp)
                }
                if (self != null) {
                    Text(
                        text = self.publicKey.take(24).uppercase() + "…",
                        color = c.textFaint,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
            if (self != null) {
                val freqMhz = String.format(Locale.US, "%.3f MHz", self.frequencyKhz / 1000.0)
                val bwKhz = String.format(Locale.US, "%.1f kHz", self.bandwidthHz / 1000.0)
                RowDivider()
                SettingsLine("Частота / Полоса", "$freqMhz • $bwKhz")
                RowDivider()
                SettingsLine("LoRa", "SF${self.spreadingFactor} • CR 4/${self.codingRate} • ${self.txPower} dBm")
            }
            if (dev != null) {
                RowDivider()
                SettingsLine("Железо", dev.manufacturer)
                RowDivider()
                SettingsLine("Прошивка", "${dev.firmwareVersion} (${dev.buildDate})")
            }
        }

        // Battery & Storage
        if (batt != null) {
            SettingsGroup(title = "ПИТАНИЕ И ПАМЯТЬ") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Батарея", color = c.text, fontSize = 14.sp)
                        Text(
                            text = "${batt.percent}% (${batt.batteryMv} mV)",
                            color = c.success,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    LinearProgressIndicator(
                        progress = { batt.percent / 100f },
                        color = c.success,
                        trackColor = c.chrome,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                    )
                }
                RowDivider()
                SettingsLine("Память", "${batt.storageUsedKb} / ${batt.storageTotalKb} КБ")
                RowDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    OutlinedButton(
                        onClick = onRefreshBattery,
                        border = BorderStroke(1.dp, c.borderStrong),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Обновить телеметрию", color = c.accent, fontSize = 13.sp)
                    }
                }
            }
        }

        // Advert actions
        SettingsGroup(title = "МАЯК (ADVERT)") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { onSendAdvert(false) },
                    border = BorderStroke(1.dp, c.borderStrong),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Zero-hop", color = c.text, fontSize = 13.sp)
                }
                Button(
                    onClick = { onSendAdvert(true) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = c.accent,
                        contentColor = c.accentContrast
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Flood", fontSize = 13.sp)
                }
            }
        }

        // Appearance
        SettingsGroup(title = "ОФОРМЛЕНИЕ") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Тёмная тема (One Dark)", color = c.text, fontSize = 14.sp)
                    Text("Палитра Ommesh", color = c.textFaint, fontSize = 12.sp)
                }
                Switch(checked = darkTheme, onCheckedChange = { onToggleTheme() })
            }
        }

        Spacer(Modifier.height(2.dp))

        Button(
            onClick = onDisconnect,
            colors = ButtonDefaults.buttonColors(
                containerColor = c.danger.copy(alpha = 0.16f),
                contentColor = c.danger
            ),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Отключиться", fontWeight = FontWeight.Medium, fontSize = 14.sp)
        }
    }
}

@Composable
private fun SettingsGroup(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    val c = LocalOmmeshColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            color = c.textFaint,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.7.sp,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 6.dp)
        )
        Surface(
            color = c.panel,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(content = content)
        }
    }
}

@Composable
private fun RowDivider() {
    val c = LocalOmmeshColors.current
    HorizontalDivider(color = c.border, thickness = 1.dp)
}

@Composable
private fun SettingsLine(label: String, value: String) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = c.textMuted, fontSize = 14.sp)
        Text(text = value, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}
