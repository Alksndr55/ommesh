package dev.cm4ker.meshnet.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.routing.MeasuredLeg
import dev.cm4ker.meshnet.app.routing.MeshRoutingTool
import dev.cm4ker.meshnet.app.routing.NeighbourFilter
import dev.cm4ker.meshnet.app.routing.NeighbourRow
import dev.cm4ker.meshnet.app.routing.NeighbourSort
import dev.cm4ker.meshnet.app.routing.RoutingEngine
import dev.cm4ker.meshnet.app.routing.SignalQuality
import dev.cm4ker.meshnet.app.routing.contactLosEnd
import dev.cm4ker.meshnet.app.routing.formatSnrRu
import dev.cm4ker.meshnet.app.routing.heardInList
import dev.cm4ker.meshnet.app.routing.kmToPlace
import dev.cm4ker.meshnet.app.routing.nameOfHash
import dev.cm4ker.meshnet.app.routing.passesNeighbourFilter
import dev.cm4ker.meshnet.app.routing.placeToKm
import dev.cm4ker.meshnet.app.routing.scaleKm
import dev.cm4ker.meshnet.app.routing.snrQuality
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Repeater-to-Repeater Span Trace Sheet (`apps/web/src/components/tools/SpanSheet.tsx`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpanSheetPanel(
    tool: MeshRoutingTool.Span,
    snapshot: SessionSnapshot,
    routingEngine: RoutingEngine,
    onOpenLos: (LosEnd, LosEnd, MeasuredLeg?) -> Unit,
    onClose: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val routingState by routingEngine.state.collectAsState()
    val a = snapshot.contacts.find { it.publicKey.equals(tool.from, ignoreCase = true) }
    val b = tool.to?.let { t -> snapshot.contacts.find { it.publicKey.equals(t, ignoreCase = true) } }
    val nameA = a?.name?.ifBlank { tool.from.take(8) } ?: "?"
    val online = snapshot.status == SessionStatus.READY

    if (b == null || tool.to == null) {
        val repeaters = remember(snapshot.contacts, tool.from) {
            snapshot.contacts
                .filter { it.type == 2 && !it.publicKey.equals(tool.from, ignoreCase = true) }
                .sortedByDescending { it.lastAdvert }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ToolSheetHeader(
                title = "Проверка от $nameA",
                subtitle = "Нажмите на репитер на карте",
                onBack = onClose
            )
            Text(
                text = "Путь от вас до $nameA и обратно от выбранного репитера берётся из того, что слышит радио.",
                color = c.textMuted,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            if (repeaters.isNotEmpty()) {
                OmmeshGroup(title = "ИЛИ ВЫБЕРИТЕ РЕПИТЕР") {
                    repeaters.take(12).forEachIndexed { idx, rep ->
                        if (idx > 0) OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = rep.name.ifBlank { rep.publicKey.take(8) },
                            hint = if (rep.lastAdvert > 0) "слышно ${formatAgo(rep.lastAdvert)}" else null,
                            onClick = { routingEngine.openSpan(tool.from, rep.publicKey) }
                        )
                    }
                }
            }
        }
        return
    }

    val key = RoutingEngine.spanKey(tool.from, tool.to)
    val p = routingState.pings[key]
    val nameB = b.name.ifBlank { tool.to.take(8) }
    val running = p?.running == true
    val gaveUp = !running && p?.search?.done == true && p.search.found.not()
    fun nameForHash(h: String): String = nameOfHash(h, snapshot.contacts) ?: h
    val chain = p?.chain?.takeIf { it.isNotEmpty() }
    val approach = if (chain != null && p.from > 0) chain.take(p.from) else emptyList()
    val between = if (chain != null) chain.drop(max(0, p.from)) else emptyList()
    val names = if (chain != null) listOf("Вы") + chain.map(::nameForHash) else emptyList()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ToolSheetHeader(
            title = "$nameA → $nameB",
            subtitle = "Измерено с вашего радио",
            onBack = onClose
        )
        if (between.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                between.forEachIndexed { i, h ->
                    if (i > 0) Text("›", color = c.textFaint, fontSize = 13.5.sp)
                    Text(
                        text = nameForHash(h),
                        color = c.text,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
        if (approach.isNotEmpty()) {
            Text(
                text = "От вас через ${approach.joinToString(" › ", transform = ::nameForHash)}",
                color = c.textMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
        if (p != null) {
            Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                CheckResultCard(
                    p = p,
                    names = names,
                    reach = null,
                    placed = true,
                    contacts = snapshot.contacts,
                    onLeg = { idx ->
                        val ends = chainLosEnds(p.chain, snapshot)
                        val x = ends.getOrNull(idx)
                        val y = ends.getOrNull(idx + 1)
                        if (x != null && y != null) {
                            onOpenLos(x, y, RoutingEngine.measuredLegs(p).getOrNull(idx))
                        }
                    }
                )
            }
        }
        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
            OmmeshButton(
                onClick = {
                    when {
                        running -> routingEngine.stopPing(key)
                        gaveUp -> routingEngine.keepLooking(key)
                        else -> routingEngine.ping(key)
                    }
                },
                variant = if (running) OmmeshButtonVariant.DEFAULT else OmmeshButtonVariant.PRIMARY,
                size = OmmeshButtonSize.LG,
                enabled = online,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = when {
                        running -> "Остановить"
                        gaveUp -> "Искать дальше"
                        else -> "Проверить"
                    },
                    color = if (running) c.text else c.accentContrast,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
        if (p == null) {
            Text(
                text = "Нажмите на другой репитер на карте, чтобы сменить дальний конец.",
                color = c.textMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
    }
}

private const val KEPT_NEIGHBOURS_MAX = 50
private const val SNR_LOW = -20f
private const val SNR_HIGH = 15f

/**
 * Repeater Neighbours Sheet & Link Card over the live Mesh map.
 * 1-to-1 with `apps/web/src/components/tools/NeighboursSheet.tsx`.
 */
@Composable
fun NeighboursSheetPanel(
    tool: MeshRoutingTool.Neighbours,
    snapshot: SessionSnapshot,
    routingEngine: RoutingEngine,
    onOpenProfile: (String) -> Unit,
    onOpenLos: (LosEnd, LosEnd, MeasuredLeg?) -> Unit,
    onClose: () -> Unit
) {
    if (tool.link != null) {
        NeighbourLinkCard(
            tool = tool,
            linkKey = tool.link,
            snapshot = snapshot,
            routingEngine = routingEngine,
            onOpenProfile = onOpenProfile,
            onOpenLos = onOpenLos,
            onBackToList = { routingEngine.setNeighbourLink(null) },
            onCloseAll = { routingEngine.closeAllTools() }
        )
    } else {
        NeighbourListView(
            tool = tool,
            snapshot = snapshot,
            routingEngine = routingEngine,
            onClose = onClose
        )
    }
}

private fun heardWhenRu(heardS: Double): String {
    val agoSec = (System.currentTimeMillis() / 1000L) - heardS.roundToInt().coerceAtLeast(0)
    return "слышно ${formatAgo(agoSec)}"
}

private fun reachTextRu(f: NeighbourFilter): String = when {
    f.fromKm > 0.0 && f.toKm != null -> "от ${formatDistanceRu(f.fromKm)} до ${formatDistanceRu(f.toKm)}"
    f.fromKm > 0.0 -> "от ${formatDistanceRu(f.fromKm)}"
    f.toKm != null -> "до ${formatDistanceRu(f.toKm)}"
    else -> "любое"
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun NeighbourListView(
    tool: MeshRoutingTool.Neighbours,
    snapshot: SessionSnapshot,
    routingEngine: RoutingEngine,
    onClose: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val routingState by routingEngine.state.collectAsState()
    val fetch = routingState.neighbourFetches[tool.key]
    val sort = routingState.neighbourSort
    var offOpen by remember { mutableStateOf(false) }
    var sifting by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }

    val hub = snapshot.contacts.find { it.publicKey.equals(tool.key, ignoreCase = true) }
    val hubName = hub?.name?.ifBlank { tool.key.take(8) } ?: "Репитер"
    val rawList = snapshot.nodeNeighbours[tool.key]
    val meta = snapshot.nodeNeighboursMeta[tool.key]
    val nowMs = System.currentTimeMillis()
    val all = remember(rawList, meta, snapshot.contacts, sort) {
        routingEngine.neighbourRows(tool.key, sort, snapshot.contacts, nowMs)
    }
    val filter = tool.filter
    val filtering = filter.active
    val rows = remember(all, filter) { all.filter { passesNeighbourFilter(it, filter) } }
    val placed = remember(rows) { rows.filter { it.placed } }
    val off = remember(rows) { rows.filter { !it.placed } }

    val online = snapshot.status == SessionStatus.READY
    val running = fetch?.running == true
    val total = meta?.total ?: rawList?.size ?: 0
    val loadedCount = rawList?.size ?: 0
    val complete = meta != null && loadedCount >= total

    val goodCount = placed.count { snrQuality(it.snr) == SignalQuality.GOOD }
    val fairCount = placed.count { snrQuality(it.snr) == SignalQuality.FAIR }
    val weakCount = placed.count { snrQuality(it.snr) == SignalQuality.WEAK }

    val subtitle = when {
        rawList == null -> if (running) "Запрос к $hubName…" else "Ещё не запрошено"
        complete -> {
            val ago = if (meta != null && meta.atMs > 0L) formatAgo(meta.atMs / 1000L) else ""
            if (filtering) "Слышно: $total · на карте: ${placed.size} из ${all.count { it.placed }} · $ago"
            else "Слышно: $total · на карте: ${placed.size} · $ago"
        }
        else -> "Пока $loadedCount из $total"
    }
    val missing = (total - loadedCount).coerceAtLeast(0)
    val pages = max(1, ceil(max(total, RoutingEngine.NEIGHBOURS_PAGE) / RoutingEngine.NEIGHBOURS_PAGE.toDouble()).toInt())

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ToolSheetHeader(
            title = "Соседи $hubName",
            subtitle = subtitle,
            onBack = onClose,
            trailing = {
                if (all.isNotEmpty()) {
                    Box {
                        OmmeshIconButton(
                            onClick = { sifting = !sifting },
                            active = sifting || filtering
                        ) {
                            OmmeshIcon(
                                OmmeshIcons.Sliders,
                                tint = if (sifting || filtering) c.accent else c.textMuted,
                                size = 18.dp
                            )
                        }
                        if (filtering && !sifting) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(6.dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(c.accent)
                            )
                        }
                    }
                }
            }
        )

        if (sifting) {
            NeighbourFilterPanel(
                hubName = hubName,
                rows = all,
                filter = filter,
                onChange = { routingEngine.setNeighbourFilter(it) },
                onDone = { sifting = false }
            )
        } else if (filtering) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (filter.minSnr != null) {
                        FilterTagPill("не хуже ${formatSnrRu(filter.minSnr)} дБ") { sifting = true }
                    }
                    if (filter.fromKm > 0.0 || filter.toKm != null) {
                        FilterTagPill(reachTextRu(filter)) { sifting = true }
                    }
                    if (filter.recent) {
                        FilterTagPill("слышно за сутки") { sifting = true }
                    }
                }
                OmmeshIconButton(onClick = { routingEngine.setNeighbourFilter(NeighbourFilter()) }) {
                    OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 15.dp)
                }
            }
        }

        if (filtering && all.isNotEmpty() && rows.isEmpty()) {
            Text(
                text = "Под фильтр никто не попал.",
                color = c.textMuted,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // Summary + Sort bar
        if (placed.isNotEmpty() || rows.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (placed.isNotEmpty()) {
                        DotStat(c.success, pluralRu(goodCount, "хороший", "хороших", "хороших"))
                        DotStat(c.warning, pluralRu(fairCount, "средний", "средних", "средних"))
                        DotStat(c.danger, pluralRu(weakCount, "слабый", "слабых", "слабых"))
                        if (off.isNotEmpty()) {
                            Text("· ${off.size} не на карте", color = c.textMuted, fontSize = 11.5.sp)
                        }
                    }
                }
                if (rows.size > 1) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (sort != NeighbourSort.SIGNAL) c.accentSubtle else c.panel)
                            .clickable { sortMenuOpen = true }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        OmmeshIcon(OmmeshIcons.Sort, tint = if (sort != NeighbourSort.SIGNAL) c.accent else c.textMuted, size = 13.dp)
                        Text(
                            text = sort.short,
                            color = if (sort != NeighbourSort.SIGNAL) c.accent else c.text,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // Progress / error / resume banners
        if (running && rawList != null && !complete) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Загрузка остальных · $loadedCount из $total", color = c.textMuted, fontSize = 12.sp)
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = c.accent)
                }
                LinearProgressIndicator(
                    progress = { (loadedCount.toFloat() / max(1, total).toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(999.dp)),
                    color = c.accent,
                    trackColor = c.border
                )
            }
        } else if (!running && fetch?.error != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(c.danger.copy(alpha = 0.10f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (fetch.silent) {
                        if (missing > 0) "$hubName не отвечает · не загружено: $missing" else "$hubName не отвечает"
                    } else fetch.error,
                    color = c.danger,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                OmmeshButton(
                    onClick = { routingEngine.fetchAllNeighbours(tool.key, force = false) },
                    enabled = online,
                    size = OmmeshButtonSize.SM
                ) {
                    Text("Ещё раз", color = c.text, fontSize = 12.sp)
                }
            }
        } else if (!running && rawList != null && !complete && missing > 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (online) "Ещё не загружено: $missing" else "Ещё $missing · подключите радио",
                    color = c.textMuted,
                    fontSize = 12.sp
                )
                if (online) {
                    OmmeshButton(
                        onClick = { routingEngine.fetchAllNeighbours(tool.key, force = false) },
                        size = OmmeshButtonSize.SM
                    ) {
                        Text("Загрузить остальных", color = c.text, fontSize = 12.sp)
                    }
                }
            }
        }

        if (rawList != null && total == 0) {
            Text(
                text = "Сейчас репитер не слышит напрямую ни одного другого.",
                color = c.textMuted,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // Placed neighbours list
        if (placed.isNotEmpty()) {
            OmmeshGroup {
                placed.forEachIndexed { idx, r ->
                    if (idx > 0) OmmeshRowDivider()
                    val nb = r.contact!!
                    val sub = if (r.stale) {
                        "${heardWhenRu(r.heardS)} · возможно, уже нет"
                    } else {
                        listOfNotNull(heardWhenRu(r.heardS), r.km?.let { formatDistanceRu(it) }).joinToString(" · ")
                    }
                    NeighbourListItemRow(
                        name = nb.name.ifBlank { nb.publicKey.take(8) },
                        nodeType = nb.type,
                        subtitle = sub,
                        stale = r.stale,
                        snr = r.snr,
                        clickable = true,
                        onClick = { routingEngine.setNeighbourLink(nb.publicKey) }
                    )
                }
            }
        }

        // Off-map neighbours collapsible section
        if (off.isNotEmpty()) {
            OmmeshGroup {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { offOpen = !offOpen }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("${off.size} не на карте", color = c.textMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    OmmeshIcon(if (offOpen) OmmeshIcons.ChevronDown else OmmeshIcons.ChevronRight, tint = c.textFaint, size = 14.dp)
                }
                if (offOpen) {
                    off.forEach { r ->
                        OmmeshRowDivider()
                        val nb = r.contact
                        NeighbourListItemRow(
                            name = nb?.name?.ifBlank { nb.publicKey.take(8) } ?: r.prefix,
                            nodeType = nb?.type ?: 2,
                            subtitle = if (nb != null) "без местоположения · ${heardWhenRu(r.heardS)}" else "нет в контактах · ${heardWhenRu(r.heardS)}",
                            stale = r.stale,
                            snr = r.snr,
                            clickable = nb != null,
                            monoName = nb == null,
                            onClick = { nb?.let { routingEngine.setNeighbourLink(it.publicKey) } }
                        )
                    }
                }
            }
        }

        // Refresh button + air cost note
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OmmeshButton(
                onClick = { routingEngine.fetchAllNeighbours(tool.key, force = true) },
                enabled = online && !running,
                size = OmmeshButtonSize.LG,
                modifier = Modifier.fillMaxWidth()
            ) {
                OmmeshIcon(OmmeshIcons.Refresh, tint = c.text, size = 15.dp)
                Spacer(Modifier.width(6.dp))
                Text(if (running) "Запрос…" else "Спросить ещё раз", color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                OmmeshIcon(OmmeshIcons.Air, tint = c.textFaint, size = 13.dp)
                Text(
                    text = "${pluralRu(pages, "запрос", "запроса", "запросов")} к $hubName · хранит до $KEPT_NEIGHBOURS_MAX",
                    color = c.textMuted,
                    fontSize = 11.5.sp
                )
            }
        }
    }

    if (sortMenuOpen) {
        ModalBottomSheet(
            onDismissRequest = { sortMenuOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.elevated,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(top = 12.dp, bottom = 18.dp)
            ) {
                Text(
                    text = "Порядок соседей",
                    color = c.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                NeighbourSort.entries.forEach { s ->
                    HorizontalDivider(color = c.border)
                    OmmeshLinkRow(
                        label = s.label,
                        value = if (s == sort) "✓" else null,
                        showChevron = false,
                        onClick = {
                            routingEngine.setNeighbourSort(s)
                            sortMenuOpen = false
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun NeighbourFilterPanel(
    hubName: String,
    rows: List<NeighbourRow>,
    filter: NeighbourFilter,
    onChange: (NeighbourFilter) -> Unit,
    onDone: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val placed = remember(rows) { rows.filter { it.km != null } }
    val maxKm = remember(placed) { scaleKm(placed) }
    val staleCount = remember(rows) { rows.count { it.stale } }
    val snrVal = filter.minSnr?.toFloat() ?: SNR_LOW

    OmmeshGroup {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Сигнал не хуже", color = c.textMuted, fontSize = 12.5.sp)
                Text(
                    text = if (filter.minSnr == null) "любой" else "${formatSnrRu(filter.minSnr)} дБ",
                    color = c.text,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Slider(
                value = snrVal.coerceIn(SNR_LOW, SNR_HIGH),
                onValueChange = { v ->
                    val snapped = (v * 2f).roundToInt() / 2.0
                    onChange(filter.copy(minSnr = if (snapped <= SNR_LOW) null else snapped))
                },
                valueRange = SNR_LOW..SNR_HIGH,
                colors = SliderDefaults.colors(thumbColor = c.accent, activeTrackColor = c.accent, inactiveTrackColor = c.border)
            )

            if (placed.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Расстояние от $hubName", color = c.textMuted, fontSize = 12.5.sp)
                    Text(reachTextRu(filter), color = c.text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }
                val startPlace = kmToPlace(filter.fromKm, maxKm)
                val endPlace = if (filter.toKm == null) 1f else kmToPlace(filter.toKm, maxKm)
                RangeSlider(
                    value = startPlace..endPlace.coerceAtLeast(startPlace),
                    onValueChange = { range ->
                        val fromKm = if (range.start <= 0.01f) 0.0 else placeToKm(range.start, maxKm)
                        val toKm = if (range.endInclusive >= 0.99f) null else max(0.1, placeToKm(range.endInclusive, maxKm))
                        if (toKm == null || fromKm < toKm) {
                            onChange(filter.copy(fromKm = fromKm, toKm = toKm))
                        }
                    },
                    valueRange = 0f..1f,
                    colors = SliderDefaults.colors(thumbColor = c.accent, activeTrackColor = c.accent, inactiveTrackColor = c.border)
                )
            }

            if (staleCount > 0 || filter.recent) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onChange(filter.copy(recent = !filter.recent)) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Скрыть не слышных больше суток · $staleCount", color = c.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    OmmeshSwitch(checked = filter.recent, onCheckedChange = { onChange(filter.copy(recent = it)) })
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                OmmeshButton(
                    onClick = { onChange(NeighbourFilter()) },
                    enabled = filter.active,
                    size = OmmeshButtonSize.SM
                ) {
                    Text("Сбросить", color = c.text, fontSize = 12.5.sp)
                }
                OmmeshButton(
                    onClick = onDone,
                    variant = OmmeshButtonVariant.PRIMARY,
                    size = OmmeshButtonSize.SM
                ) {
                    Text("Готово", color = c.accentContrast, fontSize = 12.5.sp)
                }
            }
        }
    }
}

@Composable
private fun NeighbourLinkCard(
    tool: MeshRoutingTool.Neighbours,
    linkKey: String,
    snapshot: SessionSnapshot,
    routingEngine: RoutingEngine,
    onOpenProfile: (String) -> Unit,
    onOpenLos: (LosEnd, LosEnd, MeasuredLeg?) -> Unit,
    onBackToList: () -> Unit,
    onCloseAll: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val routingState by routingEngine.state.collectAsState()
    val hub = snapshot.contacts.find { it.publicKey.equals(tool.key, ignoreCase = true) }
    val nb = snapshot.contacts.find { it.publicKey.equals(linkKey, ignoreCase = true) }
    if (hub == null || nb == null) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            ToolSheetHeader(title = "Связь", subtitle = "Больше нет в радио", onBack = onBackToList)
        }
        return
    }
    val key = RoutingEngine.spanKey(tool.key, linkKey)
    val p = routingState.pings[key]
    val nowMs = System.currentTimeMillis()
    val hubName = hub.name.ifBlank { tool.key.take(8) }
    val nbName = nb.name.ifBlank { linkKey.take(8) }
    val online = snapshot.status == SessionStatus.READY

    val row = remember(snapshot.nodeNeighbours, tool.key, linkKey) {
        routingEngine.neighbourRows(tool.key, NeighbourSort.SIGNAL, snapshot.contacts, nowMs)
            .find { it.contact?.publicKey.equals(linkKey, ignoreCase = true) }
    }
    val reverse = remember(snapshot.nodeNeighbours, linkKey, tool.key) {
        heardInList(snapshot, linkKey, tool.key, nowMs)
    }
    val running = p?.running == true
    val legs = RoutingEngine.measuredLegs(p)
    val directLeg = if (p != null && p.from >= 0 && p.chain.size == p.from + 2) legs.getOrNull(p.from + 1) else null
    val checkedHint = if (directLeg != null && p != null) "${formatAgo(p.at / 1000L)} · проверено с вашего радио" else null

    val aEnd = contactLosEnd(hub)
    val bEnd = contactLosEnd(nb)
    val where = if (aEnd != null && bEnd != null) {
        val d = distanceKm(aEnd.lat, aEnd.lon, bEnd.lat, bEnd.lon)
        val dir = bearingCompassRu(aEnd.lat, aEnd.lon, bEnd.lat, bEnd.lon)
        "${formatDistanceRu(d)} на $dir от $hubName"
    } else "$nbName не делится местоположением"

    val hubHears = when {
        directLeg?.backSnr != null -> directLeg.backSnr to checkedHint!!
        row != null -> row.snr to "${heardWhenRu(row.heardS)} · из списка $hubName"
        else -> null
    }
    val nbHears = when {
        directLeg != null -> directLeg.outSnr to checkedHint!!
        reverse != null -> reverse.first to "${heardWhenRu(reverse.second)} · из списка $nbName"
        else -> null
    }
    val signedInNb = snapshot.logins[linkKey.lowercase()]?.ok == true
    val nbListMeta = snapshot.nodeNeighboursMeta[linkKey.lowercase()]

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ToolSheetHeader(
            title = "$hubName — $nbName",
            subtitle = where,
            onBack = onBackToList,
            trailing = {
                OmmeshIconButton(onClick = onCloseAll) {
                    OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                }
            }
        )

        OmmeshGroup {
            LinkSignalRow(
                label = "$hubName слышит $nbName",
                hint = hubHears?.second ?: "уже нет в списке",
                snr = hubHears?.first
            )
            OmmeshRowDivider()
            LinkSignalRow(
                label = "$nbName слышит $hubName",
                hint = nbHears?.second ?: "пока неизвестно",
                snr = nbHears?.first
            )
        }

        if (row?.stale == true && directLeg == null) {
            Text(
                text = "$nbName последний раз слышно у $hubName ${heardWhenRu(row.heardS)}. Возможно, узла уже нет.",
                color = c.warning,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        if (p != null) {
            Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                CheckResultCard(
                    p = p,
                    names = listOf("Вы") + p.chain.map { nameOfHash(it, snapshot.contacts) ?: it },
                    reach = null,
                    placed = true,
                    contacts = snapshot.contacts,
                    onLeg = { idx ->
                        val ends = chainLosEnds(p.chain, snapshot)
                        val x = ends.getOrNull(idx)
                        val y = ends.getOrNull(idx + 1)
                        if (x != null && y != null) onOpenLos(x, y, legs.getOrNull(idx))
                    }
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OmmeshButton(
                onClick = { if (running) routingEngine.stopPing(key) else routingEngine.ping(key) },
                variant = if (running) OmmeshButtonVariant.DEFAULT else OmmeshButtonVariant.PRIMARY,
                size = OmmeshButtonSize.LG,
                enabled = online,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (!running) {
                    OmmeshIcon(OmmeshIcons.Air, tint = c.accentContrast, size = 15.dp)
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = when {
                        running -> "Остановить"
                        p != null -> "Проверить ещё раз"
                        else -> "Проверить в обе стороны"
                    },
                    color = if (running) c.text else c.accentContrast,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                OmmeshIcon(OmmeshIcons.Air, tint = c.textFaint, size = 13.dp)
                Text(
                    text = "До ${RoutingEngine.ROUNDS} трассировок от вас через $hubName · каждая измеряет в обе стороны",
                    color = c.textMuted,
                    fontSize = 11.5.sp
                )
            }
        }

        if (aEnd != null && bEnd != null) {
            OmmeshGroup {
                OmmeshLinkRow(
                    icon = OmmeshIcons.Radio,
                    label = "Прямая видимость",
                    hint = "Рельеф и 1-я зона Френеля между $hubName и $nbName",
                    onClick = { onOpenLos(aEnd, bEnd, directLeg) }
                )
            }
        }

        OmmeshGroup {
            OmmeshLinkRow(
                icon = OmmeshIcons.Repeater,
                label = nbName,
                hint = "Профиль",
                onClick = { onOpenProfile(nb.publicKey) }
            )
            OmmeshRowDivider()
            OmmeshLinkRow(
                icon = if (signedInNb) OmmeshIcons.Users else OmmeshIcons.Lock,
                label = "Соседи $nbName",
                hint = when {
                    !signedInNb -> "Войдите в $nbName, чтобы их увидеть"
                    nbListMeta != null && nbListMeta.atMs > 0L -> "Слышно: ${nbListMeta.total} · ${formatAgo(nbListMeta.atMs / 1000L)}"
                    else -> "Ещё не запрошено"
                },
                onClick = {
                    if (signedInNb) routingEngine.openNeighbours(nb.publicKey)
                    else onOpenProfile(nb.publicKey)
                }
            )
        }
    }
}

@Composable
private fun LinkSignalRow(label: String, hint: String, snr: Double?) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, color = c.text, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Text(hint, color = c.textMuted, fontSize = 11.5.sp)
        }
        if (snr != null) QualityChip(snr) else Text("—", color = c.textMuted, fontSize = 13.sp)
    }
}

@Composable
private fun NeighbourListItemRow(
    name: String,
    nodeType: Int,
    subtitle: String,
    stale: Boolean,
    snr: Double,
    clickable: Boolean,
    monoName: Boolean = false,
    onClick: () -> Unit
) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .let { m -> if (clickable) m.clickable(onClick = onClick) else m }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OmmeshAvatar(name = name, size = 32.dp, nodeType = nodeType)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = name,
                color = c.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = if (monoName) FontFamily.Monospace else FontFamily.Default,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = if (stale) c.warning else c.textMuted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        QualityChip(snr)
        if (clickable) {
            OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textFaint, size = 14.dp)
        }
    }
}

@Composable
private fun DotStat(color: Color, label: String) {
    val c = LocalOmmeshColors.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(label, color = c.textMuted, fontSize = 11.5.sp)
    }
}

@Composable
private fun FilterTagPill(label: String, onClick: () -> Unit) {
    val c = LocalOmmeshColors.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(c.accentSubtle)
            .border(1.dp, c.accent.copy(alpha = 0.4f), RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(label, color = c.accent, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
    }
}
