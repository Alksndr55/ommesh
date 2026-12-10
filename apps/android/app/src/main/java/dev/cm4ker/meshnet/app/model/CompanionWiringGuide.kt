package dev.cm4ker.meshnet.app.model

/**
 * Explicit release coverage of externally wired companion outputs.
 * Every new board/mode must be based on its verified revision/connector map, have a bundled
 * diagram and pass the live negotiation tests. Never fall back to another board's pins.
 */
internal enum class CompanionWiringGuide(val mcrsBoardId: Int, val approvedModes: Set<Int>) {
    HELTEC_T096(9, setOf(1, 2));

    fun availableModes(alerts: CompanionAlerts): List<Int> = approvedModes.sorted().filter { mode ->
        alerts.outputs and (1 shl mode) != 0
    }

    companion object {
        fun forLiveRadio(alerts: CompanionAlerts, info: McrsInfo?): CompanionWiringGuide? {
            if (info == null || info.role != 2 || info.version < 1 ||
                alerts.link == 0L || alerts.discovery != "supported" || alerts.profile == null
            ) return null
            val guide = entries.firstOrNull { it.mcrsBoardId == info.board } ?: return null
            val verified = when (guide) {
                HELTEC_T096 -> alerts.supportsTiny(info) && 2 in alerts.ledOptions
            }
            return guide.takeIf { verified && it.availableModes(alerts).isNotEmpty() }
        }
    }
}
