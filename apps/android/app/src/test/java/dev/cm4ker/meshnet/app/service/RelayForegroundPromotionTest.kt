package dev.cm4ker.meshnet.app.service

import org.junit.Assert.assertEquals
import org.junit.Test

class RelayForegroundPromotionTest {
    @Test fun tcpDoesNotAskForLocation() {
        val calls = mutableListOf<Boolean>()
        assertEquals(RelayForegroundMode.RADIO, promoteRelay(false) { calls.add(it) })
        assertEquals(listOf(false), calls)
    }

    @Test fun rejectedStartDoesNotReportAnActiveRadioService() {
        assertEquals(RelayForegroundMode.UNAVAILABLE, promoteRelay(false) { throw SecurityException() })
    }

    @Test fun rejectedLocationDowngradesWithoutClaimingSurveyCoverage() {
        val calls = mutableListOf<Boolean>()
        assertEquals(RelayForegroundMode.RADIO, promoteRelay(true) {
            calls.add(it)
            if (it) throw SecurityException()
        })
        assertEquals(listOf(true, false), calls)
    }

    @Test fun surveyPromotesOnlyOnceWhenAllowed() {
        val calls = mutableListOf<Boolean>()
        assertEquals(RelayForegroundMode.SURVEY, promoteRelay(true) { calls.add(it) })
        assertEquals(listOf(true), calls)
    }
}
