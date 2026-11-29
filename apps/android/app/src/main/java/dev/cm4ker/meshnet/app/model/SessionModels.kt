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
    val name: String
)

@Immutable
data class DeviceInfo(
    val firmwareVerCode: Int,
    val maxContacts: Int,
    val maxChannels: Int,
    val buildDate: String,
    val manufacturer: String,
    val firmwareVersion: String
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
    val lastMod: Long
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
    val error: String?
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
            error = m.error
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
data class SessionSnapshot(
    val status: SessionStatus = SessionStatus.DISCONNECTED,
    val selfInfo: SelfInfo? = null,
    val deviceInfo: DeviceInfo? = null,
    val battery: BatteryInfo? = null,
    val contacts: List<ContactRecord> = emptyList(),
    val channels: List<ChannelRecord> = emptyList(),
    val messages: Map<String, List<MessageRecord>> = emptyMap(),
    val unread: Map<String, Int> = emptyMap(),
    val focused: String? = null,
    val error: String? = null,
    val logins: Map<String, LoginRecord> = emptyMap(),
    val consoles: Map<String, List<ConsoleEntryRecord>> = emptyMap()
) {
    val totalUnread: Int get() = unread.values.sum()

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
                                error = o.optNullableString("error")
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
                    name = o.optString("name")
                )
            }
            val deviceInfo = root.optJSONObject("deviceInfo")?.let { o ->
                DeviceInfo(
                    firmwareVerCode = o.optInt("firmwareVerCode"),
                    maxContacts = o.optInt("maxContacts"),
                    maxChannels = o.optInt("maxChannels"),
                    buildDate = o.optString("buildDate"),
                    manufacturer = o.optString("manufacturer"),
                    firmwareVersion = o.optString("firmwareVersion")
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
                                lastMod = o.optLong("lastMod")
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
            return SessionSnapshot(
                status = SessionStatus.parse(root.optString("status")),
                selfInfo = selfInfo,
                deviceInfo = deviceInfo,
                battery = battery,
                contacts = contacts,
                channels = channels,
                messages = messages,
                unread = unread,
                focused = root.optNullableString("focused"),
                error = root.optNullableString("error"),
                logins = logins,
                consoles = consoles
            )
        }
    }
}
