package dev.cm4ker.meshnet.app.radio

import dev.cm4ker.meshnet.core.Effect
import org.junit.Assert.*
import org.junit.Test

class RelayWriteReceiptsTest {
    @Test fun physicalCompletionIsDeferredAndExactlyOnceWhileVirtualIsImmediate() {
        val result = mutableListOf<Triple<Long, Boolean, String?>>()
        val receipts = RelayWriteReceipts { id, ok, why -> result.add(Triple(id, ok, why)) }
        val callbacks = mutableListOf<(Boolean, String?) -> Unit>()
        receipts.register(1); receipts.register(2)
        receipts.dispatch(listOf(Effect.ToRadio(byteArrayOf(4)), Effect.Written(1), Effect.Written(2)),
            { _, done -> callbacks.add(done) }, { error("unexpected") })
        assertEquals(listOf(Triple(2L, true, null)), result)
        callbacks.single()(false, "GATT refused")
        callbacks.single()(true, null)
        assertEquals(Triple(1L, false, "GATT refused"), result.last())
        assertEquals(2, result.size)
    }

    @Test fun lateCompletionAfterDisconnectDoesNotSettleAReusedId() {
        val result = mutableListOf<Boolean>()
        val receipts = RelayWriteReceipts { _, ok, _ -> result.add(ok) }
        val ops = listOf(Effect.ToRadio(byteArrayOf(4)), Effect.Written(7))
        val callbacks = mutableListOf<(Boolean, String?) -> Unit>()
        receipts.register(7)
        receipts.dispatch(ops, { _, done -> callbacks.add(done) }, {})
        receipts.failAll("old link closed")
        receipts.register(7)
        receipts.dispatch(ops, { _, done -> callbacks.add(done) }, {})
        callbacks.first()(true, null)
        assertEquals(listOf(false), result)
        callbacks.last()(true, null)
        assertEquals(listOf(false, true), result)
    }

    @Test fun autonomousRadioWritesDoNotCompletePendingLocalRequests() {
        var completed = false
        val receipts = RelayWriteReceipts { _, _, _ -> completed = true }
        receipts.register(4)
        receipts.dispatch(listOf(Effect.ToRadio(byteArrayOf(4))), { _, done -> done(true, null) }, {})
        assertFalse(completed)
        receipts.dispatch(listOf(Effect.Written(4)), { _, _ -> error("no physical operation") }, {})
        assertTrue(completed)
    }
}
