package dev.cm4ker.meshnet.app.ui.screens

import dev.cm4ker.meshnet.app.model.NeighbourRecord
import dev.cm4ker.meshnet.app.model.NodeNeighboursMeta
import kotlin.math.ceil

internal data class NeighbourPageSnapshot(
    val rows: List<NeighbourRecord>,
    val meta: NodeNeighboursMeta?
)

internal data class NeighbourSearchPaginationResult(
    val outcome: NodeAdminHelpers.NeighbourSearchOutcome,
    val atMs: Long
)

/**
 * Reads newest-first neighbour pages after `discover.neighbors`.
 *
 * A single 10-row page can hide additional fresh replies when more than 10
 * neighbours answer a search. Keep paginating while every newly fetched row
 * answered within the search window, stopping as soon as an older entry
 * appears or the full table is fetched.
 */
internal suspend fun fetchNeighbourSearchOutcome(
    prior: NeighbourPageSnapshot,
    calledAtMs: Long,
    reset: Boolean,
    request: suspend (offset: Int) -> NeighbourPageSnapshot?
): NeighbourSearchPaginationResult? {
    val priorRows = if (prior.meta != null) prior.rows else null
    val priorTotal = prior.meta?.total ?: 0
    var offset = 0
    var lastAt = prior.meta?.atMs ?: 0L
    val answered = mutableSetOf<String>()

    while (true) {
        val page = request(offset) ?: return null
        val meta = page.meta ?: return null
        if (meta.atMs <= lastAt || meta.order != 0 || meta.atMs < calledAtMs) return null
        if (offset == 0 && meta.total > 0 && page.rows.isEmpty()) return null
        lastAt = meta.atMs

        if (reset) {
            val outcome = NodeAdminHelpers.evaluateNeighbourSearch(
                reset = true,
                priorRows = priorRows,
                priorTotal = priorTotal,
                afterRows = page.rows,
                afterTotal = meta.total,
                elapsedSinceCallMs = meta.atMs - calledAtMs
            )
            return NeighbourSearchPaginationResult(outcome = outcome, atMs = lastAt)
        }

        val sinceSecs = ceil((meta.atMs - calledAtMs).coerceAtLeast(0L) / 1000.0).toLong() + 3L
        val added = if (offset <= page.rows.size) page.rows.drop(offset) else emptyList()
        val replies = added.filter { it.heardSecsAgo <= sinceSecs }
        answered.addAll(replies.map { it.prefixHex.lowercase() })

        // Stop when an older neighbour appears, the table is exhausted, or live updates
        // shrank the table so no further rows were appended at this offset.
        if (added.isEmpty() || added.size != replies.size || page.rows.size >= meta.total) {
            val priorKnown = priorRows?.map { it.prefixHex.lowercase() }?.toSet()
            val outside = if (priorKnown != null) answered - priorKnown else emptySet()
            val whole = priorRows != null && priorRows.size >= priorTotal
            val fresh = if (priorRows != null && (whole || outside.size <= meta.total - priorTotal)) {
                outside
            } else {
                null
            }
            return NeighbourSearchPaginationResult(
                outcome = NodeAdminHelpers.NeighbourSearchOutcome(
                    answered = answered,
                    fresh = fresh,
                    heard = answered.size,
                    gone = null
                ),
                atMs = lastAt
            )
        }
        offset = page.rows.size
    }
}
