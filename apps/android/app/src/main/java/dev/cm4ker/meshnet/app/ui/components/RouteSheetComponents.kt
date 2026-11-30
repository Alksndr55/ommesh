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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import dev.cm4ker.meshnet.app.routing.LinkGraph
import dev.cm4ker.meshnet.app.routing.MeasuredLeg
import dev.cm4ker.meshnet.app.routing.MeshRoutingTool
import dev.cm4ker.meshnet.app.routing.ROUTE_LIMIT_OPTIONS
import dev.cm4ker.meshnet.app.routing.RouteMode
import dev.cm4ker.meshnet.app.routing.RoutingEngine
import dev.cm4ker.meshnet.app.routing.contactHashBytes
import dev.cm4ker.meshnet.app.routing.contactLosEnd
import dev.cm4ker.meshnet.app.routing.contactRoute
import dev.cm4ker.meshnet.app.routing.currentRouteMode
import dev.cm4ker.meshnet.app.routing.inMinutesRu
import dev.cm4ker.meshnet.app.routing.isConversationType
import dev.cm4ker.meshnet.app.routing.limitLabelRu
import dev.cm4ker.meshnet.app.routing.relayOf
import dev.cm4ker.meshnet.app.routing.routeExpiresAtMs
import dev.cm4ker.meshnet.app.routing.sameRelays
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlinx.coroutines.delay

private enum class PickMode { REPLACE, BEFORE }
private data class RelayPickTarget(val mode: PickMode, val index: Int)

/**
 * Interactive Route Editor & Mode Selector Sheet over the live Mesh map.
 * 1-to-1 with `apps/web/src/components/tools/RouteSheet.tsx`.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RouteSheetPanel(
    tool: MeshRoutingTool.Route,
    snapshot: SessionSnapshot,
    routingEngine: RoutingEngine,
    onOpenLos: (LosEnd, LosEnd, MeasuredLeg?) -> Unit,
    onToast: (String) -> Unit,
    onClose: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val routingState by routingEngine.state.collectAsState()
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val contact = snapshot.contacts.find { it.publicKey.equals(tool.key, ignoreCase = true) }
    if (contact == null) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            ToolSheetHeader(title = "Маршрут", subtitle = "Этого контакта больше нет в радио.", onBack = onClose)
        }
        return
    }

    val key = contact.publicKey.lowercase()
    val name = contact.name.ifBlank { key.take(8) }
    val online = snapshot.status == SessionStatus.READY
    val relaysItself = contact.type == 2
    val messaged = isConversationType(contact.type)
    val held = contactRoute(contact)
    val expiresAt = routeExpiresAtMs(contact, snapshot.routing)
    val editing = tool.draft != null
    val mode = currentRouteMode(contact, snapshot.routing)
    val shownMode = if (editing) RouteMode.OWN else mode

    val sizeBytes = contactHashBytes(contact.outPathLen, snapshot.deviceInfo?.pathHashMode)
    val hashes = (tool.draft ?: emptyList()).map { it.lowercase().take(sizeBytes * 2) }
    val p = routingState.pings[key]
    val draftPing = if (tool.draft != null && p?.via != null && sameRelays(p.via, tool.draft)) p else null
    val running = draftPing?.running == true

    fun nodeOf(k: String): ContactRecord? =
        snapshot.contacts.find { it.publicKey.equals(k, ignoreCase = true) }
            ?: relayOf(k, snapshot.contacts, key)

    fun hopName(k: String): String {
        val node = nodeOf(k)
        return node?.name?.ifBlank { node.publicKey.take(8) } ?: k
    }

    val hops = (if (editing) tool.draft!! else held.orEmpty()).map { h ->
        val exact = snapshot.contacts.find { it.publicKey.equals(h, ignoreCase = true) }
        exact?.publicKey?.lowercase() ?: relayOf(h, snapshot.contacts, key)?.publicKey?.lowercase() ?: h.lowercase()
    }

    var picking by remember { mutableStateOf<RelayPickTarget?>(null) }
    var hopActionIndex by remember { mutableStateOf<Int?>(null) }
    var settingsMenuOpen by remember { mutableStateOf(false) }

    fun pickMode(next: RouteMode) {
        if (next == shownMode) return
        if (editing && next != RouteMode.OWN) routingEngine.cancelRouteEdit()
        when (next) {
            RouteMode.AUTO -> {
                routingEngine.useLearnedRoutes(key)
                onToast("Путь снова выбирает радио")
            }
            RouteMode.DIRECT -> {
                if (routingEngine.setRoute(key, emptyList())) {
                    onToast("Маршрут: напрямую")
                }
            }
            RouteMode.FLOOD -> {
                routingEngine.setFloodPinned(key, true)
                onToast(if (messaged) "Все сообщения ему — по всей сети" else "Все запросы к нему — по всей сети")
            }
            RouteMode.OWN -> routingEngine.editRoute(key, hops)
        }
    }

    fun saveDraft() {
        if (routingEngine.setRoute(key, hashes)) {
            routingEngine.cancelRouteEdit()
            onToast("Маршрут сохранён")
        }
    }

    val learnedHint = remember(held, contact.pathSince, expiresAt, nowMs, messaged) {
        if (held == null) {
            if (messaged) "Пока неизвестен: сообщения идут по всей сети"
            else "Пока неизвестен: запросы идут по всей сети"
        } else {
            val route = if (held.isEmpty()) "напрямую" else "через ${pluralRu(held.size, "ретранслятор", "ретранслятора", "ретрансляторов")}"
            val since = contact.pathSince
            val said = if (since != null && since > 0L) "Сейчас $route · получен ${formatAgo(since / 1000L)}" else "Сейчас $route"
            if (expiresAt != null) "$said · забудется ${inMinutesRu(expiresAt - nowMs)}" else said
        }
    }

    val cameBack = draftPing != null && !draftPing.running && draftPing.runs.any { it.ok }
    val nothingToCheck = hashes.isEmpty() && !relaysItself

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ToolSheetHeader(
            title = "Маршрут до $name",
            subtitle = if (editing) "Ещё не сохранён" else null,
            onBack = {
                if (editing) routingEngine.cancelRouteEdit() else onClose()
            },
            trailing = {
                OmmeshIconButton(onClick = { settingsMenuOpen = true }) {
                    OmmeshIcon(OmmeshIcons.More, tint = c.textMuted, size = 18.dp)
                }
            }
        )

        OmmeshGroup {
            // 1. Automatic
            RouteModeRow(
                label = "Автоматически",
                hint = if (shownMode == RouteMode.AUTO) learnedHint else "Радио узнаёт путь само",
                checked = shownMode == RouteMode.AUTO,
                enabled = online && !running,
                onClick = { pickMode(RouteMode.AUTO) },
                acts = {
                    if (shownMode == RouteMode.AUTO && held != null) {
                        SmallIconAction(
                            icon = OmmeshIcons.Refresh,
                            enabled = online,
                            onClick = {
                                routingEngine.forgetRoute(key)
                                onToast("Маршрут забыт")
                            }
                        )
                    }
                }
            )
            OmmeshRowDivider()

            // 2. Direct
            RouteModeRow(
                label = "Напрямую",
                hint = "Без ретрансляторов",
                checked = shownMode == RouteMode.DIRECT,
                enabled = online && !running,
                onClick = { pickMode(RouteMode.DIRECT) }
            )
            OmmeshRowDivider()

            // 3. My own way
            RouteModeRow(
                label = "Свой путь",
                hint = if (shownMode == RouteMode.OWN) null else "Через ретрансляторы, которые вы выберете",
                checked = shownMode == RouteMode.OWN,
                enabled = online && !running,
                onClick = { pickMode(RouteMode.OWN) },
                acts = {
                    if (shownMode == RouteMode.OWN) {
                        if (editing) {
                            if (running) {
                                SmallIconAction(
                                    icon = OmmeshIcons.Close,
                                    enabled = true,
                                    onClick = { routingEngine.stopPing(key) }
                                )
                            } else {
                                if (!nothingToCheck) {
                                    SmallIconAction(
                                        icon = OmmeshIcons.Waves,
                                        primary = !cameBack,
                                        enabled = online,
                                        onClick = { routingEngine.ping(key, hashes) }
                                    )
                                }
                                SmallIconAction(
                                    icon = OmmeshIcons.Check,
                                    primary = cameBack || nothingToCheck,
                                    enabled = online,
                                    onClick = { saveDraft() }
                                )
                                SmallIconAction(
                                    icon = OmmeshIcons.Close,
                                    enabled = true,
                                    onClick = { routingEngine.cancelRouteEdit() }
                                )
                            }
                        } else {
                            SmallIconAction(
                                icon = OmmeshIcons.Plus,
                                enabled = online,
                                onClick = { routingEngine.editRoute(key, hops) }
                            )
                        }
                    }
                }
            )
            if (shownMode == RouteMode.OWN) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Interactive chain pills: Вы › [Hop 1] › [Hop 2] › [+] › Контакт
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Вы", color = c.textMuted, fontSize = 13.sp)
                        hops.forEachIndexed { idx, hopKey ->
                            Text("›", color = c.textFaint, fontSize = 13.sp)
                            val node = nodeOf(hopKey)
                            val onMap = node != null && contactLosEnd(node) != null
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(c.panel)
                                    .border(1.dp, c.borderStrong, RoundedCornerShape(8.dp))
                                    .clickable(enabled = !running) {
                                        if (!editing) routingEngine.editRoute(key, hops)
                                        hopActionIndex = idx
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = hopName(hopKey),
                                    color = c.text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                if (!onMap) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(c.textFaint)
                                    )
                                }
                            }
                        }
                        Text("›", color = c.textFaint, fontSize = 13.sp)
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(c.accentSubtle)
                                .border(1.dp, c.accent.copy(alpha = 0.5f), RoundedCornerShape(7.dp))
                                .clickable(enabled = !running) {
                                    if (!editing) routingEngine.editRoute(key, hops)
                                    picking = RelayPickTarget(PickMode.BEFORE, hops.size)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            OmmeshIcon(OmmeshIcons.Plus, tint = c.accent, size = 14.dp)
                        }
                        Text("›", color = c.textFaint, fontSize = 13.sp)
                        Text(name, color = c.textMuted, fontSize = 13.sp)
                    }

                    if (editing && draftPing != null) {
                        val names = pingNamesAlong(draftPing, contact, snapshot.contacts)
                        val relays = pingRelaysOf(draftPing)
                        val reach = if (draftPing.targetInChain) null else if (relays.isNotEmpty()) names.getOrNull(names.lastIndex - 1) else null
                        CheckResultCard(
                            p = draftPing,
                            names = names,
                            reach = reach,
                            placed = contactLosEnd(contact) != null,
                            contacts = snapshot.contacts,
                            onLeg = { idx ->
                                pingLegEnds(draftPing, contact, snapshot, idx)?.let { (a, b) ->
                                    onOpenLos(a, b, RoutingEngine.measuredLegs(draftPing).getOrNull(idx))
                                }
                            }
                        )
                    }

                    if (editing) {
                        Text(
                            text = "Перетащите точку, нажимайте на репитеры на карте по порядку или «+». Сохранение записывает маршрут в радио и ничего не отправляет.",
                            color = c.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                    }
                }
            }
            OmmeshRowDivider()

            // 4. Always flood
            RouteModeRow(
                label = "Всегда по всей сети",
                hint = if (messaged) "Каждое сообщение — по всей сети" else "Каждый запрос — по всей сети",
                checked = shownMode == RouteMode.FLOOD,
                enabled = online && !running,
                onClick = { pickMode(RouteMode.FLOOD) }
            )
        }

        if (relaysItself && !editing) {
            OmmeshGroup {
                OmmeshLinkRow(
                    icon = OmmeshIcons.Radio,
                    label = "Проверить отсюда до…",
                    hint = "Как этот репитер и тот, что вы выберете на карте, слышат друг друга.",
                    onClick = { routingEngine.openSpan(key) }
                )
                OmmeshRowDivider()
                OmmeshLinkRow(
                    icon = OmmeshIcons.Users,
                    label = "Соседи $name",
                    hint = "Кого репитер слышит напрямую и с каким сигналом",
                    onClick = { routingEngine.openNeighbours(key) }
                )
            }
        }
    }

    // Hop action menu (Replace / Insert before / Remove)
    val activeHopIdx = hopActionIndex
    if (activeHopIdx != null && activeHopIdx in hops.indices) {
        ModalBottomSheet(
            onDismissRequest = { hopActionIndex = null },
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
                    text = hopName(hops[activeHopIdx]),
                    color = c.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                HorizontalDivider(color = c.border)
                OmmeshLinkRow(
                    label = "Заменить",
                    showChevron = false,
                    onClick = {
                        hopActionIndex = null
                        picking = RelayPickTarget(PickMode.REPLACE, activeHopIdx)
                    }
                )
                HorizontalDivider(color = c.border)
                OmmeshLinkRow(
                    label = "Добавить перед ним",
                    showChevron = false,
                    onClick = {
                        hopActionIndex = null
                        picking = RelayPickTarget(PickMode.BEFORE, activeHopIdx)
                    }
                )
                HorizontalDivider(color = c.border)
                OmmeshLinkRow(
                    label = "Убрать из маршрута",
                    danger = true,
                    showChevron = false,
                    onClick = {
                        hopActionIndex = null
                        val next = hops.filterIndexed { i, _ -> i != activeHopIdx }
                        routingEngine.editRoute(key, next)
                    }
                )
            }
        }
    }

    // Relay Picker ModalBottomSheet (`RelayPicker` in RouteSheet.tsx)
    val activePick = picking
    if (activePick != null) {
        RelayPickerSheet(
            target = contact,
            hops = hops,
            pickTarget = activePick,
            sizeBytes = sizeBytes,
            snapshot = snapshot,
            routingEngine = routingEngine,
            hopName = ::hopName,
            onPick = { pickedKey ->
                val next = hops.toMutableList()
                if (activePick.mode == PickMode.REPLACE && activePick.index in next.indices) {
                    next[activePick.index] = pickedKey
                } else {
                    next.add(activePick.index.coerceIn(0, next.size), pickedKey)
                }
                picking = null
                routingEngine.editRoute(key, next)
            },
            onDismiss = { picking = null }
        )
    }

    // Route settings menu (per-contact expiration timer)
    if (settingsMenuOpen) {
        val ownReset = snapshot.routing.contacts[key]?.resetAfterMin
        ModalBottomSheet(
            onDismissRequest = { settingsMenuOpen = false },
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
                    text = "Забывать выученный маршрут",
                    color = c.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                HorizontalDivider(color = c.border)
                OmmeshLinkRow(
                    label = "Как в настройках",
                    value = if (ownReset == null) "✓" else null,
                    showChevron = false,
                    onClick = {
                        routingEngine.setRouteReset(key, null, followDefault = true)
                        settingsMenuOpen = false
                    }
                )
                ROUTE_LIMIT_OPTIONS.forEach { opt ->
                    HorizontalDivider(color = c.border)
                    val selected = if (opt == null) ownReset == 0 else ownReset == opt
                    OmmeshLinkRow(
                        label = limitLabelRu(opt),
                        value = if (selected) "✓" else null,
                        showChevron = false,
                        onClick = {
                            routingEngine.setRouteReset(key, opt, followDefault = false)
                            settingsMenuOpen = false
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun ToolSheetHeader(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        OmmeshIconButton(onClick = onBack) {
            OmmeshIcon(OmmeshIcons.Back, tint = c.textMuted, size = 18.dp)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = c.text,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = c.textMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) trailing()
    }
}

@Composable
private fun RouteModeRow(
    label: String,
    hint: String?,
    checked: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    acts: (@Composable () -> Unit)? = null
) {
    val c = LocalOmmeshColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = label,
                color = if (checked) c.accent else c.text,
                fontSize = 14.5.sp,
                fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.weight(1f)
            )
            if (acts != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    acts()
                }
            }
            Box(modifier = Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                if (checked) {
                    OmmeshIcon(OmmeshIcons.Check, tint = c.accent, size = 16.dp)
                }
            }
        }
        if (!hint.isNullOrBlank()) {
            Text(
                text = hint,
                color = c.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
        }
    }
}

@Composable
private fun SmallIconAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    primary: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val c = LocalOmmeshColors.current
    Box(
        modifier = Modifier
            .size(30.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(8.dp))
            .background(if (primary) c.accent else c.panel)
            .let { m -> if (!primary) m.border(1.dp, c.borderStrong, RoundedCornerShape(8.dp)) else m }
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        OmmeshIcon(
            icon,
            tint = if (primary) c.accentContrast else c.text,
            size = 15.dp
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RelayPickerSheet(
    target: ContactRecord,
    hops: List<String>,
    pickTarget: RelayPickTarget,
    sizeBytes: Int,
    snapshot: SessionSnapshot,
    routingEngine: RoutingEngine,
    hopName: (String) -> String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = LocalOmmeshColors.current
    var query by remember { mutableStateOf("") }
    val prev = if (pickTarget.index == 0) LinkGraph.SELF else hops.getOrElse(pickTarget.index - 1) { LinkGraph.SELF }
    val prevName = if (prev == LinkGraph.SELF) null else hopName(prev)
    val choices = remember(snapshot.contacts, snapshot.nodeNeighbours, prev, target.publicKey, hops, query, sizeBytes) {
        routingEngine.relayChoices(
            prev = prev,
            target = target.publicKey,
            taken = hops,
            query = query,
            sizeBytes = sizeBytes,
            contacts = snapshot.contacts
        )
    }
    val title = when {
        pickTarget.mode == PickMode.REPLACE -> "Вместо ${hopName(hops.getOrElse(pickTarget.index) { "" })}"
        pickTarget.index < hops.size -> "Перед ${hopName(hops[pickTarget.index])}"
        prevName != null -> "После $prevName"
        else -> "После вас"
    }
    val targetName = target.name.ifBlank { target.publicKey.take(8) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.bg,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .navigationBarsPadding()
                .padding(top = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(title, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                OmmeshIconButton(onClick = onDismiss) {
                    OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                }
            }
            Box(modifier = Modifier.padding(horizontal = 12.dp)) {
                OmmeshSearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "Имя или хеш",
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (choices.near.isEmpty() && choices.rest.isEmpty()) {
                Text(
                    text = if (query.isNotBlank()) "Нет ретранслятора с таким именем или хешем." else "Пока некого добавить.",
                    color = c.textMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    if (choices.near.isNotEmpty()) {
                        item {
                            Text(
                                text = if (prevName != null) "СЛЫШАЛИ РЯДОМ С $prevName".uppercase() else "СЛЫШИТ ВАШЕ РАДИО",
                                color = c.textFaint,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                            )
                        }
                        items(choices.near, key = { "near_${it.key}" }) { ch ->
                            RelayChoiceRow(ch, targetName, sizeBytes) { onPick(ch.key) }
                        }
                    }
                    if (choices.rest.isNotEmpty()) {
                        if (choices.near.isNotEmpty()) {
                            item {
                                Text(
                                    text = "ОСТАЛЬНЫЕ",
                                    color = c.textFaint,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp)
                                )
                            }
                        }
                        items(choices.rest, key = { "rest_${it.key}" }) { ch ->
                            RelayChoiceRow(ch, targetName, sizeBytes) { onPick(ch.key) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RelayChoiceRow(
    choice: LinkGraph.RelayChoice,
    targetName: String,
    sizeBytes: Int,
    onClick: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val bits = buildList {
        if (choice.nearEnd) add("рядом с $targetName")
        if (!choice.placed) add("Нет на карте")
        val adv = choice.contact?.lastAdvert ?: 0L
        if (adv > 0L) add("слышно ${formatAgo(adv)}")
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OmmeshAvatar(
            name = choice.contact?.name?.ifBlank { choice.key.take(6) } ?: choice.key.take(6),
            size = 32.dp,
            nodeType = 2
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = choice.contact?.name?.ifBlank { choice.key.take(8) } ?: "Имя неизвестно",
                color = c.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (bits.isNotEmpty()) {
                Text(
                    text = bits.joinToString(" · "),
                    color = if (choice.nearEnd) c.accent else c.textMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Text(
            text = choice.key.take(sizeBytes * 2),
            color = c.textMuted,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}
