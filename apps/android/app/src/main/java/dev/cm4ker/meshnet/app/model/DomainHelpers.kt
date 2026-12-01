package dev.cm4ker.meshnet.app.model

import androidx.compose.runtime.Immutable
import dev.cm4ker.meshnet.core.domainBatteryPercent
import dev.cm4ker.meshnet.core.domainFilterAndSortNodesJson
import dev.cm4ker.meshnet.core.domainHistoryFileName
import dev.cm4ker.meshnet.core.domainLoraBandwidthsHz
import dev.cm4ker.meshnet.core.domainPresetLabel
import dev.cm4ker.meshnet.core.domainRadioPresetsJson
import org.json.JSONArray
import org.json.JSONObject
import java.util.TimeZone

@Immutable
data class DomainRadioPreset(
    val id: String,
    val nameEn: String,
    val nameRu: String,
    val frequencyKhz: Long,
    val bandwidthHz: Long,
    val spreadingFactor: Int,
    val codingRate: Int
)

data class NodeOrderResult(
    val contacts: List<ContactRecord>,
    val hiddenSilent: Int
)

/**
 * Thin Kotlin wrappers for canonical Rust domain catalogs & sorting (`meshcore-domain`).
 */
object DomainHelpers {
    val radioPresets: List<DomainRadioPreset> by lazy {
        val raw = domainRadioPresetsJson()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return@lazy emptyList()
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            DomainRadioPreset(
                id = o.optString("id"),
                nameEn = o.optString("nameEn"),
                nameRu = o.optString("nameRu"),
                frequencyKhz = o.optLong("frequencyKhz"),
                bandwidthHz = o.optLong("bandwidthHz"),
                spreadingFactor = o.optInt("spreadingFactor"),
                codingRate = o.optInt("codingRate")
            )
        }
    }

    val loraBandwidthsHz: List<Long> by lazy {
        domainLoraBandwidthsHz().map { it.toLong() }
    }

    fun presetLabel(
        frequencyKhz: Long,
        bandwidthHz: Long,
        spreadingFactor: Int,
        codingRate: Int,
        ru: Boolean = true
    ): String = domainPresetLabel(
        frequencyKhz = frequencyKhz.coerceIn(0L, UInt.MAX_VALUE.toLong()).toUInt(),
        bandwidthHz = bandwidthHz.coerceIn(0L, UInt.MAX_VALUE.toLong()).toUInt(),
        spreadingFactor = spreadingFactor.coerceIn(0, 255).toUByte(),
        codingRate = codingRate.coerceIn(0, 255).toUByte(),
        ru = ru
    )

    fun batteryPercent(chemistry: String, mv: Int): Int? =
        domainBatteryPercent(chemistry, mv.coerceIn(0, 65535).toUShort())?.toInt()

    fun historyFileName(radioName: String, nowMs: Long = System.currentTimeMillis()): String {
        val tzOffsetMin = -(TimeZone.getDefault().getOffset(nowMs) / 60_000)
        return domainHistoryFileName(radioName, nowMs, tzOffsetMin)
    }

    fun filterAndSortNodes(
        contacts: List<ContactRecord>,
        logins: Map<String, LoginRecord>,
        filter: String,
        sort: String,
        favouritesFirst: Boolean,
        query: String,
        silentDays: Int?,
        nowSecs: Long = System.currentTimeMillis() / 1000L,
        selfLat: Double? = null,
        selfLon: Double? = null
    ): NodeOrderResult {
        if (contacts.isEmpty()) return NodeOrderResult(emptyList(), 0)
        val arr = JSONArray()
        for (c in contacts) {
            val k = c.publicKey.lowercase()
            val loggedIn = logins[k]?.ok == true
            arr.put(
                JSONObject()
                    .put("publicKey", c.publicKey)
                    .put("name", c.name)
                    .put("kind", c.type.coerceIn(0, 255))
                    .put("flags", c.flags.coerceIn(0, 255))
                    .put("lastAdvert", c.lastAdvert.coerceIn(0L, UInt.MAX_VALUE.toLong()))
                    .put("lat", c.lat)
                    .put("lon", c.lon)
                    .put("outPathLen", c.outPathLen.coerceIn(0, 255))
                    .put("loggedIn", loggedIn)
            )
        }
        val raw = domainFilterAndSortNodesJson(
            itemsJson = arr.toString(),
            filter = filter,
            sort = sort,
            favouritesFirst = favouritesFirst,
            query = query,
            silentDays = silentDays?.coerceAtLeast(1)?.toUInt(),
            nowSecs = nowSecs.coerceIn(0L, UInt.MAX_VALUE.toLong()).toUInt(),
            selfLat = selfLat,
            selfLon = selfLon
        )
        val res = runCatching { JSONObject(raw) }.getOrNull()
            ?: return NodeOrderResult(contacts, 0)
        val idxArr = res.optJSONArray("indices") ?: return NodeOrderResult(emptyList(), res.optInt("hiddenSilent", 0))
        val ordered = ArrayList<ContactRecord>(idxArr.length())
        for (i in 0 until idxArr.length()) {
            val idx = idxArr.optInt(i, -1)
            if (idx in contacts.indices) ordered.add(contacts[idx])
        }
        return NodeOrderResult(ordered, res.optInt("hiddenSilent", 0))
    }
}
