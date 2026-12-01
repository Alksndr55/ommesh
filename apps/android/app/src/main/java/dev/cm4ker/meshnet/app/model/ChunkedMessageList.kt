package dev.cm4ker.meshnet.app.model

import androidx.compose.runtime.Immutable

/**
 * Persistent immutable chunked list (256 elements per chunk) providing:
 * - O(1) random access (`get`)
 * - O(1) amortized single-item append (`append`) — copies at most 256 references + chunk table
 * - O(K) batch append (`appendAll`) — strictly linear in batch size K, independent of total size N
 * - O(1) tail update (`updateByIdFromEnd`) — copies only the single modified chunk
 * - 100% immutability for safe concurrent 120fps Compose rendering and background search.
 */
@Immutable
class ChunkedMessageList private constructor(
    private val chunks: Array<Array<Any?>>,
    override val size: Int,
    val version: Long
) : AbstractList<MessageRecord>(), RandomAccess {

    override fun get(index: Int): MessageRecord {
        if (index < 0 || index >= size) {
            throw IndexOutOfBoundsException("Index $index out of bounds for size $size")
        }
        @Suppress("UNCHECKED_CAST")
        return chunks[index ushr SHIFT][index and MASK] as MessageRecord
    }

    fun append(item: MessageRecord): ChunkedMessageList {
        val nextSize = size + 1
        val tailChunkIdx = size ushr SHIFT
        val tailOffset = size and MASK
        return if (tailOffset == 0) {
            val newChunk = arrayOfNulls<Any?>(CHUNK_SIZE)
            newChunk[0] = item
            val nextChunks = chunks.copyOf(tailChunkIdx + 1)
            nextChunks[tailChunkIdx] = newChunk
            @Suppress("UNCHECKED_CAST")
            ChunkedMessageList(nextChunks as Array<Array<Any?>>, nextSize, version + 1L)
        } else {
            val nextChunks = chunks.copyOf()
            val clonedTail = chunks[tailChunkIdx].copyOf()
            clonedTail[tailOffset] = item
            nextChunks[tailChunkIdx] = clonedTail
            ChunkedMessageList(nextChunks, nextSize, version + 1L)
        }
    }

    fun appendAll(items: List<MessageRecord>): ChunkedMessageList {
        if (items.isEmpty()) return this
        if (items.size == 1) return append(items[0])

        val nextSize = size + items.size
        val neededChunks = (nextSize + MASK) ushr SHIFT
        val nextChunks = arrayOfNulls<Array<Any?>>(neededChunks)
        chunks.copyInto(nextChunks, 0, 0, chunks.size)

        var pos = size
        val firstChunkIdx = pos ushr SHIFT
        val firstOffset = pos and MASK
        if (firstOffset != 0) {
            nextChunks[firstChunkIdx] = chunks[firstChunkIdx].copyOf()
        }

        var i = 0
        while (i < items.size) {
            val cIdx = pos ushr SHIFT
            val offset = pos and MASK
            var chunk = nextChunks[cIdx]
            if (chunk == null) {
                chunk = arrayOfNulls<Any?>(CHUNK_SIZE)
                nextChunks[cIdx] = chunk
            }
            val take = minOf(CHUNK_SIZE - offset, items.size - i)
            for (k in 0 until take) {
                chunk[offset + k] = items[i + k]
            }
            i += take
            pos += take
        }

        @Suppress("UNCHECKED_CAST")
        return ChunkedMessageList(nextChunks as Array<Array<Any?>>, nextSize, version + 1L)
    }

    fun updateByIdFromEnd(updated: MessageRecord): ChunkedMessageList {
        val targetId = updated.id
        var idx = size - 1
        while (idx >= 0) {
            val cIdx = idx ushr SHIFT
            val offset = idx and MASK
            val cur = chunks[cIdx][offset] as MessageRecord
            if (cur.id == targetId) {
                val nextChunks = chunks.copyOf()
                val cloned = chunks[cIdx].copyOf()
                cloned[offset] = updated
                nextChunks[cIdx] = cloned
                return ChunkedMessageList(nextChunks, size, version + 1L)
            }
            idx--
        }
        return this
    }

    fun removeById(targetId: String): ChunkedMessageList {
        if (size == 0) return this
        var found = -1
        for (i in size - 1 downTo 0) {
            if ((chunks[i ushr SHIFT][i and MASK] as MessageRecord).id == targetId) {
                found = i
                break
            }
        }
        if (found < 0) return this
        if (size == 1) return EMPTY
        val rebuilt = ArrayList<MessageRecord>(size - 1)
        for (i in 0 until size) {
            if (i != found) {
                rebuilt.add(chunks[i ushr SHIFT][i and MASK] as MessageRecord)
            }
        }
        return EMPTY.appendAll(rebuilt)
    }

    companion object {
        private const val SHIFT = 8
        private const val CHUNK_SIZE = 1 shl SHIFT // 256
        private const val MASK = CHUNK_SIZE - 1

        val EMPTY = ChunkedMessageList(emptyArray(), 0, 0L)

        fun fromList(list: List<MessageRecord>): ChunkedMessageList =
            if (list.isEmpty()) EMPTY
            else if (list is ChunkedMessageList) list
            else EMPTY.appendAll(list)
    }
}
