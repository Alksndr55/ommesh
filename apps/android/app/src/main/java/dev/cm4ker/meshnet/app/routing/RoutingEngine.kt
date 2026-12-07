package dev.cm4ker.meshnet.app.routing

import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Active map routing tool shown over the Mesh map. */
sealed class MeshRoutingTool {
    data class Route(
        val key: String,
        val draft: List<String>? = null
    ) : MeshRoutingTool()

    data class Span(
        val from: String,
        val to: String? = null
    ) : MeshRoutingTool()

    data class Neighbours(
        val key: String,
        val link: String? = null,
        val filter: NeighbourFilter = NeighbourFilter()
    ) : MeshRoutingTool()
}

data class PingRun(
    val ok: Boolean,
    val rttMs: Long?,
    val legs: List<MeasuredLeg>
)

data class RouteBefore(
    val relays: List<String>?,
    val since: Long?,
    val byHand: Boolean
)

data class SearchState(
    val total: Int,
    val tries: List<Boolean> = emptyList(),
    val tried: List<List<String>> = emptyList(),
    val trying: List<String>? = null,
    val back: List<String>? = null,
    val found: Boolean = false,
    val before: RouteBefore? = null,
    val done: Boolean = false
)

enum class PingStage { ROUNDS, LOCATE, SEARCH }

enum class QuickPingWhy { NO_WAY, NOTHING_BETWEEN }

data class PingBroken(
    val chain: List<String>,
    val at: Int
)

data class PingState(
    val key: String,
    val chain: List<String> = emptyList(),
    val targetInChain: Boolean = false,
    val via: List<String>? = null,
    val from: Int = -1,
    val runs: List<PingRun> = emptyList(),
    val running: Boolean = false,
    val stage: PingStage? = null,
    val broken: PingBroken? = null,
    val search: SearchState? = null,
    val error: String? = null,
    val at: Long = System.currentTimeMillis(),
    val quick: Boolean = false,
    val why: QuickPingWhy? = null
)

data class DiscoveryState(
    val key: String,
    val running: Boolean = false,
    val at: Long = System.currentTimeMillis(),
    val outRelays: List<String> = emptyList(),
    val backRelays: List<String> = emptyList(),
    val changed: Boolean = false,
    val kept: Boolean = false,
    val before: RouteBefore? = null,
    val silent: Boolean = false,
    val waitedS: Int = 0,
    val tookMs: Long? = null,
    val error: String? = null,
    val found: Boolean = false
)

data class MessagePingState(
    val key: String,
    val at: Long = System.currentTimeMillis(),
    val running: Boolean = false,
    val ok: Boolean = false,
    val ms: Long? = null,
    val error: String? = null,
    val tryNo: Int = 0,
    val tries: Int = 0
)

data class NeighbourFetchState(
    val key: String,
    val running: Boolean = false,
    val silent: Boolean = false,
    val error: String? = null
)

data class RoutingUiState(
    val pings: Map<String, PingState> = emptyMap(),
    val discoveries: Map<String, DiscoveryState> = emptyMap(),
    val messagePings: Map<String, MessagePingState> = emptyMap(),
    val ways: Map<String, PingWay> = emptyMap(),
    val neighbourFetches: Map<String, NeighbourFetchState> = emptyMap(),
    val neighbourSort: NeighbourSort = NeighbourSort.SIGNAL,
    val activeTool: MeshRoutingTool? = null,
    val hasPreviousTool: Boolean = false,
    val savingRoute: Boolean = false,
    val lastRouteError: String? = null
) {
    /** Whether one Back step stays inside the routing tools instead of closing them completely. */
    fun stepBackStaysInTool(): Boolean {
        val tool = activeTool ?: return false
        return (tool is MeshRoutingTool.Neighbours && tool.link != null) || hasPreviousTool
    }

    companion object {
        fun fromJson(raw: String): RoutingUiState {
            val root = runCatching { JSONObject(raw) }.getOrNull() ?: return RoutingUiState()
            val pings = LinkedHashMap<String, PingState>()
            root.optJSONObject("pings")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    parsePingState(obj.optJSONObject(k))?.let { pings[k] = it }
                }
            }
            val discoveries = LinkedHashMap<String, DiscoveryState>()
            root.optJSONObject("discoveries")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    parseDiscoveryState(obj.optJSONObject(k))?.let { discoveries[k] = it }
                }
            }
            val msgPings = LinkedHashMap<String, MessagePingState>()
            root.optJSONObject("messagePings")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    parseMessagePingState(obj.optJSONObject(k))?.let { msgPings[k] = it }
                }
            }
            val ways = LinkedHashMap<String, PingWay>()
            root.optJSONObject("ways")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    runCatching { PingWay.valueOf(obj.optString(k)) }.getOrNull()?.let { ways[k] = it }
                }
            }
            val fetches = LinkedHashMap<String, NeighbourFetchState>()
            root.optJSONObject("neighbourFetches")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val o = obj.optJSONObject(k) ?: continue
                    fetches[k] = NeighbourFetchState(
                        key = o.optString("key", k),
                        running = o.optBoolean("running", false),
                        silent = o.optBoolean("silent", false),
                        error = o.optString("error").takeIf { it.isNotEmpty() && !o.isNull("error") }
                    )
                }
            }
            val sort = runCatching {
                NeighbourSort.valueOf(root.optString("neighbourSort", "SIGNAL"))
            }.getOrDefault(NeighbourSort.SIGNAL)
            val tool = parseTool(root.optJSONObject("activeTool"))
            val hasPreviousTool = root.optBoolean("hasPreviousTool", false)
            return RoutingUiState(
                pings = pings,
                discoveries = discoveries,
                messagePings = msgPings,
                ways = ways,
                neighbourFetches = fetches,
                neighbourSort = sort,
                activeTool = tool,
                hasPreviousTool = hasPreviousTool
            )
        }
    }
}

/**
 * Thin UniFFI backend contract implemented by [dev.cm4ker.meshnet.app.session.OmmeshController].
 * Every routing state transition, timer, Dijkstra search, link-book write, and overlay
 * calculation runs inside Rust (`meshcore-domain` + `meshcore-session` + SQLite).
 */
interface RoutingBackend {
    fun routingOpenRoute(key: String, draft: List<String>?)
    fun routingEditRoute(key: String, draft: List<String>)
    fun routingCancelRouteEdit()
    fun routingOpenSpan(from: String, to: String?)
    fun routingOpenNeighbours(key: String, link: String?)
    fun routingSetNeighbourLink(link: String?)
    fun routingSetNeighbourFilterJson(filterJson: String)
    fun routingSetNeighbourSort(order: String)
    fun routingCloseTool()
    fun routingCloseAllTools()

    fun routingSetRoute(key: String, hashes: List<String>, learnedAt: Long?)
    fun routingForgetRoute(key: String)
    fun setFloodPinned(publicKeyHex: String, flood: Boolean)
    fun useLearnedRoutes(publicKeyHex: String)
    fun setRouteReset(publicKeyHex: String, minutes: Int?, followDefault: Boolean)
    fun setRoutingDefaults(resetAfterMin: Int?, nodesToo: Boolean)

    fun routingSetWay(key: String, way: String)
    fun routingForgetWay(key: String)
    fun routingStopPing(key: String)
    fun routingClearPing(key: String)
    fun routingSettlePing(key: String, relays: List<String>)
    fun routingSettleDirect(key: String)
    fun routingPingOnce(key: String, direct: Boolean)
    fun routingPing(key: String, via: List<String>?)
    fun routingFindWayRound(key: String)
    fun routingKeepLooking(key: String)
    fun routingUndoFound(key: String)
    fun routingDiscover(key: String)
    fun routingUndoDiscovery(key: String)
    fun routingForgetDiscovery(key: String)
    fun routingPingByMessage(key: String)
    fun routingFetchAllNeighbours(key: String, force: Boolean)

    fun routingOverlayJson(selectedProfileKey: String?, nowMs: Long, ru: Boolean): String
    fun routingRelayChoicesJson(
        prev: String,
        target: String,
        taken: List<String>,
        query: String,
        sizeBytes: Int,
        nowMs: Long
    ): String
    fun routingNeighbourRowsJson(hubKey: String, nowMs: Long, order: String): String
}

/**
 * Ultra-thin Android View facade over the Rust routing engine.
 * Zero coroutines, zero timers, zero graph math, zero local files.
 */
class RoutingEngine(private val backend: RoutingBackend) {
    companion object {
        const val ROUNDS = 5
        const val TRIES = 4
        const val QUICK_KEPT = 5
        const val NEIGHBOURS_PAGE = 10

        fun spanKey(from: String, to: String): String =
            "span:${from.lowercase()}:${to.lowercase()}"

        fun directKey(key: String): String =
            "direct:${key.lowercase()}"

        fun measuredLegs(p: PingState?): List<MeasuredLeg> {
            if (p == null) return emptyList()
            val lastOk = p.runs.lastOrNull { it.ok } ?: return emptyList()
            return lastOk.legs
        }

        fun weakestLeg(p: PingState?): Pair<Int, Double>? {
            if (p == null) return null
            var worst: Pair<Int, Double>? = null
            measuredLegs(p).forEachIndexed { idx, leg ->
                if (idx <= p.from) return@forEachIndexed
                val snr = leg.worseSnr
                if (worst == null || snr < worst!!.second) {
                    worst = idx to snr
                }
            }
            return worst
        }
    }

    private val _state = MutableStateFlow(RoutingUiState())
    val state: StateFlow<RoutingUiState> = _state.asStateFlow()

    /** Called by [dev.cm4ker.meshnet.app.session.OmmeshController] on `SessionAction.RoutingChanged`. */
    fun publishFromRustJson(json: String) {
        val parsed = RoutingUiState.fromJson(json)
        _state.value = parsed.copy(savingRoute = false, lastRouteError = null)
    }

    fun setRouteSaveResult(saving: Boolean, error: String? = null) {
        _state.value = _state.value.copy(savingRoute = saving, lastRouteError = error)
    }

    fun clearRouteError() {
        if (_state.value.lastRouteError != null) {
            _state.value = _state.value.copy(lastRouteError = null)
        }
    }

    // ---- Queries computed in Rust ----

    fun computeOverlay(selectedProfileKey: String?, nowMs: Long = System.currentTimeMillis()): MapOverlay {
        val json = backend.routingOverlayJson(selectedProfileKey, nowMs, ru = OmmeshI18n.isRu)
        return parseMapOverlayJson(json)
    }

    fun relayChoices(
        prev: String,
        target: String,
        taken: List<String>,
        query: String,
        sizeBytes: Int,
        contacts: List<ContactRecord>,
        nowMs: Long = System.currentTimeMillis()
    ): LinkGraph.RelayChoices {
        val json = backend.routingRelayChoicesJson(prev, target, taken, query, sizeBytes, nowMs)
        return LinkGraph.parseRelayChoicesJson(json, contacts)
    }

    fun neighbourRows(
        hubKey: String,
        order: NeighbourSort,
        contacts: List<ContactRecord>,
        nowMs: Long = System.currentTimeMillis()
    ): List<NeighbourRow> {
        val json = backend.routingNeighbourRowsJson(hubKey, nowMs, order.name)
        return parseNeighbourRowsJson(json, contacts)
    }

    // ---- One-line command forwarders to Rust ----

    fun openRoute(key: String, draft: List<String>? = null) = backend.routingOpenRoute(key, draft)
    fun editRoute(key: String, nextDraft: List<String>) = backend.routingEditRoute(key, nextDraft)
    fun cancelRouteEdit() = backend.routingCancelRouteEdit()
    fun openSpan(from: String, to: String? = null) = backend.routingOpenSpan(from, to)
    fun openNeighbours(key: String, link: String? = null) = backend.routingOpenNeighbours(key, link)
    fun setNeighbourLink(link: String?) = backend.routingSetNeighbourLink(link)
    fun setNeighbourFilter(filter: NeighbourFilter) = backend.routingSetNeighbourFilterJson(filter.toJson())
    fun setNeighbourSort(sort: NeighbourSort) = backend.routingSetNeighbourSort(sort.name)
    fun closeTool() = backend.routingCloseTool()
    fun closeAllTools() = backend.routingCloseAllTools()

    fun setRoute(key: String, hashes: List<String>, learnedAt: Long? = null): Boolean {
        _state.value = _state.value.copy(savingRoute = true, lastRouteError = null)
        backend.routingSetRoute(key, hashes, learnedAt)
        return true
    }

    fun forgetRoute(key: String) {
        _state.value = _state.value.copy(savingRoute = true, lastRouteError = null)
        backend.routingForgetRoute(key)
    }

    fun setFloodPinned(key: String, flood: Boolean) {
        _state.value = _state.value.copy(savingRoute = true, lastRouteError = null)
        backend.setFloodPinned(key, flood)
    }

    fun useLearnedRoutes(key: String) {
        _state.value = _state.value.copy(savingRoute = true, lastRouteError = null)
        backend.useLearnedRoutes(key)
    }
    fun setRouteReset(key: String, minutes: Int?, followDefault: Boolean) =
        backend.setRouteReset(key, minutes, followDefault)
    fun setRoutingDefaults(resetAfterMin: Int?, nodesToo: Boolean) =
        backend.setRoutingDefaults(resetAfterMin, nodesToo)

    fun setWay(key: String, way: PingWay) = backend.routingSetWay(key, way.name)
    fun forgetWay(key: String) = backend.routingForgetWay(key)
    fun stopPing(key: String) = backend.routingStopPing(key)
    fun clearPing(key: String) = backend.routingClearPing(key)
    fun settlePing(key: String, relays: List<String>) = backend.routingSettlePing(key, relays)
    fun settleDirect(key: String) = backend.routingSettleDirect(key)

    fun pingOnce(key: String, direct: Boolean = false) = backend.routingPingOnce(key, direct)
    fun ping(key: String, via: List<String>? = null) = backend.routingPing(key, via)
    fun findWayRound(key: String) = backend.routingFindWayRound(key)
    fun keepLooking(key: String) = backend.routingKeepLooking(key)
    fun undoFound(key: String) = backend.routingUndoFound(key)

    fun discover(key: String) = backend.routingDiscover(key)
    fun undoDiscovery(key: String) = backend.routingUndoDiscovery(key)
    fun forgetDiscovery(key: String) = backend.routingForgetDiscovery(key)
    fun pingByMessage(key: String) = backend.routingPingByMessage(key)
    fun fetchAllNeighbours(key: String, force: Boolean = false) =
        backend.routingFetchAllNeighbours(key, force)
}

// ---- JSON deserializers for Rust RoutingUiSnapshot ----

private fun strList(arr: JSONArray?): List<String> {
    if (arr == null || arr.length() == 0) return emptyList()
    val out = ArrayList<String>(arr.length())
    for (i in 0 until arr.length()) out.add(arr.optString(i))
    return out
}

private fun parseRouteBefore(o: JSONObject?): RouteBefore? {
    if (o == null) return null
    val relays = if (o.has("relays") && !o.isNull("relays")) strList(o.optJSONArray("relays")) else null
    val since = if (o.has("since") && !o.isNull("since")) o.optLong("since") else null
    return RouteBefore(relays = relays, since = since, byHand = o.optBoolean("byHand", false))
}

private fun parsePingState(o: JSONObject?): PingState? {
    if (o == null) return null
    val runsArr = o.optJSONArray("runs")
    val runs = ArrayList<PingRun>(runsArr?.length() ?: 0)
    if (runsArr != null) {
        for (i in 0 until runsArr.length()) {
            val ro = runsArr.optJSONObject(i) ?: continue
            val legsArr = ro.optJSONArray("legs")
            val legs = ArrayList<MeasuredLeg>(legsArr?.length() ?: 0)
            if (legsArr != null) {
                for (j in 0 until legsArr.length()) {
                    val lo = legsArr.optJSONObject(j) ?: continue
                    legs.add(
                        MeasuredLeg(
                            outSnr = lo.optDouble("outSnr", 0.0),
                            backSnr = if (lo.has("backSnr") && !lo.isNull("backSnr")) lo.optDouble("backSnr") else null
                        )
                    )
                }
            }
            runs.add(
                PingRun(
                    ok = ro.optBoolean("ok", false),
                    rttMs = if (ro.has("rttMs") && !ro.isNull("rttMs")) ro.optLong("rttMs") else null,
                    legs = legs
                )
            )
        }
    }
    val broken = o.optJSONObject("broken")?.let { bo ->
        PingBroken(chain = strList(bo.optJSONArray("chain")), at = bo.optInt("at", 0))
    }
    val search = o.optJSONObject("search")?.let { so ->
        val triesArr = so.optJSONArray("tries")
        val tries = ArrayList<Boolean>(triesArr?.length() ?: 0)
        if (triesArr != null) {
            for (i in 0 until triesArr.length()) tries.add(triesArr.optBoolean(i, false))
        }
        val triedArr = so.optJSONArray("tried")
        val tried = ArrayList<List<String>>(triedArr?.length() ?: 0)
        if (triedArr != null) {
            for (i in 0 until triedArr.length()) tried.add(strList(triedArr.optJSONArray(i)))
        }
        SearchState(
            total = so.optInt("total", 0),
            tries = tries,
            tried = tried,
            trying = if (so.has("trying") && !so.isNull("trying")) strList(so.optJSONArray("trying")) else null,
            back = if (so.has("back") && !so.isNull("back")) strList(so.optJSONArray("back")) else null,
            found = so.optBoolean("found", false),
            before = parseRouteBefore(so.optJSONObject("before")),
            done = so.optBoolean("done", false)
        )
    }
    val stage = o.optString("stage").takeIf { it.isNotEmpty() && !o.isNull("stage") }
        ?.let { runCatching { PingStage.valueOf(it) }.getOrNull() }
    val why = o.optString("why").takeIf { it.isNotEmpty() && !o.isNull("why") }
        ?.let { runCatching { QuickPingWhy.valueOf(it) }.getOrNull() }
    return PingState(
        key = o.optString("key"),
        chain = strList(o.optJSONArray("chain")),
        targetInChain = o.optBoolean("targetInChain", false),
        via = if (o.has("via") && !o.isNull("via")) strList(o.optJSONArray("via")) else null,
        from = o.optInt("from", -1),
        runs = runs,
        running = o.optBoolean("running", false),
        stage = stage,
        broken = broken,
        search = search,
        error = o.optString("error").takeIf { it.isNotEmpty() && !o.isNull("error") },
        at = o.optLong("at", 0L),
        quick = o.optBoolean("quick", false),
        why = why
    )
}

private fun parseDiscoveryState(o: JSONObject?): DiscoveryState? {
    if (o == null) return null
    return DiscoveryState(
        key = o.optString("key"),
        running = o.optBoolean("running", false),
        at = o.optLong("at", 0L),
        outRelays = strList(o.optJSONArray("outRelays")),
        backRelays = strList(o.optJSONArray("backRelays")),
        changed = o.optBoolean("changed", false),
        kept = o.optBoolean("kept", false),
        before = parseRouteBefore(o.optJSONObject("before")),
        silent = o.optBoolean("silent", false),
        waitedS = o.optInt("waitedS", 0),
        tookMs = if (o.has("tookMs") && !o.isNull("tookMs")) o.optLong("tookMs") else null,
        error = o.optString("error").takeIf { it.isNotEmpty() && !o.isNull("error") },
        found = o.optBoolean("found", false)
    )
}

private fun parseMessagePingState(o: JSONObject?): MessagePingState? {
    if (o == null) return null
    return MessagePingState(
        key = o.optString("key"),
        at = o.optLong("at", 0L),
        running = o.optBoolean("running", false),
        ok = o.optBoolean("ok", false),
        ms = if (o.has("ms") && !o.isNull("ms")) o.optLong("ms") else null,
        error = o.optString("error").takeIf { it.isNotEmpty() && !o.isNull("error") },
        tryNo = o.optInt("tryNo", 0),
        tries = o.optInt("tries", 0)
    )
}

private fun parseTool(o: JSONObject?): MeshRoutingTool? {
    if (o == null) return null
    return when (o.optString("kind")) {
        "route" -> MeshRoutingTool.Route(
            key = o.optString("key"),
            draft = if (o.has("draft") && !o.isNull("draft")) strList(o.optJSONArray("draft")) else null
        )
        "span" -> MeshRoutingTool.Span(
            from = o.optString("from"),
            to = o.optString("to").takeIf { it.isNotEmpty() && !o.isNull("to") }
        )
        "neighbours" -> MeshRoutingTool.Neighbours(
            key = o.optString("key"),
            link = o.optString("link").takeIf { it.isNotEmpty() && !o.isNull("link") },
            filter = NeighbourFilter.fromJson(o.optJSONObject("filter"))
        )
        else -> null
    }
}
