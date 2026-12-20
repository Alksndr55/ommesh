package dev.cm4ker.meshnet.app.text

import dev.cm4ker.meshnet.app.model.MessageDirection
import dev.cm4ker.meshnet.app.model.MessageRecord

private const val UNREAD_MULTIPART_MERGE_WINDOW_MS = 10 * 60 * 1000L
private const val UNREAD_MULTIPART_MAX_LOOKBACK = 256

/**
 * Rust advances a single position in packet order. A hidden continuation belongs to the
 * prefix ending at the preceding row, even when it belongs to an earlier bubble. Jumping
 * straight to a group's last part could otherwise mark an interleaved incoming row as read.
 *
 * Outgoing rows do not affect Rust's unread count, so a hidden continuation after an
 * outgoing row advances both the preceding incoming row (for mid-scroll viewport checks
 * that skip outgoing bubbles) and the outgoing row itself (when it sits at the bottom).
 */
internal fun multipartReadThrough(
    messages: List<MessageRecord>,
    anchorOf: Map<String, String>
): Map<String, String> {
    if (anchorOf.isEmpty()) return emptyMap()
    val through = mutableMapOf<String, String>()
    var lastInRow: String? = null
    var lastAnyRow: String? = null
    for (m in messages) {
        val id = m.id
        val anchor = anchorOf[id]
        if (anchor == null || anchor == id) {
            if (m.direction == MessageDirection.IN) lastInRow = id
            lastAnyRow = id
        } else {
            if (lastInRow != null) through[lastInRow] = id
            if (lastAnyRow != null && lastAnyRow != lastInRow) through[lastAnyRow] = id
        }
    }
    return through
}

/** Select the unread packets first, then count their distinct bubbles in display order. */
internal fun unreadBubbles(incoming: List<String>, count: Int, anchorOf: Map<String, String>): List<String> {
    if (count <= 0) return emptyList()
    val tail = incoming.takeLast(count)
    if (anchorOf.isEmpty()) return tail
    val pending = tail.mapTo(hashSetOf()) { anchorOf[it] ?: it }
    return incoming.filter { it in pending }
}

/**
 * Projects a conversation's raw unread packet count onto distinct visible bubbles without
 * folding the entire history. Unloaded packets (when [rawUnreadCount] exceeds loaded incoming
 * messages) stay counted 1:1.
 */
internal fun countUnreadBubbles(
    messages: List<MessageRecord>,
    rawUnreadCount: Int
): Int {
    if (rawUnreadCount <= 1 || messages.isEmpty()) return rawUnreadCount.coerceAtLeast(0)

    var inCount = 0
    var firstUnreadIdx = -1
    var minUnreadReceivedAt = Long.MAX_VALUE
    var mayHaveMultipart = false
    for (i in messages.lastIndex downTo 0) {
        val m = messages[i]
        if (m.direction != MessageDirection.IN) continue
        inCount++
        firstUnreadIdx = i
        if (m.receivedAt < minUnreadReceivedAt) minUnreadReceivedAt = m.receivedAt
        if (!mayHaveMultipart && '/' in m.text) mayHaveMultipart = true
        if (inCount == rawUnreadCount) break
    }
    if (inCount <= 1 || !mayHaveMultipart) return rawUnreadCount

    val cutoffMs = minUnreadReceivedAt - UNREAD_MULTIPART_MERGE_WINDOW_MS
    var windowStart = firstUnreadIdx
    var lookedBack = 0
    while (windowStart > 0 && lookedBack < UNREAD_MULTIPART_MAX_LOOKBACK) {
        val prev = messages[windowStart - 1]
        if (prev.receivedAt in 1L until cutoffMs) break
        windowStart--
        lookedBack++
    }

    val folded = MultipartAssembler.foldMessages(
        messages.subList(windowStart, messages.size),
        nowMs = 0L
    )
    if (folded.anchorOf.isEmpty()) return rawUnreadCount

    val pending = HashSet<String>(inCount)
    for (i in firstUnreadIdx until messages.size) {
        val m = messages[i]
        if (m.direction == MessageDirection.IN) {
            pending.add(folded.anchorOf[m.id] ?: m.id)
        }
    }
    val reduced = (inCount - pending.size).coerceAtLeast(0)
    return (rawUnreadCount - reduced).coerceAtLeast(1)
}
