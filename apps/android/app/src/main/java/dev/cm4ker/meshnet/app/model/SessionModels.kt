package dev.cm4ker.meshnet.app.model

import androidx.compose.runtime.Immutable
import dev.cm4ker.meshnet.core.FfiMessage
import org.json.JSONObject

enum class SessionStatus {
    DISCONNECTED,
    CONNECTING,
    SYNCING,
    READY;

    companion object {
        fun parse(raw: String?): SessionStatus = when (raw) {
            "connecting" -> CONNECTING
            "syncing" -> SYNCING
            "ready" -> READY
            else -> DISCONNECTED
        }
    }
}

@Immutable
data class SelfInfo(
    val advType: Int,
    val txPower: Int,
    val maxTxPower: Int,
    val publicKey: String,
    val lat: Double,
    val lon: Double,
    val frequencyKhz: Long,
    val bandwidthHz: Long,
    val spreadingFactor: Int,
    val codingRate: Int,
    val name: String,
    val telemetryModeBase: Int = 0,
    val telemetryModeLocation: Int = 0,
    val telemetryModeEnvironment: Int = 0
)

@Immutable
data class DeviceInfo(
    val firmwareVerCode: Int,
    val maxContacts: Int,
    val maxChannels: Int,
    val buildDate: String,
    val manufacturer: String,
    val firmwareVersion: String,
    val repeatEnabled: Boolean? = null,
    val pathHashMode: Int? = null
)

@Immutable
data class OwnStats(
    val uptimeSecs: Long? = null,
    val noiseFloor: Int? = null,
    val lastRssi: Int? = null,
    val lastSnr: Double? = null,
    val txAirSecs: Long? = null,
    val rxAirSecs: Long? = null,
    val packetsRecv: Long? = null,
    val packetsSent: Long? = null,
    val recvErrors: Long? = null,
    val atMs: Long = 0L
)

@Immutable
data class LppReadingRecord(
    val channel: Int,
    val type: String,
    val value: Double? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val alt: Double? = null,
    val x: Double? = null,
    val y: Double? = null,
    val z: Double? = null
)

@Immutable
data class TelemetryRecord(
    val readings: List<LppReadingRecord> = emptyList(),
    val atMs: Long = 0L
)

@Immutable
data class BatteryInfo(
    val batteryMv: Int,
    val storageUsedKb: Long,
    val storageTotalKb: Long
) {
    val percent: Int
        get() = (((batteryMv - 3300).toFloat() / (4200 - 3300)) * 100f).toInt().coerceIn(0, 100)
}

@Immutable
data class ContactRecord(
    val publicKey: String,
    val type: Int,
    val flags: Int,
    val outPathLen: Int,
    val outPath: String,
    val name: String,
    val lastAdvert: Long,
    val lat: Double,
    val lon: Double,
    val lastMod: Long,
    val pathSince: Long? = null
) {
    val conversationId: String get() = "c:${publicKey.lowercase()}"

    val typeLabel: String
        get() = when (type) {
            1 -> "Chat"
            2 -> "Repeater"
            3 -> "Room"
            4 -> "Sensor"
            else -> "Node"
        }
}

@Immutable
data class RoutePolicyRecord(
    val flood: Boolean = false,
    val manual: String? = null,
    val resetAfterMin: Int? = null
)

@Immutable
data class RoutingConfigRecord(
    val resetAfterMin: Int? = null,
    val nodesToo: Boolean = false,
    val contacts: Map<String, RoutePolicyRecord> = emptyMap()
)

@Immutable
data class NeighbourRecord(
    val prefixHex: String,
    val heardSecsAgo: Long,
    val snr: Double
)

@Immutable
data class NodeNeighboursMeta(
    val total: Int = 0,
    val atMs: Long = 0L
)

@Immutable
data class TraceRecord(
    val tag: Long,
    val pathHex: String,
    val hashesHex: String,
    val snrs: List<Double>,
    val rttMs: Long? = null,
    val atMs: Long
)

@Immutable
data class PathDiscoveryRecord(
    val key: String,
    val outPathLen: Int,
    val outPath: String,
    val inPathLen: Int,
    val inPath: String,
    val changed: Boolean,
    val kept: Boolean,
    val atMs: Long
)

@Immutable
data class AdvertPathRecord(
    val key: String,
    val receivedAt: Long,
    val pathLen: Int,
    val path: String,
    val atMs: Long
)

@Immutable
data class AirPacketRecord(
    val atMs: Long,
    val snr: Double,
    val rssi: Int,
    val routeType: Int,
    val payloadType: Int,
    val hops: Int,
    val size: Int,
    val rawHex: String,
    val flood: Boolean = false,
    val pathHashes: List<String> = emptyList(),
    val originKey: String? = null
)

@Immutable
data class ChannelRecord(
    val index: Int,
    val name: String,
    val secret: String
) {
    val conversationId: String get() = "ch:$index"
}

enum class MessageDirection { IN, OUT }

enum class MessageStatus { SENDING, SENT, DELIVERED, FAILED }

@Immutable
data class ReactionRecord(
    val emoji: String,
    val by: String,
    val stamp: Long = 0L,
    val mine: Boolean = false
)

@Immutable
data class ReactionGroup(
    val emoji: String,
    val count: Int,
    val mine: Boolean,
    val names: List<String>
)

fun isOwnReaction(r: ReactionRecord, selfName: String?): Boolean =
    r.mine || (!selfName.isNullOrBlank() && r.by == selfName)

fun ownReactionEmoji(reactions: List<ReactionRecord>, selfName: String?): String? =
    reactions.firstOrNull { isOwnReaction(it, selfName) }?.emoji

fun groupReactions(reactions: List<ReactionRecord>, selfName: String?): List<ReactionGroup> {
    if (reactions.isEmpty()) return emptyList()
    val order = LinkedHashMap<String, MutableList<ReactionRecord>>()
    for (r in reactions) {
        order.getOrPut(r.emoji) { ArrayList(2) }.add(r)
    }
    return order.map { (emoji, list) ->
        var mine = false
        val names = ArrayList<String>(list.size)
        for (r in list) {
            if (isOwnReaction(r, selfName)) {
                mine = true
            } else if (r.by.isNotBlank() && r.by !in names) {
                names.add(r.by)
            }
        }
        ReactionGroup(
            emoji = emoji,
            count = list.size,
            mine = mine,
            names = names
        )
    }
}

@Immutable
data class MessageRecord(
    val id: String,
    val conversation: String,
    val direction: MessageDirection,
    val text: String,
    val senderName: String?,
    val timestamp: Long,
    val receivedAt: Long,
    val snr: Double?,
    val hops: Int?,
    val status: MessageStatus,
    val ackTag: Long?,
    val roundTripMs: Long?,
    val error: String?,
    val reactions: List<ReactionRecord> = emptyList()
) {
    companion object {
        fun fromFfi(m: FfiMessage): MessageRecord = MessageRecord(
            id = m.id,
            conversation = m.conversation,
            direction = if (m.isOut) MessageDirection.OUT else MessageDirection.IN,
            text = m.text,
            senderName = m.senderName,
            timestamp = m.timestamp.toLong(),
            receivedAt = m.receivedAt,
            snr = m.snr,
            hops = m.hops?.toInt(),
            status = when (m.status.toInt()) {
                0 -> MessageStatus.SENDING
                1 -> MessageStatus.SENT
                3 -> MessageStatus.FAILED
                else -> MessageStatus.DELIVERED
            },
            ackTag = m.ackTag?.toLong(),
            roundTripMs = m.roundTripMs?.toLong(),
            error = m.error,
            reactions = if (m.reactions.isEmpty()) {
                emptyList()
            } else {
                m.reactions.map { r ->
                    ReactionRecord(
                        emoji = r.emoji,
                        by = r.by,
                        stamp = r.stamp.toLong(),
                        mine = r.mine
                    )
                }
            }
        )
    }
}

@Immutable
data class LoginRecord(
    val ok: Boolean,
    val role: Int?,
    val atMs: Long
)

@Immutable
data class ConsoleEntryRecord(
    val id: String,
    val command: String,
    val tag: String = "",
    val reply: String?,
    val status: String,
    val error: String? = null,
    val atMs: Long
)

@Immutable
data class McrsInfo(
    val version: Int = 0,
    val board: Int = 0,
    val role: Int = 0,
    val counter: Long = 0,
    val caps: Long = 0,
    val productVersion: String = ""
) {
    val supportsPeerData: Boolean get() = (caps and (1L shl 16)) != 0L
}

data class PeerDataPacket(
    val senderPrefix: String,
    val appId: Int,
    val payload: ByteArray,
    val timestamp: Long,
    val snr: Double,
    val hops: Int?
)

data class PeerDataDelivery(
    val packetId: String,
    val appId: Int,
    val peerPrefix: String,
    val status: String,
    val attempt: Int,
    val flood: Boolean? = null,
    val estTimeoutMs: Long? = null,
    val rttMs: Long? = null,
    val retryAfterMs: Long? = null,
    val reason: String? = null,
    val error: String? = null
)

data class PeerDataSendOptions(
    val retry: Boolean = true,
    val maxAttempts: Int? = null,
    val replaceKey: String? = null,
    val directOnly: Boolean = false
)

data class PeerDataSendOutcome(
    val packetId: String,
    val flood: Boolean,
    val estTimeoutMs: Long,
    val queued: Boolean,
    val coalesced: Boolean
)

data class PeerDataRouteStatus(
    val contactKey: String,
    val peerPrefix: String,
    val mode: String,
    val hops: Int?,
    val manual: Boolean,
    val healthy: Boolean,
    val floodCooldownRemainingMs: Long,
    val queuedCount: Int,
    val airtimeWaitMs: Long,
    val channelBusy: Boolean
)

@Immutable
data class SessionSnapshot(
    val status: SessionStatus = SessionStatus.DISCONNECTED,
    val selfInfo: SelfInfo? = null,
    val deviceInfo: DeviceInfo? = null,
    val mcrs: McrsInfo? = null,
    val battery: BatteryInfo? = null,
    val contacts: List<ContactRecord> = emptyList(),
    val channels: List<ChannelRecord> = emptyList(),
    val messages: Map<String, List<MessageRecord>> = emptyMap(),
    val unread: Map<String, Int> = emptyMap(),
    val unreadReactions: Map<String, String> = emptyMap(),
    val focused: String? = null,
    val error: String? = null,
    val logins: Map<String, LoginRecord> = emptyMap(),
    val consoles: Map<String, List<ConsoleEntryRecord>> = emptyMap(),
    val ownStats: OwnStats = OwnStats(),
    val telemetry: Map<String, TelemetryRecord> = emptyMap(),
    val floodRegion: String? = null,
    val routing: RoutingConfigRecord = RoutingConfigRecord(),
    val nodeNeighbours: Map<String, List<NeighbourRecord>> = emptyMap(),
    val nodeNeighboursMeta: Map<String, NodeNeighboursMeta> = emptyMap(),
    val lastTrace: TraceRecord? = null,
    val lastPathDiscovery: PathDiscoveryRecord? = null,
    val advertPaths: Map<String, AdvertPathRecord> = emptyMap(),
    val airPackets: List<AirPacketRecord> = emptyList()
) {
    val totalUnread: Int get() = unread.values.sum()
    val supportsMiniApps: Boolean get() = mcrs != null && mcrs.version >= 2 && mcrs.supportsPeerData

    companion object {
        private fun JSONObject.optNullableString(key: String): String? =
            if (isNull(key)) null else optString(key).ifEmpty { null }

        fun fromMetaJson(
            json: String,
            messages: Map<String, List<MessageRecord>>
        ): SessionSnapshot {
            val root = runCatching { JSONObject(json) }.getOrNull()
                ?: return SessionSnapshot(messages = messages)
            return parseMeta(root, messages)
        }

        fun fromJson(json: String): SessionSnapshot {
            val root = runCatching { JSONObject(json) }.getOrNull() ?: return SessionSnapshot()
            val messages = mutableMapOf<String, List<MessageRecord>>()
            root.optJSONObject("messages")?.let { mapObj ->
                val keys = mapObj.keys()
                while (keys.hasNext()) {
                    val conv = keys.next()
                    val arr = mapObj.optJSONArray(conv) ?: continue
                    val list = ArrayList<MessageRecord>(arr.length())
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        list.add(
                            MessageRecord(
                                id = o.optString("id"),
                                conversation = o.optString("conversation", conv),
                                direction = if (o.optString("direction") == "out") {
                                    MessageDirection.OUT
                                } else {
                                    MessageDirection.IN
                                },
                                text = o.optString("text"),
                                senderName = o.optNullableString("senderName"),
                                timestamp = o.optLong("timestamp"),
                                receivedAt = o.optLong("receivedAt"),
                                snr = if (o.isNull("snr")) null else o.optDouble("snr"),
                                hops = if (o.isNull("hops")) null else o.optInt("hops"),
                                status = when (o.optString("status")) {
                                    "sending" -> MessageStatus.SENDING
                                    "sent" -> MessageStatus.SENT
                                    "failed" -> MessageStatus.FAILED
                                    else -> MessageStatus.DELIVERED
                                },
                                ackTag = if (o.isNull("ackTag")) null else o.optLong("ackTag"),
                                roundTripMs = if (o.isNull("roundTripMs")) null else o.optLong("roundTripMs"),
                                error = o.optNullableString("error"),
                                reactions = buildList {
                                    val rArr = o.optJSONArray("reactions")
                                    if (rArr != null) {
                                        for (ri in 0 until rArr.length()) {
                                            val ro = rArr.optJSONObject(ri) ?: continue
                                            val emoji = ro.optString("emoji")
                                            if (emoji.isNotEmpty()) {
                                                add(
                                                    ReactionRecord(
                                                        emoji = emoji,
                                                        by = ro.optString("by"),
                                                        stamp = ro.optLong("stamp", 0L),
                                                        mine = ro.optBoolean("mine", false)
                                                    )
                                                )
                                            }
                                        }
                                    }
                                }
                            )
                        )
                    }
                    messages[conv] = ChunkedMessageList.fromList(list)
                }
            }
            return parseMeta(root, messages)
        }

        private fun parseMeta(
            root: JSONObject,
            messages: Map<String, List<MessageRecord>>
        ): SessionSnapshot {
            val selfInfo = root.optJSONObject("selfInfo")?.let { o ->
                SelfInfo(
                    advType = o.optInt("advType"),
                    txPower = o.optInt("txPower"),
                    maxTxPower = o.optInt("maxTxPower"),
                    publicKey = o.optString("publicKey"),
                    lat = o.optDouble("lat", 0.0),
                    lon = o.optDouble("lon", 0.0),
                    frequencyKhz = o.optLong("frequencyKhz"),
                    bandwidthHz = o.optLong("bandwidthHz"),
                    spreadingFactor = o.optInt("spreadingFactor"),
                    codingRate = o.optInt("codingRate"),
                    name = o.optString("name"),
                    telemetryModeBase = o.optInt("telemetryModeBase", 0),
                    telemetryModeLocation = o.optInt("telemetryModeLocation", 0),
                    telemetryModeEnvironment = o.optInt("telemetryModeEnvironment", 0)
                )
            }
            val deviceInfo = root.optJSONObject("deviceInfo")?.let { o ->
                DeviceInfo(
                    firmwareVerCode = o.optInt("firmwareVerCode"),
                    maxContacts = o.optInt("maxContacts"),
                    maxChannels = o.optInt("maxChannels"),
                    buildDate = o.optString("buildDate"),
                    manufacturer = o.optString("manufacturer"),
                    firmwareVersion = o.optString("firmwareVersion"),
                    repeatEnabled = if (o.isNull("repeatEnabled") || !o.has("repeatEnabled")) null else o.optBoolean("repeatEnabled"),
                    pathHashMode = if (o.isNull("pathHashMode") || !o.has("pathHashMode")) null else o.optInt("pathHashMode")
                )
            }
            val mcrs = root.optJSONObject("mcrs")?.let { o ->
                McrsInfo(
                    version = o.optInt("version"),
                    board = o.optInt("board"),
                    role = o.optInt("role"),
                    counter = o.optLong("counter"),
                    caps = o.optLong("caps"),
                    productVersion = o.optString("productVersion")
                )
            }
            val battery = root.optJSONObject("battery")?.let { o ->
                BatteryInfo(
                    batteryMv = o.optInt("batteryMv"),
                    storageUsedKb = o.optLong("storageUsedKb"),
                    storageTotalKb = o.optLong("storageTotalKb")
                )
            }
            val contacts = buildList {
                val arr = root.optJSONArray("contacts")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            ContactRecord(
                                publicKey = o.optString("publicKey"),
                                type = o.optInt("type"),
                                flags = o.optInt("flags"),
                                outPathLen = o.optInt("outPathLen"),
                                outPath = o.optString("outPath"),
                                name = o.optString("name"),
                                lastAdvert = o.optLong("lastAdvert"),
                                lat = o.optDouble("lat", 0.0),
                                lon = o.optDouble("lon", 0.0),
                                lastMod = o.optLong("lastMod"),
                                pathSince = if (o.has("pathSince") && !o.isNull("pathSince")) o.optLong("pathSince") else null
                            )
                        )
                    }
                }
            }
            val channels = buildList {
                val arr = root.optJSONArray("channels")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            ChannelRecord(
                                index = o.optInt("index"),
                                name = o.optString("name"),
                                secret = o.optString("secret")
                            )
                        )
                    }
                }
            }
            val unread = mutableMapOf<String, Int>()
            root.optJSONObject("unread")?.let { mapObj ->
                val keys = mapObj.keys()
                while (keys.hasNext()) {
                    val conv = keys.next()
                    unread[conv] = mapObj.optInt(conv)
                }
            }
            val unreadReactions = mutableMapOf<String, String>()
            root.optJSONObject("unreadReactions")?.let { mapObj ->
                val keys = mapObj.keys()
                while (keys.hasNext()) {
                    val conv = keys.next()
                    val msgId = mapObj.optString(conv)
                    if (msgId.isNotEmpty()) unreadReactions[conv] = msgId
                }
            }
            val logins = mutableMapOf<String, LoginRecord>()
            root.optJSONObject("logins")?.let { mapObj ->
                val keys = mapObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val o = mapObj.optJSONObject(k) ?: continue
                    logins[k] = LoginRecord(
                        ok = o.optBoolean("ok", false),
                        role = if (o.isNull("role")) null else o.optInt("role"),
                        atMs = o.optLong("atMs", 0L)
                    )
                }
            }
            val consoles = mutableMapOf<String, List<ConsoleEntryRecord>>()
            root.optJSONObject("consoles")?.let { mapObj ->
                val keys = mapObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val arr = mapObj.optJSONArray(k) ?: continue
                    consoles[k] = buildList {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            add(
                                ConsoleEntryRecord(
                                    id = o.optString("id"),
                                    command = o.optString("command"),
                                    tag = o.optString("tag", ""),
                                    reply = o.optNullableString("reply"),
                                    status = o.optString("status", "done"),
                                    error = o.optNullableString("error"),
                                    atMs = o.optLong("atMs", 0L)
                                )
                            )
                        }
                    }
                }
            }
            val ownStats = root.optJSONObject("ownStats")?.let { o ->
                OwnStats(
                    uptimeSecs = if (o.isNull("uptimeSecs") || !o.has("uptimeSecs")) null else o.optLong("uptimeSecs"),
                    noiseFloor = if (o.isNull("noiseFloor") || !o.has("noiseFloor")) null else o.optInt("noiseFloor"),
                    lastRssi = if (o.isNull("lastRssi") || !o.has("lastRssi")) null else o.optInt("lastRssi"),
                    lastSnr = if (o.isNull("lastSnr") || !o.has("lastSnr")) null else o.optDouble("lastSnr"),
                    txAirSecs = if (o.isNull("txAirSecs") || !o.has("txAirSecs")) null else o.optLong("txAirSecs"),
                    rxAirSecs = if (o.isNull("rxAirSecs") || !o.has("rxAirSecs")) null else o.optLong("rxAirSecs"),
                    packetsRecv = if (o.isNull("packetsRecv") || !o.has("packetsRecv")) null else o.optLong("packetsRecv"),
                    packetsSent = if (o.isNull("packetsSent") || !o.has("packetsSent")) null else o.optLong("packetsSent"),
                    recvErrors = if (o.isNull("recvErrors") || !o.has("recvErrors")) null else o.optLong("recvErrors"),
                    atMs = o.optLong("atMs", 0L)
                )
            } ?: OwnStats()
            val telemetry = mutableMapOf<String, TelemetryRecord>()
            root.optJSONObject("telemetry")?.let { mapObj ->
                val keys = mapObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val recObj = mapObj.optJSONObject(k) ?: continue
                    val arr = recObj.optJSONArray("readings")
                    val readings = buildList {
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val ro = arr.optJSONObject(i) ?: continue
                                val type = ro.optString("type")
                                val ch = ro.optInt("channel", 1)
                                val numValue = when (type) {
                                    "temperature" -> ro.optDouble("celsius")
                                    "humidity", "percentage" -> ro.optDouble("percent")
                                    "barometer" -> ro.optDouble("hpa")
                                    "voltage" -> ro.optDouble("volts")
                                    "current" -> ro.optDouble("amps")
                                    "luminosity" -> ro.optDouble("lux")
                                    "power" -> ro.optDouble("watts")
                                    "energy" -> ro.optDouble("kwh")
                                    "altitude", "distance" -> ro.optDouble("meters")
                                    "concentration" -> ro.optDouble("ppm")
                                    "frequency" -> ro.optDouble("hz")
                                    "direction" -> ro.optDouble("degrees")
                                    "unixTime" -> ro.optDouble("seconds")
                                    else -> if (ro.has("value") && !ro.isNull("value")) ro.optDouble("value") else Double.NaN
                                }.takeUnless { it.isNaN() }
                                add(
                                    LppReadingRecord(
                                        channel = ch,
                                        type = type,
                                        value = numValue,
                                        lat = if (type == "gps") ro.optDouble("lat").takeUnless { it.isNaN() } else null,
                                        lon = if (type == "gps") ro.optDouble("lon").takeUnless { it.isNaN() } else null,
                                        alt = if (type == "gps") ro.optDouble("alt").takeUnless { it.isNaN() } else null,
                                        x = if (ro.has("x") && !ro.isNull("x")) ro.optDouble("x") else null,
                                        y = if (ro.has("y") && !ro.isNull("y")) ro.optDouble("y") else null,
                                        z = if (ro.has("z") && !ro.isNull("z")) ro.optDouble("z") else null
                                    )
                                )
                            }
                        }
                    }
                    telemetry[k] = TelemetryRecord(
                        readings = readings,
                        atMs = recObj.optLong("atMs", 0L)
                    )
                }
            }
            val routing = root.optJSONObject("routing")?.let { rObj ->
                val contactPolicies = mutableMapOf<String, RoutePolicyRecord>()
                rObj.optJSONObject("contacts")?.let { cMap ->
                    val keys = cMap.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val po = cMap.optJSONObject(k) ?: continue
                        contactPolicies[k.lowercase()] = RoutePolicyRecord(
                            flood = po.optBoolean("flood", false),
                            manual = po.optNullableString("manual"),
                            resetAfterMin = if (po.has("resetAfterMin") && !po.isNull("resetAfterMin")) {
                                po.optInt("resetAfterMin")
                            } else null
                        )
                    }
                }
                RoutingConfigRecord(
                    resetAfterMin = if (rObj.has("resetAfterMin") && !rObj.isNull("resetAfterMin")) {
                        rObj.optInt("resetAfterMin")
                    } else null,
                    nodesToo = rObj.optBoolean("nodesToo", false),
                    contacts = contactPolicies
                )
            } ?: RoutingConfigRecord()

            val nodeNeighbours = mutableMapOf<String, List<NeighbourRecord>>()
            root.optJSONObject("nodeNeighbours")?.let { mapObj ->
                val keys = mapObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val arr = mapObj.optJSONArray(k) ?: continue
                    nodeNeighbours[k.lowercase()] = buildList {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            add(
                                NeighbourRecord(
                                    prefixHex = o.optString("prefixHex").lowercase(),
                                    heardSecsAgo = o.optLong("heardSecsAgo", 0L),
                                    snr = o.optDouble("snr", 0.0)
                                )
                            )
                        }
                    }
                }
            }

            val nodeNeighboursMeta = mutableMapOf<String, NodeNeighboursMeta>()
            root.optJSONObject("nodeNeighboursMeta")?.let { mapObj ->
                val keys = mapObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val o = mapObj.optJSONObject(k) ?: continue
                    nodeNeighboursMeta[k.lowercase()] = NodeNeighboursMeta(
                        total = o.optInt("total", 0),
                        atMs = o.optLong("atMs", 0L)
                    )
                }
            }

            val lastTrace = root.optJSONObject("lastTrace")?.let { o ->
                val snrArr = o.optJSONArray("snrs")
                val snrs = buildList {
                    if (snrArr != null) {
                        for (i in 0 until snrArr.length()) add(snrArr.optDouble(i, 0.0))
                    }
                }
                TraceRecord(
                    tag = o.optLong("tag", 0L),
                    pathHex = o.optString("pathHex").lowercase(),
                    hashesHex = o.optString("hashesHex").lowercase(),
                    snrs = snrs,
                    rttMs = if (o.has("rttMs") && !o.isNull("rttMs")) o.optLong("rttMs") else null,
                    atMs = o.optLong("atMs", 0L)
                )
            }

            val lastPathDiscovery = root.optJSONObject("lastPathDiscovery")?.let { o ->
                PathDiscoveryRecord(
                    key = o.optString("key").lowercase(),
                    outPathLen = o.optInt("outPathLen", 0xFF),
                    outPath = o.optString("outPath").lowercase(),
                    inPathLen = o.optInt("inPathLen", 0xFF),
                    inPath = o.optString("inPath").lowercase(),
                    changed = o.optBoolean("changed", false),
                    kept = o.optBoolean("kept", false),
                    atMs = o.optLong("atMs", 0L)
                )
            }

            val advertPaths = mutableMapOf<String, AdvertPathRecord>()
            root.optJSONObject("advertPaths")?.let { mapObj ->
                val keys = mapObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val o = mapObj.optJSONObject(k) ?: continue
                    advertPaths[k.lowercase()] = AdvertPathRecord(
                        key = o.optString("key", k).lowercase(),
                        receivedAt = o.optLong("receivedAt", 0L),
                        pathLen = o.optInt("pathLen", 0xFF),
                        path = o.optString("path").lowercase(),
                        atMs = o.optLong("atMs", 0L)
                    )
                }
            }

            val airPackets = buildList {
                val arr = root.optJSONArray("airPackets")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val phArr = o.optJSONArray("pathHashes")
                        val phList = buildList {
                            if (phArr != null) {
                                for (j in 0 until phArr.length()) {
                                    val s = phArr.optString(j)
                                    if (s.isNotEmpty()) add(s.lowercase())
                                }
                            }
                        }
                        add(
                            AirPacketRecord(
                                atMs = o.optLong("atMs", 0L),
                                snr = o.optDouble("snr", 0.0),
                                rssi = o.optInt("rssi", 0),
                                routeType = o.optInt("routeType", 0),
                                payloadType = o.optInt("payloadType", 0),
                                hops = o.optInt("hops", 0),
                                size = o.optInt("size", 0),
                                rawHex = o.optString("rawHex").lowercase(),
                                flood = o.optBoolean("flood", false),
                                pathHashes = phList,
                                originKey = o.optNullableString("originKey")?.lowercase()
                            )
                        )
                    }
                }
            }

            return SessionSnapshot(
                status = SessionStatus.parse(root.optString("status")),
                selfInfo = selfInfo,
                deviceInfo = deviceInfo,
                mcrs = mcrs,
                battery = battery,
                contacts = contacts,
                channels = channels,
                messages = messages,
                unread = unread,
                unreadReactions = unreadReactions,
                focused = root.optNullableString("focused"),
                error = root.optNullableString("error"),
                logins = logins,
                consoles = consoles,
                ownStats = ownStats,
                telemetry = telemetry,
                floodRegion = root.optNullableString("floodRegion"),
                routing = routing,
                nodeNeighbours = nodeNeighbours,
                nodeNeighboursMeta = nodeNeighboursMeta,
                lastTrace = lastTrace,
                lastPathDiscovery = lastPathDiscovery,
                advertPaths = advertPaths,
                airPackets = airPackets
            )
        }
    }
}
