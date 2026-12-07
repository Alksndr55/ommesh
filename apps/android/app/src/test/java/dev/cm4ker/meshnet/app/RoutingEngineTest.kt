package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.DiscoverHitRecord
import dev.cm4ker.meshnet.app.model.RoutePolicyRecord
import dev.cm4ker.meshnet.app.model.RoutingConfigRecord
import dev.cm4ker.meshnet.app.model.SelfInfo
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.WhoHearsState
import dev.cm4ker.meshnet.app.routing.HandleKind
import dev.cm4ker.meshnet.app.routing.LineMark
import dev.cm4ker.meshnet.app.routing.LineTone
import dev.cm4ker.meshnet.app.routing.LinkGraph
import dev.cm4ker.meshnet.app.routing.MeshRoutingTool
import dev.cm4ker.meshnet.app.routing.NeighbourFilter
import dev.cm4ker.meshnet.app.routing.NeighbourRow
import dev.cm4ker.meshnet.app.routing.NeighbourSort
import dev.cm4ker.meshnet.app.routing.PingStage
import dev.cm4ker.meshnet.app.routing.PingWay
import dev.cm4ker.meshnet.app.routing.RouteMode
import dev.cm4ker.meshnet.app.routing.RouteSubtitleTone
import dev.cm4ker.meshnet.app.routing.RoutingBackend
import dev.cm4ker.meshnet.app.routing.RoutingEngine
import dev.cm4ker.meshnet.app.routing.RoutingUiState
import dev.cm4ker.meshnet.app.routing.contactHops
import dev.cm4ker.meshnet.app.routing.contactRoute
import dev.cm4ker.meshnet.app.routing.currentRouteMode
import dev.cm4ker.meshnet.app.routing.encodeRoute
import dev.cm4ker.meshnet.app.routing.formatRoundDistance
import dev.cm4ker.meshnet.app.routing.formatRoundDistanceRu
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.routing.hearsOverlay
import dev.cm4ker.meshnet.app.routing.kmTicks
import dev.cm4ker.meshnet.app.routing.lostInARow
import dev.cm4ker.meshnet.app.routing.newestWay
import dev.cm4ker.meshnet.app.routing.parseMapOverlayJson
import dev.cm4ker.meshnet.app.routing.parseNeighbourRowsJson
import dev.cm4ker.meshnet.app.routing.passesNeighbourFilter
import dev.cm4ker.meshnet.app.routing.routeSubtitleRu
import dev.cm4ker.meshnet.app.routing.traceLegs
import dev.cm4ker.meshnet.app.routing.wayChoices
import dev.cm4ker.meshnet.app.routing.withinNeighbourDistance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the thin Android routing View layer (Russian UI formatting & JSON deserializers
 * for Rust `meshcore-domain` / `meshcore-session` routing snapshots, overlays, relay choices,
 * and neighbour rows). Core routing math, link graph, Dijkstra, and state machines are tested
 * in Rust (`meshcore-domain`, `meshcore-session`, `meshcore-core`).
 */
class RoutingEngineTest {

    private fun contact(
        keyPrefix: String,
        name: String,
        type: Int = 1,
        outPathLen: Int = 0xFF,
        outPath: String = "",
        pathSince: Long? = null,
        lat: Double = 0.0,
        lon: Double = 0.0
    ): ContactRecord {
        val fullKey = (keyPrefix + "0".repeat(64)).take(64)
        return ContactRecord(
            publicKey = fullKey,
            type = type,
            flags = 0,
            outPathLen = outPathLen,
            outPath = outPath,
            name = name,
            lastAdvert = 1_700_000_000L,
            lat = lat,
            lon = lon,
            lastMod = 1_700_000_000L,
            pathSince = pathSince
        )
    }

    @Test
    fun contactRoute_decodes1Byte2Byte3ByteAndDirect() {
        assertNull(contactRoute(0xFF, ""))
        assertNull(contactHops(0xFF))
        assertEquals(emptyList<String>(), contactRoute(0, ""))
        assertEquals(0, contactHops(0))
        assertEquals(listOf("aa", "11"), contactRoute(2, "aa110000"))
        assertEquals(listOf("aabb", "ccdd"), contactRoute((1 shl 6) or 2, "aabbccdd0000"))
        assertEquals(listOf("112233"), contactRoute((2 shl 6) or 1, "1122330000"))
    }

    @Test
    fun encodeRoute_validatesUniformHashWidthAndLimits() {
        val enc = encodeRoute(listOf("AA11", "bb22"))
        assertNotNull(enc)
        assertEquals((1 shl 6) or 2, enc!!.first)
        assertEquals(128, enc.second.length)
        assertTrue(enc.second.startsWith("aa11bb22"))

        assertNull(encodeRoute(listOf("aa", "bbcc")))
        assertNull(encodeRoute(listOf("zz")))
        assertNull(encodeRoute(List(64) { "aa" }))
    }

    @Test
    fun traceLegs_pairsOutboundAndReturnSnr() {
        val legs = traceLegs(listOf(6.0, 2.0, -3.0, -1.0, 4.0, 5.0), relays = 3)
        assertEquals(3, legs.size)
        assertEquals(6.0, legs[0].outSnr, 1e-6)
        assertEquals(5.0, legs[0].backSnr!!, 1e-6)
        assertEquals(-3.0, legs[2].worseSnr, 1e-6)
    }

    @Test
    fun routeSubtitleAndModes_reflectFloodPinManualAndExpiration() {
        OmmeshI18n.setLanguageOverride(OmmeshI18n.LANG_RU)
        val now = 1_700_000_000_000L
        val bob = contact("aa", "Боб", type = 1, outPathLen = 2, outPath = "1122", pathSince = now - 60_000L)
        val cfgAuto = RoutingConfigRecord(resetAfterMin = 15, nodesToo = false)
        assertEquals(RouteMode.AUTO, currentRouteMode(bob, cfgAuto))
        val subAuto = routeSubtitleRu(bob, cfgAuto, now)
        assertTrue(subAuto.text.contains("2 хопа"))
        assertTrue(subAuto.text.contains("сбросится"))
        assertEquals(RouteSubtitleTone.NORMAL, subAuto.tone)

        val subSoon = routeSubtitleRu(bob, cfgAuto, now + 13 * 60_000L)
        assertEquals(RouteSubtitleTone.SOON, subSoon.tone)

        val cfgFlood = RoutingConfigRecord(
            contacts = mapOf(bob.publicKey to RoutePolicyRecord(flood = true))
        )
        assertEquals(RouteMode.FLOOD, currentRouteMode(bob, cfgFlood))
        assertEquals(RouteSubtitleTone.PINNED, routeSubtitleRu(bob, cfgFlood, now).tone)
    }

    @Test
    fun rustJsonDeserializers_parseSnapshotOverlayRelayChoicesAndNeighbours() {
        val repA = contact("aa01", "Rep A", type = 2, lat = 55.76, lon = 37.62)
        val contacts = listOf(repA)

        // 1. RoutingUiState JSON from Rust
        val stateJson = """
            {
              "pings": {
                "${repA.publicKey}": {
                  "key": "${repA.publicKey}",
                  "chain": ["aa01"],
                  "targetInChain": true,
                  "from": -1,
                  "runs": [{"ok": true, "rttMs": 240, "legs": [{"outSnr": 6.5, "backSnr": 5.0}]}],
                  "running": false,
                  "stage": "ROUNDS",
                  "at": 1700000000000,
                  "quick": true
                }
              },
              "ways": {"${repA.publicKey}": "DIRECT"},
              "neighbourSort": "HEARD",
              "activeTool": {"kind": "route", "key": "${repA.publicKey}", "draft": ["aa01"]}
            }
        """.trimIndent()
        val ui = RoutingUiState.fromJson(stateJson)
        assertEquals(NeighbourSort.HEARD, ui.neighbourSort)
        assertEquals(PingWay.DIRECT, ui.ways[repA.publicKey])
        val ping = ui.pings[repA.publicKey]!!
        assertEquals(PingStage.ROUNDS, ping.stage)
        assertEquals(1, ping.runs.size)
        assertEquals(240L, ping.runs[0].rttMs)
        val tool = ui.activeTool as MeshRoutingTool.Route
        assertEquals(listOf("aa01"), tool.draft)

        // 2. MapOverlay JSON from Rust
        val overlayJson = """
            {
              "lines": [{
                "from": {"name": "Вы", "lat": 55.75, "lon": 37.60, "key": "self", "defaultHeightM": 1.5},
                "to": {"name": "Rep A", "lat": 55.76, "lon": 37.62, "key": "${repA.publicKey}", "defaultHeightM": 10.0},
                "tone": "GOOD",
                "tappable": true,
                "mark": "ON",
                "measured": {"outSnr": 6.5, "backSnr": 5.0}
              }],
              "numbers": {"${repA.publicKey}": 1},
              "handles": [{
                "kind": "HOP",
                "index": 0,
                "lat": 55.76,
                "lon": 37.62,
                "key": "${repA.publicKey}",
                "relays": ["aa01"]
              }],
              "rings": [{"lat": 55.76, "lon": 37.62, "km": 25.0, "label": "25 км"}]
            }
        """.trimIndent()
        val ov = parseMapOverlayJson(overlayJson)
        assertEquals(1, ov.lines.size)
        assertEquals(LineTone.GOOD, ov.lines[0].tone)
        assertEquals(LineMark.ON, ov.lines[0].mark)
        assertEquals(1, ov.numbers[repA.publicKey])
        assertEquals(HandleKind.HOP, ov.handles[0].kind)
        assertEquals(25.0, ov.rings[0].km, 1e-6)

        // 3. RelayChoices JSON from Rust
        val choicesJson = """
            {
              "near": [{"key": "${repA.publicKey}", "contactKey": "${repA.publicKey}", "chance": 0.91, "nearEnd": true, "placed": true}],
              "rest": []
            }
        """.trimIndent()
        val choices = LinkGraph.parseRelayChoicesJson(choicesJson, contacts)
        assertEquals(1, choices.near.size)
        assertEquals("Rep A", choices.near[0].contact?.name)
        assertTrue(choices.near[0].nearEnd)

        // 4. NeighbourRows JSON from Rust
        val neighJson = """
            [{"prefix": "aa01", "snr": 4.5, "heardS": 120.0, "contactKey": "${repA.publicKey}", "placed": true, "km": 1.8, "stale": false}]
        """.trimIndent()
        val rows = parseNeighbourRowsJson(neighJson, contacts)
        assertEquals(1, rows.size)
        assertEquals("Rep A", rows[0].contact?.name)
        assertTrue(passesNeighbourFilter(rows[0], NeighbourFilter(minSnr = 0.0, toKm = 10.0, recent = true)))
        assertFalse(passesNeighbourFilter(rows[0], NeighbourFilter(minSnr = 8.0)))
    }

    @Test
    fun wayChoices_andPingHelpers_matchProtocolRules() {
        val person = contact("aa", "Алиса", type = 1, outPathLen = 0)
        val rep = contact("bb", "Репитер", type = 2, outPathLen = 0)

        val personWays = wayChoices(person, emptyList(), signedIn = false)
        assertEquals(4, personWays.size)
        assertTrue(personWays.first { it.way == PingWay.ROUTE }.disabled)
        assertTrue(personWays.first { it.way == PingWay.DIRECT }.disabled)
        assertFalse(personWays.first { it.way == PingWay.MESSAGE }.disabled)

        val repWaysOut = wayChoices(rep, emptyList(), signedIn = false)
        assertEquals(3, repWaysOut.size)
        assertFalse(repWaysOut.first { it.way == PingWay.DIRECT }.disabled)
        assertTrue(repWaysOut.first { it.way == PingWay.FLOOD }.disabled)

        assertEquals(2, lostInARow(listOf(true, false, false)))
        assertEquals(PingWay.FLOOD, newestWay(100L, 200L, 300L, 50L))
    }

    @Test
    fun whoHears_snapshotParsing_rateLimit_andOverlay_matchWeb() {
        val repGood = contact("aa", "Marksa", type = 2, outPathLen = 0, lat = 54.935, lon = 73.389)
        val repWeak = contact("bb", "Arena", type = 2, outPathLen = 0, lat = 54.995, lon = 73.299)
        val strangerKey = "cc".repeat(32)
        val metaJson = """
            {
              "status": "ready",
              "discoveredNodes": [
                {"keyHex": "${repGood.publicKey}", "nodeType": 2, "snrIn": 6.5, "snrOut": 7.5, "rssi": -82, "atMs": 1000500},
                {"keyHex": "${repWeak.publicKey}", "nodeType": 2, "snrIn": -6.25, "snrOut": -4.5, "rssi": -108, "atMs": 1000800},
                {"keyHex": "$strangerKey", "nodeType": 2, "snrIn": -8.5, "snrOut": -7.0, "rssi": -112, "atMs": 1001100}
              ],
              "whoHears": {
                "listening": false,
                "startedAtMs": 1000000,
                "atMs": 1000000,
                "asks": [900000, 930000, 960000, 1000000]
              }
            }
        """.trimIndent()
        val parsed = SessionSnapshot.fromMetaJson(metaJson)
        assertEquals(3, parsed.discoveredNodes.size)
        assertEquals(6.5, parsed.discoveredNodes[0].snrIn, 1e-6)
        assertEquals(7.5, parsed.discoveredNodes[0].snrOut, 1e-6)
        assertFalse(parsed.whoHears.listening)
        assertEquals(1_000_000L, parsed.whoHears.atMs)

        // Rate limit: 4 asks inside 120s window -> 0 left until 900_000 + 120_000 = 1_020_000
        val (left0, nextAt0) = parsed.whoHears.asksLeft(1_010_000L)
        assertEquals(0, left0)
        assertEquals(1_020_000L, nextAt0)
        // Once the first ask slides out of the 120s window -> 1 ask left
        val (left1, nextAt1) = parsed.whoHears.asksLeft(1_020_001L)
        assertEquals(1, left1)
        assertNull(nextAt1)

        // hearsOverlay draws quality-colored tappable lines only to placed contacts that answered
        val snap = parsed.copy(
            selfInfo = SelfInfo(1, 22, 22, "11".repeat(32), 55.0, 73.368, 869525, 250000, 11, 5, "Me"),
            contacts = listOf(repGood, repWeak)
        )
        val ov = hearsOverlay(snap)
        assertEquals(2, ov.lines.size)
        assertEquals(LineTone.GOOD, ov.lines[0].tone)
        assertEquals(LineTone.WEAK, ov.lines[1].tone)
        assertTrue(ov.lines[0].tappable)
        assertEquals(6.5, ov.lines[0].measured?.outSnr ?: 0.0, 1e-6)
        assertEquals(7.5, ov.lines[0].measured?.backSnr ?: 0.0, 1e-6)
    }

    @Test
    fun neighbourSliderScale_andDistanceFormatting_matchWeb() {
        // Exact kmTicks parity with apps/web/src/lib/neighbours.ts#kmTicks
        // At max=50km, 2km (0.200) is within 0.1 of 1km (0.141) on the sqrt rail and is skipped.
        assertEquals(listOf(0.0, 1.0, 5.0, 10.0, 20.0, 30.0, 50.0), kmTicks(50.0))
        assertEquals(listOf(0.0, 1.0, 2.0, 5.0, 10.0), kmTicks(10.0))
        assertEquals(listOf(0.0, 1.0), kmTicks(1.0))

        // Exact formatRoundDistanceRu parity with apps/web/src/lib/geo.ts#formatRoundDistance
        assertEquals("500 м", formatRoundDistanceRu(0.5))
        assertEquals("2.5 км", formatRoundDistanceRu(2.5))
        assertEquals("5 км", formatRoundDistanceRu(5.0))
        assertEquals("20 км", formatRoundDistanceRu(20.0))

        val row = NeighbourRow("aa01", 5.0, 60.0, null, placed = true, km = 8.0, stale = false)
        assertTrue(withinNeighbourDistance(row, NeighbourFilter(fromKm = 2.0, toKm = 10.0)))
        assertFalse(withinNeighbourDistance(row, NeighbourFilter(fromKm = 10.0, toKm = null)))
        assertFalse(withinNeighbourDistance(row, NeighbourFilter(fromKm = 0.0, toKm = 5.0)))
    }

    @Test
    fun routingUiState_parsesHasPreviousTool_andComputesStepBackStaysInTool() {
        val keyA = "aa".repeat(32)
        val keyB = "bb".repeat(32)

        // Root neighbours list -> pressing Back leaves tools and returns to the node it was opened from.
        val rootList = RoutingUiState.fromJson(
            """{"activeTool": {"kind": "neighbours", "key": "$keyA"}, "hasPreviousTool": false}"""
        )
        assertFalse(rootList.hasPreviousTool)
        assertFalse(rootList.stepBackStaysInTool())

        // Neighbour link card -> pressing Back steps back to the neighbours list (stays in tool).
        val linkCard = RoutingUiState.fromJson(
            """{"activeTool": {"kind": "neighbours", "key": "$keyA", "link": "$keyB"}, "hasPreviousTool": false}"""
        )
        assertFalse(linkCard.hasPreviousTool)
        assertTrue(linkCard.stepBackStaysInTool())

        // Nested neighbours list (opened from link card or Route) -> pressing Back pops previous tool.
        val nestedList = RoutingUiState.fromJson(
            """{"activeTool": {"kind": "neighbours", "key": "$keyB"}, "hasPreviousTool": true}"""
        )
        assertTrue(nestedList.hasPreviousTool)
        assertTrue(nestedList.stepBackStaysInTool())

        // Span opened from Route -> pressing Back pops back to Route; root Route -> returns to profile.
        val spanFromRoute = RoutingUiState.fromJson(
            """{"activeTool": {"kind": "span", "from": "$keyA"}, "hasPreviousTool": true}"""
        )
        assertTrue(spanFromRoute.stepBackStaysInTool())

        val rootRoute = RoutingUiState.fromJson(
            """{"activeTool": {"kind": "route", "key": "$keyA"}, "hasPreviousTool": false}"""
        )
        assertFalse(rootRoute.stepBackStaysInTool())

        assertFalse(RoutingUiState().stepBackStaysInTool())
    }

    @Test
    fun messagePingParsesTryNoAndTriesAndSavingRouteStateTransitions() {
        val keyA = "aa".repeat(32)
        val stateJson = """
            {
              "messagePings": {
                "$keyA": {
                  "key": "$keyA",
                  "running": true,
                  "ok": false,
                  "ms": 180,
                  "tryNo": 2,
                  "tries": 5,
                  "at": 1730000000000
                }
              }
            }
        """.trimIndent()
        val ui = RoutingUiState.fromJson(stateJson)
        val mp = ui.messagePings[keyA]!!
        assertEquals(2, mp.tryNo)
        assertEquals(5, mp.tries)
        assertTrue(mp.running)
        assertEquals(180L, mp.ms)

        // Verify RoutingEngine passes active OmmeshI18n language to routingOverlayJson (no hardcoded ru = true)
        var capturedRu: Boolean? = null
        val fakeBackend = object : RoutingBackend {
            override fun routingOpenRoute(key: String, draft: List<String>?) {}
            override fun routingEditRoute(key: String, draft: List<String>) {}
            override fun routingCancelRouteEdit() {}
            override fun routingOpenSpan(from: String, to: String?) {}
            override fun routingOpenNeighbours(key: String, link: String?) {}
            override fun routingSetNeighbourLink(link: String?) {}
            override fun routingSetNeighbourFilterJson(filterJson: String) {}
            override fun routingSetNeighbourSort(order: String) {}
            override fun routingCloseTool() {}
            override fun routingCloseAllTools() {}
            override fun routingSetRoute(key: String, hashes: List<String>, learnedAt: Long?) {}
            override fun routingForgetRoute(key: String) {}
            override fun routingSetWay(key: String, way: String) {}
            override fun routingForgetWay(key: String) {}
            override fun routingStopPing(key: String) {}
            override fun routingClearPing(key: String) {}
            override fun routingSettlePing(key: String, relays: List<String>) {}
            override fun routingSettleDirect(key: String) {}
            override fun routingPingOnce(key: String, direct: Boolean) {}
            override fun routingPing(key: String, via: List<String>?) {}
            override fun routingFindWayRound(key: String) {}
            override fun routingKeepLooking(key: String) {}
            override fun routingUndoFound(key: String) {}
            override fun routingDiscover(key: String) {}
            override fun routingUndoDiscovery(key: String) {}
            override fun routingForgetDiscovery(key: String) {}
            override fun routingPingByMessage(key: String) {}
            override fun routingFetchAllNeighbours(key: String, force: Boolean) {}
            override fun setFloodPinned(publicKeyHex: String, flood: Boolean) {}
            override fun useLearnedRoutes(publicKeyHex: String) {}
            override fun setRouteReset(publicKeyHex: String, minutes: Int?, followDefault: Boolean) {}
            override fun setRoutingDefaults(resetAfterMin: Int?, nodesToo: Boolean) {}
            override fun routingOverlayJson(selectedProfileKey: String?, nowMs: Long, ru: Boolean): String {
                capturedRu = ru
                return "{}"
            }
            override fun routingRelayChoicesJson(
                prev: String,
                target: String,
                taken: List<String>,
                query: String,
                sizeBytes: Int,
                nowMs: Long
            ): String = "{}"
            override fun routingNeighbourRowsJson(hubKey: String, nowMs: Long, order: String): String = "[]"
        }

        val engine = RoutingEngine(fakeBackend)
        val prevLang = OmmeshI18n.currentLang
        try {
            OmmeshI18n.setLanguageOverride(OmmeshI18n.LANG_EN)
            engine.computeOverlay(selectedProfileKey = null, nowMs = 1_000L)
            assertEquals(false, capturedRu)
            assertEquals("500 m", formatRoundDistance(0.5))
            assertEquals("5 km", formatRoundDistance(5.0))

            OmmeshI18n.setLanguageOverride(OmmeshI18n.LANG_RU)
            engine.computeOverlay(selectedProfileKey = null, nowMs = 1_000L)
            assertEquals(true, capturedRu)
            assertEquals("500 м", formatRoundDistance(0.5))
        } finally {
            OmmeshI18n.setLanguageOverride(prevLang)
        }

        // savingRoute & lastRouteError lifecycle
        engine.setRoute(keyA, listOf("aa11"))
        assertTrue(engine.state.value.savingRoute)
        assertNull(engine.state.value.lastRouteError)

        engine.setRouteSaveResult(saving = false, error = "Radio offline")
        assertFalse(engine.state.value.savingRoute)
        assertEquals("Radio offline", engine.state.value.lastRouteError)

        engine.clearRouteError()
        assertNull(engine.state.value.lastRouteError)

        engine.forgetRoute(keyA)
        assertTrue(engine.state.value.savingRoute)
        engine.publishFromRustJson("{}")
        assertFalse(engine.state.value.savingRoute)
        assertNull(engine.state.value.lastRouteError)
    }
}
