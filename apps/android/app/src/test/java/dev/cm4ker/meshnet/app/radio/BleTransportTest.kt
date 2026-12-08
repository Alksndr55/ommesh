package dev.cm4ker.meshnet.app.radio

import android.content.Context
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
