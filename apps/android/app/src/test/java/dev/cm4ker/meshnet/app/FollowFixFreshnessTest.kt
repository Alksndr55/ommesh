package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.location.isFollowFixFresh
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowFixFreshnessTest {
    @Test fun onlyRecentReportedPositionsAreEligible() {
        val now = 3_600_000L
        assertTrue(isFollowFixFresh(now - 15_000L, now, 30_000L))
        assertTrue(isFollowFixFresh(now - 30_000L, now, 30_000L))
        assertFalse(isFollowFixFresh(now - 30_001L, now, 30_000L))
        assertFalse(isFollowFixFresh(now + 1L, now, 30_000L))
        assertFalse(isFollowFixFresh(0L, now, 30_000L))
    }
}
