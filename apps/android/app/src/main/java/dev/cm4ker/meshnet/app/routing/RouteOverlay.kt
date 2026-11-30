package dev.cm4ker.meshnet.app.routing

import dev.cm4ker.meshnet.app.location.LatLon
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.ui.components.LosEnd
import dev.cm4ker.meshnet.app.ui.components.hasValidPosition
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

// ---- Neighbours view models & UI filter helpers (rows sorted & computed in Rust) ----

const val NEIGHBOUR_STALE_S = 86_400L

enum class NeighbourSort(val label: String, val short: String) {
    SIGNAL("Сначала с лучшим сигналом", "По сигналу"),
    HEARD("Сначала недавно слышные", "Недавние")
}

data class NeighbourRow(
    val prefix: String,
    val snr: Double,
    val heardS: Double,
    val contact: ContactRecord?,
    val placed: Boolean,
    val km: Double?,
    val stale: Boolean
)

data class NeighbourFilter(
    val minSnr: Double? = null,
    val fromKm: Double = 0.0,
    val toKm: Double? = null,
    val recent: Boolean = false
) {
    val active: Boolean
        get() = minSnr != null || fromKm > 0.0 || toKm != null || recent

    fun toJson(): String = JSONObject().apply {
        if (minSnr != null) put("minSnr", minSnr) else put("minSnr", JSONObject.NULL)
        put("fromKm", fromKm)
        if (toKm != null) put("toKm", toKm) else put("toKm", JSONObject.NULL)
        put("recent", recent)
    }.toString()

    companion object {
        fun fromJson(o: JSONObject?): NeighbourFilter {
            if (o == null) return NeighbourFilter()
            return NeighbourFilter(
                minSnr = if (o.has("minSnr") && !o.isNull("minSnr")) o.optDouble("minSnr") else null,
                fromKm = o.optDouble("fromKm", 0.0),
                toKm = if (o.has("toKm") && !o.isNull("toKm")) o.optDouble("toKm") else null,
                recent = o.optBoolean("recent", false)
            )
        }
    }
}

fun parseNeighbourRowsJson(raw: String, contacts: List<ContactRecord>): List<NeighbourRow> {
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
    val byKey = contacts.associateBy { it.publicKey.lowercase() }
    val out = ArrayList<NeighbourRow>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val cKey = o.optString("contactKey").takeIf { it.isNotEmpty() && !o.isNull("contactKey") }
        out.add(
            NeighbourRow(
                prefix = o.optString("prefix"),
                snr = o.optDouble("snr", 0.0),
                heardS = o.optDouble("heardS", 0.0),
                contact = cKey?.let { byKey[it.lowercase()] },
                placed = o.optBoolean("placed", false),
                km = if (o.has("km") && !o.isNull("km")) o.optDouble("km") else null,
                stale = o.optBoolean("stale", false)
            )
        )
    }
    return out
}

fun heardInList(
    snapshot: SessionSnapshot,
    fromKey: String,
    toKey: String,
    nowMs: Long = System.currentTimeMillis()
): Pair<Double, Double>? {
    val f = fromKey.lowercase()
    val t = toKey.lowercase()
    val list = snapshot.nodeNeighbours[f] ?: return null
    val n = list.firstOrNull { it.prefixHex.isNotEmpty() && t.startsWith(it.prefixHex.lowercase()) } ?: return null
    val meta = snapshot.nodeNeighboursMeta[f]
    val sinceS = if (meta != null && meta.atMs > 0L) max(0.0, (nowMs - meta.atMs) / 1000.0) else 0.0
    return n.snr to (n.heardSecsAgo + sinceS)
}

fun withinDistance(row: NeighbourRow, filter: NeighbourFilter?): Boolean {
    if (filter == null || row.km == null) return true
    if (row.km < filter.fromKm) return false
    if (filter.toKm != null && row.km > filter.toKm) return false
    return true
}

fun passesNeighbourFilter(row: NeighbourRow, filter: NeighbourFilter?): Boolean {
    if (filter == null) return true
    if (filter.minSnr != null && row.snr < filter.minSnr) return false
    if (filter.recent && row.stale) return false
    return withinDistance(row, filter)
}

private val ROUND_KM = listOf(1.0, 2.0, 5.0, 10.0, 20.0, 30.0, 50.0, 100.0, 150.0, 200.0, 300.0, 500.0)

fun scaleKm(rows: List<NeighbourRow>): Double {
    val far = rows.mapNotNull { it.km }.maxOrNull() ?: 0.0
    return ROUND_KM.firstOrNull { it >= far } ?: (ceil(far / 500.0) * 500.0).coerceAtLeast(1.0)
}

fun kmToPlace(km: Double, maxKm: Double): Float =
    if (maxKm <= 0.0) 0f else sqrt((km.coerceIn(0.0, maxKm)) / maxKm).toFloat()

fun placeToKm(place: Float, maxKm: Double): Double {
    val km = maxKm * place * place
    return when {
        km < 1.0 -> (km * 10.0).roundToInt() / 10.0
        km < 10.0 -> (km * 2.0).roundToInt() / 2.0
        else -> km.roundToInt().toDouble()
    }
}

// ---- Map Overlay View Models (geometry computed in Rust `meshcore-domain::routing::overlay`) ----

enum class LineTone {
    GOOD, FAIR, WEAK, FAIL, FLIGHT, PLAIN, UNKNOWN, DEST, LOOK, FOUND, BACK, WAS
}

enum class LineMark {
    NONE, STALE, DIM, ON, STALE_DIM
}

data class OverlayLine(
    val from: LosEnd,
    val to: LosEnd,
    val tone: LineTone,
    val tappable: Boolean,
    val label: String? = null,
    val note: String? = null,
    val mark: LineMark = LineMark.NONE,
    val measured: MeasuredLeg? = null,
    val neighbourKey: String? = null
)

enum class HandleKind { HOP, GAP }

data class MapHandle(
    val kind: HandleKind,
    val index: Int,
    val lat: Double,
    val lon: Double,
    val from: LosEnd?,
    val to: LosEnd?,
    val key: String?,
    val relays: List<String>
)

data class MapRing(
    val lat: Double,
    val lon: Double,
    val km: Double,
    val label: String
)

data class MapTail(
    val lat: Double,
    val lon: Double,
    val text: String
)

data class MapOverlay(
    val lines: List<OverlayLine> = emptyList(),
    val numbers: Map<String, Int> = emptyMap(),
    val handles: List<MapHandle> = emptyList(),
    val pulse: LatLon? = null,
    val rings: List<MapRing> = emptyList(),
    val tail: MapTail? = null
)

val EMPTY_OVERLAY = MapOverlay()

fun selfLosEnd(snapshot: SessionSnapshot): LosEnd? {
    val s = snapshot.selfInfo ?: return null
    if (!hasValidPosition(s.lat, s.lon)) return null
    return LosEnd(name = s.name.ifBlank { "Вы" }, lat = s.lat, lon = s.lon, key = "self", defaultHeightM = 1.5)
}

fun contactLosEnd(c: ContactRecord): LosEnd? {
    if (!hasValidPosition(c.lat, c.lon)) return null
    val h = if (c.type == 2 || c.type == 3) 10.0 else 1.5
    return LosEnd(
        name = c.name.ifBlank { c.publicKey.take(8) },
        lat = c.lat,
        lon = c.lon,
        key = c.publicKey.lowercase(),
        defaultHeightM = h
    )
}

fun shownRelays(contact: ContactRecord, ping: PingState?): List<String>? {
    if (ping != null && ping.chain.isNotEmpty() && ping.via == null && !(ping.search != null && !ping.search.found)) {
        return if (ping.targetInChain) ping.chain.dropLast(1) else ping.chain
    }
    return contactRoute(contact)
}

private fun parseLosEnd(o: JSONObject?): LosEnd? {
    if (o == null) return null
    return LosEnd(
        name = o.optString("name"),
        lat = o.optDouble("lat", 0.0),
        lon = o.optDouble("lon", 0.0),
        key = o.optString("key"),
        defaultHeightM = o.optDouble("defaultHeightM", 1.5)
    )
}

private fun parseMeasuredLeg(o: JSONObject?): MeasuredLeg? {
    if (o == null) return null
    return MeasuredLeg(
        outSnr = o.optDouble("outSnr", 0.0),
        backSnr = if (o.has("backSnr") && !o.isNull("backSnr")) o.optDouble("backSnr") else null
    )
}

private fun parseStringList(arr: JSONArray?): List<String> {
    if (arr == null || arr.length() == 0) return emptyList()
    val out = ArrayList<String>(arr.length())
    for (i in 0 until arr.length()) out.add(arr.optString(i))
    return out
}

fun parseMapOverlayJson(raw: String): MapOverlay {
    val root = runCatching { JSONObject(raw) }.getOrNull() ?: return EMPTY_OVERLAY

    val linesArr = root.optJSONArray("lines")
    val lines = ArrayList<OverlayLine>(linesArr?.length() ?: 0)
    if (linesArr != null) {
        for (i in 0 until linesArr.length()) {
            val o = linesArr.optJSONObject(i) ?: continue
            val from = parseLosEnd(o.optJSONObject("from")) ?: continue
            val to = parseLosEnd(o.optJSONObject("to")) ?: continue
            val tone = runCatching { LineTone.valueOf(o.optString("tone", "PLAIN")) }.getOrDefault(LineTone.PLAIN)
            val mark = runCatching { LineMark.valueOf(o.optString("mark", "NONE")) }.getOrDefault(LineMark.NONE)
            lines.add(
                OverlayLine(
                    from = from,
                    to = to,
                    tone = tone,
                    tappable = o.optBoolean("tappable", false),
                    label = o.optString("label").takeIf { it.isNotEmpty() && !o.isNull("label") },
                    note = o.optString("note").takeIf { it.isNotEmpty() && !o.isNull("note") },
                    mark = mark,
                    measured = parseMeasuredLeg(o.optJSONObject("measured")),
                    neighbourKey = o.optString("neighbourKey").takeIf { it.isNotEmpty() && !o.isNull("neighbourKey") }
                )
            )
        }
    }

    val numbersObj = root.optJSONObject("numbers")
    val numbers = LinkedHashMap<String, Int>()
    if (numbersObj != null) {
        val it = numbersObj.keys()
        while (it.hasNext()) {
            val k = it.next()
            numbers[k] = numbersObj.optInt(k, 0)
        }
    }

    val handlesArr = root.optJSONArray("handles")
    val handles = ArrayList<MapHandle>(handlesArr?.length() ?: 0)
    if (handlesArr != null) {
        for (i in 0 until handlesArr.length()) {
            val o = handlesArr.optJSONObject(i) ?: continue
            val kind = runCatching { HandleKind.valueOf(o.optString("kind", "HOP")) }.getOrDefault(HandleKind.HOP)
            handles.add(
                MapHandle(
                    kind = kind,
                    index = o.optInt("index", 0),
                    lat = o.optDouble("lat", 0.0),
                    lon = o.optDouble("lon", 0.0),
                    from = parseLosEnd(o.optJSONObject("from")),
                    to = parseLosEnd(o.optJSONObject("to")),
                    key = o.optString("key").takeIf { it.isNotEmpty() && !o.isNull("key") },
                    relays = parseStringList(o.optJSONArray("relays"))
                )
            )
        }
    }

    val pulse = root.optJSONObject("pulse")?.let { p ->
        LatLon(p.optDouble("lat", 0.0), p.optDouble("lon", 0.0))
    }

    val ringsArr = root.optJSONArray("rings")
    val rings = ArrayList<MapRing>(ringsArr?.length() ?: 0)
    if (ringsArr != null) {
        for (i in 0 until ringsArr.length()) {
            val o = ringsArr.optJSONObject(i) ?: continue
            rings.add(
                MapRing(
                    lat = o.optDouble("lat", 0.0),
                    lon = o.optDouble("lon", 0.0),
                    km = o.optDouble("km", 0.0),
                    label = o.optString("label")
                )
            )
        }
    }

    val tail = root.optJSONObject("tail")?.let { t ->
        MapTail(
            lat = t.optDouble("lat", 0.0),
            lon = t.optDouble("lon", 0.0),
            text = t.optString("text")
        )
    }

    return MapOverlay(
        lines = lines,
        numbers = numbers,
        handles = handles,
        pulse = pulse,
        rings = rings,
        tail = tail
    )
}
