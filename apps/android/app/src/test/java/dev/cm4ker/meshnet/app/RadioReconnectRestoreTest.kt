package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.model.LinkReconnectState
import dev.cm4ker.meshnet.app.radio.*
import dev.cm4ker.meshnet.app.session.ReconnectPolicy
import dev.cm4ker.meshnet.app.session.StartupAutoConnectGate
import org.junit.Assert.*
import org.junit.Test

class RadioReconnectRestoreTest {
    @Test fun newControllerGetsNewStartupClaimButRotationDoesNot() {
        val existingController = StartupAutoConnectGate()
        assertTrue(existingController.claim())
        assertFalse(existingController.claim())
        assertTrue(StartupAutoConnectGate().claim())
    }

    @Test fun deniedConnectNeverSchedulesRetriesRegardlessOfLanguage() {
        val kind = radioConnectFailure(true, BleConnectPermissionException())
        assertEquals(RadioConnectFailure.BLUETOOTH_PERMISSION, kind)
        for (text in listOf("Bluetooth permission was not granted", "Нет разрешения на Bluetooth")) {
            val (state, wait) = ReconnectPolicy.nextDroppedState(LinkReconnectState(), text, 2L, kind)
            assertFalse(state.reconnecting)
            assertTrue(state.needsBluetoothPermission)
            assertFalse(state.needsPairing)
            assertNull(wait)
            assertFalse(ReconnectPolicy.shouldRetryInitialConnect(1, 3, kind))
        }
    }

    @Test fun tcpNamesAndBluetoothErrorTextCannotDemandPairing() {
        assertEquals(RadioConnectFailure.TRANSIENT, radioConnectFailure(false, NeedsPairingException("pin")))
        val kind = radioConnectFailure(true, TransportTimeoutException("Pine Radio timed out"))
        val (state, wait) = ReconnectPolicy.nextDroppedState(LinkReconnectState(), "PIN", 10L, kind)
        assertFalse(state.needsPairing)
        assertTrue(state.reconnecting)
        assertNotNull(wait)
    }

    @Test fun restoredPermissionOnlyResumesTheActiveBlockedBleTarget() {
        val blocked = LinkReconnectState(dropped = true, needsBluetoothPermission = true)
        assertFalse(ReconnectPolicy.mayResumePermissionBlockedLink(true, blocked, false))
        assertTrue(ReconnectPolicy.mayResumePermissionBlockedLink(true, blocked, true))
        assertFalse(ReconnectPolicy.mayResumePermissionBlockedLink(false, blocked, true))
        assertFalse(ReconnectPolicy.mayResumePermissionBlockedLink(true, LinkReconnectState(), true))
    }

    @Test fun savedKnownAddressNeedsRuntimeConnectStartingAt31Only() {
        assertFalse(needsConnectGrant(24)); assertFalse(needsConnectGrant(30))
        assertTrue(needsConnectGrant(31)); assertTrue(needsConnectGrant(36))
    }
}
