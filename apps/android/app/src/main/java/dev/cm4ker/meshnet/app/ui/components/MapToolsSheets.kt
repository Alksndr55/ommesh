package dev.cm4ker.meshnet.app.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.location.CommunityCell
import dev.cm4ker.meshnet.app.location.CommunityCoverageStore
import dev.cm4ker.meshnet.app.location.CoverageLayerState
import dev.cm4ker.meshnet.app.location.CoverageTone
import dev.cm4ker.meshnet.app.location.SurveyRecord
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.DiscoverHitRecord
import dev.cm4ker.meshnet.app.model.WhoHearsState
import dev.cm4ker.meshnet.app.routing.formatRoundDistance
import dev.cm4ker.meshnet.app.routing.formatSnrRu
import dev.cm4ker.meshnet.app.text.LocalOmmeshLang
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.text.i18n
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 1-to-1 port of `CoverageSheet.tsx`:
 * Displays tapped community coverage hex cell stats (pings, answered %, median/best SNR),
 * repeaters heard in that cell (tap -> focus contact), senders, refresh, and link to nw.ommesh.ru.
 */
@OptIn(ExperimentalLayoutApi::class)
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
    val lang = LocalOmmeshLang.current
    val context = LocalContext.current
    var showAll by remember(cell.id) { mutableStateOf(false) }

    val toneLabel = when (cell.tone) {
        CoverageTone.GOOD -> i18n("tools.coverage.tone.good")
        CoverageTone.FAIR -> i18n("tools.coverage.tone.fair")
        CoverageTone.WEAK -> i18n("tools.coverage.tone.weak")
        CoverageTone.NONE -> i18n("tools.coverage.tone.none")
    }
    val locale = remember(lang) { OmmeshI18n.currentLocale }
    val sizeLabel = formatRoundDistance(cell.cellM / 1000.0, lang = lang)
    val whenLabel = remember(cell.firstAtMs, cell.lastAtMs, locale) {
        if (cell.lastAtMs <= 0L) "" else {
            val dayFmt = SimpleDateFormat("d MMM", locale)
            val timeFmt = SimpleDateFormat("HH:mm", locale)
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
    val cellSub = if (whenLabel.isNotEmpty()) {
        OmmeshI18n.t("tools.coverage.cellSub", "size" to sizeLabel, "when" to whenLabel, lang = lang)
    } else {
        OmmeshI18n.t("tools.coverage.cellSub", "size" to sizeLabel, "when" to "", lang = lang)
            .trimEnd()
            .removeSuffix("·")
            .trimEnd()
    }

    val visibleNodes = if (showAll) cell.nodes else cell.nodes.take(8)
    val moreCount = (cell.nodes.size - visibleNodes.size).coerceAtLeast(0)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header (.tool-head)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                Text(
                    text = i18n("tools.coverage.cellTitle"),
                    color = c.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = cellSub,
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

        // Tone line (.coverage-tone)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SurveyToneDot(tone = cell.tone, size = 12.dp)
            Text(toneLabel, color = c.text, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
        }

        // 4 separate stat tiles (.survey-stats)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val pct = if (cell.n > 0) ((cell.ok.toDouble() / cell.n.toDouble()) * 100.0).roundToInt() else 0
            CoverageStatTile("${cell.n}", OmmeshI18n.t("tools.coverage.stat.pings", count = cell.n, lang = lang), Modifier.weight(1f))
            CoverageStatTile("$pct %", i18n("tools.coverage.stat.answered"), Modifier.weight(1f))
            CoverageStatTile(cell.snr?.let { formatSnrRu(it) } ?: "—", i18n("tools.coverage.stat.median"), Modifier.weight(1f))
            CoverageStatTile(cell.best?.let { formatSnrRu(it) } ?: "—", i18n("tools.coverage.stat.best"), Modifier.weight(1f))
        }

        // Repeaters list (.survey-label + full-bleed .list-rows.hears)
        if (cell.nodes.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = i18n("tools.survey.repeaters").uppercase(),
                    color = c.textFaint,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 0.44.sp,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                Column(modifier = Modifier.fillMaxWidth()) {
                    visibleNodes.forEach { entry ->
                        val match = remember(entry.key, contacts) {
                            CommunityCoverageStore.contactForCoverageNode(contacts, entry.key)
                        }
                        val title = match?.name?.ifBlank { match.publicKey.take(12) }
                            ?: entry.name.ifBlank { OmmeshI18n.t("tools.hears.repeater", "id" to entry.key.take(8), lang = lang) }
                        val pingsText = OmmeshI18n.t("tools.coverage.nodePings", count = entry.n, lang = lang)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .let { m -> if (match != null) m.clickable { onSelectContact(match.publicKey) } else m }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OmmeshIcon(OmmeshIcons.Radio, tint = c.text, size = 18.dp)
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(1.dp)
                            ) {
                                Text(
                                    text = title,
                                    color = c.text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (match != null) pingsText else OmmeshI18n.t("tools.coverage.nodeNotContact", "pings" to pingsText, lang = lang),
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp
                                )
                            }
                            if (entry.bestSnr != null) {
                                QualityChip(snr = entry.bestSnr)
                            }
                        }
                    }
                }
                if (moreCount > 0) {
                    OmmeshButton(
                        onClick = { showAll = true },
                        variant = OmmeshButtonVariant.GHOST,
                        size = OmmeshButtonSize.SM,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    ) {
                        Text(text = i18n("tools.coverage.showMore", "count" to moreCount))
                    }
                }
            }
        } else {
            Text(
                text = i18n("tools.survey.pointNone"),
                color = c.textMuted,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // Senders
        val hasNamedSenders = cell.senders.any { it.key.isNotEmpty() }
        if (hasNamedSenders) {
            val listText = cell.senders.joinToString(", ") { s ->
                val contact = if (s.key.isNotEmpty()) CommunityCoverageStore.contactForCoverageNode(contacts, s.key) else null
                val who = when {
                    s.key.isEmpty() -> OmmeshI18n.t("tools.coverage.unnamed", lang = lang)
                    contact != null -> contact.name.ifBlank { contact.publicKey.take(12) }
                    s.name.isNotEmpty() -> s.name
                    else -> s.key.take(8).uppercase(Locale.US)
                }
                if (cell.senders.size > 1) "$who (${s.n})" else who
            }
            Text(
                text = i18n("tools.coverage.senders", "list" to listText),
                color = c.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.5.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // Source footer (.coverage-foot)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            HorizontalDivider(color = c.border, thickness = 1.dp)
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                val days = layer.data?.days ?: 90
                val fetchedAt = layer.fetchedAtMs
                val sourceLine = if (fetchedAt != null) {
                    OmmeshI18n.t(
                        "tools.coverage.sourceUpdated",
                        "host" to CommunityCoverageStore.HOST,
                        "days" to days,
                        "time" to formatAgoPhrase(fetchedAt, System.currentTimeMillis()),
                        lang = lang
                    )
                } else {
                    OmmeshI18n.t(
                        "tools.coverage.source",
                        "host" to CommunityCoverageStore.HOST,
                        "days" to days,
                        lang = lang
                    )
                }
                Text(
                    text = sourceLine,
                    color = c.textFaint,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.padding(end = 12.dp)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(c.shape(4.dp))
                        .clickable {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(CommunityCoverageStore.SITE_URL))) }
                        }
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = i18n("tools.coverage.openSite"),
                        color = c.accent,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false
                    )
                    OmmeshIcon(OmmeshIcons.External, tint = c.accent, size = 12.dp)
                }
            }
        }
    }
}

@Composable
private fun CoverageStatTile(value: String, label: String, modifier: Modifier = Modifier) {
    val c = LocalOmmeshColors.current
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(c.shape(8.dp))
            .background(c.panel)
            .padding(horizontal = 7.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Text(
            text = value,
            color = c.text,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.SemiBold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            color = c.textMuted,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun whoHearsError(raw: String, lang: String): String {
    val low = raw.lowercase(Locale.US)
    return when {
        "disconnect" in low || "not connected" in low -> OmmeshI18n.t("common.error.notConnected", lang = lang)
        "timed out" in low || "timeout" in low -> OmmeshI18n.t("common.error.timedOut", lang = lang)
        "busy" in low || "no room" in low -> OmmeshI18n.t("common.error.radioBusy", lang = lang)
        "refused" in low -> OmmeshI18n.t("common.error.refused", "reason" to raw, lang = lang)
        else -> raw
    }
}

/**
 * 1-to-1 port of `apps/web/src/components/tools/WhoHears.tsx`:
 * Repeaters that answered the last zero-hop node-discover ask (sorted best `heardUs` first),
 * each with how well we heard it and a `QualityChip` for how well it heard us; unknown repeaters
 * offer "+ Add" when they sent their full 32-byte key; rate-limited to 4 asks per 2 minutes
 * with a 10 s listen progress bar, hold-to-survey hint, running-survey banner, and past surveys row.
 */
@Composable
fun WhoHearsPanel(
    online: Boolean,
    hears: WhoHearsState,
    replies: List<DiscoverHitRecord>,
    contacts: List<ContactRecord>,
    runningSurvey: SurveyRecord? = null,
    keptSurveysCount: Int = 0,
    surveyHoldUsed: Boolean = false,
    addingKey: String? = null,
    onAskNow: () -> Unit,
    onAddHeard: (DiscoverHitRecord) -> Unit = {},
    onStartSurvey: () -> Unit = {},
    onOpenRunningSurvey: () -> Unit = {},
    onOpenSurveyList: () -> Unit = {},
    onSelectContact: (String) -> Unit,
    onClose: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val sortedReplies = remember(replies) { replies.sortedByDescending { it.snrIn } }
    val contactsByKey = remember(contacts) { contacts.associateBy { it.publicKey.lowercase(Locale.US) } }
    val (asksLeft, nextAtMs) = hears.asksLeft(nowMs)

    val sub = when {
        hears.listening -> OmmeshI18n.t("tools.hears.listeningCount", "count" to sortedReplies.size, lang = lang)
        hears.atMs != null -> OmmeshI18n.t(
            "tools.hears.askedAgo",
            "time" to formatAgoPhrase(hears.atMs, nowMs),
            "count" to sortedReplies.size,
            lang = lang
        )
        else -> OmmeshI18n.t("tools.hears.notAsked", lang = lang)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header (.tool-head)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                Text(
                    text = i18n("tools.hears.title"),
                    color = c.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = sub,
                    color = c.textMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            OmmeshIconButton(onClick = onClose) {
                OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
            }
        }

        // Active coverage survey banner (.list-rows.hears > .row.survey-live)
        if (runningSurvey != null) {
            val recPulse = rememberInfiniteTransition(label = "surveyRec").animateFloat(
                initialValue = 1f,
                targetValue = 0.35f,
                animationSpec = infiniteRepeatable(tween(1_000), RepeatMode.Reverse),
                label = "surveyRecAlpha"
            ).value
            val elapsedMs = (nowMs - runningSurvey.startedAt).coerceAtLeast(0L)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable(onClick = onOpenRunningSurvey)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .alpha(recPulse)
                        .clip(CircleShape)
                        .background(c.danger)
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    Text(
                        text = i18n("tools.survey.nowTitle"),
                        color = c.danger,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = OmmeshI18n.t(
                            "tools.survey.running",
                            "time" to formatSurveyClock(elapsedMs),
                            "points" to OmmeshI18n.t("tools.survey.points", count = runningSurvey.points.size, lang = lang),
                            lang = lang
                        ),
                        color = c.textMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textMuted, size = 16.dp)
            }
        }

        // Smooth 10 s listen bar (.listen)
        if (hears.listening && hears.startedAtMs != null) {
            val startedAt = hears.startedAtMs
            val progress = remember(startedAt) { Animatable(0f) }
            LaunchedEffect(startedAt) {
                val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
                val startFrac = (elapsed.toFloat() / WhoHearsState.LISTEN_MS.toFloat()).coerceIn(0f, 1f)
                val remainingMs = (WhoHearsState.LISTEN_MS - elapsed).coerceAtLeast(0L)
                progress.snapTo(startFrac)
                if (remainingMs > 0L) {
                    progress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = remainingMs.toInt(), easing = LinearEasing)
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(4.dp)
                    .clip(c.shape(2.dp))
                    .background(c.panel)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                        .background(c.accent)
                )
            }
        }

        // Error note (.tool-note)
        if (!hears.error.isNullOrBlank()) {
            Text(
                text = whoHearsError(hears.error, lang),
                color = c.text,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // Answering repeaters (.list-rows.hears)
        if (sortedReplies.isNotEmpty()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                sortedReplies.forEach { reply ->
                    val contact = contactsByKey[reply.keyHex.lowercase(Locale.US)]
                    if (contact != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clickable { onSelectContact(contact.publicKey) }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OmmeshIcon(OmmeshIcons.Radio, tint = c.text, size = 18.dp)
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(1.dp)
                            ) {
                                Text(
                                    text = contact.name.ifBlank { contact.publicKey.take(12) },
                                    color = c.text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = i18n("tools.hears.youHear", "snr" to formatSnrRu(reply.snrOut)),
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp
                                )
                            }
                            QualityChip(snr = reply.snrIn)
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OmmeshIcon(OmmeshIcons.Radio, tint = c.text, size = 18.dp)
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(1.dp)
                            ) {
                                Text(
                                    text = i18n("tools.hears.repeater", "id" to reply.keyHex.take(8)),
                                    color = c.text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = i18n("tools.hears.notContact"),
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp
                                )
                                if (reply.keyHex.length == 64) {
                                    Spacer(Modifier.height(4.dp))
                                    val isAdding = addingKey.equals(reply.keyHex, ignoreCase = true)
                                    OmmeshButton(
                                        onClick = { onAddHeard(reply) },
                                        variant = OmmeshButtonVariant.DEFAULT,
                                        size = OmmeshButtonSize.SM,
                                        busy = isAdding,
                                        enabled = online && (addingKey == null || isAdding)
                                    ) {
                                        OmmeshIcon(OmmeshIcons.Plus, tint = c.text, size = 14.dp)
                                        Text(i18n("tools.hears.add"), color = c.text, fontSize = 12.sp)
                                    }
                                }
                            }
                            QualityChip(snr = reply.snrIn)
                        }
                    }
                }
            }
        } else if (!hears.listening && hears.atMs != null) {
            Text(
                text = i18n("tools.hears.none"),
                color = c.textMuted,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // Action buttons
        if (runningSurvey != null) {
            OmmeshButton(
                onClick = {},
                variant = OmmeshButtonVariant.DEFAULT,
                size = OmmeshButtonSize.LG,
                enabled = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                OmmeshIcon(OmmeshIcons.Waves, tint = c.text, size = 18.dp)
                Text(i18n("tools.hears.surveyAsks"), color = c.text, fontSize = 14.5.sp)
            }
        } else {
            val askContentColor = if (hears.listening) c.text else c.accentContrast
            val askLabel = when {
                hears.listening -> i18n("tools.hears.listening")
                asksLeft <= 0 -> {
                    val secs = max(1, ceil(((nextAtMs ?: nowMs) - nowMs) / 1000.0).toInt())
                    i18n("tools.hears.againIn", "seconds" to secs)
                }
                else -> i18n("tools.hears.askNow")
            }
            OmmeshButton(
                onClick = onAskNow,
                variant = if (hears.listening) OmmeshButtonVariant.DEFAULT else OmmeshButtonVariant.PRIMARY,
                size = OmmeshButtonSize.LG,
                enabled = online && !hears.listening && asksLeft > 0,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                OmmeshIcon(OmmeshIcons.Waves, tint = askContentColor, size = 18.dp)
                Text(
                    text = askLabel,
                    color = askContentColor,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            OmmeshButton(
                onClick = onStartSurvey,
                variant = OmmeshButtonVariant.DEFAULT,
                size = OmmeshButtonSize.LG,
                enabled = online,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                OmmeshIcon(OmmeshIcons.Survey, tint = c.text, size = 18.dp)
                Text(i18n("tools.hears.survey"), color = c.text, fontSize = 14.5.sp)
            }

            // Hold hint until the user starts a survey once by holding ≋ (.survey-teach)
            if (!surveyHoldUsed) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(c.shape(8.dp))
                        .background(c.panel)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Canvas(modifier = Modifier.size(14.dp)) {
                        drawCircle(
                            color = c.danger,
                            radius = size.minDimension / 2f - 1.dp.toPx(),
                            style = Stroke(
                                width = 2.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(
                                    floatArrayOf(3.dp.toPx(), 2.5.dp.toPx()),
                                    0f
                                )
                            )
                        )
                    }
                    Text(
                        text = i18n("tools.hears.holdHint"),
                        color = c.textMuted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }
            }
        }

        // Airtime cost footer (.check-cost)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
        ) {
            OmmeshIcon(OmmeshIcons.Waves, tint = c.warning, size = 13.dp)
            Text(
                text = i18n("tools.hears.cost"),
                color = c.textFaint,
                fontSize = 11.sp,
                lineHeight = 14.5.sp,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center
            )
        }

        // Past surveys link (.survey-more)
        if (keptSurveysCount > 0) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(
                    color = c.border,
                    thickness = 1.dp,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clickable(onClick = onOpenSurveyList)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OmmeshIcon(OmmeshIcons.Survey, tint = c.text, size = 16.dp)
                    Text(
                        text = i18n("tools.hears.surveys"),
                        color = c.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = keptSurveysCount.toString(),
                        color = c.textFaint,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textFaint, size = 14.dp)
                }
            }
        }
    }
}
