package dev.cm4ker.meshnet.app.text

import androidx.compose.runtime.Immutable
import dev.cm4ker.meshnet.app.model.MessageDirection
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.model.ReactionRecord
import dev.cm4ker.meshnet.core.domainMultipartAssembleJson
import org.json.JSONArray
import org.json.JSONObject

/**
 * Multi-part incoming message reassembly (#128), backed 1-to-1 by Rust `meshcore-domain::multipart`
 * via UniFFI so Android Native and Web/Desktop share identical grouping, ordering, gaps, and timeouts.
 */
object MultipartAssembler {
    const val DEFAULT_TIMEOUT_MS: Long = 45_000L

    fun foldMessages(
        messages: List<MessageRecord>,
        nowMs: Long,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): FoldedMultipart {
        if (messages.isEmpty()) {
            return FoldedMultipart(
                messages = emptyList(),
                byAnchor = emptyMap(),
                anchorOf = emptyMap(),
                partRecords = emptyMap(),
                hasAssembling = false
            )
        }

        val arr = JSONArray()
        for (m in messages) {
            val o = JSONObject()
            o.put("id", m.id)
            o.put("direction", if (m.direction == MessageDirection.IN) "in" else "out")
            if (m.senderName != null) o.put("sender", m.senderName) else o.put("sender", JSONObject.NULL)
            o.put("text", m.text)
            o.put("timestampSec", m.timestamp)
            o.put("receivedAtMs", m.receivedAt)
            arr.put(o)
        }

        val raw = domainMultipartAssembleJson(arr.toString(), nowMs, timeoutMs)
        val parsed = JSONArray(raw)
        if (parsed.length() == 0) {
            return FoldedMultipart(
                messages = messages,
                byAnchor = emptyMap(),
                anchorOf = emptyMap(),
                partRecords = emptyMap(),
                hasAssembling = false
            )
        }

        val byAnchor = HashMap<String, AssembledGroup>(parsed.length())
        val anchorOf = HashMap<String, String>(parsed.length() * 3)
        val hidden = HashSet<String>(parsed.length() * 3)
        var hasAssembling = false

        for (i in 0 until parsed.length()) {
            val o = parsed.getJSONObject(i)
            val anchorId = o.getString("anchorId")
            val hiddenArr = o.getJSONArray("hiddenIds")
            val hiddenIds = ArrayList<String>(hiddenArr.length())
            for (j in 0 until hiddenArr.length()) {
                val hid = hiddenArr.getString(j)
                hiddenIds.add(hid)
                hidden.add(hid)
                anchorOf[hid] = anchorId
            }
            anchorOf[anchorId] = anchorId

            val presentArr = o.getJSONArray("present")
            val present = ArrayList<Boolean>(presentArr.length())
            for (j in 0 until presentArr.length()) present.add(presentArr.getBoolean(j))

            val piecesArr = o.getJSONArray("pieces")
            val pieces = ArrayList<MultipartBodyPiece>(piecesArr.length())
            for (j in 0 until piecesArr.length()) {
                val po = piecesArr.getJSONObject(j)
                if (po.optString("kind") == "gap") {
                    pieces.add(MultipartBodyPiece.Gap(po.getInt("from"), po.getInt("to")))
                } else {
                    pieces.add(MultipartBodyPiece.Text(po.optString("text", "")))
                }
            }

            val partsArr = o.getJSONArray("parts")
            val parts = ArrayList<AssembledPart>(partsArr.length())
            for (j in 0 until partsArr.length()) {
                val po = partsArr.getJSONObject(j)
                parts.add(
                    AssembledPart(
                        index = po.getInt("index"),
                        messageId = po.getString("messageId"),
                        text = po.optString("text", ""),
                        receivedAtMs = po.getLong("receivedAtMs"),
                        arrivalOrder = po.getInt("arrivalOrder")
                    )
                )
            }

            val status = when (o.optString("status")) {
                "complete" -> MultipartAssemblyStatus.COMPLETE
                "assembling" -> MultipartAssemblyStatus.ASSEMBLING
                else -> MultipartAssemblyStatus.INCOMPLETE
            }
            if (status == MultipartAssemblyStatus.ASSEMBLING) hasAssembling = true

            val groupId = if (o.has("groupId") && !o.isNull("groupId")) o.getInt("groupId") else null
            byAnchor[anchorId] = AssembledGroup(
                anchorId = anchorId,
                hiddenIds = hiddenIds,
                total = o.getInt("total"),
                received = o.getInt("received"),
                groupId = groupId,
                status = status,
                remainingMs = o.optLong("remainingMs", 0L),
                present = present,
                pieces = pieces,
                joinedText = o.optString("joinedText", ""),
                parts = parts,
                firstReceivedAtMs = o.optLong("firstReceivedAtMs", 0L),
                lastReceivedAtMs = o.optLong("lastReceivedAtMs", 0L)
            )
        }

        val recordById = HashMap<String, MessageRecord>(messages.size)
        for (m in messages) recordById[m.id] = m

        val partRecords = HashMap<String, List<MessageRecord>>(byAnchor.size)
        val out = ArrayList<MessageRecord>(messages.size - hidden.size)

        for (m in messages) {
            if (m.id in hidden) continue
            val g = byAnchor[m.id]
            if (g == null) {
                out.add(m)
                continue
            }
            val members = ArrayList<MessageRecord>(g.parts.size)
            for (p in g.parts) {
                recordById[p.messageId]?.let { members.add(it) }
            }
            partRecords[g.anchorId] = members

            val mergedReactions = if (members.size > 1) {
                val list = ArrayList<ReactionRecord>()
                val seen = HashSet<String>()
                for (rec in members) {
                    for (r in rec.reactions) {
                        val key = "${r.emoji}\u0000${r.by}"
                        if (seen.add(key)) list.add(r)
                    }
                }
                if (list.isNotEmpty()) list else m.reactions
            } else {
                m.reactions
            }

            out.add(m.copy(text = g.joinedText, reactions = mergedReactions))
        }

        return FoldedMultipart(
            messages = out,
            byAnchor = byAnchor,
            anchorOf = anchorOf,
            partRecords = partRecords,
            readThrough = multipartReadThrough(messages.asSequence().map { it.id }, anchorOf),
            hasAssembling = hasAssembling
        )
    }
}

enum class MultipartAssemblyStatus {
    ASSEMBLING,
    INCOMPLETE,
    COMPLETE
}

@Immutable
data class AssembledPart(
    val index: Int,
    val messageId: String,
    val text: String,
    val receivedAtMs: Long,
    val arrivalOrder: Int
)

@Immutable
sealed interface MultipartBodyPiece {
    @Immutable
    data class Text(val text: String) : MultipartBodyPiece

    @Immutable
    data class Gap(val from: Int, val to: Int) : MultipartBodyPiece
}

@Immutable
data class AssembledGroup(
    val anchorId: String,
    val hiddenIds: List<String>,
    val total: Int,
    val received: Int,
    val groupId: Int?,
    val status: MultipartAssemblyStatus,
    val remainingMs: Long,
    val present: List<Boolean>,
    val pieces: List<MultipartBodyPiece>,
    val joinedText: String,
    val parts: List<AssembledPart>,
    val firstReceivedAtMs: Long,
    val lastReceivedAtMs: Long
)

@Immutable
data class FoldedMultipart(
    val messages: List<MessageRecord>,
    val byAnchor: Map<String, AssembledGroup>,
    val anchorOf: Map<String, String>,
    val partRecords: Map<String, List<MessageRecord>>,
    val hasAssembling: Boolean,
    val readThrough: Map<String, String> = emptyMap()
)
