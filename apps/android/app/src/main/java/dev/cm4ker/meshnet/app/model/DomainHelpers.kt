package dev.cm4ker.meshnet.app.model

import androidx.compose.runtime.Immutable
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.core.domainBatteryPercent
import dev.cm4ker.meshnet.core.domainComputeTidyPlanJson
import dev.cm4ker.meshnet.core.domainContactHeardAtMs
import dev.cm4ker.meshnet.core.domainContactLastWordMs
import dev.cm4ker.meshnet.core.domainFilterAndSortNodesJson
import dev.cm4ker.meshnet.core.domainHistoryFileName
import dev.cm4ker.meshnet.core.domainIsMemoryTight
import dev.cm4ker.meshnet.core.domainLoraBandwidthsHz
import dev.cm4ker.meshnet.core.domainParsePastedKeyJson
import dev.cm4ker.meshnet.core.domainPresetLabel
import dev.cm4ker.meshnet.core.domainRadioPresetsJson
import dev.cm4ker.meshnet.core.domainRegionName
import dev.cm4ker.meshnet.core.domainShouldRunAutoTidy
import org.json.JSONArray
import org.json.JSONObject
import java.util.TimeZone

/**
 * Canonical 3-variant parsed key result mirroring Rust `meshcore_domain::text::PastedKey`
 * and Web `apps/web/src/lib/pastedKey.ts`.
 */
@Immutable
sealed class ParsedPastedKey {
    @Immutable
    data class Contact(
        val publicKey: String,
        val name: String? = null,
        val kind: Int? = null,
        val lat: Double? = null,
        val lon: Double? = null
    ) : ParsedPastedKey()

    @Immutable
    data class Channel(
        val name: String,
        val secretHex: String
    ) : ParsedPastedKey()

    @Immutable
    data class PrivateKey(
        val isPrivateKey: Boolean = true
    ) : ParsedPastedKey()

    val keyHex: String
        get() = when (this) {
            is Contact -> publicKey
            is Channel -> secretHex
            is PrivateKey -> ""
        }

    val isChannelSecret: Boolean
        get() = this is Channel
}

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

@Immutable
data class RegionSupport(
    val channel: Boolean,
    val radio: Boolean,
    val unscoped: Boolean,
    val strangers: Boolean
)

/**
 * Thin Kotlin wrappers for canonical Rust domain catalogs & sorting (`meshcore-domain`).
 */
object DomainHelpers {
    const val REGION_UNSCOPED = "*"

    fun regionName(text: String): String? = domainRegionName(text)

    /**
     * Exact port of `regionSupport` from `packages/meshcore/src/session.ts`:
     * per-channel scope (v8), default radio region (v11), unscoped override (v12),
     * anonymous requests to repeaters not in contacts (v13).
     */
    fun regionSupport(device: DeviceInfo?): RegionSupport {
        val code = device?.firmwareVerCode ?: 0
        return RegionSupport(
            channel = code >= 8,
            radio = code >= 11,
            unscoped = code >= 12,
            strangers = code >= 13
        )
    }

    /**
     * Exact localized port of `regionLabel` from `apps/web/src/components/RegionSheet.tsx`.
     */
    fun regionLabel(
        region: String?,
        radio: String?,
        channel: Boolean,
        lang: String = OmmeshI18n.currentLang
    ): String {
        if (region == REGION_UNSCOPED) return OmmeshI18n.t("radio.region.unscoped", lang = lang)
        if (!region.isNullOrBlank()) return region
        if (!channel) return OmmeshI18n.t("radio.region.none", lang = lang)
        return if (!radio.isNullOrBlank()) {
            OmmeshI18n.t("chats.channel.regionRadio", "name" to radio, lang = lang)
        } else {
            OmmeshI18n.t("radio.region.none", lang = lang)
        }
    }

    /**
     * Exact port of `regionLabel` from `apps/web/src/components/RegionSheet.tsx` (ru).
     */
    fun regionLabelRu(region: String?, radio: String?, channel: Boolean): String =
        regionLabel(region, radio, channel, lang = OmmeshI18n.LANG_RU)

    /**
     * Parses a pasted 64-hex contact public key, 32-hex channel secret, 128-hex private key,
     * or `meshcore://...` contact/channel/advert URI via canonical Rust `meshcore_domain::text::parse_pasted_key`.
     */
    fun parsePastedKey(raw: String): ParsedPastedKey? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        val rawJson = domainParsePastedKeyJson(t) ?: return null
        return parsePastedKeyJson(rawJson)
    }

    internal fun parsePastedKeyJson(rawJson: String): ParsedPastedKey? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        root.optJSONObject("contact")?.let { c ->
            val key = (c.optString("public_key", "").ifEmpty { c.optString("publicKey", "") })
                .trim()
                .lowercase()
            if (key.length == 64) {
                val name = if (c.isNull("name")) null else c.optString("name", "").trim().ifBlank { null }
                val kind = if (c.has("kind") && !c.isNull("kind")) c.optInt("kind") else null
                val lat = if (c.has("lat") && !c.isNull("lat")) c.optDouble("lat").takeIf { it.isFinite() } else null
                val lon = if (c.has("lon") && !c.isNull("lon")) c.optDouble("lon").takeIf { it.isFinite() } else null
                return ParsedPastedKey.Contact(
                    publicKey = key,
                    name = name,
                    kind = kind,
                    lat = lat,
                    lon = lon
                )
            }
        }
        root.optJSONObject("channel")?.let { ch ->
            val sec = (ch.optString("secret_hex", "").ifEmpty { ch.optString("secretHex", "") })
                .trim()
                .lowercase()
            if (sec.length == 32) {
                val name = if (ch.isNull("name")) "" else ch.optString("name", "").trim()
                return ParsedPastedKey.Channel(
                    name = name,
                    secretHex = sec
                )
            }
        }
        root.optJSONObject("privateKey")?.let { pk ->
            val flag = if (pk.has("isPrivateKey")) {
                pk.optBoolean("isPrivateKey", true)
            } else {
                pk.optBoolean("is_private_key", true)
            }
            if (flag) {
                return ParsedPastedKey.PrivateKey(isPrivateKey = true)
            }
        }
        return null
    }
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
        ru: Boolean = OmmeshI18n.isRu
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
        selfLon: Double? = null,
        yoursKeys: Set<String>? = null
    ): NodeOrderResult {
        if (contacts.isEmpty()) return NodeOrderResult(emptyList(), 0)
        val arr = JSONArray()
        for (c in contacts) {
            val k = c.publicKey.lowercase()
            val loggedIn = if (yoursKeys != null) k in yoursKeys else logins[k]?.ok == true
            val item = JSONObject()
                .put("publicKey", c.publicKey)
                .put("name", c.name)
                .put("kind", c.type.coerceIn(0, 255))
                .put("flags", c.flags.coerceIn(0, 255))
                .put("lastAdvert", c.lastAdvert.coerceIn(0L, UInt.MAX_VALUE.toLong()))
                .put("lastMod", c.lastMod.coerceIn(0L, UInt.MAX_VALUE.toLong()))
                .put("lat", if (c.lat.isFinite()) c.lat else 0.0)
                .put("lon", if (c.lon.isFinite()) c.lon else 0.0)
                .put("outPathLen", c.outPathLen.coerceIn(0, 255))
                .put("loggedIn", loggedIn)
            c.lastHeardAt?.let { item.put("lastHeardAt", it) }
            arr.put(item)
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

    /** Canonical Rust `heard_at` in ms (`meshcore_domain::tidy::contact_heard_at_ms`). */
    fun contactHeardAtMs(contact: ContactRecord): Long =
        domainContactHeardAtMs(
            lastAdvert = contact.lastAdvert.coerceIn(0L, UInt.MAX_VALUE.toLong()).toUInt(),
            lastMod = contact.lastMod.coerceIn(0L, UInt.MAX_VALUE.toLong()).toUInt(),
            lastHeardAtMs = contact.lastHeardAt
        )

    /** Canonical Rust `last_word` in ms (`meshcore_domain::tidy::contact_last_word_ms`). */
    fun contactLastWordMs(
        contact: ContactRecord,
        nowMs: Long = System.currentTimeMillis()
    ): Long =
        domainContactLastWordMs(
            lastAdvert = contact.lastAdvert.coerceIn(0L, UInt.MAX_VALUE.toLong()).toUInt(),
            lastMod = contact.lastMod.coerceIn(0L, UInt.MAX_VALUE.toLong()).toUInt(),
            lastHeardAtMs = contact.lastHeardAt,
            nowMs = nowMs
        )

    /** Delegates clean-up planning to Rust `meshcore_domain::tidy::compute_tidy_plan`. */
    fun computeTidyPlanJson(contactsJson: String, days: Int, nowMs: Long): String =
        domainComputeTidyPlanJson(
            contactsJson = contactsJson,
            days = days.coerceAtLeast(0).toUInt(),
            nowMs = nowMs
        )

    /** Delegates radio table fullness check to Rust `meshcore_domain::tidy::is_memory_tight`. */
    fun isMemoryTight(used: Int, max: Int, contactsFull: Boolean): Boolean =
        domainIsMemoryTight(
            used = used.coerceAtLeast(0).toUInt(),
            max = max.coerceAtLeast(0).toUInt(),
            contactsFull = contactsFull
        )

    /** Delegates auto-tidy schedule check to Rust `meshcore_domain::tidy::should_run_auto_tidy`. */
    fun shouldRunAutoTidy(
        days: Int?,
        lastRunAtMs: Long,
        force: Boolean,
        nowMs: Long
    ): Boolean =
        domainShouldRunAutoTidy(
            days = days?.takeIf { it > 0 }?.toUInt(),
            lastRunAtMs = lastRunAtMs,
            force = force,
            nowMs = nowMs
        )
}
