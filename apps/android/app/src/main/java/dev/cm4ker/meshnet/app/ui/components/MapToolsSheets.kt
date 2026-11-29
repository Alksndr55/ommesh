package dev.cm4ker.meshnet.app.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.location.CommunityCell
import dev.cm4ker.meshnet.app.location.CommunityCoverageStore
import dev.cm4ker.meshnet.app.location.CoverageLayerState
import dev.cm4ker.meshnet.app.location.CoverageTone
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 1-to-1 port of `CoverageSheet.tsx`:
 * Displays tapped community coverage hex cell stats (pings, answered %, median/best SNR),
 * repeaters heard in that cell (tap -> focus contact), senders, refresh, and link to nw.ommesh.ru.
 */
@Composable
fun CoverageCellPanel(
    cell: CommunityCell,
    layer: CoverageLayerState,
    contacts: List<ContactRecord>,
    onRefresh: () -> Unit,
    onSelectContact: (String) -> Unit,
    onClose: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    var showAll by remember(cell.id) { mutableStateOf(false) }

    val toneColor = when (cell.tone) {
        CoverageTone.GOOD -> c.success
        CoverageTone.FAIR -> c.warning
        CoverageTone.WEAK -> c.danger
        CoverageTone.NONE -> c.textMuted
    }
    val toneLabel = when (cell.tone) {
        CoverageTone.GOOD -> "Хороший сигнал"
        CoverageTone.FAIR -> "Средний сигнал"
        CoverageTone.WEAK -> "Слабый сигнал"
        CoverageTone.NONE -> "Никто не ответил"
    }
    val sizeLabel = if (cell.cellM >= 1000) {
        String.format(Locale("ru", "RU"), "%.1f км", cell.cellM / 1000.0)
    } else {
        "${cell.cellM} м"
    }
    val whenLabel = remember(cell.firstAtMs, cell.lastAtMs) {
        if (cell.lastAtMs <= 0L) "" else {
            val dayFmt = SimpleDateFormat("d MMM", Locale("ru", "RU"))
            val timeFmt = SimpleDateFormat("HH:mm", Locale("ru", "RU"))
            val fromStr = dayFmt.format(Date(cell.firstAtMs))
            val toStr = dayFmt.format(Date(cell.lastAtMs))
            when {
                cell.firstAtMs == cell.lastAtMs || cell.lastAtMs - cell.firstAtMs < 3_600_000L ->
                    "$toStr, ${timeFmt.format(Date(cell.lastAtMs))}"
                fromStr == toStr ->
                    "$toStr, ${timeFmt.format(Date(cell.firstAtMs))}–${timeFmt.format(Date(cell.lastAtMs))}"
                else -> "$fromStr – $toStr"
            }
        }
    }

    val visibleNodes = if (showAll) cell.nodes else cell.nodes.take(8)
    val moreCount = (cell.nodes.size - visibleNodes.size).coerceAtLeast(0)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Участок покрытия", color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = listOf(sizeLabel, whenLabel).filter { it.isNotEmpty() }.joinToString(" · "),
                    color = c.textMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            OmmeshIconButton(onClick = onRefresh, enabled = !layer.loading) {
                if (layer.loading) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = c.accent)
                } else {
                    OmmeshIcon(OmmeshIcons.Refresh, tint = c.textMuted, size = 17.dp)
                }
            }
            OmmeshIconButton(onClick = onClose) {
                OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
            }
        }

        // Tone line
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(toneColor)
            )
            Text(toneLabel, color = c.text, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
        }

        // 4 stats row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(c.panel)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val pct = if (cell.n > 0) ((cell.ok.toDouble() / cell.n.toDouble()) * 100.0).roundToInt() else 0
            CoverageStatCol("${cell.n}", pluralRu(cell.n, "пинг", "пинга", "пингов").substringAfter(' '), Modifier.weight(1f))
            CoverageStatCol("$pct %", "ответили", Modifier.weight(1f))
            CoverageStatCol(cell.snr?.let { formatSnrRu(it) } ?: "—", "медиана", Modifier.weight(1f))
            CoverageStatCol(cell.best?.let { formatSnrRu(it) } ?: "—", "лучший", Modifier.weight(1f))
        }

        // Repeaters list
        if (cell.nodes.isNotEmpty()) {
            Text("РЕПИТЕРЫ", color = c.textFaint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.panel)
            ) {
                visibleNodes.forEachIndexed { idx, entry ->
                    if (idx > 0) OmmeshRowDivider()
                    val match = remember(entry.key, contacts) {
                        val k = entry.key.lowercase(Locale.US)
                        contacts.firstOrNull { it.publicKey.equals(k, ignoreCase = true) }
                            ?: if (k.length >= 6) contacts.filter { it.publicKey.lowercase(Locale.US).startsWith(k) }.singleOrNull() else null
                    }
                    val title = match?.name?.ifBlank { match.publicKey.take(8) }
                        ?: entry.name.ifBlank { "Репитер ${entry.key.take(8)}" }
                    val pingsText = pluralRu(entry.n, "пинг", "пинга", "пингов")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .let { m -> if (match != null) m.clickable { onSelectContact(match.publicKey) } else m }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OmmeshIcon(OmmeshIcons.Repeater, tint = c.textMuted, size = 18.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(title, color = c.text, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                text = if (match != null) pingsText else "$pingsText · нет в контактах",
                                color = c.textMuted,
                                fontSize = 11.5.sp
                            )
                        }
                        if (entry.bestSnr != null) {
                            SnrChip(entry.bestSnr)
                        }
                    }
                }
            }
            if (moreCount > 0) {
                Text(
                    text = "Показать ещё $moreCount",
                    color = c.accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { showAll = true }
                        .padding(vertical = 4.dp)
                )
            }
        } else {
            Text("Ни один репитер не ответил в этой соте.", color = c.textMuted, fontSize = 12.5.sp)
        }

        // Senders
        val namedSenders = cell.senders.filter { it.key.isNotEmpty() || it.name.isNotEmpty() }
        if (namedSenders.isNotEmpty()) {
            val listText = cell.senders.joinToString(", ") { s ->
                val who = when {
                    s.key.isEmpty() -> "анонимно"
                    s.name.isNotEmpty() -> s.name
                    else -> s.key.take(8).uppercase(Locale.US)
                }
                if (cell.senders.size > 1) "$who (${s.n})" else who
            }
            Text("Замеряли: $listText", color = c.textMuted, fontSize = 12.sp)
        }

        // Source footer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val days = layer.data?.days ?: 90
            Text("${CommunityCoverageStore.HOST} · за $days дн.", color = c.textFaint, fontSize = 11.5.sp)
            Text(
                text = "Открыть сайт",
                color = c.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(CommunityCoverageStore.SITE_URL))) }
                    }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun CoverageStatCol(value: String, label: String, modifier: Modifier = Modifier) {
    val c = LocalOmmeshColors.current
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
        Text(label, color = c.textMuted, fontSize = 11.sp)
    }
}

@Composable
private fun SnrChip(snr: Double) {
    val c = LocalOmmeshColors.current
    val fg = when {
        snr >= 5.0 -> c.success
        snr >= -5.0 -> c.warning
        else -> c.danger
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(fg.copy(alpha = 0.14f))
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(formatSnrRu(snr), color = fg, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)
    }
}

private fun formatSnrRu(snr: Double): String {
    val sign = if (snr > 0) "+" else ""
    return "$sign${String.format(Locale("ru", "RU"), "%.1f", snr)} дБ"
}

/**
 * 1-to-1 port of `WhoHears.tsx`:
 * Shows repeaters/nodes heard directly, button "Спросить сейчас" (sends zero-hop advert
 * and listens for replies with a progress bar), and "Замер покрытия" hint.
 */
@Composable
fun WhoHearsPanel(
    online: Boolean,
    listening: Boolean,
    listenProgress: Float,
    lastAskedAtMs: Long?,
    directNodes: List<ContactRecord>,
    onAskNow: () -> Unit,
    onOpenSurvey: (() -> Unit)? = null,
    onSelectContact: (String) -> Unit,
    onClose: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val sub = when {
        listening -> "Слушаю ответы… · ${directNodes.size}"
        lastAskedAtMs != null -> "Спросили ${formatAgo(lastAskedAtMs / 1000L)} · ${pluralRu(directNodes.size, "узел", "узла", "узлов")}"
        else -> "Прямая слышимость вокруг вашего радио"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Кто меня слышит", color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(sub, color = c.textMuted, fontSize = 12.sp)
            }
            OmmeshIconButton(onClick = onClose) {
                OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
            }
        }

        if (listening) {
            LinearProgressIndicator(
                progress = { listenProgress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = c.accent,
                trackColor = c.borderStrong
            )
        }

        if (directNodes.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.panel)
            ) {
                directNodes.take(8).forEachIndexed { idx, node ->
                    if (idx > 0) OmmeshRowDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectContact(node.publicKey) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OmmeshIcon(
                            if (node.type == 2) OmmeshIcons.Repeater else OmmeshIcons.Radio,
                            tint = c.accent,
                            size = 18.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = node.name.ifBlank { node.publicKey.take(8) },
                                color = c.text,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${nodeKindRu(node.type)} · напрямую",
                                color = c.textMuted,
                                fontSize = 11.5.sp
                            )
                        }
                        if (node.lastAdvert > 0L) {
                            Text(formatAgo(node.lastAdvert), color = c.textFaint, fontSize = 11.5.sp)
                        }
                    }
                }
            }
        } else if (!listening) {
            Text(
                text = "Пока нет узлов в прямой видимости. Нажмите «Спросить сейчас», чтобы отправить локальный анонс.",
                color = c.textMuted,
                fontSize = 12.5.sp,
                lineHeight = 18.sp
            )
        }

        OmmeshButton(
            onClick = onAskNow,
            variant = if (listening) OmmeshButtonVariant.DEFAULT else OmmeshButtonVariant.PRIMARY,
            size = OmmeshButtonSize.LG,
            enabled = online && !listening,
            modifier = Modifier.fillMaxWidth()
        ) {
            OmmeshIcon(OmmeshIcons.Waves, tint = if (listening) c.textMuted else c.accentContrast, size = 18.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (listening) "Слушаю эфир…" else "Спросить сейчас",
                color = if (listening) c.textMuted else c.accentContrast,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
        }

        if (onOpenSurvey != null) {
            OmmeshButton(
                onClick = onOpenSurvey,
                size = OmmeshButtonSize.DEFAULT,
                modifier = Modifier.fillMaxWidth()
            ) {
                OmmeshIcon(OmmeshIcons.Location, tint = c.textMuted, size = 16.dp)
                Spacer(Modifier.width(8.dp))
                Text("Замер в движении (GPS)", color = c.text, fontSize = 13.5.sp)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OmmeshIcon(OmmeshIcons.Waves, tint = c.textFaint, size = 13.dp)
            Text(
                text = "Отправляет локальный анонс в эфир (0 хопов).",
                color = c.textFaint,
                fontSize = 11.5.sp
            )
        }
    }
}

/**
 * 1-to-1 port of `apps/web/src/components/tools/Survey.tsx`:
 * Coverage wardrive recorder over GPS with live clock, points counter, manual/auto sampling,
 * saved surveys list, and GeoJSON export.
 */
@Composable
fun SurveyPanel(
    online: Boolean,
    surveyState: dev.cm4ker.meshnet.app.location.SurveyState,
    phoneFix: dev.cm4ker.meshnet.app.location.PhoneFix?,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onSampleNow: () -> Unit,
    onExportGeoJson: (dev.cm4ker.meshnet.app.location.SurveyRecord) -> Unit,
    onDelete: (String) -> Unit,
    onClose: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val active = surveyState.activeId?.let { id -> surveyState.surveys.find { it.id == id } }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    androidx.compose.runtime.LaunchedEffect(surveyState.running) {
        while (surveyState.running) {
            nowMs = System.currentTimeMillis()
            kotlinx.coroutines.delay(1_000L)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Замер покрытия", color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = if (surveyState.running && active != null) {
                        val elapsed = dev.cm4ker.meshnet.app.location.SurveyStore.formatClock(nowMs - active.startedAtMs)
                        "Идёт замер · $elapsed · ${active.points.size} точек"
                    } else {
                        "Автоматический опрос каждые 150 м и 30 с"
                    },
                    color = if (surveyState.running) c.accent else c.textMuted,
                    fontSize = 12.sp
                )
            }
            OmmeshIconButton(onClick = onClose) {
                OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
            }
        }

        if (surveyState.running && active != null) {
            val distKm = dev.cm4ker.meshnet.app.location.SurveyStore.totalDistanceKm(active)
            val answered = active.points.count { it.heardCount > 0 }
            val gpsStatus = if (phoneFix != null) {
                String.format(Locale.US, "GPS %.5f, %.5f (±%d м)", phoneFix.lat, phoneFix.lon, phoneFix.accuracy.toInt())
            } else {
                "Жду координаты GPS…"
            }
            Text(gpsStatus, color = c.textMuted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            if (active.points.isNotEmpty()) {
                Text(
                    text = "${formatDistanceRu(distKm)} · ответили в $answered из ${active.points.size} точек",
                    color = c.text,
                    fontSize = 12.5.sp
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OmmeshButton(
                    onClick = onSampleNow,
                    enabled = online && phoneFix != null,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Точка сейчас", color = c.text, fontSize = 13.sp)
                }
                OmmeshButton(
                    onClick = onStop,
                    variant = OmmeshButtonVariant.DANGER,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Остановить", color = c.danger, fontSize = 13.sp)
                }
            }
        } else {
            OmmeshButton(
                onClick = onStart,
                variant = OmmeshButtonVariant.PRIMARY,
                size = OmmeshButtonSize.LG,
                enabled = online,
                modifier = Modifier.fillMaxWidth()
            ) {
                OmmeshIcon(OmmeshIcons.Location, tint = c.accentContrast, size = 18.dp)
                Spacer(Modifier.width(8.dp))
                Text("Начать замер", color = c.accentContrast, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }

        val saved = surveyState.surveys.filter { it.endedAtMs != null }
        if (saved.isNotEmpty()) {
            Text(
                text = "СОХРАНЁННЫЕ ЗАМЕРЫ (${saved.size})",
                color = c.textFaint,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 4.dp)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.panel)
            ) {
                saved.take(8).forEachIndexed { idx, rec ->
                    if (idx > 0) OmmeshRowDivider()
                    val dist = dev.cm4ker.meshnet.app.location.SurveyStore.totalDistanceKm(rec)
                    val answered = rec.points.count { it.heardCount > 0 }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${rec.points.size} точек · ${formatDistanceRu(dist)}",
                                color = c.text,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Слышно в $answered из ${rec.points.size} · ${formatAgo(rec.startedAtMs / 1000L)}",
                                color = c.textMuted,
                                fontSize = 11.5.sp
                            )
                        }
                        OmmeshIconButton(onClick = { onExportGeoJson(rec) }, size = 32.dp) {
                            OmmeshIcon(OmmeshIcons.Share, tint = c.accent, size = 16.dp)
                        }
                        OmmeshIconButton(onClick = { onDelete(rec.id) }, size = 32.dp) {
                            OmmeshIcon(OmmeshIcons.Trash, tint = c.danger, size = 16.dp)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}
