package dev.cm4ker.meshnet.app.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.routing.DiscoveryState
import dev.cm4ker.meshnet.app.routing.MeasuredLeg
import dev.cm4ker.meshnet.app.routing.MessagePingState
import dev.cm4ker.meshnet.app.routing.PingStage
import dev.cm4ker.meshnet.app.routing.PingState
import dev.cm4ker.meshnet.app.routing.PingWay
import dev.cm4ker.meshnet.app.routing.QuickPingWhy
import dev.cm4ker.meshnet.app.routing.RoutingEngine
import dev.cm4ker.meshnet.app.routing.SignalQuality
import dev.cm4ker.meshnet.app.routing.WayChoice
import dev.cm4ker.meshnet.app.routing.contactHops
import dev.cm4ker.meshnet.app.routing.contactLosEnd
import dev.cm4ker.meshnet.app.routing.contactRoute
import dev.cm4ker.meshnet.app.routing.formatSnrRu
import dev.cm4ker.meshnet.app.routing.isFloodPinned
import dev.cm4ker.meshnet.app.routing.lostInARow
import dev.cm4ker.meshnet.app.routing.nameOfHash
import dev.cm4ker.meshnet.app.routing.newestWay
import dev.cm4ker.meshnet.app.routing.qualityWordRu
import dev.cm4ker.meshnet.app.routing.relayOf
import dev.cm4ker.meshnet.app.routing.routeShortRu
import dev.cm4ker.meshnet.app.routing.selfLosEnd
import dev.cm4ker.meshnet.app.routing.snrQuality
import dev.cm4ker.meshnet.app.routing.tookTextRu
import dev.cm4ker.meshnet.app.routing.wayChoices
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun qualityColor(q: SignalQuality): Color {
    val c = LocalOmmeshColors.current
    return when (q) {
        SignalQuality.GOOD -> c.success
        SignalQuality.FAIR -> c.warning
        SignalQuality.WEAK -> c.danger
    }
}

@Composable
fun QualityChip(
    snr: Double,
    numbers: Boolean = true,
    trailing: (@Composable () -> Unit)? = null
) {
    val q = snrQuality(snr)
    val col = qualityColor(q)
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(col.copy(alpha = 0.14f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = qualityWordRu(q),
            color = col,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium
        )
        if (numbers) {
            Text(
                text = "${formatSnrRu(snr)} дБ",
                color = col.copy(alpha = 0.9f),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        if (trailing != null) trailing()
    }
}

@Composable
fun PingDots(marks: List<Boolean>, total: Int, live: Boolean) {
    val c = LocalOmmeshColors.current
    val pulse = if (live) {
        val transition = rememberInfiniteTransition(label = "pingDotPulse")
        transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(550), RepeatMode.Reverse),
            label = "pingDotAlpha"
        ).value
    } else 1f

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        for (i in 0 until total) {
            val (bg, alpha) = when {
                i < marks.size -> (if (marks[i]) c.success else c.danger) to 1f
                i == marks.size && live -> c.accent to pulse
                else -> c.borderStrong to 0.55f
            }
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .alpha(alpha)
                    .clip(CircleShape)
                    .background(bg)
            )
        }
    }
}

fun pingRelaysOf(p: PingState): List<String> =
    if (p.targetInChain) p.chain.dropLast(1) else p.chain

fun pingNamesAlong(p: PingState, contact: ContactRecord, contacts: List<ContactRecord>): List<String> {
    val key = contact.publicKey.lowercase()
    return listOf("Вы") +
        pingRelaysOf(p).map { h -> nameOfHash(h, contacts, key) ?: h } +
        contact.name.ifBlank { key.take(8) }
}

fun pingBreakWords(p: PingState, contacts: List<ContactRecord>): String? {
    val br = p.broken ?: return null
    return if (br.at == 0) {
        "на первом хопе"
    } else {
        val prevHash = br.chain.getOrNull(br.at - 1).orEmpty()
        val prevName = nameOfHash(prevHash, contacts) ?: prevHash
        "после $prevName"
    }
}

fun pingLegEnds(
    p: PingState,
    contact: ContactRecord,
    snapshot: SessionSnapshot,
    index: Int
): Pair<LosEnd, LosEnd>? {
    val key = contact.publicKey.lowercase()
    val ends = buildList<LosEnd?> {
        add(selfLosEnd(snapshot))
        pingRelaysOf(p).forEach { h ->
            val r = relayOf(h, snapshot.contacts, key)
            add(r?.let { contactLosEnd(it) })
        }
        add(contactLosEnd(contact))
    }
    val a = ends.getOrNull(index) ?: return null
    val b = ends.getOrNull(index + 1) ?: return null
    return a to b
}

fun chainLosEnds(chain: List<String>, snapshot: SessionSnapshot): List<LosEnd?> = buildList {
    add(selfLosEnd(snapshot))
    chain.forEach { h ->
        val r = relayOf(h, snapshot.contacts)
        add(r?.let { contactLosEnd(it) })
    }
}

/**
 * Node Profile Route Row + Quick Ping button + inline PingAnswer + hold-for-WaysCard sheet.
 * 1-to-1 with `apps/web/src/components/tools/RoutePing.tsx`.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RouteRow(
    contact: ContactRecord,
    snapshot: SessionSnapshot,
    routingEngine: RoutingEngine,
    onOpenRoute: () -> Unit,
    onOpenLos: (LosEnd, LosEnd, MeasuredLeg?) -> Unit
) {
    val c = LocalOmmeshColors.current
    val haptics = LocalHapticFeedback.current
    val routingState by routingEngine.state.collectAsState()
    val key = contact.publicKey.lowercase()

    DisposableEffect(key) {
        onDispose { routingEngine.forgetWay(key) }
    }

    val online = snapshot.status == SessionStatus.READY
    val way = routingState.ways[key] ?: PingWay.ROUTE
    val routePing = routingState.pings[key]?.takeIf { it.via == null }
    val directPing = routingState.pings[RoutingEngine.directKey(key)]
    val flood = routingState.discoveries[key]
    val message = routingState.messagePings[key]

    val flooding = isFloodPinned(key, snapshot.routing)
    val held = if (flooding) null else contactRoute(contact)
    val relayNames = held?.map { h -> nameOfHash(h, snapshot.contacts, key) ?: h }
    val signedIn = snapshot.logins[key]?.ok == true
    val choices = remember(contact, relayNames, signedIn) { wayChoices(contact, relayNames, signedIn) }
    val canRunWay: (PingWay) -> Boolean = { w -> online && choices.any { it.way == w && !it.disabled } }
    val short = routeShortRu(contactHops(contact.outPathLen), flooding)
    val busy = routePing?.running == true || directPing?.running == true || flood?.running == true || message?.running == true

    var waysOpen by remember { mutableStateOf(false) }

    fun go(w: PingWay) {
        if (!online || busy) return
        routingEngine.setWay(key, w)
        when (w) {
            PingWay.ROUTE -> routingEngine.pingOnce(key, direct = false)
            PingWay.DIRECT -> routingEngine.pingOnce(key, direct = true)
            PingWay.FLOOD -> routingEngine.discover(key)
            PingWay.MESSAGE -> routingEngine.pingByMessage(key)
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left: Route settings link
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onOpenRoute)
                    .padding(start = 14.dp, end = 10.dp, top = 11.dp, bottom = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Маршрут",
                    color = c.text,
                    fontSize = 14.5.sp,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = short,
                    color = if (flooding) c.warning else c.textMuted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textFaint, size = 14.dp)
            }

            // Vertical divider between route row and ping button
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(26.dp)
                    .background(c.border)
            )

            // Right: Ping button (tap = ping current way, hold = open WaysCard)
            Box(
                modifier = Modifier
                    .size(width = 52.dp, height = 48.dp)
                    .alpha(if (online) 1f else 0.45f)
                    .combinedClickable(
                        enabled = online,
                        onClick = { go(way) },
                        onLongClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            waysOpen = true
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = c.accent
                    )
                } else {
                    OmmeshIcon(
                        OmmeshIcons.Waves,
                        tint = if (way != PingWay.ROUTE) c.accent else c.textMuted,
                        size = 20.dp
                    )
                }
            }
        }

        // Inline PingAnswer below the row
        PingAnswerSection(
            contact = contact,
            snapshot = snapshot,
            routingEngine = routingEngine,
            route = routePing,
            direct = directPing,
            flood = flood,
            message = message,
            canRunWay = canRunWay,
            onGo = ::go,
            onOpenLos = onOpenLos
        )
    }

    if (waysOpen) {
        WaysCardSheet(
            choices = choices.map { it.copy(disabled = it.disabled || busy) },
            current = way,
            onPick = { picked ->
                waysOpen = false
                go(picked)
            },
            onDismiss = { waysOpen = false }
        )
    }
}

private data class AnswerAction(
    val label: String,
    val icon: ImageVector?,
    val run: () -> Unit
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PingAnswerSection(
    contact: ContactRecord,
    snapshot: SessionSnapshot,
    routingEngine: RoutingEngine,
    route: PingState?,
    direct: PingState?,
    flood: DiscoveryState?,
    message: MessagePingState?,
    canRunWay: (PingWay) -> Boolean,
    onGo: (PingWay) -> Unit,
    onOpenLos: (LosEnd, LosEnd, MeasuredLeg?) -> Unit
) {
    val c = LocalOmmeshColors.current
    val key = contact.publicKey.lowercase()
    val online = snapshot.status == SessionStatus.READY
    val newest = newestWay(route?.at, direct?.at, flood?.at, message?.at) ?: return
    var legsOpen by remember { mutableStateOf(false) }
    LaunchedEffect(key, newest) { legsOpen = false }

    HorizontalDivider(color = c.border, modifier = Modifier.padding(horizontal = 12.dp))

    // Full 5-round / locate / search check
    if ((newest == PingWay.ROUTE && route != null && !route.quick) ||
        (newest == PingWay.DIRECT && direct != null && !direct.quick)
    ) {
        val p = if (newest == PingWay.DIRECT) direct!! else route!!
        val names = pingNamesAlong(p, contact, snapshot.contacts)
        val relays = pingRelaysOf(p)
        val reach = if (p.targetInChain) null else if (relays.isNotEmpty()) names.getOrNull(names.lastIndex - 1) else null
        val gaveUp = !p.running && p.search?.done == true && p.search.found.not()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CheckResultCard(
                p = p,
                names = names,
                reach = reach,
                placed = contactLosEnd(contact) != null,
                contacts = snapshot.contacts,
                onLeg = { idx ->
                    pingLegEnds(p, contact, snapshot, idx)?.let { (a, b) ->
                        onOpenLos(a, b, RoutingEngine.measuredLegs(p).getOrNull(idx))
                    }
                },
                onUndo = { routingEngine.undoFound(key) }
            )
            if (gaveUp) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OmmeshButton(
                        onClick = { routingEngine.keepLooking(key) },
                        enabled = online,
                        size = OmmeshButtonSize.SM
                    ) {
                        OmmeshIcon(OmmeshIcons.Search, tint = c.text, size = 14.dp)
                        Spacer(Modifier.width(4.dp))
                        Text("Искать дальше", color = c.text, fontSize = 12.5.sp)
                    }
                    if (canRunWay(PingWay.FLOOD)) {
                        OmmeshButton(
                            onClick = { onGo(PingWay.FLOOD) },
                            size = OmmeshButtonSize.SM
                        ) {
                            OmmeshIcon(OmmeshIcons.Nodes, tint = c.text, size = 14.dp)
                            Spacer(Modifier.width(4.dp))
                            Text("По всей сети", color = c.text, fontSize = 12.5.sp)
                        }
                    }
                }
            }
        }
        return
    }

    val acts = ArrayList<AnswerAction>()
    fun offer(w: PingWay, label: String, icon: ImageVector) {
        if (canRunWay(w)) acts.add(AnswerAction(label, icon) { onGo(w) })
    }

    var dots: Pair<List<Boolean>, Boolean>? = null
    var text = ""
    var toneColor = c.text
    var chip: (@Composable () -> Unit)? = null
    var expandable = false
    var signalBlock: (@Composable () -> Unit)? = null
    var note: String? = null

    when (newest) {
        PingWay.ROUTE, PingWay.DIRECT -> {
            val p = (if (newest == PingWay.DIRECT) direct else route)!!
            val isDirect = newest == PingWay.DIRECT
            val last = p.chain.lastOrNull()
            val upTo = if (!isDirect && !p.targetInChain && last != null) {
                nameOfHash(last, snapshot.contacts, key) ?: last
            } else null
            val runsOk = p.runs.map { it.ok }
            if (runsOk.isNotEmpty() || p.running) dots = runsOk to p.running
            val lastRun = p.runs.lastOrNull()
            when {
                p.why == QuickPingWhy.NO_WAY -> {
                    text = "Путь неизвестен"
                    toneColor = c.textMuted
                    acts.add(AnswerAction("Найти путь", OmmeshIcons.Search) { routingEngine.findWayRound(key) })
                    offer(PingWay.FLOOD, "По всей сети", OmmeshIcons.Nodes)
                }
                p.why == QuickPingWhy.NOTHING_BETWEEN -> {
                    text = "Между вами нет ретрансляторов: пингом не проверить"
                    toneColor = c.textMuted
                    offer(PingWay.MESSAGE, "Сообщением", OmmeshIcons.Send)
                }
                p.error != null -> {
                    text = p.error
                    toneColor = c.danger
                }
                p.running -> {
                    text = when {
                        isDirect -> "Напрямую: жду ответ…"
                        upTo != null -> "До $upTo: жду ответ…"
                        else -> "Жду ответ…"
                    }
                    toneColor = c.textMuted
                }
                lastRun?.ok == true -> {
                    val time = tookTextRu(lastRun.rttMs ?: 0L)
                    text = when {
                        isDirect -> "Напрямую · $time"
                        upTo != null -> "До $upTo · $time"
                        else -> time
                    }
                    val weakest = RoutingEngine.weakestLeg(p)
                    val legs = lastRun.legs
                    if (legs.size == 1) {
                        val leg = legs[0]
                        val ends = pingLegEnds(p, contact, snapshot, 0)
                        chip = weakest?.let { w -> { QualityChip(w.second, numbers = false) } }
                        signalBlock = {
                            LegSnrRow(
                                leg = leg,
                                clickable = ends != null,
                                onClick = { ends?.let { (a, b) -> onOpenLos(a, b, leg) } }
                            )
                        }
                    } else if (legs.size > 1) {
                        expandable = true
                        chip = weakest?.let { w ->
                            {
                                QualityChip(w.second, numbers = true) {
                                    OmmeshIcon(
                                        OmmeshIcons.ChevronDown,
                                        tint = qualityColor(snrQuality(w.second)),
                                        size = 12.dp,
                                        modifier = Modifier.rotate(if (legsOpen) 180f else 0f)
                                    )
                                }
                            }
                        }
                        if (legsOpen) {
                            val names = pingNamesAlong(p, contact, snapshot.contacts)
                            signalBlock = {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    legs.forEachIndexed { i, leg ->
                                        val ends = pingLegEnds(p, contact, snapshot, i)
                                        val qCol = qualityColor(snrQuality(leg.worseSnr))
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(c.panel)
                                                .let { m ->
                                                    if (ends != null) m.clickable { onOpenLos(ends.first, ends.second, leg) } else m
                                                }
                                                .padding(horizontal = 10.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(qCol)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "${names.getOrElse(i) { "" }} ↔ ${names.getOrElse(i + 1) { "" }}",
                                                    color = c.text,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = legSnrAnnotated(leg),
                                                    fontSize = 11.5.sp
                                                )
                                            }
                                            if (ends != null) {
                                                OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textFaint, size = 13.dp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else if (weakest != null) {
                        chip = { QualityChip(weakest.second, numbers = false) }
                    }
                    if (isDirect && (contactHops(contact.outPathLen) ?: 0) > 0 && !isFloodPinned(key, snapshot.routing)) {
                        acts.add(
                            AnswerAction("Сделать маршрутом", OmmeshIcons.Air) {
                                if (routingEngine.setRoute(key, emptyList())) {
                                    routingEngine.settleDirect(key)
                                }
                            }
                        )
                    }
                }
                else -> {
                    val lost = lostInARow(runsOk)
                    text = when {
                        isDirect -> "Напрямую не слышно"
                        upTo != null -> "До $upTo · нет ответа"
                        lost > 1 -> "Нет ответа ${pluralRu(lost, "раз", "раза", "раз")} подряд"
                        else -> "Нет ответа"
                    }
                    toneColor = c.danger
                    if (!isDirect && lost > 1) {
                        acts.add(AnswerAction("Найти обход", OmmeshIcons.Search) { routingEngine.findWayRound(key) })
                        if (contact.type == 2) offer(PingWay.DIRECT, "Напрямую", OmmeshIcons.Air)
                        else offer(PingWay.MESSAGE, "Сообщением", OmmeshIcons.Send)
                    }
                }
            }
        }
        PingWay.FLOOD -> {
            val d = flood!!
            when {
                d.running -> {
                    text = "По всей сети: жду ответ…"
                    toneColor = c.textMuted
                }
                d.found -> {
                    val how = when {
                        !d.changed -> "путь тот же"
                        d.kept -> "новый путь, теперь это маршрут"
                        else -> "другой путь, ваш маршрут не тронут"
                    }
                    text = "По всей сети · ${tookTextRu(d.tookMs ?: 0L)} · $how"
                    if (d.changed && d.kept) {
                        acts.add(AnswerAction("Отменить", null) { routingEngine.undoDiscovery(key) })
                    }
                }
                d.silent -> {
                    text = "По всей сети · нет ответа"
                    toneColor = c.danger
                    val name = contact.name.ifBlank { key.take(8) }
                    val signedOut = (contact.type == 2 || contact.type == 3) && snapshot.logins[key]?.ok != true
                    note = when {
                        signedOut -> "$name отвечает только радио, которое вошло в него."
                        contact.type == 1 -> "$name отвечает, только если на его радио вам разрешено запрашивать показания и вы есть у него в контактах."
                        else -> "Возможно, узел сейчас вне досягаемости."
                    }
                    offer(PingWay.MESSAGE, "Сообщением", OmmeshIcons.Send)
                }
                else -> {
                    text = d.error ?: "По всей сети · нет ответа"
                    toneColor = c.danger
                }
            }
        }
        PingWay.MESSAGE -> {
            val m = message!!
            when {
                m.running -> {
                    text = "Жду доставку «Проверка связи»…"
                    toneColor = c.textMuted
                }
                m.ok -> {
                    text = "Сообщением · дошло за ${tookTextRu(m.ms ?: 0L)}"
                    chip = {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(c.success.copy(alpha = 0.14f))
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text("Дошло", color = c.success, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                else -> {
                    text = m.error ?: "Сообщением · не дошло"
                    toneColor = c.danger
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .let { m -> if (expandable) m.clickable { legsOpen = !legsOpen } else m },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (dots != null) {
                PingDots(marks = dots.first, total = dots.first.size + if (dots.second) 1 else 0, live = dots.second)
            }
            Text(
                text = text,
                color = toneColor,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f)
            )
            if (chip != null) chip()
        }
        signalBlock?.invoke()
        if (note != null) {
            Text(text = note, color = c.textMuted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        if (acts.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                acts.forEach { a ->
                    OmmeshButton(
                        onClick = a.run,
                        enabled = online,
                        size = OmmeshButtonSize.SM
                    ) {
                        if (a.icon != null) {
                            OmmeshIcon(a.icon, tint = c.text, size = 14.dp)
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(a.label, color = c.text, fontSize = 12.5.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun legSnrAnnotated(leg: MeasuredLeg) = buildAnnotatedString {
    val c = LocalOmmeshColors.current
    withStyle(SpanStyle(color = c.textMuted)) { append("туда ") }
    withStyle(SpanStyle(color = qualityColor(snrQuality(leg.outSnr)), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)) {
        append("${formatSnrRu(leg.outSnr)} дБ")
    }
    if (leg.backSnr != null) {
        withStyle(SpanStyle(color = c.textMuted)) { append(" · обратно ") }
        withStyle(SpanStyle(color = qualityColor(snrQuality(leg.backSnr)), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)) {
            append("${formatSnrRu(leg.backSnr)} дБ")
        }
    }
}

@Composable
private fun LegSnrRow(
    leg: MeasuredLeg,
    clickable: Boolean,
    onClick: () -> Unit
) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .let { m -> if (clickable) m.clickable(onClick = onClick) else m }
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = legSnrAnnotated(leg), fontSize = 12.5.sp)
        if (clickable) {
            OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textFaint, size = 14.dp)
        }
    }
}

/**
 * Full 5-round check / break location / detour search status display (`RouteSheet.tsx#CheckResult`).
 */
@Composable
fun CheckResultCard(
    p: PingState,
    names: List<String>,
    reach: String?,
    placed: Boolean,
    contacts: List<ContactRecord>,
    onLeg: (Int) -> Unit,
    onUndo: (() -> Unit)? = null
) {
    val c = LocalOmmeshColors.current
    if (p.error != null && !p.running) {
        Text(text = p.error, color = c.textMuted, fontSize = 12.5.sp, lineHeight = 17.sp)
        return
    }
    val broke = pingBreakWords(p, contacts)

    if (p.running) {
        when (p.stage) {
            PingStage.LOCATE -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PingDots(p.runs.map { it.ok }, RoutingEngine.ROUNDS, live = false)
                    Text("Дважды нет ответа · поиск места обрыва…", color = c.textMuted, fontSize = 12.5.sp)
                }
            }
            PingStage.SEARCH -> {
                val s = p.search
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (broke != null) {
                        Text("Обрыв $broke", color = c.danger, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (s != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PingDots(s.tries, s.total, live = true)
                            val n = minOf(s.tries.size + 1, s.total)
                            val lbl = if (p.broken != null) "Поиск обхода: $n из ${s.total}…" else "Поиск пути: $n из ${s.total}…"
                            Text(lbl, color = c.textMuted, fontSize = 12.5.sp)
                        }
                    }
                }
            }
            else -> {
                val n = minOf(p.runs.size + 1, RoutingEngine.ROUNDS)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PingDots(p.runs.map { it.ok }, RoutingEngine.ROUNDS, live = true)
                    Text("Проверка $n из ${RoutingEngine.ROUNDS}…", color = c.textMuted, fontSize = 12.5.sp)
                }
            }
        }
        return
    }

    val weakest = RoutingEngine.weakestLeg(p)

    @Composable
    fun WeakLegRow(lost: Int) {
        if (weakest != null && (weakest.second < -5.0 || lost > 0)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(c.warning.copy(alpha = 0.10f))
                    .clickable { onLeg(weakest.first) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OmmeshIcon(OmmeshIcons.Alert, tint = c.warning, size = 16.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Слабее всего: ${names.getOrElse(weakest.first) { "" }} ↔ ${names.getOrElse(weakest.first + 1) { "" }}",
                        color = c.text,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "${formatSnrRu(weakest.second)} дБ · нажмите для прямой видимости",
                        color = c.textMuted,
                        fontSize = 11.5.sp
                    )
                }
                OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textFaint, size = 14.dp)
            }
        }
    }

    val search = p.search
    if (search != null) {
        if (search.found) {
            val relaysCount = (names.size - 2).coerceAtLeast(0)
            val viaText = if (relaysCount == 0) "напрямую" else "через ${pluralRu(relaysCount, "ретранслятор", "ретранслятора", "ретрансляторов")}"
            val rtt = p.runs.firstOrNull()?.rttMs
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (p.broken != null) "Найден обход" else "Найден путь",
                        color = c.success,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (rtt != null) "$viaText · ${String.format(Locale.US, "%.1f", rtt / 1000.0)} с" else viaText,
                        color = c.textMuted,
                        fontSize = 12.5.sp,
                        modifier = Modifier.weight(1f)
                    )
                    if (weakest != null) QualityChip(weakest.second)
                }
                val noteBase = when {
                    search.tries.size > 1 && p.broken != null -> "С попытки ${search.tries.size} · старый оборвался ${broke.orEmpty()}"
                    search.tries.size > 1 -> "С попытки ${search.tries.size} · теперь это маршрут"
                    p.broken != null -> "Старый оборвался ${broke.orEmpty()}"
                    else -> "Теперь это маршрут"
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(text = noteBase, color = c.textMuted, fontSize = 12.sp)
                    if (search.before != null && onUndo != null) {
                        Text("·", color = c.textFaint, fontSize = 12.sp)
                        Text(
                            text = "Отменить",
                            color = c.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.clickable(onClick = onUndo)
                        )
                    }
                }
                if (search.back != null && placed) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        LegendChip(color = c.accent, label = "туда")
                        LegendChip(color = c.textMuted, label = "обратно")
                    }
                }
                WeakLegRow(0)
            }
            return
        }
        val silent = search.tries.size
        val detail = when {
            silent > 0 -> "${pluralRu(silent, "другой путь", "других пути", "других путей")} молчит."
            broke != null -> "Из того, что слышит радио, обхода нет."
            else -> "Радио пока мало знает о сети вокруг."
        }
        Text(
            text = "Путь не найден. ${if (broke != null) "Обрыв $broke. " else ""}$detail",
            color = c.danger,
            fontSize = 12.5.sp,
            lineHeight = 17.sp
        )
        return
    }

    if (p.broken != null) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(c.danger.copy(alpha = 0.10f))
                .clickable { onLeg(p.broken.at) }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OmmeshIcon(OmmeshIcons.Alert, tint = c.danger, size = 16.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Нет ответа · обрыв ${broke.orEmpty()}",
                    color = c.danger,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium
                )
                Text("нажмите для прямой видимости", color = c.textMuted, fontSize = 11.5.sp)
            }
            OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textFaint, size = 14.dp)
        }
        return
    }

    val done = p.runs.size
    if (done == 0) return
    val good = p.runs.filter { it.ok }
    if (good.isEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Нет ответа", color = c.danger, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = if (reach != null) "вернулось 0 из $done от $reach" else "вернулось 0 из $done",
                color = c.textMuted,
                fontSize = 12.5.sp
            )
        }
        return
    }
    val avgMs = (good.sumOf { it.rttMs ?: 0L }.toDouble() / good.size).roundToInt()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "$avgMs мс",
                color = c.text,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = if (reach != null) "вернулось ${good.size} из $done · до $reach" else "вернулось ${good.size} из $done",
                color = c.textMuted,
                fontSize = 12.5.sp,
                modifier = Modifier.weight(1f)
            )
            if (weakest != null) QualityChip(weakest.second)
        }
        WeakLegRow(done - good.size)
    }
}

@Composable
private fun LegendChip(color: Color, label: String) {
    val c = LocalOmmeshColors.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .size(width = 12.dp, height = 3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color)
        )
        Text(label, color = c.textMuted, fontSize = 11.5.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WaysCardSheet(
    choices: List<WayChoice>,
    current: PingWay,
    onPick: (PingWay) -> Unit,
    onDismiss: () -> Unit
) {
    val c = LocalOmmeshColors.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.elevated,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(top = 14.dp, bottom = 18.dp)
        ) {
            Text(
                text = "Как пинговать",
                color = c.textMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
            choices.forEachIndexed { idx, ch ->
                if (idx > 0) HorizontalDivider(color = c.border, modifier = Modifier.padding(horizontal = 16.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (ch.disabled) 0.45f else 1f)
                        .clickable(enabled = !ch.disabled) { onPick(ch.way) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(modifier = Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                        if (ch.way == current) {
                            OmmeshIcon(OmmeshIcons.Check, tint = c.accent, size = 16.dp)
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = ch.label,
                            color = c.text,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = ch.hint,
                            color = c.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                    }
                }
            }
        }
    }
}
