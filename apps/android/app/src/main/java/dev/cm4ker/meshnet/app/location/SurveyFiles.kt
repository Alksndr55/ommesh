package dev.cm4ker.meshnet.app.location

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import dev.cm4ker.meshnet.core.domainGeohash
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 1-to-1 port of `apps/web/src/lib/surveyFiles.ts`.
 * Formats coverage surveys as MeshCore Wardrive v2 JSON, GPX 1.1, KML 2.2, or CSV
 * and shares them via Android [FileProvider].
 */

enum class SurveyFormat(
    val ext: String,
    val mime: String,
    val title: String,
    val hint: String
) {
    JSON("json", "application/json", "JSON для Wardrive", "MeshCore Wardrive и его карта покрытия"),
    GPX("gpx", "application/gpx+xml", "GPX", "OsmAnd, навигаторы: трек и точки"),
    KML("kml", "application/vnd.google-earth.kml+xml", "KML", "Google Earth: точки цветом"),
    CSV("csv", "text/csv", "CSV", "Таблица: строка на каждый ответ")
}

fun surveyFileName(survey: SurveyRecord, format: SurveyFormat): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US)
    return "ommesh-survey-${fmt.format(Date(survey.startedAt))}.${format.ext}"
}

private fun surveyDistanceMeters(survey: SurveyRecord): Int {
    var m = 0.0
    val p = survey.points
    for (i in 1 until p.size) {
        m += geoDistanceMeters(p[i - 1].lat, p[i - 1].lon, p[i].lat, p[i].lon)
    }
    return m.roundToInt()
}

fun surveyJson(survey: SurveyRecord, nameOf: (String) -> String): String {
    val deviceId = shortId(survey.radio)
    val samplesArr = JSONArray()
    survey.points.forEachIndexed { index, point ->
        val best = heardBest(point)
        val repsArr = JSONArray()
        for (r in point.replies) {
            repsArr.put(
                JSONObject()
                    .put("id", shortId(r.key))
                    .put("key", r.key)
                    .put("name", nameOf(r.key))
                    .put("heardUs", r.us)
                    .put("heardThem", r.them)
                    .put("rssi", r.rssi ?: JSONObject.NULL)
            )
        }
        val ommeshObj = JSONObject()
            .put("accuracy", point.accuracy.roundToInt())
            .put("replies", repsArr)
        if (point.check) ommeshObj.put("check", true)

        samplesArr.put(
            JSONObject()
                .put("id", sampleId(survey, index))
                .put("lat", point.lat)
                .put("lon", point.lon)
                .put("timestamp", isoUtc(point.at))
                .put("path", best?.let { shortId(it.key) } ?: JSONObject.NULL)
                .put("geohash", domainGeohash(point.lat, point.lon, 8u))
                .put("rssi", best?.rssi ?: JSONObject.NULL)
                .put("snr", best?.them?.roundToInt() ?: JSONObject.NULL)
                .put("pingSuccess", point.replies.isNotEmpty())
                .put("responseTimeMs", JSONObject.NULL)
                .put("ductingRisk", JSONObject.NULL)
                .put("source", "Ommesh")
                .put("deviceId", deviceId)
                .put("ommesh", ommeshObj)
        )
    }
    val answered = survey.points.count { it.replies.isNotEmpty() }
    val session = JSONObject()
        .put("startTime", isoUtc(survey.startedAt))
        .put("endTime", survey.endedAt?.let { isoUtc(it) } ?: JSONObject.NULL)
        .put("distanceMeters", surveyDistanceMeters(survey))
        .put("sampleCount", survey.points.size)
        .put("pingCount", survey.points.size)
        .put("successCount", answered)
        .put("notes", "Ommesh")

    val root = JSONObject()
        .put("_format", "meshcore_wardrive_data")
        .put("_version", 2)
        .put("samples", samplesArr)
        .put("sessions", JSONArray().put(session))
    return root.toString(2) + "\n"
}

private fun escapeXml(s: String): String = s
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")

private fun fmtDb(v: Double): String {
    val clean = if (v == v.toLong().toDouble()) v.toLong().toString() else String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
    return if (v > 0) "+$clean" else clean
}

private fun answersLine(point: SurveyPoint, nameOf: (String) -> String): String {
    if (point.replies.isEmpty()) return "—"
    return point.replies
        .sortedByDescending { replyScore(it) }
        .joinToString("; ") { r ->
            val rssiPart = if (r.rssi == null) "" else ", ${r.rssi} dBm"
            "${nameOf(r.key)}: ↑${fmtDb(r.us)} ↓${fmtDb(r.them)} dB$rssiPart"
        }
}

fun surveyGpx(survey: SurveyRecord, nameOf: (String) -> String): String {
    val title = escapeXml(surveyFileName(survey, SurveyFormat.GPX).removeSuffix(".gpx"))
    val points = survey.points.joinToString("\n") { p ->
        val lat = String.format(Locale.US, "%.6f", p.lat)
        val lon = String.format(Locale.US, "%.6f", p.lon)
        "      <trkpt lat=\"$lat\" lon=\"$lon\"><time>${isoUtc(p.at)}</time><desc>${escapeXml(answersLine(p, nameOf))}</desc></trkpt>"
    }
    return """<?xml version="1.0" encoding="UTF-8"?>
<gpx version="1.1" creator="Ommesh" xmlns="http://www.topografix.com/GPX/1/1">
  <metadata><name>$title</name><time>${isoUtc(survey.startedAt)}</time></metadata>
  <trk>
    <name>$title</name>
    <trkseg>
$points
    </trkseg>
  </trk>
</gpx>
"""
}

private val KML_COLOURS = listOf(
    "good" to "ff589f65",
    "fair" to "ff2c8fb4",
    "weak" to "ff5161d3",
    "none" to "ff918c8a"
)

fun surveyKml(survey: SurveyRecord, nameOf: (String) -> String): String {
    val title = escapeXml(surveyFileName(survey, SurveyFormat.KML).removeSuffix(".kml"))
    val styles = KML_COLOURS.joinToString("\n") { (tone, col) ->
        "    <Style id=\"$tone\"><IconStyle><color>$col</color><scale>0.7</scale><Icon><href>http://maps.google.com/mapfiles/kml/shapes/shaded_dot.png</href></Icon></IconStyle></Style>"
    }
    val track = survey.points.joinToString(" ") { p ->
        "${String.format(Locale.US, "%.6f", p.lon)},${String.format(Locale.US, "%.6f", p.lat)},0"
    }
    val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    val marks = survey.points.joinToString("\n") { p ->
        val tone = when (pointTone(p)) {
            CoverageTone.GOOD -> "good"
            CoverageTone.FAIR -> "fair"
            CoverageTone.WEAK -> "weak"
            CoverageTone.NONE -> "none"
        }
        val lon = String.format(Locale.US, "%.6f", p.lon)
        val lat = String.format(Locale.US, "%.6f", p.lat)
        "    <Placemark><name>${timeFmt.format(Date(p.at))}</name><description>${escapeXml(answersLine(p, nameOf))}</description><styleUrl>#$tone</styleUrl><TimeStamp><when>${isoUtc(p.at)}</when></TimeStamp><Point><coordinates>$lon,$lat,0</coordinates></Point></Placemark>"
    }
    return """<?xml version="1.0" encoding="UTF-8"?>
<kml xmlns="http://www.opengis.net/kml/2.2">
  <Document>
    <name>$title</name>
$styles
    <Style id="track"><LineStyle><color>ffe8ad74</color><width>3</width></LineStyle></Style>
    <Placemark><name>$title</name><styleUrl>#track</styleUrl><LineString><tessellate>1</tessellate><coordinates>$track</coordinates></LineString></Placemark>
$marks
  </Document>
</kml>
"""
}

private fun csvCell(v: String): String =
    if (v.any { it == '"' || it == ',' || it == '\n' || it == '\r' }) {
        "\"${v.replace("\"", "\"\"")}\""
    } else {
        v
    }

private fun fmtCsvNum(v: Double): String =
    if (v == v.toLong().toDouble()) v.toLong().toString() else String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')

fun surveyCsv(survey: SurveyRecord, nameOf: (String) -> String): String {
    val rows = ArrayList<String>()
    rows.add("time,lat,lon,accuracy_m,repeater,repeater_name,snr_to_repeater_db,snr_from_repeater_db,rssi_dbm")
    for (p in survey.points) {
        val base = listOf(
            isoUtc(p.at),
            String.format(Locale.US, "%.6f", p.lat),
            String.format(Locale.US, "%.6f", p.lon),
            p.accuracy.roundToInt().toString()
        )
        if (p.replies.isEmpty()) {
            rows.add((base + listOf("", "", "", "", "")).joinToString(",") { csvCell(it) })
        } else {
            for (r in p.replies) {
                val cols = base + listOf(
                    shortId(r.key),
                    nameOf(r.key),
                    fmtCsvNum(r.us),
                    fmtCsvNum(r.them),
                    r.rssi?.toString().orEmpty()
                )
                rows.add(cols.joinToString(",") { csvCell(it) })
            }
        }
    }
    return rows.joinToString("\n") + "\n"
}

fun surveyFileContent(survey: SurveyRecord, format: SurveyFormat, nameOf: (String) -> String): String = when (format) {
    SurveyFormat.JSON -> surveyJson(survey, nameOf)
    SurveyFormat.GPX -> surveyGpx(survey, nameOf)
    SurveyFormat.KML -> surveyKml(survey, nameOf)
    SurveyFormat.CSV -> surveyCsv(survey, nameOf)
}

/** Writes the survey export to `cacheDir/exports/` and invokes Android's share sheet via [FileProvider]. */
fun shareSurveyFile(
    context: Context,
    survey: SurveyRecord,
    format: SurveyFormat,
    nameOf: (String) -> String
): Result<Unit> = runCatching {
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val fileName = surveyFileName(survey, format)
    val file = File(dir, fileName)
    file.writeText(surveyFileContent(survey, format, nameOf), Charsets.UTF_8)
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = format.mime
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TITLE, fileName)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(send, "Файл замера").apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(chooser)
}
