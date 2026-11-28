package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.location.SurveyPoint
import dev.cm4ker.meshnet.app.location.SurveyRecord
import dev.cm4ker.meshnet.app.location.SurveyStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SurveyStoreTest {

    @Test
    fun formatClockFormatsMinutesAndSeconds() {
        assertEquals("00:00", SurveyStore.formatClock(0))
        assertEquals("01:05", SurveyStore.formatClock(65_000))
        assertEquals("12:34", SurveyStore.formatClock(754_000))
    }

    @Test
    fun shouldRecordEnforcesIntervalAndDistance() {
        val last = SurveyPoint(54.9884, 73.3242, 10f, 1_000_000L, 2, listOf("Tower"))
        assertFalse(SurveyStore.shouldRecord(last, 54.9950, 73.3242, 1_010_000L)) // too soon
        assertFalse(SurveyStore.shouldRecord(last, 54.9885, 73.3242, 1_040_000L)) // too close
        assertTrue(SurveyStore.shouldRecord(last, 54.9910, 73.3242, 1_040_000L)) // >150m & >=30s
    }

    @Test
    fun distanceAndGeoJsonExportWork() {
        val rec = SurveyRecord(
            id = "s1",
            startedAtMs = 1_000L,
            endedAtMs = 61_000L,
            points = listOf(
                SurveyPoint(54.9884, 73.3242, 8f, 2_000L, 1, listOf("Tower")),
                SurveyPoint(54.9984, 73.3242, 8f, 35_000L, 2, listOf("Tower", "Ridge"))
            )
        )
        val km = SurveyStore.totalDistanceKm(rec)
        assertTrue(km > 1.0 && km < 1.2)
        val geo = SurveyStore.toGeoJson(rec)
        assertTrue(geo.contains("\"FeatureCollection\""))
        assertTrue(geo.contains("\"heardCount\": 2"))
    }
}
