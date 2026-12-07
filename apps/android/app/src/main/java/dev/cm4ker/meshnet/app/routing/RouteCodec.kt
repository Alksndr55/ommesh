package dev.cm4ker.meshnet.app.routing

import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.RoutingConfigRecord
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.ui.components.pluralRu
import dev.cm4ker.meshnet.core.domainDecodeRouteJson
import dev.cm4ker.meshnet.core.domainEncodeRouteJson
import dev.cm4ker.meshnet.core.domainTraceLegsJson
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** Quality bucket matching `apps/web/src/lib/los.ts#quality`. */
enum class SignalQuality {
    GOOD,
    FAIR,
    WEAK
}

fun snrQuality(snr: Double): SignalQuality = when {
    snr >= 0.0 -> SignalQuality.GOOD
    snr >= -5.0 -> SignalQuality.FAIR
    else -> SignalQuality.WEAK
}

fun qualityWordRu(q: SignalQuality): String = when (q) {
    SignalQuality.GOOD -> OmmeshI18n.t("tools.quality.good")
    SignalQuality.FAIR -> OmmeshI18n.t("tools.quality.fair")
    SignalQuality.WEAK -> OmmeshI18n.t("tools.quality.weak")
}

fun formatSnrRu(snr: Double): String {
    val rounded = (snr * 4.0).roundToInt() / 4.0
    val absVal = kotlin.math.abs(rounded)
    val body = if (absVal == absVal.toLong().toDouble()) {
        absVal.toLong().toString()
    } else {
        String.format(Locale.US, "%.1f", absVal).trimEnd('0').trimEnd('.')
    }
    return when {
        rounded > 0 -> "+$body"
        rounded < 0 -> "−$body"
        else -> "0"
    }
}

/** One measured leg along a trace: SNR going out and SNR coming back (null if asymmetric). */
data class MeasuredLeg(
    val outSnr: Double,
    val backSnr: Double?
) {
    val worseSnr: Double get() = if (backSnr == null) outSnr else minOf(outSnr, backSnr)
}

/** Route display modes matching `RouteSheet.tsx`. */
enum class RouteMode {
    AUTO,
    DIRECT,
    OWN,
    FLOOD
}

/** Four ways to ping a node matching `pingWays.ts`. */
enum class PingWay {
    ROUTE,
    DIRECT,
    FLOOD,
    MESSAGE
}

data class WayChoice(
    val way: PingWay,
    val label: String,
    val hint: String,
    val disabled: Boolean
)

enum class RouteSubtitleTone {
    NORMAL,
    PINNED,
    SOON
}

data class RouteSubtitle(
    val text: String,
    val tone: RouteSubtitleTone
)

/** Offered time limits for learned route expiration in minutes (`null` = never). */
val ROUTE_LIMIT_OPTIONS: List<Int?> = listOf(null, 5, 15, 30, 60)

fun limitLabelRu(minutes: Int?): String = when (minutes) {
    null -> OmmeshI18n.t("tools.limit.never")
    60 -> OmmeshI18n.t("tools.limit.hour")
    else -> OmmeshI18n.t("common.minutes", count = minutes)
}

fun isConversationType(type: Int): Boolean = type == 1 || type == 3

/** Hop count of a contact's stored route, or `null` when unknown (`0xFF`). */
fun contactHops(outPathLen: Int): Int? =
    if (outPathLen == 0xFF || outPathLen < 0) null else (outPathLen and 0x3F)

/** Hash size in bytes of a contact's stored route, falling back to radio's `pathHashMode`. */
fun contactHashBytes(outPathLen: Int, defaultPathHashMode: Int? = null): Int =
    if (outPathLen != 0xFF && outPathLen >= 0) {
        (((outPathLen ushr 6) and 0x03) + 1).coerceIn(1, 4)
    } else {
        ((defaultPathHashMode ?: 0) + 1).coerceIn(1, 3)
    }

/**
 * Decodes a contact's stored route into a list of lowercase hex relay hashes (nearest first).
 * Returns `emptyList()` for a 0-hop direct route, and `null` when unknown (`outPathLen == 0xFF`).
 */
fun contactRoute(outPathLen: Int, outPath: String): List<String>? {
    val raw = domainDecodeRouteJson(outPathLen, outPath) ?: return null
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return null
    return List(arr.length()) { i -> arr.optString(i) }
}

fun contactRoute(contact: ContactRecord): List<String>? =
    contactRoute(contact.outPathLen, contact.outPath)

fun routeSignature(outPathLen: Int, outPath: String): String {
    if (outPathLen == 0xFF || outPathLen < 0) return "none"
    val hops = outPathLen and 0x3F
    val hashBytes = ((outPathLen ushr 6) and 0x03) + 1
    val hexLen = (hops * hashBytes * 2).coerceAtMost(outPath.length)
    return "$outPathLen:${outPath.take(hexLen).lowercase()}"
}

/**
 * Encodes a list of hex relay hashes into `(outPathLen, paddedHex128)` for `CMD_ADD_UPDATE_CONTACT`.
 * Returns `null` if invalid (mixed sizes, >63 hops, >64 bytes, or non-hex).
 */
fun encodeRoute(hashes: List<String>, defaultHashBytes: Int = 1): Pair<Int, String>? {
    val raw = domainEncodeRouteJson(hashes, defaultHashBytes.coerceIn(1, 4).toUInt()) ?: return null
    return runCatching {
        val o = JSONObject(raw)
        o.getInt("outPathLen") to o.getString("outPathHex")
    }.getOrNull()
}

/** Pairs outbound and return SNRs from a symmetric trace through [relays] hops. */
fun traceLegs(snrs: List<Double>, relays: Int): List<MeasuredLeg> {
    if (relays <= 0 || snrs.isEmpty()) return emptyList()
    val raw = domainTraceLegsJson(snrs, relays.toUInt())
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
    return List(arr.length()) { i ->
        val o = arr.getJSONObject(i)
        MeasuredLeg(
            outSnr = o.getDouble("outSnr"),
            backSnr = if (o.has("backSnr") && !o.isNull("backSnr")) o.getDouble("backSnr") else null
        )
    }
}

/** Contacts whose key starts with [hash] (excluding [excludeKey]), preferring repeaters/rooms. */
fun candidatesOfHash(
    hash: String,
    contacts: List<ContactRecord>,
    excludeKey: String? = null
): List<ContactRecord> {
    val h = hash.lowercase()
    if (h.isEmpty()) return emptyList()
    val excl = excludeKey?.lowercase()
    val all = contacts.filter { c ->
        val k = c.publicKey.lowercase()
        k.startsWith(h) && (excl == null || k != excl)
    }
    val relaying = all.filter { it.type == 2 || it.type == 3 }
    return if (relaying.isNotEmpty()) relaying else all
}

fun relayOf(
    hash: String,
    contacts: List<ContactRecord>,
    excludeKey: String? = null
): ContactRecord? {
    val found = candidatesOfHash(hash, contacts, excludeKey)
    return if (found.size == 1) found[0] else null
}

fun nameOfHash(
    hash: String,
    contacts: List<ContactRecord>,
    excludeKey: String? = null
): String? {
    val r = relayOf(hash, contacts, excludeKey) ?: return null
    return r.name.ifBlank { r.publicKey.take(8) }
}

/** Whether a chain of hashes matches a list of contact keys or hashes. */
fun sameRelays(hashes: List<String>, relays: List<String>): Boolean {
    if (hashes.size != relays.size) return false
    return hashes.indices.all { i ->
        val a = hashes[i].lowercase()
        val b = relays[i].lowercase()
        a.startsWith(b) || b.startsWith(a)
    }
}

/** True when the contact's currently held route matches its manual override in [routing]. */
fun isRouteSetByHand(contact: ContactRecord, routing: RoutingConfigRecord): Boolean {
    if (contact.outPathLen == 0xFF) return false
    val key = contact.publicKey.lowercase()
    val manual = routing.contacts[key]?.manual ?: return false
    return manual == routeSignature(contact.outPathLen, contact.outPath)
}

fun isFloodPinned(contactKey: String, routing: RoutingConfigRecord): Boolean =
    routing.contacts[contactKey.lowercase()]?.flood == true

fun effectiveResetAfterMin(contact: ContactRecord, routing: RoutingConfigRecord): Int? {
    val own = routing.contacts[contact.publicKey.lowercase()]?.resetAfterMin
    if (own != null) return if (own == 0) null else own
    return if (routing.nodesToo || isConversationType(contact.type)) {
        routing.resetAfterMin?.takeIf { it > 0 }
    } else {
        null
    }
}

fun routeExpiresAtMs(contact: ContactRecord, routing: RoutingConfigRecord): Long? {
    if (contact.outPathLen == 0xFF) return null
    val since = contact.pathSince ?: return null
    if (isFloodPinned(contact.publicKey, routing) || isRouteSetByHand(contact, routing)) return null
    val limitMin = effectiveResetAfterMin(contact, routing) ?: return null
    return since + limitMin * 60_000L
}

fun currentRouteMode(contact: ContactRecord, routing: RoutingConfigRecord): RouteMode {
    if (isFloodPinned(contact.publicKey, routing)) return RouteMode.FLOOD
    val held = contactRoute(contact)
    val byHand = isRouteSetByHand(contact, routing)
    return if (byHand && held != null) {
        if (held.isEmpty()) RouteMode.DIRECT else RouteMode.OWN
    } else {
        RouteMode.AUTO
    }
}

fun inMinutesRu(ms: Long): String {
    val minutes = max(1, ceil(ms / 60_000.0).toInt())
    if (minutes < 60) return OmmeshI18n.t("tools.in.minutes", "minutes" to minutes)
    val h = minutes / 60
    val m = minutes % 60
    return if (m > 0) {
        OmmeshI18n.t("tools.in.hoursMinutes", "hours" to h, "minutes" to m)
    } else {
        OmmeshI18n.t("tools.in.hours", "hours" to h)
    }
}

fun tookTextRu(ms: Long): String =
    if (ms < 1000) {
        OmmeshI18n.t("tools.unit.ms", "value" to ms)
    } else {
        OmmeshI18n.t("tools.unit.s", "value" to String.format(OmmeshI18n.currentLocale, "%.1f", ms / 1000.0))
    }

/** Short label for the RouteRow right-hand value (`pingWays.ts#routeShort`). */
fun routeShortRu(hops: Int?, flood: Boolean): String = when {
    flood || hops == null -> OmmeshI18n.t("tools.quick.short.flood")
    hops == 0 -> OmmeshI18n.t("tools.quick.short.direct")
    else -> OmmeshI18n.t("tools.quick.short.relays", count = hops)
}

/** Chat header route subtitle (`routes.ts#routeSubtitle`). */
fun routeSubtitleRu(
    contact: ContactRecord,
    routing: RoutingConfigRecord,
    nowMs: Long
): RouteSubtitle {
    if (isFloodPinned(contact.publicKey, routing)) {
        return RouteSubtitle(OmmeshI18n.t("tools.routeSub.pinned"), RouteSubtitleTone.PINNED)
    }
    val hops = contactHops(contact.outPathLen)
        ?: return RouteSubtitle(OmmeshI18n.t("tools.routeSub.none"), RouteSubtitleTone.NORMAL)
    val lead = if (hops == 0) OmmeshI18n.t("tools.routeSub.direct") else OmmeshI18n.t("tools.hops", count = hops)
    val expires = routeExpiresAtMs(contact, routing)
        ?: return RouteSubtitle(lead, RouteSubtitleTone.NORMAL)
    val left = expires - nowMs
    val tone = if (left <= 3 * 60_000L) RouteSubtitleTone.SOON else RouteSubtitleTone.NORMAL
    return RouteSubtitle(OmmeshI18n.t("tools.routeSub.drops", "route" to lead, "when" to inMinutesRu(left)), tone)
}

/** Compact words under a node name (`routes.ts#routeWords`). */
fun routeWordsRu(contact: ContactRecord, routing: RoutingConfigRecord): String {
    if (isFloodPinned(contact.publicKey, routing)) return OmmeshI18n.t("tools.routeWords.pinned")
    val hops = contactHops(contact.outPathLen) ?: return OmmeshI18n.t("tools.routeWords.none")
    if (hops == 0) return OmmeshI18n.t("tools.routeWords.direct")
    return OmmeshI18n.t("tools.viaRelays", count = hops)
}

/** Four ping ways for a contact (`pingWays.ts#wayChoices`). */
fun wayChoices(
    contact: ContactRecord,
    relayNames: List<String>?,
    signedIn: Boolean
): List<WayChoice> {
    val repeater = contact.type == 2
    val person = contact.type == 1
    val choices = ArrayList<WayChoice>(4)

    val last = relayNames?.lastOrNull()
    val (routeHint, routeDisabled) = when {
        relayNames == null -> OmmeshI18n.t("tools.quick.hint.routeUnknown") to false
        relayNames.isEmpty() -> if (repeater) {
            OmmeshI18n.t("tools.quick.hint.routeDirect") to false
        } else {
            OmmeshI18n.t("tools.quick.nothingBetween") to true
        }
        repeater || last == null -> OmmeshI18n.t("tools.quick.hint.routeVia", count = relayNames.size) to false
        else -> OmmeshI18n.t("tools.quick.hint.routeUpTo", "name" to last) to false
    }
    choices.add(WayChoice(PingWay.ROUTE, OmmeshI18n.t("tools.quick.way.route"), routeHint, routeDisabled))

    choices.add(
        WayChoice(
            way = PingWay.DIRECT,
            label = OmmeshI18n.t("tools.quick.way.direct"),
            hint = when {
                repeater -> OmmeshI18n.t("tools.quick.hint.direct")
                person -> OmmeshI18n.t("tools.quick.hint.directPerson")
                else -> OmmeshI18n.t("tools.quick.hint.directOnlyRepeaters")
            },
            disabled = !repeater
        )
    )

    val needsSignIn = (repeater || contact.type == 3) && !signedIn
    choices.add(
        WayChoice(
            way = PingWay.FLOOD,
            label = OmmeshI18n.t("tools.quick.way.flood"),
            hint = when {
                needsSignIn -> OmmeshI18n.t("tools.quick.hint.floodSignIn")
                person -> OmmeshI18n.t("tools.quick.hint.floodPerson")
                else -> OmmeshI18n.t("tools.quick.hint.flood")
            },
            disabled = needsSignIn
        )
    )

    if (person) {
        choices.add(
            WayChoice(
                way = PingWay.MESSAGE,
                label = OmmeshI18n.t("tools.quick.way.message"),
                hint = OmmeshI18n.t("tools.quick.hint.message"),
                disabled = false
            )
        )
    }
    return choices
}

fun lostInARow(okFlags: List<Boolean>): Int {
    var n = 0
    for (i in okFlags.lastIndex downTo 0) {
        if (!okFlags[i]) n++ else break
    }
    return n
}

fun newestWay(
    routeAt: Long?,
    directAt: Long?,
    floodAt: Long?,
    messageAt: Long?
): PingWay? {
    val candidates = listOf(
        PingWay.ROUTE to routeAt,
        PingWay.DIRECT to directAt,
        PingWay.FLOOD to floodAt,
        PingWay.MESSAGE to messageAt
    )
    var best: PingWay? = null
    var bestAt = Long.MIN_VALUE
    for ((w, at) in candidates) {
        if (at != null && at > bestAt) {
            bestAt = at
            best = w
        }
    }
    return best
}
