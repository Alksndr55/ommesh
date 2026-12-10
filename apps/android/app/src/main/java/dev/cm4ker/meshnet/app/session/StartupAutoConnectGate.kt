package dev.cm4ker.meshnet.app.session

import java.util.concurrent.atomic.AtomicBoolean

/** One claim per running controller, not per saved activity/UI bundle. */
internal class StartupAutoConnectGate {
    private val attempted = AtomicBoolean(false)
    fun claim(): Boolean = attempted.compareAndSet(false, true)
}
