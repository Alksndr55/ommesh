package dev.cm4ker.meshnet.app.radio

import android.content.Context
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BleTransportTest {

    @Test
    fun bluetoothReceiverUsesExportedFlagOnApi33Plus() {
        assertNull(BleScanner.bluetoothReceiverFlags(Build.VERSION_CODES.S_V2))
        assertEquals(
            Context.RECEIVER_EXPORTED,
            BleScanner.bluetoothReceiverFlags(Build.VERSION_CODES.TIRAMISU)
        )
        assertEquals(
            Context.RECEIVER_EXPORTED,
            BleScanner.bluetoothReceiverFlags(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        )
    }

    @Test
    fun bondPollIntervalIsShorterThanPairTimeout() {
        assertEquals(1_000L, BleTransport.BOND_POLL_MS)
        assertEquals(40_000L, BleTransport.PAIR_TIMEOUT_MS)
    }

    @Test
    fun priorityTrackerRequestsHighOnceAndDoesNotChurnWhileHigh() {
        val tracker = BlePriorityTracker()
        assertFalse(tracker.isHigh)

        // First active request boosts to HIGH.
        assertTrue(tracker.onActivity(boostIfIdle = true))
        tracker.markHighApplied()
        assertTrue(tracker.isHigh)

        // Subsequent TX/RX while already HIGH must NOT re-request HIGH.
        assertFalse(tracker.onActivity(boostIfIdle = true))
        assertFalse(tracker.onActivity(boostIfIdle = false))
        assertTrue(tracker.isHigh)

        // Explicit post-bonding re-assert is allowed once when requested.
        assertTrue(tracker.onActivity(boostIfIdle = true, forceReassert = true))
        tracker.markHighApplied()
        assertFalse(tracker.onActivity(boostIfIdle = true))

        // Idle timeout drops to BALANCED once.
        assertTrue(tracker.onIdleTimeout())
        assertFalse(tracker.isHigh)
        assertFalse(tracker.onIdleTimeout())
    }

    @Test
    fun priorityTrackerIgnoresPassiveRxWhileIdleAndRetriesFailedBoost() {
        val tracker = BlePriorityTracker()

        // Passive incoming notification while idle keeps BALANCED (no LL_CONNECTION_UPDATE_IND churn).
        assertFalse(tracker.onActivity(boostIfIdle = false))
        assertFalse(tracker.isHigh)

        // If requestConnectionPriority(HIGH) fails (markHighApplied not called), next TX may retry.
        assertTrue(tracker.onActivity(boostIfIdle = true))
        assertFalse(tracker.isHigh)
        assertTrue(tracker.onActivity(boostIfIdle = true))
        tracker.markHighApplied()
        assertTrue(tracker.isHigh)

        // Reset on disconnect returns cleanly to idle state.
        tracker.reset()
        assertFalse(tracker.isHigh)
        assertTrue(tracker.onActivity(boostIfIdle = true))
    }
}
