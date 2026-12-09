package dev.cm4ker.meshnet.app.service

/** null is allowed only for a local Direct Share target. An old notification has no proven source. */
data class RadioChatRequest(val seq: Int, val conversation: String, val notificationRadio: String?) {
    enum class Route { OPEN, WAIT, WRONG_RADIO }
    fun route(activeRadio: String): Route = when {
        notificationRadio == null -> Route.OPEN
        notificationRadio.isBlank() -> Route.WRONG_RADIO
        activeRadio.isBlank() -> Route.WAIT
        notificationRadio.equals(activeRadio, ignoreCase = true) -> Route.OPEN
        else -> Route.WRONG_RADIO
    }
}
