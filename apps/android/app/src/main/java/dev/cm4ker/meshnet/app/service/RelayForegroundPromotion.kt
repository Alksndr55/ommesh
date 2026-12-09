package dev.cm4ker.meshnet.app.service

internal enum class RelayForegroundMode { RADIO, SURVEY, UNAVAILABLE }

internal fun promoteRelay(withLocation: Boolean, start: (Boolean) -> Unit): RelayForegroundMode {
    if (withLocation) {
        try {
            start(true)
            return RelayForegroundMode.SURVEY
        } catch (_: RuntimeException) {
            // Keep the radio service if Android refuses background location.
        }
    }
    return try {
        start(false)
        RelayForegroundMode.RADIO
    } catch (_: RuntimeException) {
        RelayForegroundMode.UNAVAILABLE
    }
}
