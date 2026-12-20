package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.model.NeighbourRecord
import dev.cm4ker.meshnet.app.model.NodeNeighboursMeta
import dev.cm4ker.meshnet.app.ui.screens.NeighbourPageSnapshot
import dev.cm4ker.meshnet.app.ui.screens.fetchNeighbourSearchOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NeighbourSearchTest {
    private val now = 100_000L

    private fun page(
        ids: List<Int>,
        total: Int,
        recent: Int = 0,
        at: Long = now + 7_000L,
        order: Int = 0
    ) = NeighbourPageSnapshot(
        ids.mapIndexed { i, n -> NeighbourRecord(n.toString(), if (i < recent) 2L else 900L, 3.0) },
        NodeNeighboursMeta(total, order, at)
    )

    private val partial = page((1..10).toList(), 16, at = now - 1_000L)
    private val complete = page((1..16).toList(), 16, at = now - 1_000L)

    @Test
    fun rotatedPageWithUnseenRepliesDoesNotProveNewNeighbours() = runBlocking {
        // Replies 11..14 were outside the partial baseline (1..10) while total stayed 16,
        // so they could have been on an unfetched prior page -> fresh must stay null.
        val unseen = fetchNeighbourSearchOutcome(partial, now, false) {
            assertEquals(0, it)
            page((8..17).toList(), 16, 7)
        }!!
        assertEquals(7, unseen.outcome.heard)
        assertEquals((8..14).map { it.toString() }.toSet(), unseen.outcome.answered)
        assertNull(unseen.outcome.fresh)

        // When every reply (4..10) was already in the partial baseline (1..10),
        // zero new neighbours is provable even without fetching page 2 beforehand.
        val alreadySeen = fetchNeighbourSearchOutcome(partial, now, false) {
            assertEquals(0, it)
            page((4..13).toList(), 16, 7)
        }!!
        assertEquals(7, alreadySeen.outcome.heard)
        assertEquals((4..10).map { it.toString() }.toSet(), alreadySeen.outcome.answered)
        assertEquals(emptySet<String>(), alreadySeen.outcome.fresh)
    }

    @Test
    fun firstSearchAndOldRowsAreNotProofOfNewReplies() = runBlocking {
        val result = fetchNeighbourSearchOutcome(NeighbourPageSnapshot(emptyList(), null), now, false) {
            page((1..10).toList(), 16)
        }!!
        assertEquals(0, result.outcome.heard)
        assertEquals(emptySet<String>(), result.outcome.answered)
        assertNull(result.outcome.fresh)
    }

    @Test
    fun rejectExpiredMissingMismatchedOrEmptyFirstPage() = runBlocking {
        assertNull(fetchNeighbourSearchOutcome(partial, now, false) { partial })
        assertNull(fetchNeighbourSearchOutcome(partial, now, false) { null })
        assertNull(fetchNeighbourSearchOutcome(partial, now, false) { page(listOf(1), 1, order = 2) })
        assertNull(fetchNeighbourSearchOutcome(partial, now, false) { page(emptyList(), 10) })
    }

    @Test
    fun countsAcrossAllFivePagesWithoutRepeatingDiscovery() = runBlocking {
        val offsets = mutableListOf<Int>()
        val result = fetchNeighbourSearchOutcome(complete, now, false) { offset ->
            offsets += offset
            page((1..offset + 10).toList(), 50, 50, now + 7_000L + offset)
        }!!
        assertEquals(listOf(0, 10, 20, 30, 40), offsets)
        assertEquals(50, result.outcome.heard)
        assertEquals((1..50).map { it.toString() }.toSet(), result.outcome.answered)
        assertEquals((17..50).map { it.toString() }.toSet(), result.outcome.fresh)
    }

    @Test
    fun stopsPaginatingAsSoonAsOlderNeighbourAppears() = runBlocking {
        val offsets = mutableListOf<Int>()
        val result = fetchNeighbourSearchOutcome(complete, now, false) { offset ->
            offsets += offset
            when (offset) {
                0 -> page((1..10).toList(), 30, recent = 10, at = now + 7_000L)
                10 -> page((1..20).toList(), 30, recent = 15, at = now + 9_000L)
                else -> error("unexpected offset $offset")
            }
        }!!
        assertEquals(listOf(0, 10), offsets)
        assertEquals(15, result.outcome.heard)
        assertEquals((1..15).map { it.toString() }.toSet(), result.outcome.answered)
        assertEquals(emptySet<String>(), result.outcome.fresh)
    }

    @Test
    fun resetUsesTotalAndPreservesFreshAndGoneSemantics() = runBlocking {
        val short = fetchNeighbourSearchOutcome(complete, now, true) { page((1..10).toList(), 16) }!!
        assertEquals(16, short.outcome.heard)
        assertEquals((1..10).map { it.toString() }.toSet(), short.outcome.answered)
        assertNull(short.outcome.gone)

        val whole = fetchNeighbourSearchOutcome(complete, now, true) { page((1..7).toList(), 7) }!!
        assertEquals(7, whole.outcome.heard)
        assertEquals(9, whole.outcome.gone)
    }

    @Test
    fun knownEmptyTableDiffersFromNoResponse() = runBlocking {
        val result = fetchNeighbourSearchOutcome(complete, now, false) { page(emptyList(), 0) }!!
        assertEquals(0, result.outcome.heard)
        assertEquals(emptySet<String>(), result.outcome.fresh)
    }

    @Test
    fun secondPageLostDoesNotCountTenAsComplete() = runBlocking {
        val result = fetchNeighbourSearchOutcome(complete, now, false) { offset ->
            if (offset == 0) page((1..10).toList(), 16, 10) else null
        }
        assertNull(result)
    }
}
