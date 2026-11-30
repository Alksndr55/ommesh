package dev.cm4ker.meshnet.app.routing

import dev.cm4ker.meshnet.app.model.ContactRecord
import org.json.JSONObject

/**
 * Thin Android View models for repeater ranking computed in Rust (`meshcore-domain` / `meshcore-session`).
 *
 * All passive link-book storage (SQLite `routing_link_books`), graph construction, and Dijkstra
 * detour search live in Rust.
 */
object LinkGraph {
    const val SELF = "self"

    data class RelayChoice(
        val key: String,
        val contact: ContactRecord?,
        val chance: Double,
        val nearEnd: Boolean,
        val placed: Boolean
    )

    data class RelayChoices(
        val near: List<RelayChoice>,
        val rest: List<RelayChoice>
    )

    fun parseRelayChoicesJson(raw: String, contacts: List<ContactRecord>): RelayChoices {
        val root = runCatching { JSONObject(raw) }.getOrNull()
            ?: return RelayChoices(emptyList(), emptyList())
        val byKey = contacts.associateBy { it.publicKey.lowercase() }

        fun parseList(field: String): List<RelayChoice> {
            val arr = root.optJSONArray(field) ?: return emptyList()
            val out = ArrayList<RelayChoice>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val key = o.optString("key")
                if (key.isEmpty()) continue
                val cKey = o.optString("contactKey").takeIf { it.isNotEmpty() && !o.isNull("contactKey") }
                out.add(
                    RelayChoice(
                        key = key,
                        contact = cKey?.let { byKey[it.lowercase()] },
                        chance = o.optDouble("chance", 0.0),
                        nearEnd = o.optBoolean("nearEnd", false),
                        placed = o.optBoolean("placed", false)
                    )
                )
            }
            return out
        }

        return RelayChoices(
            near = parseList("near"),
            rest = parseList("rest")
        )
    }
}
