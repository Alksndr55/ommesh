package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.model.McrsInfo
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.model.ReactionRecord
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.groupReactions
import dev.cm4ker.meshnet.app.model.ownReactionEmoji
import dev.cm4ker.meshnet.core.FfiMessage
import dev.cm4ker.meshnet.core.FfiReaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReactionsModelTest {
    @Test
    fun groupReactionsPreservesOrderMarksMineAndListsOthers() {
        val list = listOf(
            ReactionRecord(emoji = "👍", by = "Alice", stamp = 100, mine = false),
            ReactionRecord(emoji = "🔥", by = "Bob", stamp = 101, mine = false),
            ReactionRecord(emoji = "👍", by = "Me", stamp = 102, mine = true),
            ReactionRecord(emoji = "👍", by = "Carol", stamp = 103, mine = false)
        )
        val groups = groupReactions(list, selfName = "Me")
        assertEquals(2, groups.size)

        assertEquals("👍", groups[0].emoji)
        assertEquals(3, groups[0].count)
        assertTrue(groups[0].mine)
        assertEquals(listOf("Alice", "Carol"), groups[0].names)

        assertEquals("🔥", groups[1].emoji)
        assertEquals(1, groups[1].count)
        assertFalse(groups[1].mine)
        assertEquals(listOf("Bob"), groups[1].names)

        assertEquals("👍", ownReactionEmoji(list, selfName = "Me"))
    }

    @Test
    fun groupReactionsFallsBackToSelfNameWhenMineFlagMissing() {
        val legacy = listOf(
            ReactionRecord(emoji = "📡", by = "MyRadio", stamp = 50, mine = false)
        )
        val groups = groupReactions(legacy, selfName = "MyRadio")
        assertEquals(1, groups.size)
        assertTrue(groups[0].mine)
        assertTrue(groups[0].names.isEmpty())
        assertEquals("📡", ownReactionEmoji(legacy, selfName = "MyRadio"))
        assertNull(ownReactionEmoji(legacy, selfName = "OtherNode"))
    }

    @Test
    fun sessionSnapshotParsesReactionsAndUnreadReactions() {
        val ffiMsg = FfiMessage(
            id = "m-1",
            conversation = "ch:0",
            isOut = true,
            text = "hello",
            senderName = null,
            timestamp = 1_730_000_000u,
            receivedAt = 1_730_000_000_000L,
            snr = null,
            hops = null,
            status = 1u,
            ackTag = null,
            roundTripMs = null,
            error = null,
            reactions = listOf(
                FfiReaction(emoji = "❤️", by = "Alice", stamp = 1_730_000_010u, mine = false),
                FfiReaction(emoji = "🔥", by = "Me", stamp = 1_730_000_015u, mine = true)
            )
        )
        val json = """
            {
              "status": "ready",
              "unread": {},
              "unreadReactions": { "ch:0": "m-1" }
            }
        """.trimIndent()
        val snap = SessionSnapshot.fromMetaJson(json, mapOf("ch:0" to listOf(MessageRecord.fromFfi(ffiMsg))))
        assertEquals("m-1", snap.unreadReactions["ch:0"])
        val msg = snap.messages["ch:0"]!!.single()
        assertEquals(2, msg.reactions.size)
        assertEquals("❤️", msg.reactions[0].emoji)
        assertEquals("Alice", msg.reactions[0].by)
        assertFalse(msg.reactions[0].mine)
        assertEquals("🔥", msg.reactions[1].emoji)
        assertTrue(msg.reactions[1].mine)
    }

    @Test
    fun sessionSnapshotParsesOwnStatsTelemetryAndRadioNetworkMeta() {
        val json = """
            {
              "status": "ready",
              "floodRegion": "omsk",
              "deviceInfo": {
                "firmwareVerCode": 14,
                "maxContacts": 100,
                "maxChannels": 8,
                "buildDate": "2026-11-27",
                "manufacturer": "Heltec",
                "firmwareVersion": "v1.18.0",
                "repeatEnabled": true,
                "pathHashMode": 1
              },
              "ownStats": {
                "uptimeSecs": 12345,
                "noiseFloor": -118,
                "txAirSecs": 120,
                "rxAirSecs": 900,
                "atMs": 1730000000000
              },
              "telemetry": {
                "self": {
                  "atMs": 1730000005000,
                  "readings": [
                    { "type": "voltage", "channel": 1, "volts": 3.98 },
                    { "type": "temperature", "channel": 1, "celsius": 31.4 },
                    { "type": "barometer", "channel": 2, "hpa": 1013.2 }
                  ]
                }
              }
            }
        """.trimIndent()
        val snap = SessionSnapshot.fromMetaJson(json)
        assertEquals("omsk", snap.floodRegion)
        assertEquals(true, snap.deviceInfo?.repeatEnabled)
        assertEquals(1, snap.deviceInfo?.pathHashMode)
        assertEquals(-118, snap.ownStats.noiseFloor)
        assertEquals(12345L, snap.ownStats.uptimeSecs)
        assertEquals(120L, snap.ownStats.txAirSecs)
        val readings = snap.telemetry["self"]!!.readings
        assertEquals(3, readings.size)
        assertEquals("temperature", readings[1].type)
        assertEquals(31.4, readings[1].value!!, 0.01)
        assertEquals("barometer", readings[2].type)
        assertEquals(1013.2, readings[2].value!!, 0.01)
    }

    @Test
    fun supportsMiniAppsRequiresMcrsV2AndPeerDataCap() {
        val peerDataCap = 1L shl 16
        assertFalse(SessionSnapshot(mcrs = null).supportsMiniApps)
        assertFalse(SessionSnapshot(mcrs = McrsInfo(version = 1, caps = peerDataCap)).supportsMiniApps)
        assertFalse(SessionSnapshot(mcrs = McrsInfo(version = 2, caps = 0L)).supportsMiniApps)
        assertTrue(SessionSnapshot(mcrs = McrsInfo(version = 2, caps = peerDataCap)).supportsMiniApps)
        assertTrue(SessionSnapshot(mcrs = McrsInfo(version = 3, caps = peerDataCap or 1L)).supportsMiniApps)
    }
}
