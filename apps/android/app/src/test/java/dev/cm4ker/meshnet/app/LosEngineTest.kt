package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.location.ElevationProfile
import dev.cm4ker.meshnet.app.location.LinkRadio
import dev.cm4ker.meshnet.app.location.LosEngine
import dev.cm4ker.meshnet.app.location.LosVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LosEngineTest {

    private val radio = LinkRadio(
        frequencyKhz = 869_525.0,
        bandwidthHz = 250_000.0,
        spreadingFactor = 11,
        codingRate = 5,
        txPowerDbm = 22.0
    )

    @Test
    fun flatElevatedPathIsClear() {
        val elevs = DoubleArray(65) { 100.0 }
        val res = LosEngine.compute(ElevationProfile(5_000.0, elevs), heightA = 25.0, heightB = 25.0, radio = radio)
        assertEquals(LosVerdict.CLEAR, res.verdict)
        assertEquals(0.0, res.terrainDb, 0.01)
        assertTrue(res.marginDb > 10.0)
    }

    @Test
    fun tallHillInMiddleBlocksLineOfSight() {
        val elevs = DoubleArray(65) { i -> if (i in 28..36) 190.0 else 100.0 }
        val res = LosEngine.compute(ElevationProfile(5_000.0, elevs), heightA = 5.0, heightB = 5.0, radio = radio)
        assertEquals(LosVerdict.BLOCKED, res.verdict)
        assertTrue(res.worst.clearanceM < -50.0)
        assertTrue(res.terrainDb > 10.0)
    }
}
