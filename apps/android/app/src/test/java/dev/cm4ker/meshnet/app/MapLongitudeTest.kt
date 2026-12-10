package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.ui.components.mapLongitudeArc
import dev.cm4ker.meshnet.app.ui.components.mapLongitudeDelta
import org.junit.Assert.assertEquals
import org.junit.Test

class MapLongitudeTest {
    @Test fun fitsAdjacentPointsOnOppositeSidesOfDateLine() {
        val arc = mapLongitudeArc(listOf(179.9, -179.9))
        assertEquals(-180.0, arc.center, 1e-8)
        assertEquals(0.2, arc.spanDegrees, 1e-8)
        assertEquals(-0.1, mapLongitudeDelta(arc.center, 179.9), 1e-8)
        assertEquals(0.1, mapLongitudeDelta(arc.center, -179.9), 1e-8)
    }

    @Test fun keepsAnOrdinaryLocalArcTight() {
        val arc = mapLongitudeArc(listOf(73.23, 73.47, 73.29))
        assertEquals(73.35, arc.center, 1e-8)
        assertEquals(0.24, arc.spanDegrees, 1e-8)
    }

    @Test fun treatsTheTwoEncodingsOfTheDateLineAsOnePoint() {
        val arc = mapLongitudeArc(listOf(-180.0, 180.0))
        assertEquals(-180.0, arc.center, 1e-8)
        assertEquals(0.0, arc.spanDegrees, 1e-8)
    }
}
