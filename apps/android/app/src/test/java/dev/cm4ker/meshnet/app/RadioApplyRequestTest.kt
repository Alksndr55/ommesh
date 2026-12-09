package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.ui.screens.ModemParams
import dev.cm4ker.meshnet.app.ui.screens.RadioApplyRequest
import dev.cm4ker.meshnet.app.ui.screens.RadioReadback
import org.junit.Assert.assertEquals
import org.junit.Test

class RadioApplyRequestTest {
    private val request = RadioApplyRequest(ModemParams(869525, 250000, 10, 5), 14, true, 1, 2, 3)
    private fun report(selfReads: Long, deviceReads: Long, repeat: String = "true") =
        SessionSnapshot.fromMetaJson(
            """{"status":"ready","radioSelfReads":$selfReads,"radioDeviceReads":$deviceReads,
            "selfInfo":{"frequencyKhz":869525,"bandwidthHz":250000,"spreadingFactor":10,"codingRate":5,"txPower":14},
            "deviceInfo":{"repeatEnabled":$repeat,"pathHashMode":1}}"""
        )

    @Test fun requiresFreshReadbacksForAllRequestedFields() {
        assertEquals(RadioReadback.UNVERIFIED, request.outcome(report(2, 3)))
        assertEquals(RadioReadback.UNVERIFIED, request.outcome(report(3, 3)))
        assertEquals(RadioReadback.UNVERIFIED, request.outcome(report(2, 4)))
        assertEquals(RadioReadback.MATCH, request.outcome(report(3, 4)))
        assertEquals(RadioReadback.UNVERIFIED, request.outcome(report(3, 4).copy(status = SessionStatus.DISCONNECTED)))
    }

    @Test fun ignoredAndUnsupportedValuesAreNotSuccess() {
        assertEquals(RadioReadback.DIFFERENT, request.outcome(report(3, 4, "false")))
        assertEquals(RadioReadback.UNVERIFIED, request.outcome(report(3, 4, "null")))
        val powerOnly = request.copy(modem = null, repeat = null, hash = null)
        assertEquals(RadioReadback.MATCH, powerOnly.outcome(report(3, 3, "null")))
        assertEquals(RadioReadback.DIFFERENT, powerOnly.copy(tx = 16).outcome(report(3, 3)))
    }
}
