package dev.cm4ker.meshnet.app.radio

import android.os.Handler
import android.os.Looper
import java.util.ArrayDeque

/**
 * Serializes Android BLE GATT handshakes (`connectGatt` -> `discoverServices` -> MTU -> CCCD)
 * across concurrent [BleTransport] instances.
 *
 * Many Android Bluetooth stacks fail with GATT status 133 when two peripherals run service
 * discovery simultaneously (e.g. during cold-start multi-radio auto-connect). Once a link
 * reaches ready or fails/closes, the next queued handshake starts after a short settle gap.
 */
class BleConnectQueue(
    private val settleDelayMs: Long = DEFAULT_SETTLE_DELAY_MS,
    private val schedule: (delayMs: Long, action: () -> Unit) -> Unit = defaultScheduler()
) {
    private class Ticket(val start: () -> Unit) {
        var cancelled: Boolean = false
    }

    private val lock = Any()
    private val waiting = ArrayDeque<Ticket>()
    private var active: Ticket? = null
    private var settling: Boolean = false

    /**
     * Enqueues [start] to run once no other BLE handshake is in progress.
     * Returns an idempotent release handle that MUST be invoked when the handshake
     * finishes (ready), fails, or is cancelled.
     */
    fun enqueue(start: () -> Unit): () -> Unit {
        val ticket = Ticket(start)
        var runNow = false
        synchronized(lock) {
            if (active == null && !settling) {
                active = ticket
                runNow = true
            } else {
                waiting.addLast(ticket)
            }
        }
        if (runNow) {
            schedule(0L) {
                if (!ticket.cancelled) ticket.start()
            }
        }
        return { release(ticket) }
    }

    private fun release(ticket: Ticket) {
        var startSettle = false
        synchronized(lock) {
            if (ticket.cancelled) return
            ticket.cancelled = true
            if (active === ticket) {
                active = null
                if (waiting.isNotEmpty()) {
                    settling = true
                    startSettle = true
                }
            } else {
                waiting.remove(ticket)
            }
        }
        if (startSettle) {
            schedule(settleDelayMs) { pumpAfterSettle() }
        }
    }

    private fun pumpAfterSettle() {
        val next: Ticket? = synchronized(lock) {
            settling = false
            if (active != null) return
            var candidate: Ticket? = null
            while (waiting.isNotEmpty()) {
                val polled = waiting.removeFirst()
                if (!polled.cancelled) {
                    candidate = polled
                    break
                }
            }
            active = candidate
            candidate
        }
        if (next != null && !next.cancelled) {
            next.start()
        }
    }

    companion object {
        const val DEFAULT_SETTLE_DELAY_MS = 350L

        val shared: BleConnectQueue by lazy { BleConnectQueue() }

        private fun defaultScheduler(): (Long, () -> Unit) -> Unit {
            val main = Handler(Looper.getMainLooper())
            return { delayMs, action ->
                if (delayMs <= 0L) main.post(action) else main.postDelayed(action, delayMs)
            }
        }
    }
}
