package dev.cm4ker.meshnet.app.text

/**
 * Rust advances a single position in packet order. A hidden continuation belongs to the
 * prefix ending at the preceding row, even when it belongs to an earlier bubble. Jumping
 * straight to a group's last part could otherwise mark an interleaved row as read.
 */
internal fun multipartReadThrough(ids: Sequence<String>, anchorOf: Map<String, String>): Map<String, String> {
    if (anchorOf.isEmpty()) return emptyMap()
    val through = mutableMapOf<String, String>()
    var row: String? = null
    for (id in ids) {
        val anchor = anchorOf[id]
        if (anchor == null || anchor == id) row = id
        else if (row != null) through[row] = id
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
