package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.RoutePolicyRecord
import dev.cm4ker.meshnet.app.model.RoutingConfigRecord
import dev.cm4ker.meshnet.app.routing.HandleKind
import dev.cm4ker.meshnet.app.routing.LineMark
import dev.cm4ker.meshnet.app.routing.LineTone
import dev.cm4ker.meshnet.app.routing.LinkGraph
import dev.cm4ker.meshnet.app.routing.MeshRoutingTool
import dev.cm4ker.meshnet.app.routing.NeighbourFilter
import dev.cm4ker.meshnet.app.routing.NeighbourSort
import dev.cm4ker.meshnet.app.routing.PingStage
import dev.cm4ker.meshnet.app.routing.PingWay
import dev.cm4ker.meshnet.app.routing.RouteMode
import dev.cm4ker.meshnet.app.routing.RouteSubtitleTone
import dev.cm4ker.meshnet.app.routing.RoutingUiState
import dev.cm4ker.meshnet.app.routing.contactHops
import dev.cm4ker.meshnet.app.routing.contactRoute
import dev.cm4ker.meshnet.app.routing.currentRouteMode
import dev.cm4ker.meshnet.app.routing.encodeRoute
import dev.cm4ker.meshnet.app.routing.lostInARow
import dev.cm4ker.meshnet.app.routing.newestWay
import dev.cm4ker.meshnet.app.routing.parseMapOverlayJson
import dev.cm4ker.meshnet.app.routing.parseNeighbourRowsJson
import dev.cm4ker.meshnet.app.routing.passesNeighbourFilter
import dev.cm4ker.meshnet.app.routing.routeSubtitleRu
import dev.cm4ker.meshnet.app.routing.traceLegs
import dev.cm4ker.meshnet.app.routing.wayChoices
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
}
