package dev.cm4ker.meshnet.app.session

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.cm4ker.meshnet.app.attachments.AttachmentsEngine
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.ui.theme.AllOmmeshThemes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Result summary of a one-shot Capacitor WebView -> Android Native migration.
 */
data class CapacitorMigrationResult(
    val attempted: Boolean,
    val succeeded: Boolean,
    val radioKey: String? = null,
    val radiosMigrated: Int = 0,
    val contactsCount: Int = 0,
    val channelsCount: Int = 0,
    val messagesCount: Int = 0,
    val settingsKeysApplied: Int = 0,
    val draftsApplied: Int = 0,
    val error: String? = null
)

/**
 * All non-empty per-radio `SessionSnapshot` JSON payloads prepared for [OmmeshController.importMigratedRadios].
 */
data class PreparedRadioSnapshots(
    val snapshotsByRadioKey: LinkedHashMap<String, String>,
    val primaryRadioKey: String?,
    val totalContacts: Int,
    val totalChannels: Int,
    val totalMessages: Int
)

/**
 * Raw radio history extracted from Capacitor's IndexedDB `meshnet/radios` store:
 * either a chunked `history:<radio>` head + `messages:<radio>:<000000..>` parts,
 * or a legacy whole `PersistedState` object stored directly under `<radio>`.
 */
data class ExtractedRadioHistory(
    val radioKey: String,
    val headJson: String,
    val messageChunks: Map<Int, String> = emptyMap(),
    val isLegacyWhole: Boolean = false
)

/**
 * Pure conversion and persistence helpers shared between the Android WebView extractor
 * and host JVM unit tests (with real Rust UniFFI `Session.restoreBackupJson`).
 */
object CapacitorMigrationConverter {
    private val HEX_64_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private val TEXT_STEPS = doubleArrayOf(0.9, 1.0, 1.15, 1.3, 1.5, 1.75, 2.0)

    private val LEGACY_BACKGROUNDS = mapOf(
        "callsigns" to "expedition",
        "network" to "doodles",
        "topo" to "botanical",
        "space" to "planets",
        "stitch" to "damask",
        "geometry" to "blocks",
        "ether" to "science",
        "aurora" to "doodles"
    )

    private val VALID_BACKGROUNDS = setOf(
        "none", "doodles", "planets", "botanical", "science",
        "blocks", "expedition", "damask", "confetti"
    )

    /**
     * Picks the single radio whose chat history should be imported into native `ommesh_session.db`.
     * Priority:
     * 1. The radio stored in `meshnet.link.last` (via `radio.self.key` or `device.radioKey`), if present.
     * 2. Among non-demo 64-hex radios, the one with the most recent message timestamp (ties broken by message count).
     * 3. Any remaining radio with the highest message count.
     */
    fun pickPrimaryRadioKey(
        extracted: Map<String, ExtractedRadioHistory>,
        localStorage: Map<String, String>
    ): String? {
        if (extracted.isEmpty()) return null

        val lastKey = extractLastRadioKey(localStorage)
        if (lastKey != null) {
            val match = extracted.keys.firstOrNull { it.equals(lastKey, ignoreCase = true) }
            if (match != null) return match
        }

        // Prefer real 64-hex radios over the synthetic "demo" radio when both exist.
        val realKeys = extracted.keys.filter { HEX_64_REGEX.matches(it) }
        val candidates = realKeys.ifEmpty { extracted.keys.toList() }

        return candidates.maxWithOrNull(
            compareBy<String>(
                { latestActivityMs(extracted[it]) },
                { estimateMessageCount(extracted[it]) },
                { it }
            )
        )
    }

    private fun extractLastRadioKey(localStorage: Map<String, String>): String? {
        val raw = localStorage["meshnet.link.last"] ?: return null
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val selfKey = obj.optJSONObject("radio")
            ?.optJSONObject("self")
            ?.optString("key", "")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        if (selfKey != null) return selfKey.lowercase()
        val devKey = obj.optJSONObject("device")
            ?.optString("radioKey", "")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        return devKey?.lowercase()
    }

    private fun latestActivityMs(history: ExtractedRadioHistory?): Long {
        if (history == null) return 0L
        var best = 0L
        if (history.isLegacyWhole) {
            val arr = runCatching { JSONObject(history.headJson).optJSONArray("messages") }.getOrNull()
            if (arr != null) best = maxOf(best, maxMessageReceivedAt(arr))
        } else {
            val lastChunkKey = history.messageChunks.keys.maxOrNull()
            if (lastChunkKey != null) {
                val arr = runCatching { JSONArray(history.messageChunks[lastChunkKey]) }.getOrNull()
                if (arr != null) best = maxOf(best, maxMessageReceivedAt(arr))
            }
        }
        return best
    }

    private fun estimateMessageCount(history: ExtractedRadioHistory?): Int {
        if (history == null) return 0
        if (history.isLegacyWhole) {
            return runCatching { JSONObject(history.headJson).optJSONArray("messages")?.length() ?: 0 }
                .getOrDefault(0)
        }
        var total = 0
        for (chunk in history.messageChunks.values) {
            total += runCatching { JSONArray(chunk).length() }.getOrDefault(0)
        }
        return total
    }

    private fun maxMessageReceivedAt(arr: JSONArray): Long {
        var best = 0L
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val r = m.optLong("receivedAt", 0L)
            if (r > best) best = r
        }
        return best
    }

    /**
     * Converts Capacitor IndexedDB [ExtractedRadioHistory] (`PersistedState` + chunks) into a
     * Rust `SessionSnapshot` JSON accepted by `Session.restoreBackupJson(...)`.
     *
     * Using `SessionSnapshot` preserves exact channel slot indices (`ch:0..7`), reactions,
     * echoes, routes, lookalike `original` text, remote node logins, and channel regions,
     * while `Session.restoreBackup` safely merges without overwriting existing records.
     */
    fun buildSessionSnapshot(extracted: ExtractedRadioHistory): Triple<String, Int, Pair<Int, Int>> {
        val head = runCatching { JSONObject(extracted.headJson) }.getOrElse { JSONObject() }

        // 1. Contacts: JS map `{ [key]: ContactRecord }` -> Rust array `[ ContactRecord ]` with `publicKey`
        val contactsArr = JSONArray()
        val contactsObj = head.optJSONObject("contacts")
        if (contactsObj != null) {
            val keys = contactsObj.keys()
            while (keys.hasNext()) {
                val mapKey = keys.next()
                val c = contactsObj.optJSONObject(mapKey) ?: continue
                val pubKey = c.optString("key", mapKey).trim().lowercase()
                if (pubKey.isEmpty()) continue
                val out = JSONObject()
                out.put("publicKey", pubKey)
                out.put("type", c.optInt("type", 1).coerceIn(0, 255))
                out.put("flags", c.optInt("flags", 0).coerceIn(0, 255))
                out.put("outPathLen", c.optInt("outPathLen", 255).coerceIn(0, 255))
                out.put("outPath", c.optString("outPath", ""))
                out.put("name", c.optString("name", ""))
                out.put("lastAdvert", c.optLong("lastAdvert", 0L).coerceAtLeast(0L))
                out.put("lat", finiteDouble(c.optDouble("lat", 0.0)))
                out.put("lon", finiteDouble(c.optDouble("lon", 0.0)))
                out.put("lastMod", c.optLong("lastMod", 0L).coerceAtLeast(0L))
                if (c.has("lastHeardAt") && !c.isNull("lastHeardAt")) {
                    out.put("lastHeardAt", c.optLong("lastHeardAt", 0L))
                }
                if (c.has("pathSince") && !c.isNull("pathSince")) {
                    out.put("pathSince", c.optLong("pathSince", 0L))
                }
                contactsArr.put(out)
            }
        }

        // 2. Channels: JS array `[{ index, name, secret }]` -> exact same Rust schema
        val channelsArr = JSONArray()
        val rawChannels = head.optJSONArray("channels")
        if (rawChannels != null) {
            for (i in 0 until rawChannels.length()) {
                val ch = rawChannels.optJSONObject(i) ?: continue
                val idx = ch.optInt("index", -1)
                if (idx !in 0..255) continue
                val out = JSONObject()
                out.put("index", idx)
                out.put("name", ch.optString("name", ""))
                out.put("secret", ch.optString("secret", "").lowercase())
                channelsArr.put(out)
            }
        }

        // 3. Messages: assemble from chunks (or legacy whole array) and group by conversation
        val messagesByConv = LinkedHashMap<String, JSONArray>()
        var totalMessages = 0
        val seenIds = HashSet<String>()

        fun ingestMessageArray(arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                val conv = m.optString("conversation", "").trim()
                val text = m.optString("text", "")
                if (conv.isEmpty()) continue
                val rawId = m.optString("id", "").trim()
                val id = if (rawId.isNotEmpty() && seenIds.add(rawId)) {
                    rawId
                } else {
                    var seq = totalMessages
                    var gen = "cap-$seq"
                    while (!seenIds.add(gen)) {
                        seq += 1
                        gen = "cap-$seq"
                    }
                    gen
                }
                val dir = if (m.optString("direction", "in") == "out") "out" else "in"
                val ts = m.optLong("timestamp", 0L).coerceIn(0L, 0xFFFF_FFFFL)
                val receivedAt = m.optLong("receivedAt", ts * 1000L)
                val status = normalizeMessageStatus(m.optString("status", ""))
                val sentAt = if (m.has("sentAt") && !m.isNull("sentAt")) {
                    m.optLong("sentAt", ts)
                } else {
                    ts
                }

                val out = JSONObject()
                out.put("id", id)
                out.put("conversation", conv)
                out.put("direction", dir)
                out.put("text", text)
                val sender = optNonBlankString(m, "sender")
                out.put("senderName", sender ?: JSONObject.NULL)
                out.put("timestamp", ts)
                out.put("receivedAt", receivedAt)
                if (m.has("snr") && !m.isNull("snr")) {
                    val snr = m.optDouble("snr", Double.NaN)
                    out.put("snr", if (snr.isFinite()) snr else JSONObject.NULL)
                } else {
                    out.put("snr", JSONObject.NULL)
                }
                if (m.has("hops") && !m.isNull("hops")) {
                    out.put("hops", m.optInt("hops", 0).coerceAtLeast(0))
                } else {
                    out.put("hops", JSONObject.NULL)
                }
                out.put("status", status)
                if (m.has("ackTag") && !m.isNull("ackTag")) {
                    out.put("ackTag", m.optLong("ackTag", 0L).coerceIn(0L, 0xFFFF_FFFFL))
                } else {
                    out.put("ackTag", JSONObject.NULL)
                }
                if (m.has("roundTripMs") && !m.isNull("roundTripMs")) {
                    out.put("roundTripMs", m.optLong("roundTripMs", 0L).coerceIn(0L, 0xFFFF_FFFFL))
                } else {
                    out.put("roundTripMs", JSONObject.NULL)
                }
                out.put("error", optNonBlankString(m, "error") ?: JSONObject.NULL)
                out.put("attempt", m.optInt("attempt", 0).coerceIn(0, 255))
                out.put("sentAt", sentAt)

                val floodVal = if (m.has("flood") && !m.isNull("flood")) {
                    m.optBoolean("flood", conv.startsWith("ch:"))
                } else {
                    conv.startsWith("ch:")
                }
                out.put("flood", floodVal)

                optNonBlankString(m, "original")?.let { out.put("original", it) }

                // Route: JS `string[] | null` -> Rust `routeHex: "aa bb"`
                val routeArr = m.optJSONArray("route")
                if (routeArr != null && routeArr.length() > 0) {
                    val hops = ArrayList<String>(routeArr.length())
                    for (r in 0 until routeArr.length()) {
                        val h = routeArr.optString(r, "").trim().lowercase()
                        if (h.isNotEmpty()) hops.add(h)
                    }
                    if (hops.isNotEmpty()) out.put("routeHex", hops.joinToString(" "))
                }

                // Echoes: JS `[{ path: string[], snr: number }]` -> Rust `MessageEchoRecord`
                val echoesOut = JSONArray()
                val echoesArr = m.optJSONArray("echoes")
                if (echoesArr != null) {
                    for (eIdx in 0 until echoesArr.length()) {
                        val e = echoesArr.optJSONObject(eIdx) ?: continue
                        val pathArr = e.optJSONArray("path") ?: JSONArray()
                        val pathList = ArrayList<String>(pathArr.length())
                        val pathJson = JSONArray()
                        for (pIdx in 0 until pathArr.length()) {
                            val hop = pathArr.optString(pIdx, "").trim().lowercase()
                            if (hop.isNotEmpty()) {
                                pathList.add(hop)
                                pathJson.put(hop)
                            }
                        }
                        val eSnr = finiteDouble(e.optDouble("snr", 0.0))
                        val echoObj = JSONObject()
                        echoObj.put("snr", eSnr)
                        echoObj.put("hops", pathList.size)
                        echoObj.put("pathHex", pathList.joinToString(""))
                        echoObj.put("path", pathJson)
                        echoesOut.put(echoObj)
                    }
                }
                out.put("echoes", echoesOut)

                // Reactions: JS `[{ emoji, by: string|null, at, unread?, unheard?, relays? }]`
                val reactionsOut = JSONArray()
                val reactionsArr = m.optJSONArray("reactions")
                if (reactionsArr != null) {
                    for (rIdx in 0 until reactionsArr.length()) {
                        val r = reactionsArr.optJSONObject(rIdx) ?: continue
                        val emoji = r.optString("emoji", "").trim()
                        if (emoji.isEmpty()) continue
                        val isMine = !r.has("by") || r.isNull("by")
                        val by = if (isMine) "" else r.optString("by", "")
                        val rObj = JSONObject()
                        rObj.put("emoji", emoji)
                        rObj.put("by", by)
                        rObj.put("stamp", ts)
                        rObj.put("mine", isMine)
                        rObj.put("relays", r.optLong("relays", 0L).coerceAtLeast(0L))
                        rObj.put("unheard", r.optBoolean("unheard", false))
                        rObj.put("unread", r.optBoolean("unread", false))
                        rObj.put("at", r.optLong("at", 0L))
                        reactionsOut.put(rObj)
                    }
                }
                out.put("reactions", reactionsOut)

                copyU32Array(m.optJSONArray("pastAckTags"))?.let { out.put("pastAckTags", it) }
                copyU32Array(m.optJSONArray("pastStamps"))?.let { out.put("pastStamps", it) }

                messagesByConv.getOrPut(conv) { JSONArray() }.put(out)
                totalMessages += 1
            }
        }

        if (extracted.isLegacyWhole) {
            ingestMessageArray(head.optJSONArray("messages"))
        } else {
            val sortedParts = extracted.messageChunks.keys.sorted()
            for (partIdx in sortedParts) {
                val arr = runCatching { JSONArray(extracted.messageChunks[partIdx]) }.getOrNull()
                ingestMessageArray(arr)
            }
        }

        val messagesObj = JSONObject()
        for ((conv, list) in messagesByConv) {
            messagesObj.put(conv, list)
        }

        // 4. Remote node logins: JS `at` -> Rust `atMs`
        val loginsOut = JSONObject()
        val rawLogins = head.optJSONObject("logins")
        if (rawLogins != null) {
            val keys = rawLogins.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val l = rawLogins.optJSONObject(k) ?: continue
                val lObj = JSONObject()
                lObj.put("ok", l.optBoolean("ok", false))
                if (l.has("role") && !l.isNull("role")) {
                    lObj.put("role", l.optInt("role", 0).coerceIn(0, 255))
                } else {
                    lObj.put("role", JSONObject.NULL)
                }
                if (l.has("firmwareLevel") && !l.isNull("firmwareLevel")) {
                    lObj.put("firmwareLevel", l.optInt("firmwareLevel", 0).coerceIn(0, 255))
                } else {
                    lObj.put("firmwareLevel", JSONObject.NULL)
                }
                if (l.has("serverTime") && !l.isNull("serverTime")) {
                    lObj.put("serverTime", l.optLong("serverTime", 0L).coerceIn(0L, 0xFFFF_FFFFL))
                } else {
                    lObj.put("serverTime", JSONObject.NULL)
                }
                lObj.put("atMs", l.optLong("at", 0L))
                loginsOut.put(k.lowercase(), lObj)
            }
        }

        // 5. Channel regions
        val regionsOut = JSONObject()
        val rawRegions = head.optJSONObject("channelRegions")
        if (rawRegions != null) {
            val keys = rawRegions.keys()
            while (keys.hasNext()) {
                val secret = keys.next()
                val region = rawRegions.optString(secret, "").trim()
                if (region.isNotEmpty()) {
                    regionsOut.put(secret.lowercase(), region)
                }
            }
        }

        val snap = JSONObject()
        snap.put("status", "disconnected")
        snap.put("selfInfo", JSONObject.NULL)
        snap.put("deviceInfo", JSONObject.NULL)
        snap.put("battery", JSONObject.NULL)
        snap.put("contacts", contactsArr)
        snap.put("channels", channelsArr)
        snap.put("messages", messagesObj)
        snap.put("unread", JSONObject())
        snap.put("focused", JSONObject.NULL)
        snap.put("error", JSONObject.NULL)
        snap.put("logins", loginsOut)
        snap.put("channelRegions", regionsOut)

        return Triple(snap.toString(), totalMessages, contactsArr.length() to channelsArr.length())
    }

    /**
     * Converts **every** non-empty radio extracted from Capacitor IndexedDB into a per-radio
     * `SessionSnapshot` JSON keyed by normalized radio key, plus the primary radio key to activate.
     */
    fun buildAllRadioSnapshots(
        extracted: Map<String, ExtractedRadioHistory>,
        localStorage: Map<String, String>
    ): PreparedRadioSnapshots {
        val snapshots = LinkedHashMap<String, String>()
        var totalContacts = 0
        var totalChannels = 0
        var totalMessages = 0

        for ((rawKey, history) in extracted) {
            val (snapJson, msgCount, cc) = buildSessionSnapshot(history)
            val contacts = cc.first
            val channels = cc.second
            if (contacts == 0 && channels == 0 && msgCount == 0) {
                val snapshot = JSONObject(snapJson)
                if (snapshot.getJSONObject("logins").length() == 0 && snapshot.getJSONObject("channelRegions").length() == 0) continue
            }
            val normKey = RadioDbStore.normalizeRadioKey(rawKey)
            require(normKey !in snapshots) { "Two legacy radios map to one native database" }
            snapshots[normKey] = snapJson
            totalContacts += contacts
            totalChannels += channels
            totalMessages += msgCount
        }

        val primaryKey = pickPrimaryRadioKey(extracted, localStorage)
            ?.let { RadioDbStore.normalizeRadioKey(it) }
            ?.takeIf { snapshots.isEmpty() || snapshots.containsKey(it) }
            ?: snapshots.keys.firstOrNull()

        return PreparedRadioSnapshots(
            snapshotsByRadioKey = snapshots,
            primaryRadioKey = primaryKey,
            totalContacts = totalContacts,
            totalChannels = totalChannels,
            totalMessages = totalMessages
        )
    }

    /**
     * Applies Capacitor WebView `localStorage` entries into native [AppSettingsStore], [DraftsStore],
     * [AttachmentsEngine], and `last_*` connection preferences without overwriting already-present
     * native state where possible.
     *
     * Returns `(settingsKeysApplied, draftsApplied)`.
     */
    fun applyLocalStorage(
        localStorage: Map<String, String>,
        prefs: SharedPreferences,
        context: Context? = null
    ): Pair<Int, Int> {
        if (localStorage.isEmpty()) return 0 to 0
        var applied = 0
        var draftsApplied = 0

        val validThemeIds = AllOmmeshThemes.map { it.id }.toSet()

        AppSettingsStore.update { cur ->
            var next = cur

            // Theme (`meshnet.theme` is stored as a raw string in localStorage, e.g. "system" or "one-dark")
            localStorage["meshnet.theme"]?.let { raw ->
                val rawTheme = unwrapJsonString(raw).trim()
                val v = if (rawTheme == "amber") "catppuccin-mocha" else rawTheme
                if (v == "system") {
                    next = next.copy(followSystemTheme = true)
                    applied += 1
                } else if (v in validThemeIds) {
                    next = next.copy(themeId = v, followSystemTheme = false)
                    applied += 1
                }
            }

            // Language (`meshnet.language` is stored as raw string "ru" / "en")
            localStorage["meshnet.language"]?.let { raw ->
                val v = unwrapJsonString(raw).trim().lowercase()
                if (v == OmmeshI18n.LANG_EN || v == OmmeshI18n.LANG_RU || v == OmmeshI18n.PREF_SYSTEM) {
                    next = next.copy(language = v)
                    applied += 1
                }
            }

            // Text size (`meshnet.textSize`: "system" or numeric step like "1.15")
            localStorage["meshnet.textSize"]?.let { raw ->
                val v = unwrapJsonString(raw).trim()
                if (v == "system") {
                    next = next.copy(followSystemTextSize = true)
                    applied += 1
                } else {
                    v.toDoubleOrNull()?.let { scale ->
                        val idx = closestTextStepIndex(scale)
                        next = next.copy(textScaleIdx = idx, followSystemTextSize = false)
                        applied += 1
                    }
                }
            }

            // Large emoji (`meshnet.jumboEmoji`: JSON boolean)
            parseJsonBoolean(localStorage["meshnet.jumboEmoji"])?.let { on ->
                next = next.copy(largeEmoji = on)
                applied += 1
            }

            // Chat background (`meshnet.chatBackground`: { background, strength, scale, chat })
            parseJsonObject(localStorage["meshnet.chatBackground"])?.let { obj ->
                val bg = sanitizeBackground(obj.optString("background", ""))
                val strength = obj.optInt("strength", next.bgStrength).coerceIn(0, 100)
                val scale = obj.optInt("scale", next.bgScale).coerceIn(80, 160)
                val overrides = LinkedHashMap(next.chatBackgroundOverrides)
                obj.optJSONObject("chat")?.let { chatMap ->
                    val keys = chatMap.keys()
                    while (keys.hasNext()) {
                        val cid = keys.next()
                        sanitizeBackground(chatMap.optString(cid, ""))?.let { b ->
                            overrides.putIfAbsent(cid, b)
                        }
                    }
                }
                next = next.copy(
                    chatBackground = bg ?: next.chatBackground,
                    bgStrength = strength,
                    bgScale = scale,
                    chatBackgroundOverrides = overrides
                )
                applied += 1
            }

            // Units
            localStorage["meshnet.units.pressure"]?.let { raw ->
                val v = unwrapJsonString(raw)
                if (v == OmmeshAppPrefs.UNIT_PRESSURE_HPA || v == OmmeshAppPrefs.UNIT_PRESSURE_MMHG) {
                    next = next.copy(unitPressure = v)
                    applied += 1
                }
            }
            localStorage["meshnet.units.temperature"]?.let { raw ->
                val v = unwrapJsonString(raw)
                if (v == OmmeshAppPrefs.UNIT_TEMP_C || v == OmmeshAppPrefs.UNIT_TEMP_F) {
                    next = next.copy(unitTemp = v)
                    applied += 1
                }
            }

            // Lookalikes (`meshnet.lookalikes`: { on, near, cursive, read })
            parseJsonObject(localStorage["meshnet.lookalikes"])?.let { obj ->
                next = next.copy(
                    lookalikesExact = obj.optBoolean("on", next.lookalikesExact),
                    lookalikesNear = obj.optBoolean("near", next.lookalikesNear),
                    lookalikesCursive = obj.optBoolean("cursive", next.lookalikesCursive),
                    readCyrillic = obj.optBoolean("read", next.readCyrillic)
                )
                applied += 1
            }

            // Link preview mode (`meshnet.linkPreview`: "auto" | "tap" | "off")
            localStorage["meshnet.linkPreview"]?.let { raw ->
                val v = unwrapJsonString(raw)
                if (v == OmmeshAppPrefs.PREVIEW_AUTO || v == OmmeshAppPrefs.PREVIEW_TAP || v == OmmeshAppPrefs.PREVIEW_OFF) {
                    next = next.copy(previewMode = v)
                    applied += 1
                }
            }

            // Open at unread (`meshnet.openAtUnread`)
            parseJsonBoolean(localStorage["meshnet.openAtUnread"])?.let { on ->
                next = next.copy(openAtUnread = on)
                applied += 1
            }

            // Send tries (`meshnet.sendTries`)
            localStorage["meshnet.sendTries"]?.trim()?.toIntOrNull()?.let { tries ->
                next = next.copy(sendTries = tries.coerceIn(OmmeshAppPrefs.SEND_TRIES_MIN, OmmeshAppPrefs.SEND_TRIES_MAX))
                applied += 1
            }

            // Chat order (`meshnet.chatOrder`: { order, channelsFirst })
            parseJsonObject(localStorage["meshnet.chatOrder"])?.let { obj ->
                val order = obj.optString("order", next.chatSortOrder)
                next = next.copy(
                    chatSortOrder = order.ifBlank { next.chatSortOrder },
                    chatChannelsFirst = obj.optBoolean("channelsFirst", next.chatChannelsFirst)
                )
                applied += 1
            }

            // Recent reactions (`meshnet.recentReactions`: string[])
            parseJsonArray(localStorage["meshnet.recentReactions"])?.let { arr ->
                val list = ArrayList<String>(arr.length())
                for (i in 0 until arr.length()) {
                    val emoji = arr.optString(i, "").trim()
                    if (emoji.isNotEmpty() && emoji !in list) list.add(emoji)
                }
                if (list.isNotEmpty()) {
                    next = next.copy(recentReactions = list)
                    applied += 1
                }
            }

            // Blocked senders (`meshnet.blocked`: { [id]: { name, at } })
            parseJsonObject(localStorage["meshnet.blocked"])?.let { obj ->
                val ids = LinkedHashSet(next.globalBlockedSenders)
                val meta = LinkedHashMap(next.blockedSenderMeta)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val id = keys.next().trim()
                    if (id.isEmpty()) continue
                    val entry = obj.optJSONObject(id)
                    val name = entry?.optString("name", id).orEmpty().ifBlank { id }
                    val at = entry?.optLong("at", 0L) ?: 0L
                    ids.add(id)
                    meta.putIfAbsent(id, BlockedSender(id = id, name = name, at = at))
                }
                next = next.copy(globalBlockedSenders = ids, blockedSenderMeta = meta)
                applied += 1
            }

            // Pinned chats (`meshnet.pins`: { [radioKey]: { [convId]: { at, name? } } })
            parseJsonObject(localStorage["meshnet.pins"])?.let { obj ->
                val pinned = LinkedHashMap(next.pinnedByRadio)
                val radioKeys = obj.keys()
                while (radioKeys.hasNext()) {
                    val rk = radioKeys.next().trim().lowercase()
                    val rPinsObj = obj.optJSONObject(rk) ?: continue
                    val map = LinkedHashMap(pinned[rk].orEmpty())
                    val cKeys = rPinsObj.keys()
                    while (cKeys.hasNext()) {
                        val cid = cKeys.next()
                        val pObj = rPinsObj.optJSONObject(cid) ?: continue
                        val at = pObj.optLong("at", 0L)
                        val name = optNonBlankString(pObj, "name")
                        map.putIfAbsent(cid, PinEntry(at = at, name = name))
                    }
                    pinned[rk] = map
                }
                next = next.copy(pinnedByRadio = pinned)
                applied += 1
            }

            // Notifications & quiet hours (`meshnet.notices`)
            parseJsonObject(localStorage["meshnet.notices"])?.let { obj ->
                val direct = obj.optBoolean("direct", next.directEnabled)
                val chats = obj.optString("chats", next.channelsLevel).ifBlank { next.channelsLevel }
                val nodes = obj.optString("nodes", next.nodesLevel).ifBlank { next.nodesLevel }
                val apps = obj.optBoolean("apps", next.appsEnabled)

                val sounds = obj.optJSONObject("sounds")
                val soundDirect = sounds?.optString("direct", next.soundDirect).orEmpty().ifBlank { next.soundDirect }
                val soundChats = sounds?.optString("chats", next.soundChats).orEmpty().ifBlank { next.soundChats }
                val soundNodes = sounds?.optString("nodes", next.soundNodes).orEmpty().ifBlank { next.soundNodes }
                val soundApps = sounds?.optString("apps", next.soundApps).orEmpty().ifBlank { next.soundApps }

                val perChat = LinkedHashMap(next.perChatNoticeLevel)
                val muted = LinkedHashSet(next.mutedChats)
                val muteUntil = LinkedHashMap(next.muteUntil)
                obj.optJSONObject("chat")?.let { chatMap ->
                    val keys = chatMap.keys()
                    while (keys.hasNext()) {
                        val cid = keys.next()
                        val lvl = chatMap.optString(cid, "").trim()
                        if (lvl.isNotEmpty()) {
                            perChat.putIfAbsent(cid, lvl)
                            if (lvl == OmmeshAppPrefs.LEVEL_OFF) muted.add(cid)
                        }
                    }
                }
                obj.optJSONObject("chatUntil")?.let { untilMap ->
                    val keys = untilMap.keys()
                    while (keys.hasNext()) {
                        val cid = keys.next()
                        val ts = untilMap.optLong(cid, 0L)
                        if (ts > 0L) muteUntil.putIfAbsent(cid, ts)
                    }
                }

                val perChatSound = LinkedHashMap(next.perChatSound)
                obj.optJSONObject("chatSound")?.let { map ->
                    val keys = map.keys()
                    while (keys.hasNext()) {
                        val cid = keys.next()
                        val s = map.optString(cid, "").trim()
                        if (s.isNotEmpty()) perChatSound.putIfAbsent(cid, s)
                    }
                }

                val perAppLevel = LinkedHashMap(next.perAppNoticeLevel)
                obj.optJSONObject("appLevel")?.let { map ->
                    val keys = map.keys()
                    while (keys.hasNext()) {
                        val aid = keys.next()
                        val l = map.optString(aid, "").trim()
                        if (l.isNotEmpty()) perAppLevel.putIfAbsent(aid, l)
                    }
                }

                val perAppSound = LinkedHashMap(next.perAppSound)
                obj.optJSONObject("appSound")?.let { map ->
                    val keys = map.keys()
                    while (keys.hasNext()) {
                        val aid = keys.next()
                        val s = map.optString(aid, "").trim()
                        if (s.isNotEmpty()) perAppSound.putIfAbsent(aid, s)
                    }
                }

                val q = obj.optJSONObject("quiet")
                var qManualMode = next.quietManualMode
                var qManualUntil = next.quietManualUntil
                var qNightEnabled = next.quietNightEnabled
                var qNightFrom = next.quietNightFromMin
                var qNightTo = next.quietNightToMin
                var qNightDays = next.quietNightDays
                var qCustomDays = next.quietNightCustomDays
                var qAwakeUntil = next.quietAwakeUntil
                var qAllowFav = next.quietAllowFavourites
                var qAllowMentions = next.quietAllowMentions

                if (q != null) {
                    val hand = q.optString("hand", "off")
                    qManualMode = hand
                    qManualUntil = when (hand) {
                        "always" -> OmmeshAppPrefs.QUIET_MANUAL_FOREVER
                        "off" -> 0L
                        else -> q.optLong("until", 0L)
                    }
                    qNightEnabled = q.optBoolean("nightly", qNightEnabled)
                    qNightFrom = q.optInt("from", qNightFrom).coerceIn(0, 24 * 60 - 1)
                    qNightTo = q.optInt("to", qNightTo).coerceIn(0, 24 * 60 - 1)
                    qAwakeUntil = q.optLong("awake", qAwakeUntil)
                    qAllowFav = q.optBoolean("favourites", qAllowFav)
                    qAllowMentions = q.optBoolean("mentions", qAllowMentions)
                    q.optJSONArray("days")?.let { daysArr ->
                        val daysSet = LinkedHashSet<Int>()
                        for (d in 0 until daysArr.length()) {
                            val dayVal = daysArr.optInt(d, -1)
                            if (dayVal in 0..6) daysSet.add(dayVal)
                        }
                        when (daysSet) {
                            setOf(0, 1, 2, 3, 4, 5, 6) -> {
                                qNightDays = OmmeshAppPrefs.QUIET_DAYS_ALL
                                qCustomDays = null
                            }
                            setOf(1, 2, 3, 4, 5) -> {
                                qNightDays = OmmeshAppPrefs.QUIET_DAYS_WEEKDAYS
                                qCustomDays = null
                            }
                            setOf(0, 6) -> {
                                qNightDays = OmmeshAppPrefs.QUIET_DAYS_WEEKENDS
                                qCustomDays = null
                            }
                            else -> if (daysSet.isNotEmpty()) qCustomDays = daysSet
                        }
                    }
                }

                next = next.copy(
                    directEnabled = direct,
                    channelsLevel = chats,
                    nodesLevel = nodes,
                    appsEnabled = apps,
                    soundDirect = soundDirect,
                    soundChats = soundChats,
                    soundNodes = soundNodes,
                    soundApps = soundApps,
                    perChatNoticeLevel = perChat,
                    perChatSound = perChatSound,
                    perAppNoticeLevel = perAppLevel,
                    perAppSound = perAppSound,
                    mutedChats = muted,
                    muteUntil = muteUntil,
                    quietManualMode = qManualMode,
                    quietManualUntil = qManualUntil,
                    quietNightEnabled = qNightEnabled,
                    quietNightFromMin = qNightFrom,
                    quietNightToMin = qNightTo,
                    quietNightDays = qNightDays,
                    quietNightCustomDays = qCustomDays,
                    quietAwakeUntil = qAwakeUntil,
                    quietAllowFavourites = qAllowFav,
                    quietAllowMentions = qAllowMentions
                )
                applied += 1
            }

            // Auto-connect, relay sharing, shared settings sync
            parseJsonBoolean(localStorage["meshnet.link.auto"])?.let { on ->
                next = next.copy(autoConnect = on)
                applied += 1
            }
            parseJsonBoolean(localStorage["meshnet.relay.on"])?.let { on ->
                next = next.copy(shareRadioEnabled = on)
                applied += 1
            }
            parseJsonBoolean(localStorage["meshnet.shared"])?.let { on ->
                next = next.copy(sharedSettingsEnabled = on)
                applied += 1
            }

            // Follow phone by radio (`meshnet.followPhone`: { [radioKey]: true })
            parseJsonObject(localStorage["meshnet.followPhone"])?.let { obj ->
                val set = LinkedHashSet(next.followPhoneByRadio)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val rk = keys.next().trim().lowercase()
                    if (obj.optBoolean(rk, false)) set.add(rk)
                }
                next = next.copy(followPhoneByRadio = set)
                applied += 1
            }

            // Last backup timestamps (`meshnet.backups`: { [radioKey]: epochMs })
            parseJsonObject(localStorage["meshnet.backups"])?.let { obj ->
                val map = LinkedHashMap(next.lastBackupAtByRadio)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val rk = keys.next().trim().lowercase()
                    val ts = obj.optLong(rk, 0L)
                    if (ts > 0L) map.putIfAbsent(rk, ts)
                }
                next = next.copy(lastBackupAtByRadio = map)
                applied += 1
            }

            // Seen news version (`meshnet.news.seen`)
            localStorage["meshnet.news.seen"]?.let { raw ->
                val v = unwrapJsonString(raw).trim()
                if (v.isNotEmpty() && next.seenNewsVersion.isNullOrBlank()) {
                    next = next.copy(seenNewsVersion = v)
                    applied += 1
                }
            }

            // Remembered BLE devices (`meshnet.ble.known`: FoundDevice[])
            parseJsonArray(localStorage["meshnet.ble.known"])?.let { arr ->
                val existing = LinkedHashMap<String, RememberedRadio>()
                for (r in next.rememberedBle) existing[r.address.uppercase()] = r
                for (i in 0 until arr.length()) {
                    val d = arr.optJSONObject(i) ?: continue
                    val addr = d.optString("id", "").trim()
                    val name = d.optString("name", "").trim()
                    if (addr.isEmpty() || name.isEmpty()) continue
                    val key = addr.uppercase()
                    if (!existing.containsKey(key)) {
                        existing[key] = RememberedRadio(
                            address = addr,
                            name = name,
                            detail = optNonBlankString(d, "detail"),
                            rssi = if (d.has("rssi") && !d.isNull("rssi")) d.optInt("rssi") else null,
                            radioKey = optNonBlankString(d, "radioKey")?.lowercase(),
                            isRelay = d.optString("role", "") == "phone"
                        )
                    }
                }
                next = next.copy(rememberedBle = existing.values.take(8))
                applied += 1
            }

            // Remembered TCP devices (`meshnet.tcp.known`: FoundDevice[])
            parseJsonArray(localStorage["meshnet.tcp.known"])?.let { arr ->
                val existing = LinkedHashMap<String, RememberedTcp>()
                for (r in next.rememberedTcp) existing[r.id] = r
                for (i in 0 until arr.length()) {
                    val d = arr.optJSONObject(i) ?: continue
                    val id = d.optString("id", "").trim()
                    val name = d.optString("name", id).trim()
                    val parsed = parseHostPort(id) ?: continue
                    if (!existing.containsKey(id)) {
                        existing[id] = RememberedTcp(
                            id = id,
                            host = parsed.first,
                            port = parsed.second,
                            name = name.ifEmpty { id },
                            radioKey = optNonBlankString(d, "radioKey")?.lowercase()
                        )
                    }
                }
                next = next.copy(rememberedTcp = existing.values.take(8))
                applied += 1
            }

            next
        }

        // Sync language into OmmeshI18n immediately if applied
        OmmeshI18n.setPreference(prefs, AppSettingsStore.current.language)

        // Last connected radio card (`meshnet.link.last` -> `last_kind`, `last_name`, ...)
        if (!prefs.contains("last_kind")) {
            parseJsonObject(localStorage["meshnet.link.last"])?.let { last ->
                val connectorId = last.optString("connectorId", "").lowercase()
                val dev = last.optJSONObject("device")
                val devId = dev?.optString("id", "")?.trim().orEmpty()
                val name = optNonBlankString(last, "radioName")
                    ?: optNonBlankString(dev, "name")
                    ?: devId
                val detail = optNonBlankString(dev, "detail").orEmpty()
                val isRelay = dev?.optString("role", "") == "phone"
                val editor = prefs.edit()
                var wrote = false
                when {
                    connectorId.contains("ble") && devId.isNotEmpty() -> {
                        editor.putString("last_kind", "ble")
                        editor.putString("last_name", name.ifEmpty { devId })
                        editor.putString("last_detail", detail.ifEmpty { devId })
                        editor.putString("last_addr", devId)
                        editor.putBoolean("last_is_relay", isRelay)
                        wrote = true
                    }
                    connectorId.contains("tcp") && devId.isNotEmpty() -> {
                        val hp = parseHostPort(devId)
                        if (hp != null) {
                            editor.putString("last_kind", "tcp")
                            editor.putString("last_name", name.ifEmpty { devId })
                            editor.putString("last_detail", detail.ifEmpty { devId })
                            editor.putString("last_host", hp.first)
                            editor.putInt("last_port", hp.second)
                            editor.putBoolean("last_is_relay", false)
                            wrote = true
                        }
                    }
                    connectorId == "demo" -> {
                        editor.putString("last_kind", if (isRelay) "demo_phone" else "demo")
                        editor.putString("last_name", name.ifEmpty { "MeshCore-demo" })
                        editor.putString("last_detail", detail)
                        editor.putBoolean("last_is_relay", isRelay)
                        wrote = true
                    }
                }
                if (wrote) {
                    editor.apply()
                    applied += 1
                }
            }
        }

        // Drafts (`meshnet.drafts`: { ["radioKey/convId"]: text })
        parseJsonObject(localStorage["meshnet.drafts"])?.let { draftsObj ->
            val keys = draftsObj.keys()
            while (keys.hasNext()) {
                val slot = keys.next()
                val text = draftsObj.optString(slot, "")
                val slash = slot.indexOf('/')
                if (slash > 0 && slash < slot.length - 1 && text.isNotBlank()) {
                    val rk = slot.substring(0, slash).lowercase()
                    val cid = slot.substring(slash + 1)
                    if (DraftsStore.get(rk, cid).isEmpty()) {
                        DraftsStore.set(rk, cid, text)
                        draftsApplied += 1
                    }
                }
            }
            if (draftsApplied > 0) {
                DraftsStore.flush()
            }
        }

        // Attachments S3 settings (`meshnet.attachments`)
        if (context != null) {
            parseJsonObject(localStorage["meshnet.attachments"])?.let { obj ->
                val curAtt = AttachmentsEngine.load(context)
                if (curAtt.endpoint.isEmpty() && curAtt.bucket.isEmpty()) {
                    val hasPathStyle = obj.has("pathStyle") && !obj.isNull("pathStyle")
                    AttachmentsEngine.update(context) {
                        it.copy(
                            enabled = obj.optBoolean("enabled", false),
                            endpoint = obj.optString("endpoint", ""),
                            bucket = obj.optString("bucket", ""),
                            region = obj.optString("region", ""),
                            accessKey = obj.optString("accessKey", ""),
                            secretKey = obj.optString("secretKey", ""),
                            publicBase = obj.optString("publicBase", ""),
                            pathStyle = if (hasPathStyle) obj.optBoolean("pathStyle", false) else null
                        )
                    }
                    applied += 1
                }
            }
        }

        applied += applyPerNodeLocalStorage(
            localStorage = localStorage,
            prefs = prefs,
            context = context
        )

        return applied to draftsApplied
    }

    /**
     * Migrates per-node & mesh-list Capacitor `localStorage` settings (`meshnet.batteryTypes`,
     * `meshnet.antennas`, `meshnet.nodeOrder.2` / `meshnet.nodeOrder`, `meshnet.tidy.<radioKey>`)
     * without overwriting entries already configured in native Android.
     *
     * Safe to run both during initial migration and as a non-destructive v3 backfill for users who
     * already upgraded on v1/v2 before these keys were included.
     */
    fun applyPerNodeLocalStorage(
        localStorage: Map<String, String>,
        prefs: SharedPreferences,
        context: Context? = null
    ): Int {
        if (localStorage.isEmpty()) return 0
        var applied = 0
        val validBatteryTypes = setOf("liion", "linear", "lifepo4", "naion", "lto1s", "lto2s", "none")

        // Battery chemistry per node (`meshnet.batteryTypes`: { [nodeKey]: BatteryType })
        parseJsonObject(localStorage["meshnet.batteryTypes"])?.let { obj ->
            val edit = prefs.edit()
            var changed = false
            val keys = obj.keys()
            while (keys.hasNext()) {
                val origKey = keys.next()
                val rawKey = origKey.trim().lowercase()
                if (rawKey.isEmpty()) continue
                val prefKey = "battery_type_$rawKey"
                if (prefs.contains(prefKey)) continue
                val rawType = obj.optString(origKey, "").trim().lowercase()
                val norm = when (rawType) {
                    "li-ion" -> "liion"
                    "na-ion" -> "naion"
                    "lto" -> "lto2s"
                    in validBatteryTypes -> rawType
                    else -> null
                }
                if (norm != null) {
                    edit.putString(prefKey, norm)
                    changed = true
                    applied += 1
                }
            }
            if (changed) edit.apply()
        }

        // Antenna heights per node (`meshnet.antennas`: { [nodeKey]: metres })
        parseJsonObject(localStorage["meshnet.antennas"])?.let { obj ->
            val edit = prefs.edit()
            var changed = false
            val keys = obj.keys()
            while (keys.hasNext()) {
                val origKey = keys.next()
                val rawKey = origKey.trim()
                if (rawKey.isEmpty()) continue
                val prefKey = "ant_h_$rawKey"
                if (prefs.contains(prefKey)) continue
                val metres = obj.optDouble(origKey, Double.NaN)
                if (metres.isFinite() && metres in 0.0..1000.0) {
                    edit.putFloat(prefKey, metres.toFloat())
                    changed = true
                    applied += 1
                }
            }
            if (changed) edit.apply()
        }

        // Mesh list sort order & favourites-first (`meshnet.nodeOrder.2` / `meshnet.nodeOrder`)
        if (context != null) {
            val savedOrderObj = parseJsonObject(localStorage["meshnet.nodeOrder.2"])
            val oldOrderObj = if (savedOrderObj == null) parseJsonObject(localStorage["meshnet.nodeOrder"]) else null
            val orderObj = savedOrderObj ?: oldOrderObj
            if (orderObj != null) {
                val mapPrefs = context.applicationContext.getSharedPreferences("ommesh_map_prefs", Context.MODE_PRIVATE)
                val edit = mapPrefs.edit()
                var changed = false
                if (!mapPrefs.contains("mesh_sort")) {
                    val webOrder = orderObj.optString("order", "").trim().lowercase()
                    val androidOrder = when (webOrder) {
                        "near" -> "nearest"
                        "heard", "name", "relays" -> webOrder
                        else -> null
                    }
                    if (androidOrder != null) {
                        edit.putString("mesh_sort", androidOrder)
                        changed = true
                        applied += 1
                    }
                }
                if (!mapPrefs.contains("mesh_fav_first") && savedOrderObj != null && savedOrderObj.has("pinned")) {
                    edit.putBoolean("mesh_fav_first", savedOrderObj.optBoolean("pinned", false))
                    changed = true
                    applied += 1
                }
                if (changed) edit.apply()
            }
        }

        // Auto-tidy rule per radio (`meshnet.tidy.<radioKey>`: number of days)
        val tidyEntries = LinkedHashMap<String, Int>()
        for ((k, raw) in localStorage) {
            if (!k.startsWith("meshnet.tidy.")) continue
            val rk = k.removePrefix("meshnet.tidy.").trim().lowercase()
            val days = raw.trim().toIntOrNull() ?: continue
            if (rk.isNotEmpty() && days > 0) {
                tidyEntries[rk] = days
            }
        }
        if (tidyEntries.isNotEmpty()) {
            AppSettingsStore.update { cur ->
                val merged = LinkedHashMap(cur.tidyRuleDaysByRadio)
                var changed = false
                for ((rk, days) in tidyEntries) {
                    if (!merged.containsKey(rk)) {
                        merged[rk] = days
                        changed = true
                        applied += 1
                    }
                }
                if (changed) cur.copy(tidyRuleDaysByRadio = merged) else cur
            }
        }

        return applied
    }

    private fun normalizeMessageStatus(raw: String): String = when (raw.trim().lowercase()) {
        "queued" -> "queued"
        "sending" -> "sending"
        "sent" -> "sent"
        "delivered" -> "delivered"
        "unheard" -> "unheard"
        "unconfirmed" -> "unconfirmed"
        "failed" -> "failed"
        else -> "delivered"
    }

    private fun sanitizeBackground(raw: String): String? {
        val v = raw.trim().lowercase()
        if (v in VALID_BACKGROUNDS) return v
        return LEGACY_BACKGROUNDS[v]
    }

    private fun closestTextStepIndex(scale: Double): Int {
        var bestIdx = 1
        var bestDiff = Double.MAX_VALUE
        for (i in TEXT_STEPS.indices) {
            val d = abs(TEXT_STEPS[i] - scale)
            if (d < bestDiff) {
                bestDiff = d
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun parseHostPort(raw: String): Pair<String, Int>? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        if (s.startsWith("[")) {
            val close = s.indexOf(']')
            if (close <= 1) return null
            val host = s.substring(1, close)
            val port = if (close + 1 < s.length && s[close + 1] == ':') {
                s.substring(close + 2).toIntOrNull() ?: AppSettingsStore.DEFAULT_TCP_PORT
            } else {
                AppSettingsStore.DEFAULT_TCP_PORT
            }
            return host to port.coerceIn(1, 65535)
        }
        val colon = s.lastIndexOf(':')
        if (colon > 0 && s.indexOf(':') == colon) {
            val host = s.substring(0, colon).trim()
            val port = s.substring(colon + 1).trim().toIntOrNull() ?: AppSettingsStore.DEFAULT_TCP_PORT
            if (host.isNotEmpty()) return host to port.coerceIn(1, 65535)
        }
        return s to AppSettingsStore.DEFAULT_TCP_PORT
    }

    private fun finiteDouble(v: Double): Double = if (v.isFinite()) v else 0.0

    private fun optNonBlankString(obj: JSONObject?, key: String): String? {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null
        return obj.optString(key, "").trim().takeIf { it.isNotEmpty() }
    }

    private fun copyU32Array(arr: JSONArray?): JSONArray? {
        if (arr == null || arr.length() == 0) return null
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            out.put(arr.optLong(i, 0L).coerceIn(0L, 0xFFFF_FFFFL))
        }
        return out
    }

    private fun unwrapJsonString(raw: String): String {
        val t = raw.trim()
        if (t.length >= 2 && t.startsWith('"') && t.endsWith('"')) {
            return runCatching { JSONArray("[$t]").getString(0) }.getOrDefault(t.substring(1, t.length - 1))
        }
        return t
    }

    private fun parseJsonBoolean(raw: String?): Boolean? = when (raw?.trim()?.lowercase()) {
        "true" -> true
        "false" -> false
        else -> null
    }

    private fun parseJsonObject(raw: String?): JSONObject? {
        if (raw.isNullOrBlank()) return null
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    private fun parseJsonArray(raw: String?): JSONArray? {
        if (raw.isNullOrBlank()) return null
        return runCatching { JSONArray(raw) }.getOrNull()
    }
}

/**
 * One-shot automatic migrator from the legacy Capacitor WebView client (`dev.cm4ker.meshnet`)
 * to the native Android client (`apps/android`).
 *
 * A clean install or a previously completed migration never instantiates Android WebView.
 * A failed attempt leaves the source alone; after repeated failures, an explicit retry is required.
 *
 * When upgrading in place over Capacitor, it spins up a single invisible `WebView` pointed at
 * Capacitor's offline origin (`https://localhost/__ommesh_migrate__`), streams IndexedDB `meshnet`
 * and `localStorage` out via `@JavascriptInterface`, imports them into per-radio SQLite files and
 * `AppSettingsStore`/`DraftsStore`/`AttachmentsEngine`, and immediately calls `webView.destroy()`.
 */
object CapacitorWebViewMigrator {
    private const val TAG = "OmmeshMigrator"
    private const val KEY_MIGRATED_V1 = "capacitor_migrated_v1"
    private const val KEY_MIGRATED_V2 = "capacitor_migrated_v2"
    private const val KEY_MIGRATED = "capacitor_migrated_v3"
    private const val KEY_ATTEMPTS = "capacitor_migration_attempts_v3"
    /** These describe the install's migration state, not user preferences. */
    internal fun ownsMigrationState(key: String): Boolean =
        key == KEY_MIGRATED_V1 || key == KEY_MIGRATED_V2 || key == KEY_MIGRATED || key == KEY_ATTEMPTS

    private const val MAX_ATTEMPTS = 3
    private const val MIGRATION_URL = "https://localhost/__ommesh_migrate__"
    private const val MIGRATION_LS_ONLY_URL = "https://localhost/__ommesh_migrate_ls__"
    private const val BRIDGE_NAME = "__ommeshMigrate"
    private const val EXTRACTION_TIMEOUT_MS = 20_000L
    private val migrationLock = Mutex()
    enum class State { NOT_NEEDED, AUTOMATIC, PAUSED }

    internal fun classify(done: Boolean, attempts: Int, hasSource: Boolean): State = when {
        done || !hasSource -> State.NOT_NEEDED
        attempts >= MAX_ATTEMPTS -> State.PAUSED
        else -> State.AUTOMATIC
    }

    /**
     * Fast filesystem-only check (never touches WebView).
     * Classifies eligible storage without opening it or marking the migration successful.
     */
    fun state(context: Context): State {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(AppSettingsStore.PREFS_NAME, Context.MODE_PRIVATE)
        val attempts = prefs.getInt(KEY_ATTEMPTS, 0)
        val done = prefs.getBoolean(KEY_MIGRATED, false)
        // Old v3 also wrote "done" after exhausted extraction. Do not silently
        // rerun successful migrations: only offer recovery for identifiable failures.
        if (done && (attempts < MAX_ATTEMPTS || prefs.getBoolean(KEY_MIGRATED_V2, false))) {
            return State.NOT_NEEDED
        }
        val dataDir = appCtx.filesDir.parentFile ?: return classify(false, attempts, true)
        val idbDir = File(dataDir, "app_webview/Default/IndexedDB")
        val lsDir = File(dataDir, "app_webview/Default/Local Storage")
        // A directory that cannot be listed is not known to be empty.
        fun mayHaveData(dir: File) = dir.exists() && (dir.listFiles()?.isNotEmpty() != false)
        val alreadyMigratedV2 = prefs.getBoolean(KEY_MIGRATED_V2, false)
        return classify(false, attempts, mayHaveData(lsDir) || (!alreadyMigratedV2 && mayHaveData(idbDir)))
    }

    /**
     * Runs the one-shot migration, destroying the temporary `WebView` as soon as extraction finishes.
     * Safe to call on any coroutine dispatcher; WebView creation and destruction are pinned to Main.
     */
    suspend fun runMigration(
        context: Context,
        controller: OmmeshController,
        prefs: SharedPreferences,
        manual: Boolean = false
    ): CapacitorMigrationResult = migrationLock.withLock {
        val appCtx = context.applicationContext
        val startingState = state(appCtx)
        if (startingState == State.NOT_NEEDED) {
            return@withLock CapacitorMigrationResult(attempted = false, succeeded = true)
        }
        if (startingState == State.PAUSED && !manual) {
            return@withLock CapacitorMigrationResult(false, false, error = "Automatic attempts paused")
        }
        val alreadyMigratedV2 = prefs.getBoolean(KEY_MIGRATED_V2, false)
        // A manual retry buys one attempt, not another batch of automatic attempts.
        val attempt = (prefs.getInt(KEY_ATTEMPTS, 0).coerceIn(0, MAX_ATTEMPTS) + 1).coerceAtMost(MAX_ATTEMPTS)
        if (!withContext(Dispatchers.IO) { prefs.edit().putInt(KEY_ATTEMPTS, attempt).commit() }) {
            return@withLock CapacitorMigrationResult(false, false, error = "Unable to save migration progress")
        }
        Log.i(
            TAG,
            "Starting one-shot Capacitor WebView migration (attempt $attempt/$MAX_ATTEMPTS, lsOnly=$alreadyMigratedV2)"
        )

        val extracted = extractFromWebView(appCtx, localStorageOnly = alreadyMigratedV2)
        if (extracted == null) {
            Log.w(TAG, "WebView extraction timed out or failed")
            return@withLock CapacitorMigrationResult(
                attempted = true,
                succeeded = false,
                error = "WebView extraction failed or timed out"
            )
        }

        try {
            withContext(NonCancellable + Dispatchers.IO) {
                val prepared = CapacitorMigrationConverter.buildAllRadioSnapshots(extracted.radios, extracted.localStorage)
                var radiosMigrated = 0
                if (prepared.snapshotsByRadioKey.isNotEmpty()) {
                    val done = CompletableDeferred<Pair<Int, Boolean>>()
                    controller.importMigratedRadios(prepared.snapshotsByRadioKey, prepared.primaryRadioKey) { count, ok ->
                        done.complete(count to ok)
                    }
                    // Do not race a still-running SQLite write with a retry or connection.
                    val (count, ok) = done.await()
                    if (!ok || count != prepared.snapshotsByRadioKey.size) {
                        return@withContext CapacitorMigrationResult(true, false, radiosMigrated = count,
                            error = "History could not be verified after reopening the database")
                    }
                    radiosMigrated = count
                }
                val alreadyMigratedSettings = prefs.getBoolean(KEY_MIGRATED_V1, false)
                val (settingsApplied, draftsApplied) = if (alreadyMigratedV2 || alreadyMigratedSettings) {
                    CapacitorMigrationConverter.applyPerNodeLocalStorage(
                        localStorage = extracted.localStorage,
                        prefs = prefs,
                        context = appCtx
                    ) to 0
                } else {
                    CapacitorMigrationConverter.applyLocalStorage(
                        localStorage = extracted.localStorage,
                        prefs = prefs,
                        context = appCtx
                    )
                }

                // The stores use apply() independently. Force a real, synchronous write to
                // each affected file (even if a previous commit failed after updating RAM).
                val local = extracted.localStorage
                val otherStores = buildList {
                    if ("meshnet.drafts" in local && !alreadyMigratedV2 && !alreadyMigratedSettings) add(DraftsStore.PREFS_NAME)
                    if ("meshnet.attachments" in local && !alreadyMigratedV2 && !alreadyMigratedSettings) add(AttachmentsEngine.PREFS_NAME)
                    if ("meshnet.nodeOrder.2" in local || "meshnet.nodeOrder" in local) add("ommesh_map_prefs")
                }
                for (name in otherStores) {
                    val store = appCtx.getSharedPreferences(name, Context.MODE_PRIVATE)
                    val stamp = "capacitor_import_checkpoint"
                    check(store.edit().putBoolean(stamp, !store.getBoolean(stamp, false)).commit())
                }
                val recorded = recordCompletion(prefs)
                CapacitorMigrationResult(true, recorded, prepared.primaryRadioKey, radiosMigrated,
                    prepared.totalContacts, prepared.totalChannels, prepared.totalMessages, settingsApplied, draftsApplied,
                    error = if (recorded) null else "Unable to save completion marker")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Import failed; legacy data left in place", e)
            CapacitorMigrationResult(true, false, error = "Import failed")
        }
    }

    internal fun recordCompletion(prefs: SharedPreferences): Boolean {
        val priorV2 = prefs.getBoolean(KEY_MIGRATED_V2, false)
        val priorV3 = prefs.getBoolean(KEY_MIGRATED, false)
        if (prefs.edit().putBoolean(KEY_MIGRATED_V2, true).putBoolean(KEY_MIGRATED, true).commit()) return true
        // SharedPreferences modifies RAM even when a disk commit fails. Undo that change
        // before a same-process manual retry checks the state and mistakenly skips import.
        prefs.edit().putBoolean(KEY_MIGRATED_V2, priorV2).putBoolean(KEY_MIGRATED, priorV3).apply()
        return false
    }

    private data class WebViewDump(
        val localStorage: Map<String, String>,
        val radios: Map<String, ExtractedRadioHistory>
    )

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun extractFromWebView(appCtx: Context, localStorageOnly: Boolean = false): WebViewDump? {
        val localStorageMap = ConcurrentHashMap<String, String>()
        val radioHeads = ConcurrentHashMap<String, Pair<String, Boolean>>()
        val radioChunks = ConcurrentHashMap<String, ConcurrentHashMap<Int, String>>()
        val completed = CompletableDeferred<Boolean>()
        val finished = AtomicBoolean(false)

        fun finish(ok: Boolean) {
            if (finished.compareAndSet(false, true)) {
                completed.complete(ok)
            }
        }

        val bridge = object {
            @JavascriptInterface
            fun onLocalStorage(json: String) {
                runCatching {
                    val obj = JSONObject(json)
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        localStorageMap[k] = obj.optString(k, "")
                    }
                }.onFailure { Log.w(TAG, "Failed to parse localStorage dump", it); finish(false) }
            }

            @JavascriptInterface
            fun onRadioMeta(radioKey: String, headJson: String, isLegacyWhole: Boolean) {
                if (radioKey.isNotBlank()) {
                    radioHeads[radioKey] = headJson to isLegacyWhole
                }
            }

            @JavascriptInterface
            fun onMessagesChunk(radioKey: String, partIndex: Int, chunkJson: String) {
                if (radioKey.isNotBlank()) {
                    radioChunks.getOrPut(radioKey) { ConcurrentHashMap() }[partIndex] = chunkJson
                }
            }

            @JavascriptInterface
            fun onDone() {
                finish(true)
            }

            @JavascriptInterface
            fun onError(message: String) {
                Log.w(TAG, "Migration JS error: $message")
                finish(false)
            }
        }

        var webView: WebView? = null
        try {
            withContext(Dispatchers.Main) {
                val wv = WebView(appCtx)
                webView = wv
                wv.settings.javaScriptEnabled = true
                wv.settings.domStorageEnabled = true
                @Suppress("DEPRECATION")
                wv.settings.databaseEnabled = true
                wv.settings.allowFileAccess = false
                wv.settings.allowContentAccess = false
                wv.addJavascriptInterface(bridge, BRIDGE_NAME)
                wv.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse {
                        val url = request?.url?.toString().orEmpty()
                        if (url == MIGRATION_URL) {
                            return WebResourceResponse(
                                "text/html",
                                "utf-8",
                                ByteArrayInputStream(MIGRATION_HTML.toByteArray(Charsets.UTF_8))
                            )
                        }
                        if (url == MIGRATION_LS_ONLY_URL) {
                            return WebResourceResponse(
                                "text/html",
                                "utf-8",
                                ByteArrayInputStream(MIGRATION_LS_ONLY_HTML.toByteArray(Charsets.UTF_8))
                            )
                        }
                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                }
                wv.loadUrl(if (localStorageOnly) MIGRATION_LS_ONLY_URL else MIGRATION_URL)
            }

            val ok = withTimeoutOrNull(EXTRACTION_TIMEOUT_MS) { completed.await() } ?: false
            if (!ok) return null

            val radios = LinkedHashMap<String, ExtractedRadioHistory>()
            for ((rk, meta) in radioHeads) {
                val chunks = radioChunks[rk]?.toMap().orEmpty()
                radios[rk] = ExtractedRadioHistory(
                    radioKey = rk,
                    headJson = meta.first,
                    messageChunks = chunks,
                    isLegacyWhole = meta.second
                )
            }
            return WebViewDump(
                localStorage = HashMap(localStorageMap),
                radios = radios
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Exception) {
            Log.e(TAG, "WebView extraction crashed", t)
            return null
        } finally {
            withContext(NonCancellable + Dispatchers.Main) {
                runCatching {
                    webView?.let { wv ->
                        wv.stopLoading()
                        wv.removeJavascriptInterface(BRIDGE_NAME)
                        wv.loadUrl("about:blank")
                        wv.destroy()
                    }
                }
                webView = null
            }
        }
    }

    /**
     * Minimal self-contained HTML+JS extractor served at Capacitor's exact origin (`https://localhost`)
     * so Chromium grants access to the existing `localStorage` and `IndexedDB("meshnet")`.
     */
    private val MIGRATION_HTML = """
        <!doctype html>
        <html><head><meta charset="utf-8"></head><body><script>
        (async function() {
          const bridge = window.$BRIDGE_NAME;
          if (!bridge) return;
          try {
            // 1. Export all meshnet.* keys from localStorage
            const ls = {};
            for (let i = 0; i < localStorage.length; i++) {
              const k = localStorage.key(i);
              if (k && k.startsWith("meshnet.")) {
                const v = localStorage.getItem(k);
                if (v !== null) ls[k] = v;
              }
            }
            bridge.onLocalStorage(JSON.stringify(ls));

            // 2. Open IndexedDB("meshnet") read-only if present
            const openReq = indexedDB.open("meshnet");
            let createdFresh = false;
            const db = await new Promise((resolve, reject) => {
              openReq.onupgradeneeded = event => {
                // With no version requested, oldVersion=0 means the DB does not exist.
                createdFresh = event.oldVersion === 0;
                try { openReq.transaction.abort(); } catch (err) { reject(err); }
              };
              openReq.onsuccess = () => resolve(openReq.result);
              openReq.onerror = () => (createdFresh && openReq.error && openReq.error.name === "AbortError")
                ? resolve(null) : reject(openReq.error || new Error("Cannot open history"));
              openReq.onblocked = () => reject(new Error("History database is busy"));
            });
            if (!db && createdFresh) { bridge.onDone(); return; }
            if (!db.objectStoreNames.contains("radios")) {
              db.close();
              throw new Error("Unrecognized history database");
            }

            const readReq = (req) => new Promise((resolve, reject) => {
              req.onsuccess = () => resolve(req.result);
              req.onerror = () => reject(req.error);
            });

            const allKeys = await (async () => {
              const tx = db.transaction("radios", "readonly");
              return (await readReq(tx.objectStore("radios").getAllKeys())).map(String);
            })();

            const radioSet = new Set();
            for (const k of allKeys) {
              if (k.startsWith("history:")) radioSet.add(k.slice("history:".length));
              else if (k.startsWith("messages:")) {
                const end = k.lastIndexOf(":");
                if (end > "messages:".length) radioSet.add(k.slice("messages:".length, end));
              } else if (!k.includes(":")) radioSet.add(k);
            }

            for (const rk of radioSet) {
              const tx = db.transaction("radios", "readonly");
              const store = tx.objectStore("radios");
              const [head, whole] = await Promise.all([
                readReq(store.get("history:" + rk)),
                readReq(store.get(rk))
              ]);

              if (head && typeof head === "object") {
                const parts = head.parts;
                if (!Number.isSafeInteger(parts) || parts < 0) throw new Error("Invalid history part count");
                bridge.onRadioMeta(rk, JSON.stringify(head), false);
                for (let n = 0; n < parts; n++) {
                  const ptx = db.transaction("radios", "readonly");
                  const partKey = "messages:" + rk + ":" + String(n).padStart(6, "0");
                  const chunk = await readReq(ptx.objectStore("radios").get(partKey));
                  if (!Array.isArray(chunk)) throw new Error("History part missing or unreadable");
                  bridge.onMessagesChunk(rk, n, JSON.stringify(chunk));
                }
              } else if (whole && typeof whole === "object") {
                bridge.onRadioMeta(rk, JSON.stringify(whole), true);
              } else {
                throw new Error("History record disappeared");
              }
            }

            try { db.close(); } catch (_) {}
            bridge.onDone();
          } catch (err) {
            bridge.onError(String(err && err.message ? err.message : err));
          }
        })();
        </script></body></html>
    """.trimIndent()

    private val MIGRATION_LS_ONLY_HTML = """
        <!doctype html>
        <html><head><meta charset="utf-8"></head><body><script>
        (function() {
          const bridge = window.$BRIDGE_NAME;
          if (!bridge) return;
          try {
            const ls = {};
            for (let i = 0; i < localStorage.length; i++) {
              const k = localStorage.key(i);
              if (k && k.startsWith("meshnet.")) {
                const v = localStorage.getItem(k);
                if (v !== null) ls[k] = v;
              }
            }
            bridge.onLocalStorage(JSON.stringify(ls));
            bridge.onDone();
          } catch (err) {
            bridge.onError(String(err && err.message ? err.message : err));
          }
        })();
        </script></body></html>
    """.trimIndent()
}
