package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.location.CommunityCell
import dev.cm4ker.meshnet.app.location.CommunityCoverageStore
import dev.cm4ker.meshnet.app.location.CommunityLevel
import dev.cm4ker.meshnet.app.location.CommunityNodeEntry
import dev.cm4ker.meshnet.app.location.CoverageTone
import dev.cm4ker.meshnet.app.location.PhoneFix
import dev.cm4ker.meshnet.app.location.SURVEY_CHECK_EVERY_MS
import dev.cm4ker.meshnet.app.location.SURVEY_PING_EVERY_MS
import dev.cm4ker.meshnet.app.location.SurveyFormat
import dev.cm4ker.meshnet.app.location.SurveyHexGrid
import dev.cm4ker.meshnet.app.location.SurveyNode
import dev.cm4ker.meshnet.app.location.SurveyPoint
import dev.cm4ker.meshnet.app.location.SurveyRecord
import dev.cm4ker.meshnet.app.location.SurveyReply
import dev.cm4ker.meshnet.app.location.SurveySent
import dev.cm4ker.meshnet.app.location.SurveyStep
import dev.cm4ker.meshnet.app.location.SurveyStore
import dev.cm4ker.meshnet.app.location.addUploadReplies
import dev.cm4ker.meshnet.app.location.bestReply
import dev.cm4ker.meshnet.app.location.checkDue
import dev.cm4ker.meshnet.app.location.checkTurn
import dev.cm4ker.meshnet.app.location.encodeWardriveBatchJson
import dev.cm4ker.meshnet.app.location.geoCourseStep
import dev.cm4ker.meshnet.app.location.geoScaleBar
import dev.cm4ker.meshnet.app.location.heardBest
import dev.cm4ker.meshnet.app.location.lastAsk
import dev.cm4ker.meshnet.app.location.metresToGo
import dev.cm4ker.meshnet.app.location.pointTone
import dev.cm4ker.meshnet.app.location.readUploadReply
import dev.cm4ker.meshnet.app.location.replyScore
import dev.cm4ker.meshnet.app.location.sampleId
import dev.cm4ker.meshnet.app.location.shortId
import dev.cm4ker.meshnet.app.location.shouldAcceptPhoneFix
import dev.cm4ker.meshnet.app.location.smoothBearingDeg
import dev.cm4ker.meshnet.app.location.surveyCsv
import dev.cm4ker.meshnet.app.location.surveyFileName
import dev.cm4ker.meshnet.app.location.surveyGpx
import dev.cm4ker.meshnet.app.location.surveyJson
import dev.cm4ker.meshnet.app.location.surveyKml
import dev.cm4ker.meshnet.app.location.surveyNodeName
import dev.cm4ker.meshnet.app.location.surveyRepeaterRows
import dev.cm4ker.meshnet.app.location.surveyStats
import dev.cm4ker.meshnet.app.location.surveyStep
import dev.cm4ker.meshnet.app.location.toneFor
import dev.cm4ker.meshnet.app.location.wardriveAuthorMessage
import dev.cm4ker.meshnet.app.location.wardriveBatches
import dev.cm4ker.meshnet.app.location.wardriveSamples
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.routing.coverageOverlay
import dev.cm4ker.meshnet.app.routing.surveyOverlay
import dev.cm4ker.meshnet.app.ui.components.formatSurveyClock
import dev.cm4ker.meshnet.app.ui.components.formatSurveyDurationRu
import dev.cm4ker.meshnet.app.ui.screens.isPhoneSideways
import dev.cm4ker.meshnet.app.ui.screens.isWideWorkspace
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurveyStoreTest {

    private val radioKey = "aa11bb22cc33dd44ee55ff6600112233445566778899aabbccddeeff00112233"
    private val repA = "11223344556677889900aabbccddeeff11223344556677889900aabbccddeeff"
    private val repB = "ffeeddccbbaa99887766554433221100ffeeddccbbaa99887766554433221100"

    private fun sampleSurvey(): SurveyRecord = SurveyRecord(
        id = "s1",
        radio = radioKey,
        startedAt = 1_750_000_000_000L,
        endedAt = 1_750_000_960_000L,
        points = listOf(
            SurveyPoint(
                at = 1_750_000_010_000L,
                lat = 54.9893,
                lon = 73.3682,
                accuracy = 8.0,
                replies = listOf(
                    SurveyReply(key = repA, us = 6.0, them = 8.0, rssi = -82),
                    SurveyReply(key = repB, us = -3.5, them = -1.0, rssi = -104)
                )
            ),
            SurveyPoint(
                at = 1_750_000_022_000L,
                lat = 54.9912,
                lon = 73.3682,
                accuracy = 12.0,
                replies = listOf(SurveyReply(key = repA, us = -7.0, them = -4.0, rssi = null)),
                check = true
            ),
            SurveyPoint(
                at = 1_750_000_050_000L,
                lat = 54.9940,
                lon = 73.3682,
                accuracy = 10.0,
                replies = emptyList()
            )
        ),
        nodes = mapOf(
            repA to SurveyNode("Телецентр", 55.0258, 73.3385),
            repB to SurveyNode("Арена", null, null)
        ),
        sent = mapOf(
            "ommesh" to SurveySent(at = 1_750_001_000_000L, points = 3, by = "MyRadio")
        )
    )

    @Test
    fun formatClockAndDurationMatchWeb() {
        dev.cm4ker.meshnet.app.text.OmmeshI18n.setLanguageOverride(dev.cm4ker.meshnet.app.text.OmmeshI18n.LANG_RU)
        assertEquals("00:00", formatSurveyClock(0))
        assertEquals("01:05", formatSurveyClock(65_000))
        assertEquals("12:34", formatSurveyClock(754_000))
        assertEquals("16 мин", formatSurveyDurationRu(16 * 60_000L))
        assertEquals("1 ч 20 мин", formatSurveyDurationRu(80 * 60_000L))
        assertEquals("2 ч", formatSurveyDurationRu(120 * 60_000L))
    }

    @Test
    fun surveyStepAndCheckDueMatchWebRules() {
        val t0 = 1_000_000L
        val goodFix = PhoneFix(lat = 54.9893, lon = 73.3682, accuracy = 10f, atMs = t0)
        val vagueFix = PhoneFix(lat = 54.9893, lon = 73.3682, accuracy = 80f, atMs = t0)
        val staleFix = PhoneFix(lat = 54.9893, lon = 73.3682, accuracy = 10f, atMs = t0 - 25_000L)

        // First ask goes immediately when fix is good
        assertEquals(SurveyStep.PING, surveyStep(t0, goodFix, null, null))
        assertEquals(SurveyStep.GPS, surveyStep(t0, null, null, null))
        assertEquals(SurveyStep.GPS, surveyStep(t0, vagueFix, null, null))
        assertEquals(SurveyStep.GPS, surveyStep(t0, staleFix, null, null))

        // Within 30s -> WAIT
        val lastPt = SurveyPoint(at = t0, lat = 54.9893, lon = 73.3682, accuracy = 10.0)
        assertEquals(SurveyStep.WAIT, surveyStep(t0 + 15_000L, goodFix.copy(atMs = t0 + 15_000L), t0, lastPt))

        // After 30s without moving 50m -> STILL; moved ~70m -> PING
        assertEquals(SurveyStep.STILL, surveyStep(t0 + SURVEY_PING_EVERY_MS, goodFix.copy(atMs = t0 + SURVEY_PING_EVERY_MS), t0, lastPt))
        val moved70m = PhoneFix(lat = 54.98995, lon = 73.3682, accuracy = 10f, atMs = t0 + SURVEY_PING_EVERY_MS)
        assertEquals(SurveyStep.PING, surveyStep(t0 + SURVEY_PING_EVERY_MS, moved70m, t0, lastPt))
        assertEquals(50, metresToGo(goodFix, lastPt))
        assertEquals(0, metresToGo(moved70m, lastPt))

        // Between-ask check requires >= 150m move, >= nextCheckAt, and >= 3s before next ask
        val moved180m = PhoneFix(lat = 54.9910, lon = 73.3682, accuracy = 10f, atMs = t0 + 12_000L)
        assertTrue(checkDue(t0 + 12_000L, moved180m, t0, lastPt, t0 + SURVEY_CHECK_EVERY_MS))
        assertFalse(checkDue(t0 + 8_000L, moved180m.copy(atMs = t0 + 8_000L), t0, lastPt, t0 + SURVEY_CHECK_EVERY_MS))
        assertFalse(checkDue(t0 + 28_000L, moved180m.copy(atMs = t0 + 28_000L), t0, lastPt, t0 + SURVEY_CHECK_EVERY_MS))
        assertFalse(checkDue(t0 + 12_000L, moved70m.copy(atMs = t0 + 12_000L), t0, lastPt, t0 + SURVEY_CHECK_EVERY_MS))
    }

    @Test
    fun tonesStatsRepeaterRowsAndJsonRoundTripMatchWeb() {
        val s = sampleSurvey()
        assertEquals(6.0, replyScore(s.points[0].replies[0]), 0.001)
        assertEquals(repA, bestReply(s.points[0])!!.key)
        assertEquals(CoverageTone.GOOD, pointTone(s.points[0]))
        assertEquals(CoverageTone.WEAK, pointTone(s.points[1]))
        assertEquals(CoverageTone.NONE, pointTone(s.points[2]))

        assertEquals(CoverageTone.FAIR, toneFor(s.points[0], repB))
        assertNull(toneFor(s.points[1], repB))
        assertEquals(listOf(repA, repB), checkTurn(s.points[0]))
        assertEquals(s.points[2], lastAsk(s.points))

        val stats = surveyStats(s)
        assertEquals(960_000L, stats.ms)
        assertEquals(3, stats.points)
        assertEquals(2, stats.answered)
        assertTrue("Expected ~0.52 km track, got ${stats.km}", stats.km in 0.45..0.60)

        val rows = surveyRepeaterRows(s)
        assertEquals(2, rows.size)
        assertEquals(repA, rows[0].key)
        assertEquals(2, rows[0].count)
        assertEquals(repB, rows[1].key)
        assertEquals(1, rows[1].count)

        val encoded = SurveyStore.encodeSurveysJson(listOf(s))
        val decoded = SurveyStore.decodeSurveysJson(encoded)
        assertEquals(1, decoded.size)
        assertEquals(s.id, decoded[0].id)
        assertEquals(3, decoded[0].points.size)
        assertTrue(decoded[0].points[1].check)
        assertEquals("MyRadio", decoded[0].sent["ommesh"]?.by)
    }

    @Test
    fun exportFormatsAndWardriveUploadMatchWebSpec() {
        val s = sampleSurvey()
        val nameOf: (String) -> String = { k -> surveyNodeName(k, emptyMap(), s) }

        assertEquals("AA11BB22", shortId(radioKey))
        assertEquals("1750000010000_AA11BB22_0", sampleId(s, 0))
        assertEquals(repA, heardBest(s.points[0])!!.key)
        assertTrue(surveyFileName(s, SurveyFormat.JSON).startsWith("ommesh-survey-"))
        assertTrue(surveyFileName(s, SurveyFormat.JSON).endsWith(".json"))

        // Wardrive v2 JSON with Rust 8-char geohash
        val json = surveyJson(s, nameOf)
        val root = JSONObject(json)
        assertEquals("meshcore_wardrive_data", root.getString("_format"))
        assertEquals(2, root.getInt("_version"))
        val samples = root.getJSONArray("samples")
        assertEquals(3, samples.length())
        assertEquals(8, samples.getJSONObject(0).getString("geohash").length)
        assertEquals("11223344", samples.getJSONObject(0).getString("path"))
        assertTrue(samples.getJSONObject(1).getJSONObject("ommesh").getBoolean("check"))

        // GPX, KML, CSV
        val gpx = surveyGpx(s, nameOf)
        assertTrue(gpx.contains("<gpx version=\"1.1\" creator=\"Ommesh\""))
        assertTrue(gpx.contains("Телецентр: ↑+6 ↓+8 dB, -82 dBm"))

        val kml = surveyKml(s, nameOf)
        assertTrue(kml.contains("<Style id=\"good\">"))
        assertTrue(kml.contains("<styleUrl>#none</styleUrl>"))

        val csv = surveyCsv(s, nameOf)
        val csvLines = csv.trim().lines()
        assertEquals("time,lat,lon,accuracy_m,repeater,repeater_name,snr_to_repeater_db,snr_from_repeater_db,rssi_dbm", csvLines[0])
        // 2 replies in pt0 + 1 reply in pt1 + 1 empty row in pt2 = 4 data rows
        assertEquals(5, csvLines.size)

        // Wardrive upload samples: best repeater keeps base id, others get _<SHORTID> suffix
        val wd = wardriveSamples(s, nameOf, "0.14.0-native")
        assertEquals(4, wd.size)
        assertEquals("1750000010000_AA11BB22_0", wd[0].id)
        assertEquals("1750000010000_AA11BB22_0_FFEEDDCC", wd[1].id)
        assertFalse(wd[3].pingSuccess)
        assertEquals("Unknown", wd[3].nodeId)

        assertEquals(2, wardriveBatches(List(150) { it }, 100).size)

        val digest = wardriveAuthorMessage(wd)
        assertEquals(32, digest.size)
        val batchJson = encodeWardriveBatchJson(wd, null)
        assertTrue(JSONObject(batchJson).has("samples"))
        assertFalse(JSONObject(batchJson).has("author"))

        val r1 = readUploadReply("""{"samplesReceived":10,"samplesProcessed":8,"samplesDeduped":2,"cellsCreated":3,"cellsUpdated":5}""")
        val r2 = readUploadReply("""{"samplesReceived":5,"samplesProcessed":5,"samplesDeduped":0,"cellsCreated":1,"cellsUpdated":2}""")
        val total = addUploadReplies(r1, r2)
        assertEquals(15, total.received)
        assertEquals(13, total.processed)
        assertEquals(2, total.deduped)
        assertEquals(4, total.cellsCreated)
        assertEquals(7, total.cellsUpdated)
    }

    @Test
    fun rustHoneycombTilesCommunityHelpersOverlaysAndGeoMatchWeb() {
        val s = sampleSurvey()
        val sizeM = SurveyHexGrid.levelAt(15.0, 54.9893)
        assertEquals(200.0, sizeM, 0.001)

        val cell = SurveyHexGrid.cellOf(54.9893, 73.3682, sizeM)
        assertNotNull(cell)
        assertTrue(cell!!.key.contains(":"))

        val tiles = SurveyHexGrid.tilesAt(s.points, null, sizeM)
        assertTrue(tiles.isNotEmpty())
        assertTrue(tiles.any { it.tone == CoverageTone.GOOD })

        val onlyB = SurveyHexGrid.tilesAt(s.points, repB, sizeM)
        assertEquals(1, onlyB.size)
        assertEquals(CoverageTone.FAIR, onlyB[0].tone)

        // Community coverage repeater matching & bounds
        val commCell = CommunityCell(
            id = "200:54.99,73.37",
            cellM = 200,
            lat = 54.99,
            lon = 73.37,
            n = 4,
            ok = 3,
            snr = 2.0,
            best = 5.0,
            tone = CoverageTone.GOOD,
            firstAtMs = 1_750_000_000_000L,
            lastAtMs = 1_750_000_050_000L,
            nodes = listOf(CommunityNodeEntry(key = repA.take(8), name = "Телецентр", n = 3, bestSnr = -2.0)),
            senders = emptyList()
        )
        val lvl = CommunityLevel(cellM = 200, cells = listOf(commCell))
        assertTrue(CommunityCoverageStore.levelHasNode(lvl, repA))
        assertFalse(CommunityCoverageStore.levelHasNode(lvl, repB))
        assertEquals(CoverageTone.FAIR, CommunityCoverageStore.cellToneFor(commCell, repA))
        assertNull(CommunityCoverageStore.cellToneFor(commCell, repB))
        assertTrue(CommunityCoverageStore.hasCellsInBounds(lvl, 54.9, 55.1, 73.2, 73.5))
        assertFalse(CommunityCoverageStore.hasCellsInBounds(lvl, 55.5, 56.0, 73.2, 73.5))

        // Survey & Coverage map overlays (pins for unplaced saved repeaters, heard keys)
        val contactA = ContactRecord(
            publicKey = repA,
            type = 2,
            flags = 0,
            outPathLen = 0,
            outPath = "",
            name = "Телецентр",
            lastAdvert = 0,
            lat = 55.0258,
            lon = 73.3385,
            lastMod = 0
        )
        val snapWithA = SessionSnapshot(contacts = listOf(contactA))
        val snapEmpty = SessionSnapshot()

        val svOvWithContact = surveyOverlay(s, 0, snapWithA)
        assertEquals(1, svOvWithContact.lines.size)
        assertEquals(0, svOvWithContact.pins.size)
        assertTrue(repA in svOvWithContact.heard)
        assertTrue(repB in svOvWithContact.heard)

        val svOvFallbackPin = surveyOverlay(s, 0, snapEmpty)
        assertEquals(1, svOvFallbackPin.lines.size)
        assertEquals(1, svOvFallbackPin.pins.size)

        val covOv = coverageOverlay(commCell, snapWithA)
        assertEquals(1, covOv.lines.size)
        assertTrue(repA in covOv.heard)

        // Scale bar & course step
        val sb = geoScaleBar(metresPerPx = 2.0, maxPx = 100.0)
        assertEquals(200.0, sb.metres, 0.001)
        assertEquals(100, sb.px)

        val f1 = PhoneFix(lat = 54.9893, lon = 73.3682, accuracy = 8f, atMs = 1_000L)
        val s1 = geoCourseStep(null, f1, null)
        assertFalse(s1.moving)
        val f2 = PhoneFix(lat = 54.9903, lon = 73.3682, accuracy = 8f, atMs = 11_000L) // ~111m north in 10s = 11.1 m/s
        val s2 = geoCourseStep(s1.from, f2, s1.course)
        assertTrue(s2.moving)
        assertNotNull(s2.course)
        assertTrue("Expected ~0 deg north, got ${s2.course}", s2.course!! < 5.0 || s2.course!! > 355.0)
    }

    @Test
    fun parseCoverageStreamingMatchesServerSchema() {
        val raw = """
            {
              "days": 90,
              "from": 1791176479044,
              "to": 1796096619223,
              "samples": 4200,
              "extra": {"nested": [1, true, null, "skip"]},
              "levels": [
                {
                  "cells": [
                    {
                      "lat": 54.995513,
                      "lon": 73.37483,
                      "n": 11,
                      "ok": 10,
                      "snr": 8.5,
                      "best": 12,
                      "tone": "good",
                      "firstAt": 1792566116973,
                      "lastAt": 1796096441212,
                      "nodes": [
                        ["23b792d7", "Marksa\uD83C\uDFE2\"R1\"", 6, 12],
                        {"key": "38402eea", "name": "Tower", "n": 3, "snr": -2.5}
                      ],
                      "senders": [
                        ["f8dc82b1", "a2km", 3],
                        "legacy-sender",
                        {"key": "0fbfdffd", "name": "SNK", "n": 2}
                      ],
                      "region": "OMS"
                    },
                    {"lat": 95.0, "lon": 0.0, "tone": "good"},
                    {"lat": 55.0, "lon": 73.0, "tone": "invalid"}
                  ],
                  "cellM": 400
                },
                {
                  "cellM": 200,
                  "cells": [
                    {"lat": 54.99, "lon": 73.37, "n": 1, "ok": 0, "snr": null, "best": null, "tone": "none", "nodes": [], "senders": []}
                  ]
                }
              ]
            }
        """.trimIndent()

        val cov = CommunityCoverageStore.parseCoverage(raw)
        assertNotNull(cov)
        cov!!
        assertEquals(90, cov.days)
        assertEquals(4200, cov.samples)
        assertEquals(2, cov.levels.size)
        // Sorted ascending by cellM
        assertEquals(200, cov.levels[0].cellM)
        assertEquals(400, cov.levels[1].cellM)

        val c200 = cov.levels[0].cells.single()
        assertEquals(CoverageTone.NONE, c200.tone)
        assertNull(c200.snr)

        // Invalid lat (>90) and invalid tone skipped; cellM fixed even when cells came before cellM
        val c400 = cov.levels[1].cells.single()
        assertEquals("400:54.995513,73.37483", c400.id)
        assertEquals(400, c400.cellM)
        assertEquals(CoverageTone.GOOD, c400.tone)
        assertEquals(8.5, c400.snr!!, 0.001)
        assertEquals(12.0, c400.best!!, 0.001)
        assertEquals(2, c400.nodes.size)
        assertEquals("Marksa\uD83C\uDFE2\"R1\"", c400.nodes[0].name)
        assertEquals(12.0, c400.nodes[0].bestSnr!!, 0.001)
        assertEquals(-2.5, c400.nodes[1].bestSnr!!, 0.001)
        assertEquals(3, c400.senders.size)
        assertEquals("a2km", c400.senders[0].name)
        assertEquals("legacy-sender", c400.senders[1].name)
        assertEquals(1, c400.senders[1].n)
        assertEquals("SNK", c400.senders[2].name)

        // Malformed JSON returns null cleanly
        assertNull(CommunityCoverageStore.parseCoverage("not json"))
        assertNull(CommunityCoverageStore.parseCoverage("{}"))
    }

    @Test
    fun phoneFixFilterBlocksProviderPingPongAndSpikes() {
        val t0 = 1_000_000L
        val gps1 = PhoneFix(lat = 54.9400, lon = 73.4400, accuracy = 5f, atMs = t0, provider = "gps")
        assertTrue(shouldAcceptPhoneFix(gps1, null))

        // Coarse network fix 300ms later trying to jump 50m sideways must be rejected while GPS is fresh
        val netJump = PhoneFix(lat = 54.9400, lon = 73.4408, accuracy = 22f, atMs = t0 + 300L, provider = "network")
        assertFalse(shouldAcceptPhoneFix(netJump, gps1))

        // Fused fix 500ms later must not ping-pong against active accurate GPS
        val fused = PhoneFix(lat = 54.9401, lon = 73.4401, accuracy = 8f, atMs = t0 + 500L, provider = "fused")
        assertFalse(shouldAcceptPhoneFix(fused, gps1))

        // Out-of-order older fix is rejected
        val older = PhoneFix(lat = 54.9399, lon = 73.4400, accuracy = 5f, atMs = t0 - 1_000L, provider = "gps")
        assertFalse(shouldAcceptPhoneFix(older, gps1))

        // Continuous 1 Hz GPS stream is accepted
        val gps2 = PhoneFix(lat = 54.9401, lon = 73.4400, accuracy = 6f, atMs = t0 + 1_000L, provider = "gps")
        assertTrue(shouldAcceptPhoneFix(gps2, gps1))

        // Impossible coarse teleport spike (~220 m/s) is rejected
        val spike = PhoneFix(lat = 54.9420, lon = 73.4400, accuracy = 25f, atMs = t0 + 2_000L, provider = "gps")
        assertFalse(shouldAcceptPhoneFix(spike, gps2))

        // Fused takes over smoothly once GPS has gone quiet for > 8s
        val fusedFallback = PhoneFix(lat = 54.9405, lon = 73.4400, accuracy = 12f, atMs = t0 + 10_000L, provider = "fused")
        assertTrue(shouldAcceptPhoneFix(fusedFallback, gps2))
    }

    @Test
    fun bearingSmoothingDampsJitterAndWrapsAcrossNorth() {
        // Deadband suppresses tiny < 2.5 deg GPS wobble
        assertEquals(10.0, smoothBearingDeg(10.0, 11.8), 0.001)
        assertEquals(359.0, smoothBearingDeg(359.0, 0.5), 0.001)

        // Wraparound 355 -> 15 moves clockwise across 0 deg rather than swinging through 180 deg
        val wrapped = smoothBearingDeg(355.0, 15.0)
        assertTrue("Expected slight clockwise move past north, got $wrapped", wrapped > 355.0 || wrapped < 10.0)

        // Sudden 30 deg lateral jitter is damped instead of snapping immediately
        val damped = smoothBearingDeg(0.0, 30.0)
        assertTrue("Expected damped angle < 15 deg, got $damped", damped in 5.0..15.0)

        // Rough fix (> 45m accuracy) keeps prior course instead of spinning map
        val f0 = PhoneFix(lat = 54.9400, lon = 73.4400, accuracy = 6f, atMs = 1_000L)
        val anchor = geoCourseStep(null, f0, 0.0).from
        val rough = PhoneFix(lat = 54.9400, lon = 73.4415, accuracy = 65f, atMs = 3_000L)
        val roughStep = geoCourseStep(anchor, rough, 0.0)
        assertFalse(roughStep.moving)
        assertEquals(0.0, roughStep.course!!, 0.001)

        // Hardware GNSS Doppler bearing keeps arrow active smoothly between displacement steps
        val hw = PhoneFix(lat = 54.94005, lon = 73.4400, accuracy = 6f, atMs = 2_000L, bearingDeg = 8.0, speedMps = 10f)
        val hwStep = geoCourseStep(anchor, hw, 0.0)
        assertTrue(hwStep.moving)
        assertTrue("Expected smooth bearing toward 8 deg, got ${hwStep.course}", hwStep.course!! in 1.0..6.0)
    }

    @Test
    fun sidewaysAndWideBreakpointsHandleModernTallPhonesAndTablets() {
        // 20:9 phone in landscape (width >= 840dp, short side 412dp < 600dp) stays sideways, NOT tablet wide
        assertTrue(isPhoneSideways(widthDp = 915, heightDp = 412, smallestScreenWidthDp = 412))
        assertFalse(isWideWorkspace(widthDp = 915, heightDp = 412, smallestScreenWidthDp = 412))

        // Standard phone in landscape
        assertTrue(isPhoneSideways(widthDp = 760, heightDp = 360, smallestScreenWidthDp = 360))
        assertFalse(isWideWorkspace(widthDp = 760, heightDp = 360, smallestScreenWidthDp = 360))

        // Portrait phone
        assertFalse(isPhoneSideways(widthDp = 412, heightDp = 915, smallestScreenWidthDp = 412))
        assertFalse(isWideWorkspace(widthDp = 412, heightDp = 915, smallestScreenWidthDp = 412))

        // Tablet in landscape
        assertFalse(isPhoneSideways(widthDp = 1024, heightDp = 768, smallestScreenWidthDp = 768))
        assertTrue(isWideWorkspace(widthDp = 1024, heightDp = 768, smallestScreenWidthDp = 768))
    }

    @Test
    fun surveyOverlayResolvesPrefixKeysForLiveRepeaterLinks() {
        val contactA = ContactRecord(
            publicKey = repA,
            type = 2,
            flags = 0,
            outPathLen = 0,
            outPath = "",
            name = "Wan7_KORDNIY",
            lastAdvert = 0,
            lat = 55.0258,
            lon = 73.3385,
            lastMod = 0
        )
        val liveSurvey = SurveyRecord(
            id = "live",
            radio = radioKey,
            startedAt = 1_750_000_000_000L,
            points = listOf(
                SurveyPoint(
                    at = 1_750_000_010_000L,
                    lat = 54.9400,
                    lon = 73.4400,
                    accuracy = 6.0,
                    replies = listOf(SurveyReply(key = repA.take(16), us = 4.0, them = 6.0))
                )
            )
        )
        val ov = surveyOverlay(liveSurvey, liveSurvey.points.lastIndex, SessionSnapshot(contacts = listOf(contactA)))
        assertEquals(1, ov.lines.size)
        assertTrue(repA in ov.heard)
    }
}
