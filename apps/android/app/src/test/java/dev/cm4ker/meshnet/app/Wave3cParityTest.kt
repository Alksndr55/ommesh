package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.location.SurveyPhase
import dev.cm4ker.meshnet.app.location.SurveyPoint
import dev.cm4ker.meshnet.app.location.SurveyRecord
import dev.cm4ker.meshnet.app.location.SurveyReply
import dev.cm4ker.meshnet.app.location.surveyNotificationText
import dev.cm4ker.meshnet.app.model.ChannelRecord
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.LppReadingRecord
import dev.cm4ker.meshnet.app.model.MessageDirection
import dev.cm4ker.meshnet.app.model.MessageEcho
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.model.MessageStatus
import dev.cm4ker.meshnet.app.model.NeighbourRecord
import dev.cm4ker.meshnet.app.model.SelfInfo
import dev.cm4ker.meshnet.app.model.SensorSeriesChannel
import dev.cm4ker.meshnet.app.model.SensorSeriesPoint
import dev.cm4ker.meshnet.app.session.OmmeshAppPrefs
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.ui.components.LosEnd
import dev.cm4ker.meshnet.app.ui.components.SensorPushCatalog
import dev.cm4ker.meshnet.app.ui.components.SensorUnitMath
import dev.cm4ker.meshnet.app.ui.components.formatSignedSnr
import dev.cm4ker.meshnet.app.ui.components.resolveDefaultLosHeightM
import dev.cm4ker.meshnet.app.ui.components.stepLosHeight
import dev.cm4ker.meshnet.app.ui.screens.NodeAdminHelpers
import dev.cm4ker.meshnet.app.ui.screens.isKeylessChannel
import dev.cm4ker.meshnet.app.ui.screens.writerWayOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave3cParityTest {

    @After
    fun restoreDefaultLang() {
        OmmeshI18n.setLanguageOverride(OmmeshI18n.LANG_RU)
    }

    @Test
    fun sensorUnitMathConversionsMatchWeb() {
        assertEquals(20.0, SensorUnitMath.temperatureIn(20.0, OmmeshAppPrefs.UNIT_TEMP_C), 0.001)
        assertEquals(68.0, SensorUnitMath.temperatureIn(20.0, OmmeshAppPrefs.UNIT_TEMP_F), 0.001)
        assertEquals(32.0, SensorUnitMath.temperatureIn(0.0, OmmeshAppPrefs.UNIT_TEMP_F), 0.001)
        assertEquals("node.unit.celsius", SensorUnitMath.temperatureUnitKey(OmmeshAppPrefs.UNIT_TEMP_C))
        assertEquals("node.unit.fahrenheit", SensorUnitMath.temperatureUnitKey(OmmeshAppPrefs.UNIT_TEMP_F))

        assertEquals(1013.25, SensorUnitMath.pressureIn(1013.25, OmmeshAppPrefs.UNIT_PRESSURE_HPA), 0.001)
        assertEquals(760.0, SensorUnitMath.pressureIn(1013.25, OmmeshAppPrefs.UNIT_PRESSURE_MMHG), 0.05)
        assertEquals("node.unit.hectopascal", SensorUnitMath.pressureUnitKey(OmmeshAppPrefs.UNIT_PRESSURE_HPA))
        assertEquals("node.unit.mmHg", SensorUnitMath.pressureUnitKey(OmmeshAppPrefs.UNIT_PRESSURE_MMHG))

        assertEquals("temperature", SensorUnitMath.lppTypeName(0x67))
        assertEquals("humidity", SensorUnitMath.lppTypeName(0x68))
        assertEquals("barometer", SensorUnitMath.lppTypeName(0x73))
        assertEquals("voltage", SensorUnitMath.lppTypeName(0x74))
        assertEquals("unknown", SensorUnitMath.lppTypeName(0xFE))
    }

    @Test
    fun sensorPushCatalogRespects14ByteBudgetAndUnits() {
        val readings = listOf(
            LppReadingRecord(channel = 1, type = "voltage", value = 4.12),
            LppReadingRecord(channel = 1, type = "temperature", value = 36.0), // board temp on ch1 skipped
            LppReadingRecord(channel = 2, type = "temperature", value = 22.4),
            LppReadingRecord(channel = 2, type = "humidity", value = 48.0),
            LppReadingRecord(channel = 2, type = "barometer", value = 1012.0),
            LppReadingRecord(channel = 2, type = "luminosity", value = 350.0)
        )
        val targets = SensorPushCatalog.pushTargets(readings)
        // Board temp on self channel 1 is skipped; voltage on ch1 is placed after external sensors
        assertEquals(
            listOf("temperature", "humidity", "barometer", "luminosity", "voltage"),
            targets.map { it.type }
        )

        val defaults = SensorPushCatalog.defaultThresholds(
            readings,
            OmmeshAppPrefs.UNIT_TEMP_C,
            OmmeshAppPrefs.UNIT_PRESSURE_HPA
        )
        // temperature(4) + humidity(3) + barometer(4) = 11 bytes <= 14; adding luminosity(4) would be 15 > 14
        val totalBytes = defaults.sumOf { SensorPushCatalog.thresholdBytes(it.type) }
        assertTrue("Expected <= 14 bytes, got $totalBytes", totalBytes <= SensorPushCatalog.PUSH_THRESHOLD_BYTES)
        assertEquals(listOf("temperature", "humidity", "barometer"), defaults.map { it.type })
        assertFalse(SensorPushCatalog.fits(defaults, SensorPushCatalog.PushTarget(2, "luminosity")))

        // Removing barometer (4B -> 7B used) makes room for luminosity (4B -> 11B used)
        val trimmed = SensorPushCatalog.withThreshold(defaults, SensorPushCatalog.PushTarget(2, "barometer"), null)
        assertTrue(SensorPushCatalog.fits(trimmed, SensorPushCatalog.PushTarget(2, "luminosity")))

        // Replacing delta updates in place
        val updated = SensorPushCatalog.withThreshold(trimmed, SensorPushCatalog.PushTarget(2, "temperature"), 1.0)
        assertEquals(1.0, updated.first { it.type == "temperature" }.delta, 0.0001)

        // Delta labels respect EN/RU and °C/°F + hPa/mmHg
        OmmeshI18n.setLanguageOverride(OmmeshI18n.LANG_EN)
        val fSteps = SensorPushCatalog.thresholdSteps("temperature", OmmeshAppPrefs.UNIT_TEMP_F, OmmeshAppPrefs.UNIT_PRESSURE_HPA)
        assertTrue(SensorPushCatalog.deltaLabel("temperature", fSteps[1], OmmeshAppPrefs.UNIT_TEMP_F, OmmeshAppPrefs.UNIT_PRESSURE_HPA, OmmeshI18n.LANG_EN).contains("°F"))
        val mmSteps = SensorPushCatalog.thresholdSteps("barometer", OmmeshAppPrefs.UNIT_TEMP_C, OmmeshAppPrefs.UNIT_PRESSURE_MMHG)
        assertTrue(SensorPushCatalog.deltaLabel("barometer", mmSteps[1], OmmeshAppPrefs.UNIT_TEMP_C, OmmeshAppPrefs.UNIT_PRESSURE_MMHG, OmmeshI18n.LANG_EN).contains("mmHg"))
    }

    @Test
    fun nodeAdminHelpersCliErrorsAirtimeAndSeriesSummary() {
        assertTrue(NodeAdminHelpers.isCliError("Error: bad parameter"))
        assertTrue(NodeAdminHelpers.isCliError("err invalid"))
        assertTrue(NodeAdminHelpers.isCliError("Unknown command"))
        assertTrue(NodeAdminHelpers.isCliError("??"))
        assertTrue(NodeAdminHelpers.isCliError("feature not supported"))
        assertFalse(NodeAdminHelpers.isCliError("OK"))
        assertFalse(NodeAdminHelpers.isCliError("-> 869.618,62.5,8,8"))

        assertTrue(NodeAdminHelpers.isUnknownCommandReply("Unknown command: discover.neighbors"))
        assertFalse(NodeAdminHelpers.isUnknownCommandReply("Error: failed"))

        assertTrue(NodeAdminHelpers.isClockAheadReply("Error - cannot go backwards"))
        assertFalse(NodeAdminHelpers.isClockAheadReply("OK - clock set"))

        // EU Narrow (BW 62.5 kHz, SF 8, CR 8) airtime & neighbour wait window
        val narrow = SelfInfo(
            advType = 1,
            txPower = 22,
            maxTxPower = 22,
            publicKey = "aa".repeat(32),
            lat = 55.0,
            lon = 73.0,
            frequencyKhz = 869_618,
            bandwidthHz = 62_500,
            spreadingFactor = 8,
            codingRate = 8,
            name = "Self"
        )
        val airtime = NodeAdminHelpers.loraAirtimeMs(40, narrow.bandwidthHz, narrow.spreadingFactor, narrow.codingRate)
        assertTrue("Expected realistic LoRa airtime > 200ms, got $airtime", airtime > 200.0 && airtime < 2_000.0)
        val waitMs = NodeAdminHelpers.neighbourSearchWaitMs(narrow)
        assertTrue("Expected dynamic waitMs in 5s..60s, got $waitMs", waitMs in 5_000L..60_000L)
        assertEquals(12_000L, NodeAdminHelpers.neighbourSearchWaitMs(null))

        // Summarize sensor series respecting units
        val tempCh = SensorSeriesChannel(
            channel = 2,
            lppType = 0x67,
            min = 0.0,
            max = 25.0,
            avg = 10.0,
            points = listOf(SensorSeriesPoint(1000L, 0.0), SensorSeriesPoint(2000L, 25.0))
        )
        val fSummary = NodeAdminHelpers.summarizeSeries(tempCh, OmmeshAppPrefs.UNIT_TEMP_F, OmmeshAppPrefs.UNIT_PRESSURE_HPA)
        assertEquals(32.0, fSummary.min, 0.01)
        assertEquals(77.0, fSummary.max, 0.01)
        assertEquals(50.0, fSummary.avg, 0.01)
        assertEquals("node.unit.fahrenheit", fSummary.unitKey)
        assertEquals(listOf(32.0, 77.0), fSummary.points)
    }

    @Test
    fun losHeightDefaultsSteppingAndSnrFormatMatchWeb() {
        val selfEnd = LosEnd(name = "You", lat = 55.0, lon = 73.0, key = "self")
        val spotEnd = LosEnd(name = "Spot", lat = 55.1, lon = 73.1, key = null)
        val repeaterEnd = LosEnd(name = "Tower", lat = 55.2, lon = 73.2, key = "abcd", defaultHeightM = 15.0)
        val personEnd = LosEnd(name = "Alex", lat = 55.2, lon = 73.2, key = "ef01")

        assertEquals(1.5, resolveDefaultLosHeightM(selfEnd), 0.001)
        assertEquals(10.0, resolveDefaultLosHeightM(spotEnd), 0.001)
        assertEquals(15.0, resolveDefaultLosHeightM(repeaterEnd), 0.001)
        assertEquals(2.0, resolveDefaultLosHeightM(personEnd), 0.001)

        // Clamping at 1m and 100m
        assertEquals(1.0, stepLosHeight(1.0, -1), 0.001)
        assertEquals(1.5, stepLosHeight(1.0, +1), 0.001)
        assertEquals(100.0, stepLosHeight(100.0, +1), 0.001)
        assertEquals(80.0, stepLosHeight(100.0, -1), 0.001)

        assertEquals("+6.5", formatSignedSnr(6.5))
        assertEquals("+6", formatSignedSnr(6.0))
        assertEquals("−4.5", formatSignedSnr(-4.5))
        assertEquals("0", formatSignedSnr(0.0))
    }

    @Test
    fun keylessChannelAndChannelWriterWayOfMatchWeb() {
        assertTrue(isKeylessChannel(ChannelRecord(index = 255, name = "", secret = "00".repeat(16))))
        assertTrue(isKeylessChannel(ChannelRecord(index = -1, name = "", secret = "")))
        assertFalse(isKeylessChannel(ChannelRecord(index = 0, name = "Public", secret = "8b3387e9c5cdea6ac9e5edbaa115cd72")))

        val relay = ContactRecord(
            publicKey = "aa11bb22" + "00".repeat(28),
            type = 2,
            flags = 0,
            outPathLen = 0,
            outPath = "",
            name = "Hilltop",
            lastAdvert = 1000,
            lat = 55.0,
            lon = 73.0,
            lastMod = 1000
        )
        val baseMsg = MessageRecord(
            id = "m1",
            conversation = "ch:0",
            direction = MessageDirection.IN,
            text = "hi",
            senderName = "Bob",
            timestamp = 1000,
            receivedAt = 1000_000,
            snr = 5.0,
            hops = 0,
            status = MessageStatus.DELIVERED,
            ackTag = null,
            roundTripMs = null,
            error = null
        )

        OmmeshI18n.setLanguageOverride(OmmeshI18n.LANG_EN)
        assertEquals("direct", writerWayOf(baseMsg, listOf(relay), OmmeshI18n.LANG_EN))
        assertNull(writerWayOf(baseMsg.copy(hops = null), listOf(relay), OmmeshI18n.LANG_EN))

        val hopped = baseMsg.copy(
            hops = 2,
            echoes = listOf(MessageEcho(snr = 3.0, hops = 2, pathHex = "aa11", path = listOf("aa")))
        )
        val way = writerWayOf(hopped, listOf(relay), OmmeshI18n.LANG_EN)
        assertTrue("Expected hops + Hilltop relay name, got: $way", way != null && way.contains("Hilltop"))
    }

    @Test
    fun surveyNotificationTextHonorsActiveLanguage() {
        val survey = SurveyRecord(
            id = "sv1",
            radio = "aa".repeat(32),
            startedAt = 1_000_000L,
            points = listOf(
                SurveyPoint(
                    at = 1_010_000L,
                    lat = 55.0,
                    lon = 73.0,
                    accuracy = 5.0,
                    replies = listOf(SurveyReply(key = "11223344", us = 4.0, them = 6.0))
                )
            )
        )
        OmmeshI18n.setLanguageOverride(OmmeshI18n.LANG_EN)
        val (enTitle, enLine) = surveyNotificationText(survey, SurveyPhase.WAIT, emptyMap())
        assertTrue("Expected EN title, got: $enTitle", enTitle.contains("Survey running") && enTitle.contains("1 point"))
        assertTrue("Expected EN heard line, got: $enLine", enLine.contains("Repeater 11223344") && enLine.contains("dB"))

        OmmeshI18n.setLanguageOverride(OmmeshI18n.LANG_RU)
        val (ruTitle, ruLine) = surveyNotificationText(survey, SurveyPhase.WAIT, emptyMap())
        assertTrue("Expected RU title, got: $ruTitle", ruTitle.contains("Идёт замер") && ruTitle.contains("1 точка"))
        assertTrue("Expected RU heard line, got: $ruLine", ruLine.contains("Репитер 11223344") && ruLine.contains("дБ"))
    }

    @Test
    fun neighbourSearchEvaluatesAnsweredAndFreshMatchingWeb() {
        val prior = listOf(
            NeighbourRecord("151db2c7", 900L, 10.0),
            NeighbourRecord("e5dd3e87", 1200L, 12.5),
            NeighbourRecord("dff30356", 1600L, 3.0),
            NeighbourRecord("c5c74e3a", 1680L, -2.75),
            NeighbourRecord("91855bac", 2040L, 7.5),
            NeighbourRecord("1ebaa8c1", 2640L, -4.75),
            NeighbourRecord("7932a369", 3600L, 4.5)
        )
        // Only 2 of 7 cached neighbours actually answered within the ~12s search window
        val after = listOf(
            NeighbourRecord("151db2c7", 4L, 10.0),
            NeighbourRecord("e5dd3e87", 9L, 12.5),
            NeighbourRecord("dff30356", 1620L, 3.0),
            NeighbourRecord("c5c74e3a", 1700L, -2.75),
            NeighbourRecord("91855bac", 2060L, 7.5),
            NeighbourRecord("1ebaa8c1", 2660L, -4.75),
            NeighbourRecord("7932a369", 3620L, 4.5)
        )
        val twoAnswered = NodeAdminHelpers.evaluateNeighbourSearch(
            reset = false,
            priorRows = prior,
            priorTotal = 7,
            afterRows = after,
            afterTotal = 7,
            elapsedSinceCallMs = 12_500L
        )
        assertEquals(2, twoAnswered.heard)
        assertEquals(setOf("151db2c7", "e5dd3e87"), twoAnswered.answered)
        assertEquals(emptySet<String>(), twoAnswered.fresh)
        assertNull(twoAnswered.gone)

        // Nobody answered (all entries remain stale)
        val noneAnswered = NodeAdminHelpers.evaluateNeighbourSearch(
            reset = false,
            priorRows = prior,
            priorTotal = 7,
            afterRows = prior.map { it.copy(heardSecsAgo = it.heardSecsAgo + 20L) },
            afterTotal = 7,
            elapsedSinceCallMs = 12_500L
        )
        assertEquals(0, noneAnswered.heard)
        assertEquals(emptySet<String>(), noneAnswered.answered)
        assertEquals(emptySet<String>(), noneAnswered.fresh)

        // A brand-new neighbour answered alongside an existing one
        val withNew = NodeAdminHelpers.evaluateNeighbourSearch(
            reset = false,
            priorRows = prior,
            priorTotal = 7,
            afterRows = listOf(NeighbourRecord("aabbccdd", 3L, -1.25)) + after,
            afterTotal = 8,
            elapsedSinceCallMs = 12_500L
        )
        assertEquals(3, withNew.heard)
        assertEquals(setOf("aabbccdd", "151db2c7", "e5dd3e87"), withNew.answered)
        assertEquals(setOf("aabbccdd"), withNew.fresh)

        // Prior list had not been loaded -> cannot claim "none new"
        val noPrior = NodeAdminHelpers.evaluateNeighbourSearch(
            reset = false,
            priorRows = null,
            priorTotal = 0,
            afterRows = after,
            afterTotal = 7,
            elapsedSinceCallMs = 12_500L
        )
        assertEquals(2, noPrior.heard)
        assertNull(noPrior.fresh)

        // Partial prior list (only 2 of 12 fetched) and total did not grow -> fresh is unknown
        val partialPrior = NodeAdminHelpers.evaluateNeighbourSearch(
            reset = false,
            priorRows = prior.take(2),
            priorTotal = 12,
            afterRows = listOf(
                NeighbourRecord("aabbccdd", 2L, -4.0),
                NeighbourRecord("151db2c7", 1L, 10.0)
            ),
            afterTotal = 12,
            elapsedSinceCallMs = 12_000L
        )
        assertEquals(2, partialPrior.heard)
        assertNull(partialPrior.fresh)

        // Reset: all returned entries answered, fresh & gone computed against complete prior list
        val afterReset = NodeAdminHelpers.evaluateNeighbourSearch(
            reset = true,
            priorRows = prior.take(3),
            priorTotal = 3,
            afterRows = listOf(
                NeighbourRecord("aabbccdd", 2L, -4.0),
                NeighbourRecord("151db2c7", 1L, 10.0)
            ),
            afterTotal = 2,
            elapsedSinceCallMs = 12_000L
        )
        assertEquals(2, afterReset.heard)
        assertEquals(setOf("aabbccdd", "151db2c7"), afterReset.answered)
        assertEquals(setOf("aabbccdd"), afterReset.fresh)
        assertEquals(2, afterReset.gone)
    }

    @Test
    fun neighbourHeardAgoShowsExactSecondsUnderMinute() {
        val now = 1_700_000_000_000L
        OmmeshI18n.setLanguageOverride(OmmeshI18n.LANG_RU)
        assertEquals("только что", NodeAdminHelpers.formatNeighbourHeardAgo(now - 500L, now, OmmeshI18n.LANG_RU))
        assertEquals("7 с", NodeAdminHelpers.formatNeighbourHeardAgo(now - 7_000L, now, OmmeshI18n.LANG_RU))
        assertEquals("27 мин", NodeAdminHelpers.formatNeighbourHeardAgo(now - 27 * 60_000L, now, OmmeshI18n.LANG_RU))

        OmmeshI18n.setLanguageOverride(OmmeshI18n.LANG_EN)
        assertEquals("just now", NodeAdminHelpers.formatNeighbourHeardAgo(now - 500L, now, OmmeshI18n.LANG_EN))
        assertEquals("7 s", NodeAdminHelpers.formatNeighbourHeardAgo(now - 7_000L, now, OmmeshI18n.LANG_EN))
        assertEquals("27 min", NodeAdminHelpers.formatNeighbourHeardAgo(now - 27 * 60_000L, now, OmmeshI18n.LANG_EN))
    }
}
