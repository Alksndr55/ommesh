package dev.cm4ker.meshnet.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Self Info
        Surface(
            color = c.panel,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, c.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = self?.name ?: "Радио",
                    color = c.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (!transportLabel.isNullOrBlank()) {
                    Text(text = transportLabel, color = c.accent, fontSize = 13.sp)
                }
                if (self != null) {
                    Text(
                        text = self.publicKey.take(24).uppercase() + "…",
                        color = c.textFaint,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    val freqMhz = String.format(Locale.US, "%.3f MHz", self.frequencyKhz / 1000.0)
                    val bwKhz = String.format(Locale.US, "%.1f kHz", self.bandwidthHz / 1000.0)
                    InfoRow("Частота / Полоса", "$freqMhz • $bwKhz")
                    InfoRow("LoRa", "SF${self.spreadingFactor} • CR 4/${self.codingRate} • ${self.txPower} dBm")
                }
                if (dev != null) {
                    InfoRow("Железо", dev.manufacturer)
                    InfoRow("Прошивка", "${dev.firmwareVersion} (${dev.buildDate})")
                }
            }
        }

        // Battery & Storage
        if (batt != null) {
            Surface(
                color = c.panel,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, c.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Питание", color = c.text, fontWeight = FontWeight.Medium)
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
                            .height(6.dp)
                    )
                    InfoRow("Память", "${batt.storageUsedKb} / ${batt.storageTotalKb} КБ")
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

        // Actions
        Surface(
            color = c.panel,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, c.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Маяк (Advert)", color = c.text, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { onSendAdvert(false) },
                        border = BorderStroke(1.dp, c.borderStrong),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Zero-hop", color = c.text)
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
                        Text("Flood")
                    }
                }
            }
        }

        // Theme toggle
        Surface(
            color = c.panel,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, c.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Тёмная тема (One Dark)", color = c.text, fontSize = 15.sp)
                    Text("Палитра Ommesh", color = c.textFaint, fontSize = 12.sp)
                }
                Switch(checked = darkTheme, onCheckedChange = { onToggleTheme() })
            }
        }

        Spacer(Modifier.height(4.dp))

        Button(
            onClick = onDisconnect,
            colors = ButtonDefaults.buttonColors(
                containerColor = c.danger.copy(alpha = 0.16f),
                contentColor = c.danger
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Отключиться", fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, color = c.textMuted, fontSize = 13.sp)
        Text(text = value, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
