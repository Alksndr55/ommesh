package dev.cm4ker.meshnet.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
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
import dev.cm4ker.meshnet.app.text.LocalOmmeshLang
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.text.i18n
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val HOLD_MS = 350L
private const val SLOP_DP = 8f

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
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val q = snrQuality(snr)
    val col = qualityColor(q)
    Row(
        modifier = Modifier
            .clip(c.shape(999.dp))
            .background(col.copy(alpha = 0.14f))
            .padding(horizontal = 9.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = qualityWordRu(q),
            color = col,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.alignByBaseline()
        )
        if (numbers) {
            Text(
                text = OmmeshI18n.t("tools.unit.db", "value" to formatSnrRu(snr), lang = lang),
                color = col.copy(alpha = 0.85f),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.alignByBaseline()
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
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        for (i in 0 until total) {
            val (bg, alpha) = when {
                i < marks.size -> (if (marks[i]) c.success else c.danger) to 1f
                i == marks.size && live -> c.accent to pulse
                else -> c.borderStrong to 0.55f
            }
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .alpha(alpha)
                    .clip(c.shape(999.dp))
                    .background(bg)
            )
        }
    }
}

fun pingRelaysOf(p: PingState): List<String> =
    if (p.targetInChain) p.chain.dropLast(1) else p.chain

fun pingNamesAlong(p: PingState, contact: ContactRecord, contacts: List<ContactRecord>): List<String> {
    val key = contact.publicKey.lowercase()
    return listOf(OmmeshI18n.t("tools.you")) +
        pingRelaysOf(p).map { h -> nameOfHash(h, contacts, key) ?: h } +
        contact.name.ifBlank { key.take(8) }
}

fun pingBreakWords(p: PingState, contacts: List<ContactRecord>): String? {
    val br = p.broken ?: return null
    return if (br.at == 0) {
        OmmeshI18n.t("tools.break.first")
    } else {
        val prevHash = br.chain.getOrNull(br.at - 1).orEmpty()
        val prevName = nameOfHash(prevHash, contacts) ?: prevHash
        OmmeshI18n.t("tools.break.after", "name" to prevName)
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
 * Node Profile Route Row + Quick Ping button + inline PingAnswer + compact hold-and-slide WaysCard popover.
 * 1-to-1 with `apps/web/src/components/tools/RoutePing.tsx`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RouteRow(
    contact: ContactRecord,
    snapshot: SessionSnapshot,
    routingEngine: RoutingEngine,
    onOpenRoute: () -> Unit,
    onOpenLos: (LosEnd, LosEnd, MeasuredLeg?) -> Unit,
    onToast: ((String) -> Unit)? = null
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val density = LocalDensity.current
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
    val choices = remember(contact, relayNames, signedIn, lang) { wayChoices(contact, relayNames, signedIn) }
    val canRunWay: (PingWay) -> Boolean = { w -> online && choices.any { it.way == w && !it.disabled } }
    val short = remember(contact.outPathLen, flooding, lang) { routeShortRu(contactHops(contact.outPathLen), flooding) }
    val busy = routePing?.running == true || directPing?.running == true || flood?.running == true || message?.running == true

    var waysOpen by remember { mutableStateOf(false) }
    var waysHeld by remember { mutableStateOf(false) }
    var litWay by remember { mutableStateOf<PingWay?>(null) }

    // Main-window coordinates for Telegram-style hold-and-slide selection over the anchored WaysCard Popup
    var anchorWindowPos by remember { mutableStateOf(Offset.Zero) }
    var popupWindowOrigin by remember { mutableStateOf(IntOffset.Zero) }
    val itemBoundsInPopup = remember { mutableStateMapOf<PingWay, Rect>() }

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

    val effectiveChoices = remember(choices, busy) {
        choices.map { it.copy(disabled = it.disabled || busy) }
    }
    val latestOnline by rememberUpdatedState(online)
    val latestWay by rememberUpdatedState(way)
    val latestChoices by rememberUpdatedState(effectiveChoices)
    val latestGo by rememberUpdatedState(::go)

    fun hitWayAtWindow(winPos: Offset): PingWay? {
        val ox = popupWindowOrigin.x.toFloat()
        val oy = popupWindowOrigin.y.toFloat()
        for (ch in latestChoices) {
            if (ch.disabled) continue
            val rect = itemBoundsInPopup[ch.way] ?: continue
            if (rect.translate(ox, oy).contains(winPos)) return ch.way
        }
        return null
    }

    val slopPx = with(density) { SLOP_DP.dp.toPx() }
    val pingA11yLabel = i18n("tools.quick.ping")

    Column(modifier = Modifier.fillMaxWidth()) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val beside = maxWidth >= 350.dp
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left: Route settings link (beside when >= 350dp, stacked when narrower, matching Web `tools.css:412-430`)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clickable(onClick = onOpenRoute)
                        .padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (beside) {
                        Text(
                            text = i18n("tools.route.title"),
                            color = c.text,
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = short,
                            color = if (flooding) c.warning else c.textMuted,
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            Text(
                                text = i18n("tools.route.title"),
                                color = c.text,
                                fontSize = 14.sp,
                                lineHeight = 18.sp
                            )
                            Text(
                                text = short,
                                color = if (flooding) c.warning else c.textMuted,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textFaint, size = 14.dp)
                }

                // Right: Exact `.ping-button` from RoutePing.tsx — tap pings, hold >= 350ms opens compact WaysCard & slides to pick
                val pingShape = c.shape(10.dp)
                val pingBgAlpha = if (waysOpen) 0.16f else 0.08f
                val pingTint = when {
                    !online -> c.textFaint
                    waysOpen -> c.accent
                    else -> c.textMuted
                }
                Box(
                    modifier = Modifier
                        .padding(start = 4.dp, end = 8.dp)
                        .size(40.dp)
                        .onGloballyPositioned { coords ->
                            anchorWindowPos = coords.positionInWindow()
                        }
                        .clip(pingShape)
                        .background(c.text.copy(alpha = pingBgAlpha))
                        .semantics {
                            role = Role.Button
                            contentDescription = pingA11yLabel
                            if (online) {
                                onClick {
                                    latestGo(latestWay)
                                    true
                                }
                                onLongClick {
                                    waysHeld = false
                                    waysOpen = true
                                    true
                                }
                            }
                        }
                        .pointerInput(slopPx) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                if (!latestOnline) return@awaitEachGesture
                                val startPos = down.position
                                var draggedOut = false
                                var liftedEarly = false

                                // Wait up to HOLD_MS (350ms) before opening hold-and-slide WaysCard
                                withTimeoutOrNull(HOLD_MS) {
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull()
                                        if (ch == null || !ch.pressed) {
                                            liftedEarly = true
                                            break
                                        }
                                        if (hypot(ch.position.x - startPos.x, ch.position.y - startPos.y) > slopPx) {
                                            draggedOut = true
                                            break
                                        }
                                    }
                                }

                                if (draggedOut) return@awaitEachGesture
                                if (liftedEarly) {
                                    latestGo(latestWay)
                                    return@awaitEachGesture
                                }

                                // Hold threshold reached -> open compact popover & track finger sliding over choices
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                litWay = null
                                waysHeld = true
                                waysOpen = true

                                var lastHovered: PingWay? = null
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull()
                                    if (ch == null) break
                                    ch.consume()
                                    val winPos = anchorWindowPos + ch.position
                                    val hovered = hitWayAtWindow(winPos)
                                    if (hovered != lastHovered) {
                                        if (hovered != null) {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        lastHovered = hovered
                                        litWay = hovered
                                    }
                                    if (!ch.pressed) {
                                        val picked = hovered
                                        waysHeld = false
                                        litWay = null
                                        if (picked != null) {
                                            waysOpen = false
                                            latestGo(picked)
                                        }
                                        break
                                    }
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (busy) {
                        OmmeshSpinner(size = 14.dp, color = c.textMuted)
                    } else {
                        OmmeshIcon(
                            OmmeshIcons.Ping,
                            tint = pingTint,
                            size = 20.dp
                        )
                    }

                    if (waysOpen) {
                        WaysCardPopover(
                            choices = effectiveChoices,
                            current = way,
                            held = waysHeld,
                            litWay = litWay,
                            onPopupPositioned = { popupWindowOrigin = it },
                            onItemBounds = { itemWay, rect -> itemBoundsInPopup[itemWay] = rect },
                            onPick = { picked ->
                                waysOpen = false
                                waysHeld = false
                                litWay = null
                                go(picked)
                            },
                            onDismiss = {
                                if (!waysHeld) {
                                    waysOpen = false
                                    litWay = null
                                }
                            }
                        )
                    }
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
            onOpenLos = onOpenLos,
            onToast = onToast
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
    onOpenLos: (LosEnd, LosEnd, MeasuredLeg?) -> Unit,
    onToast: ((String) -> Unit)? = null
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val key = contact.publicKey.lowercase()
    val online = snapshot.status == SessionStatus.READY
    val newest = newestWay(route?.at, direct?.at, flood?.at, message?.at) ?: return
    var legsOpen by remember { mutableStateOf(false) }
    LaunchedEffect(key, newest) { legsOpen = false }

    OmmeshRowDivider()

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
                .padding(horizontal = 12.dp, vertical = 10.dp),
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
                onUndo = {
                    routingEngine.undoFound(key)
                    onToast?.invoke(OmmeshI18n.t("tools.route.putBack", lang = lang))
                }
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
                        OmmeshIcon(OmmeshIcons.Search, tint = c.text, size = 16.dp)
                        Text(i18n("tools.keepLooking"), color = c.text, fontSize = 12.sp)
                    }
                    if (canRunWay(PingWay.FLOOD)) {
                        OmmeshButton(
                            onClick = { onGo(PingWay.FLOOD) },
                            size = OmmeshButtonSize.SM
                        ) {
                            OmmeshIcon(OmmeshIcons.Nodes, tint = c.text, size = 16.dp)
                            Text(i18n("tools.quick.way.flood"), color = c.text, fontSize = 12.sp)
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
                    text = OmmeshI18n.t("tools.quick.noWay", lang = lang)
                    toneColor = c.textMuted
                    acts.add(
                        AnswerAction(
                            OmmeshI18n.t("tools.quick.findWay", lang = lang),
                            OmmeshIcons.Search
                        ) { routingEngine.findWayRound(key) }
                    )
                    offer(PingWay.FLOOD, OmmeshI18n.t("tools.quick.way.flood", lang = lang), OmmeshIcons.Nodes)
                }
                p.why == QuickPingWhy.NOTHING_BETWEEN -> {
                    text = OmmeshI18n.t("tools.quick.nothingBetween", lang = lang)
                    toneColor = c.textMuted
                    offer(PingWay.MESSAGE, OmmeshI18n.t("tools.quick.way.message", lang = lang), OmmeshIcons.Send)
                }
                p.error != null -> {
                    text = p.error
                    toneColor = c.danger
                }
                p.running -> {
                    text = when {
                        isDirect -> OmmeshI18n.t("tools.quick.waitingDirect", lang = lang)
                        upTo != null -> OmmeshI18n.t("tools.quick.waitingUpTo", "name" to upTo, lang = lang)
                        else -> OmmeshI18n.t("tools.quick.waiting", lang = lang)
                    }
                    toneColor = c.textMuted
                }
                lastRun?.ok == true -> {
                    val time = tookTextRu(lastRun.rttMs ?: 0L)
                    text = when {
                        isDirect -> OmmeshI18n.t("tools.quick.direct", "time" to time, lang = lang)
                        upTo != null -> OmmeshI18n.t("tools.quick.upTo", "name" to upTo, "time" to time, lang = lang)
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
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .drawBehind {
                                            drawLine(
                                                color = c.border,
                                                start = Offset(0f, 0f),
                                                end = Offset(size.width, 0f),
                                                strokeWidth = 1.dp.toPx(),
                                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
                                            )
                                        }
                                        .padding(top = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    legs.forEachIndexed { i, leg ->
                                        val ends = pingLegEnds(p, contact, snapshot, i)
                                        val qCol = qualityColor(snrQuality(leg.worseSnr))
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(c.shape(8.dp))
                                                .background(c.text.copy(alpha = 0.04f))
                                                .let { m ->
                                                    if (ends != null) m.clickable { onOpenLos(ends.first, ends.second, leg) } else m
                                                }
                                                .padding(horizontal = 8.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(8.dp)
                                                    .clip(c.shape(999.dp))
                                                    .background(qCol)
                                            )
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(1.dp)
                                            ) {
                                                Text(
                                                    text = "${names.getOrElse(i) { "" }} ↔ ${names.getOrElse(i + 1) { "" }}",
                                                    color = c.text,
                                                    fontSize = 12.5.sp,
                                                    lineHeight = 16.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                                Text(
                                                    text = legSnrAnnotated(leg),
                                                    fontSize = 11.5.sp,
                                                    lineHeight = 15.sp
                                                )
                                            }
                                            if (ends != null) {
                                                OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textFaint, size = 14.dp)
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
                            AnswerAction(OmmeshI18n.t("tools.direct.keep", lang = lang), OmmeshIcons.Direct) {
                                if (routingEngine.setRoute(key, emptyList())) {
                                    routingEngine.settleDirect(key)
                                    onToast?.invoke(OmmeshI18n.t("tools.route.saved", lang = lang))
                                }
                            }
                        )
                    }
                }
                else -> {
                    val lost = lostInARow(runsOk)
                    text = when {
                        isDirect -> OmmeshI18n.t("tools.quick.directSilent", lang = lang)
                        upTo != null -> OmmeshI18n.t("tools.quick.upToNoAnswer", "name" to upTo, lang = lang)
                        lost > 1 -> OmmeshI18n.t("tools.quick.noAnswerRow", count = lost, lang = lang)
                        else -> OmmeshI18n.t("tools.quick.noAnswer", lang = lang)
                    }
                    toneColor = c.danger
                    if (!isDirect && lost > 1) {
                        acts.add(
                            AnswerAction(
                                OmmeshI18n.t("tools.quick.findWayRound", lang = lang),
                                OmmeshIcons.Search
                            ) { routingEngine.findWayRound(key) }
                        )
                        if (contact.type == 2) {
                            offer(PingWay.DIRECT, OmmeshI18n.t("tools.quick.way.direct", lang = lang), OmmeshIcons.Direct)
                        } else {
                            offer(PingWay.MESSAGE, OmmeshI18n.t("tools.quick.way.message", lang = lang), OmmeshIcons.Send)
                        }
                    }
                }
            }
        }
        PingWay.FLOOD -> {
            val d = flood!!
            when {
                d.running -> {
                    text = OmmeshI18n.t("tools.quick.waitingFlood", lang = lang)
                    toneColor = c.textMuted
                }
                d.found -> {
                    val how = when {
                        !d.changed -> OmmeshI18n.t("tools.quick.floodSame", lang = lang)
                        d.kept -> OmmeshI18n.t("tools.quick.floodNew", lang = lang)
                        else -> OmmeshI18n.t("tools.quick.floodKept", lang = lang)
                    }
                    text = "${OmmeshI18n.t("tools.quick.flood", "time" to tookTextRu(d.tookMs ?: 0L), lang = lang)} · $how"
                    if (d.changed && d.kept) {
                        acts.add(
                            AnswerAction(OmmeshI18n.t("common.undo", lang = lang), null) {
                                routingEngine.undoDiscovery(key)
                                onToast?.invoke(OmmeshI18n.t("tools.route.putBack", lang = lang))
                            }
                        )
                    }
                }
                d.silent -> {
                    text = OmmeshI18n.t("tools.quick.floodSilent", lang = lang)
                    toneColor = c.danger
                    val name = contact.name.ifBlank { key.take(8) }
                    val signedOut = (contact.type == 2 || contact.type == 3) && snapshot.logins[key]?.ok != true
                    note = when {
                        signedOut -> OmmeshI18n.t("tools.search.signedOnly", "name" to name, lang = lang)
                        contact.type == 1 -> OmmeshI18n.t("tools.search.readingsOnly", "name" to name, lang = lang)
                        else -> OmmeshI18n.t("tools.search.outOfRange", lang = lang)
                    }
                    offer(PingWay.MESSAGE, OmmeshI18n.t("tools.quick.way.message", lang = lang), OmmeshIcons.Send)
                }
                else -> {
                    text = d.error ?: OmmeshI18n.t("tools.quick.floodSilent", lang = lang)
                    toneColor = c.danger
                }
            }
        }
        PingWay.MESSAGE -> {
            val m = message!!
            when {
                m.running -> {
                    text = if (m.tryNo > 0 && m.tries > 0) {
                        OmmeshI18n.t("tools.quick.waitingMessageTry", "n" to m.tryNo, "total" to m.tries, lang = lang)
                    } else {
                        OmmeshI18n.t("tools.quick.waitingMessage", lang = lang)
                    }
                    toneColor = c.textMuted
                }
                m.ok -> {
                    text = OmmeshI18n.t("tools.quick.message", "time" to tookTextRu(m.ms ?: 0L), lang = lang)
                    chip = {
                        Box(
                            modifier = Modifier
                                .clip(c.shape(999.dp))
                                .background(c.success.copy(alpha = 0.14f))
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                i18n("tools.quick.arrived"),
                                color = c.success,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
                else -> {
                    text = m.error ?: OmmeshI18n.t("tools.quick.messageLost", lang = lang)
                    toneColor = c.danger
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 26.dp)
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
                            OmmeshIcon(a.icon, tint = c.text, size = 16.dp)
                        }
                        Text(a.label, color = c.text, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun legSnrAnnotated(leg: MeasuredLeg): AnnotatedString {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val outText = OmmeshI18n.t("tools.unit.db", "value" to formatSnrRu(leg.outSnr), lang = lang)
    val backText = leg.backSnr?.let { OmmeshI18n.t("tools.unit.db", "value" to formatSnrRu(it), lang = lang) }
    val outToken = "\u0001OUT\u0001"
    val backToken = "\u0001BACK\u0001"
    val template = if (backText == null) {
        OmmeshI18n.t("tools.quick.snrOut", "out" to outToken, lang = lang)
    } else {
        OmmeshI18n.t("tools.quick.snrBoth", "out" to outToken, "back" to backToken, lang = lang)
    }
    val outStyle = SpanStyle(
        color = qualityColor(snrQuality(leg.outSnr)),
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium
    )
    val backStyle = leg.backSnr?.let {
        SpanStyle(
            color = qualityColor(snrQuality(it)),
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium
        )
    }
    return buildAnnotatedString {
        var idx = 0
        while (idx < template.length) {
            val nextOut = template.indexOf(outToken, idx)
            val nextBack = template.indexOf(backToken, idx)
            val nextPos = when {
                nextOut >= 0 && nextBack >= 0 -> minOf(nextOut, nextBack)
                nextOut >= 0 -> nextOut
                nextBack >= 0 -> nextBack
                else -> -1
            }
            if (nextPos < 0) {
                withStyle(SpanStyle(color = c.textMuted)) { append(template.substring(idx)) }
                break
            }
            if (nextPos > idx) {
                withStyle(SpanStyle(color = c.textMuted)) { append(template.substring(idx, nextPos)) }
            }
            if (nextPos == nextOut) {
                withStyle(outStyle) { append(outText) }
                idx = nextPos + outToken.length
            } else {
                if (backStyle != null && backText != null) {
                    withStyle(backStyle) { append(backText) }
                }
                idx = nextPos + backToken.length
            }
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
            .clip(c.shape(6.dp))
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
@OptIn(ExperimentalLayoutApi::class)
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
    val lang = LocalOmmeshLang.current
    if (p.error != null && !p.running) {
        Text(text = p.error, color = c.textMuted, fontSize = 12.5.sp, lineHeight = 17.sp)
        return
    }
    val broke = pingBreakWords(p, contacts)

    if (p.running) {
        when (p.stage) {
            PingStage.LOCATE -> {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    PingDots(p.runs.map { it.ok }, RoutingEngine.ROUNDS, live = false)
                    Text(i18n("tools.check.locating"), color = c.textMuted, fontSize = 12.5.sp)
                }
            }
            PingStage.SEARCH -> {
                val s = p.search
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (broke != null) {
                        Text(
                            i18n("tools.check.breaks", "where" to broke),
                            color = c.danger,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (s != null) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            itemVerticalAlignment = Alignment.CenterVertically
                        ) {
                            PingDots(s.tries, s.total, live = true)
                            val n = minOf(s.tries.size + 1, s.total)
                            val lbl = if (p.broken != null) {
                                OmmeshI18n.t("tools.check.tryingOther", "n" to n, "total" to s.total, lang = lang)
                            } else {
                                OmmeshI18n.t("tools.check.looking", "n" to n, "total" to s.total, lang = lang)
                            }
                            Text(lbl, color = c.textMuted, fontSize = 12.5.sp)
                        }
                    }
                }
            }
            else -> {
                val n = minOf(p.runs.size + 1, RoutingEngine.ROUNDS)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    PingDots(p.runs.map { it.ok }, RoutingEngine.ROUNDS, live = true)
                    Text(
                        i18n("tools.check.round", "n" to n, "total" to RoutingEngine.ROUNDS),
                        color = c.textMuted,
                        fontSize = 12.5.sp
                    )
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
                    .clip(c.shape(8.dp))
                    .background(c.warning.copy(alpha = 0.10f))
                    .clickable { onLeg(weakest.first) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OmmeshIcon(OmmeshIcons.Alert, tint = c.warning, size = 16.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = i18n(
                            "tools.check.weakest",
                            "a" to names.getOrElse(weakest.first) { "" },
                            "b" to names.getOrElse(weakest.first + 1) { "" }
                        ),
                        color = c.text,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = i18n("tools.check.weakHint", "snr" to formatSnrRu(weakest.second)),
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
            val viaText = if (relaysCount == 0) {
                OmmeshI18n.t("tools.routeWords.direct", lang = lang)
            } else {
                OmmeshI18n.t("tools.viaRelays", count = relaysCount, lang = lang)
            }
            val rtt = p.runs.firstOrNull()?.rttMs
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (p.broken != null) i18n("tools.check.foundOther") else i18n("tools.check.found"),
                        color = c.success,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (rtt != null) {
                            OmmeshI18n.t(
                                "tools.check.backIn",
                                "via" to viaText,
                                "seconds" to String.format(OmmeshI18n.currentLocale, "%.1f", rtt / 1000.0),
                                lang = lang
                            )
                        } else viaText,
                        color = c.textMuted,
                        fontSize = 12.5.sp
                    )
                    if (weakest != null) QualityChip(weakest.second)
                }
                val noteBase = when {
                    search.tries.size > 1 && p.broken != null -> OmmeshI18n.t(
                        "tools.check.onTryBroke",
                        "n" to search.tries.size,
                        "where" to broke.orEmpty(),
                        lang = lang
                    )
                    search.tries.size > 1 -> OmmeshI18n.t(
                        "tools.check.onTryRoute",
                        "n" to search.tries.size,
                        lang = lang
                    )
                    p.broken != null -> OmmeshI18n.t(
                        "tools.check.oldBroke",
                        "where" to broke.orEmpty(),
                        lang = lang
                    )
                    else -> OmmeshI18n.t("tools.check.nowRoute", lang = lang)
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = noteBase, color = c.textMuted, fontSize = 12.sp, lineHeight = 16.sp)
                    if (search.before != null && onUndo != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("·", color = c.textFaint, fontSize = 12.sp)
                            Text(
                                text = i18n("common.undo"),
                                color = c.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(c.shape(4.dp))
                                    .clickable(onClick = onUndo)
                                    .padding(vertical = 2.dp)
                            )
                        }
                    }
                }
                if (search.back != null && placed) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        LegendChip(color = c.accent, label = i18n("tools.there"), dashed = false)
                        LegendChip(color = c.accent, label = i18n("tools.back"), dashed = true)
                    }
                }
                WeakLegRow(0)
            }
            return
        }
        val silent = search.tries.size
        val detail = when {
            silent > 0 -> OmmeshI18n.t("tools.check.silentWays", count = silent, lang = lang)
            broke != null -> OmmeshI18n.t("tools.check.nothingRound", lang = lang)
            else -> OmmeshI18n.t("tools.check.notEnough", lang = lang)
        }
        val parts = buildList {
            add(OmmeshI18n.t("tools.check.noWay", lang = lang))
            if (broke != null) add(OmmeshI18n.t("tools.check.itBreaks", "where" to broke, lang = lang))
            add(detail)
        }
        Text(
            text = parts.joinToString(" "),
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
                .clip(c.shape(8.dp))
                .background(c.danger.copy(alpha = 0.10f))
                .clickable { onLeg(p.broken.at) }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OmmeshIcon(OmmeshIcons.Alert, tint = c.danger, size = 16.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = i18n("tools.check.noAnswerBreaks", "where" to broke.orEmpty()),
                    color = c.danger,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(i18n("tools.check.tapLos"), color = c.textMuted, fontSize = 11.5.sp)
            }
            OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textFaint, size = 14.dp)
        }
        return
    }

    val done = p.runs.size
    if (done == 0) return
    val good = p.runs.filter { it.ok }
    if (good.isEmpty()) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            Text(i18n("tools.check.noAnswer"), color = c.danger, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = if (reach != null) {
                    OmmeshI18n.t("tools.check.noneBackFrom", "total" to done, "name" to reach, lang = lang)
                } else {
                    OmmeshI18n.t("tools.check.noneBack", "total" to done, lang = lang)
                },
                color = c.textMuted,
                fontSize = 12.5.sp
            )
        }
        return
    }
    val avgMs = (good.sumOf { it.rttMs ?: 0L }.toDouble() / good.size).roundToInt()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = i18n("tools.unit.ms", "value" to avgMs),
                color = c.text,
                fontSize = 18.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
            )
            Text(
                text = if (reach != null) {
                    OmmeshI18n.t("tools.check.cameBackReach", "good" to good.size, "total" to done, "name" to reach, lang = lang)
                } else {
                    OmmeshI18n.t("tools.check.cameBack", "good" to good.size, "total" to done, lang = lang)
                },
                color = c.textMuted,
                fontSize = 12.5.sp
            )
            if (weakest != null) QualityChip(weakest.second)
        }
        WeakLegRow(done - good.size)
    }
}

@Composable
private fun LegendChip(color: Color, label: String, dashed: Boolean = false) {
    val c = LocalOmmeshColors.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(modifier = Modifier.size(width = 18.dp, height = 4.dp)) {
            val strokeW = (if (dashed) 2.dp else 3.dp).toPx()
            val y = size.height / 2f
            drawLine(
                color = color,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = strokeW,
                pathEffect = if (dashed) {
                    PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
                } else null
            )
        }
        Text(label, color = c.textFaint, fontSize = 11.sp)
    }
}

/**
 * Compact anchored popover above (or below) the Ping button with hold-and-slide highlight,
 * matching `WaysCard` in `apps/web/src/components/tools/RoutePing.tsx:428-532`.
 */
@Composable
private fun WaysCardPopover(
    choices: List<WayChoice>,
    current: PingWay,
    held: Boolean,
    litWay: PingWay?,
    onPopupPositioned: (IntOffset) -> Unit,
    onItemBounds: (PingWay, Rect) -> Unit,
    onPick: (PingWay) -> Unit,
    onDismiss: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val density = LocalDensity.current
    val marginPx = with(density) { 8.dp.roundToPx() }
    val gapPx = with(density) { 10.dp.roundToPx() }

    BackHandler(enabled = true) { onDismiss() }

    // Translucent `.ways-scrim` behind the popover (`tools.css:637-642`)
    Popup(
        alignment = Alignment.TopStart,
        properties = PopupProperties(
            focusable = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            clippingEnabled = false
        )
    ) {
        val scrimInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.18f))
                .let { m ->
                    if (!held) {
                        m.clickable(
                            interactionSource = scrimInteraction,
                            indication = null,
                            onClick = onDismiss
                        )
                    } else m
                }
        )
    }

    val positionProvider = remember(marginPx, gapPx, onPopupPositioned) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize
            ): IntOffset {
                val maxX = (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx)
                val x = (anchorBounds.right - popupContentSize.width).coerceIn(marginPx, maxX)
                val above = anchorBounds.top - gapPx - popupContentSize.height
                val maxY = (windowSize.height - popupContentSize.height - marginPx).coerceAtLeast(marginPx)
                val y = if (above >= marginPx) above else (anchorBounds.bottom + gapPx).coerceIn(marginPx, maxY)
                val origin = IntOffset(x, y)
                onPopupPositioned(origin)
                return origin
            }
        }
    }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(
            focusable = !held,
            dismissOnBackPress = !held,
            dismissOnClickOutside = !held
        )
    ) {
        val cardShape = c.shape(14.dp)
        val itemShape = c.shape(10.dp)
        Surface(
            modifier = Modifier
                .widthIn(min = 248.dp, max = 290.dp)
                .border(1.dp, c.borderStrong, cardShape),
            shape = cardShape,
            color = c.elevated,
            shadowElevation = if (c.look != null) 0.dp else 10.dp
        ) {
            Column(
                modifier = Modifier.padding(6.dp)
            ) {
                choices.forEach { ch ->
                    val isLit = litWay == ch.way && !ch.disabled
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { coords ->
                                onItemBounds(ch.way, coords.boundsInRoot())
                            }
                            .clip(itemShape)
                            .background(if (isLit) c.selected else Color.Transparent)
                            .clickable(enabled = !ch.disabled) { onPick(ch.way) }
                            .padding(start = 6.dp, end = 12.dp, top = 9.dp, bottom = 9.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(20.dp)
                                .padding(top = 2.dp),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            if (ch.way == current) {
                                OmmeshIcon(OmmeshIcons.Check, tint = c.accent, size = 16.dp)
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            Text(
                                text = ch.label,
                                color = if (ch.disabled) c.textFaint else c.accent,
                                fontSize = 13.5.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = ch.hint,
                                color = c.textMuted,
                                fontSize = 11.5.sp,
                                lineHeight = 15.5.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
