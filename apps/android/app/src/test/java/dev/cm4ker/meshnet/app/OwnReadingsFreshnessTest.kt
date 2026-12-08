package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.model.OwnStats
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.ui.screens.formatOwnReadingStamp
import dev.cm4ker.meshnet.app.ui.screens.resolveOwnNoiseFreshness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class OwnReadingsFreshnessTest {

    @Test
    fun ownStatsJsonParsesRadioFreshnessFieldsAndLegacyDefaults() {
        val freshJson = """
            {
              "status": "ready",
              "ownStats": {
                "uptimeSecs": 3600,
                "noiseFloor": -112,
                "atMs": 1765200050000,
                "radioAtMs": 1765200010000,
                "radioFailedAtMs": 1765200040000
              }
            }
        """.trimIndent()
        val snap = SessionSnapshot.fromMetaJson(freshJson)
        assertEquals(-112, snap.ownStats.noiseFloor)
        assertEquals(1765200050000L, snap.ownStats.atMs)
        assertEquals(1765200010000L, snap.ownStats.radioAtMs)
        assertEquals(1765200040000L, snap.ownStats.radioFailedAtMs)

        val legacyJson = """
            {
              "status": "ready",
              "ownStats": {
                "noiseFloor": -109,
                "atMs": 1765200050000
              }
            }
        """.trimIndent()
        val legacySnap = SessionSnapshot.fromMetaJson(legacyJson)
        assertEquals(-109, legacySnap.ownStats.noiseFloor)
        assertEquals(0L, legacySnap.ownStats.radioAtMs)
        assertEquals(0L, legacySnap.ownStats.radioFailedAtMs)
    }

    @Test
    fun noiseFreshnessUsesOnlyRadioAtMsAndFlagsFailedRefresh() {
        val utc = TimeZone.getTimeZone("UTC")
        val t1 = Calendar.getInstance(utc).apply {
            set(2026, Calendar.DECEMBER, 8, 12, 30, 15)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val t2 = t1 + 45_000L // 12:31:00 UTC

        // Other readings bumped atMs, but radioAtMs stays 0 -> no timestamp shown.
        val legacyOnly = OwnStats(noiseFloor = -112, atMs = t2, radioAtMs = 0L, radioFailedAtMs = 0L)
        val legacyState = resolveOwnNoiseFreshness(legacyOnly, nowMs = t2, lang = OmmeshI18n.LANG_RU, timeZone = utc)
        assertNull(legacyState.timestamp)
        assertFalse(legacyState.noNewReading)
        assertEquals("ниже — тише", legacyState.sub)

        // Fresh StatsRadio reply at t1 -> exact HH:mm:ss timestamp, normal subtitle.
        val fresh = OwnStats(noiseFloor = -112, atMs = t2, radioAtMs = t1, radioFailedAtMs = 0L)
        val freshRu = resolveOwnNoiseFreshness(fresh, nowMs = t2, lang = OmmeshI18n.LANG_RU, timeZone = utc)
        assertEquals("12:30:15", freshRu.timestamp)
        assertFalse(freshRu.noNewReading)
        assertEquals("ниже — тише", freshRu.sub)

        // Failed StatsRadio refresh at t2 -> keeps old timestamp t1 and flags no new reading.
        val stale = OwnStats(noiseFloor = -112, atMs = t2, radioAtMs = t1, radioFailedAtMs = t2)
        val staleRu = resolveOwnNoiseFreshness(stale, nowMs = t2, lang = OmmeshI18n.LANG_RU, timeZone = utc)
        assertEquals("12:30:15", staleRu.timestamp)
        assertTrue(staleRu.noNewReading)
        assertEquals("нет нового замера", staleRu.sub)

        val staleEn = resolveOwnNoiseFreshness(stale, nowMs = t2, lang = OmmeshI18n.LANG_EN, timeZone = utc)
        assertEquals("12:30:15", staleEn.timestamp)
        assertTrue(staleEn.noNewReading)
        assertEquals("no new reading", staleEn.sub)
    }

    @Test
    fun formatOwnReadingStampShowsDateForPreviousDay() {
        val utc = TimeZone.getTimeZone("UTC")
        val yesterday = Calendar.getInstance(utc).apply {
            set(2026, Calendar.DECEMBER, 7, 18, 5, 42)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val today = Calendar.getInstance(utc).apply {
            set(2026, Calendar.DECEMBER, 8, 9, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val en = formatOwnReadingStamp(yesterday, nowMs = today, lang = OmmeshI18n.LANG_EN, timeZone = utc)
        assertNotNull(en)
        assertTrue("Expected date + HH:mm, got $en", en!!.contains("18:05") && !en.contains(":42"))
    }
}
