package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.model.BatterySampleRecord
import dev.cm4ker.meshnet.app.model.ClockReadingRecord
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.LoginRecord
import dev.cm4ker.meshnet.app.model.LppReadingRecord
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.StatusSampleRecord
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.ui.components.NodeReadingsMath
import dev.cm4ker.meshnet.app.ui.screens.computeHeardAtMs
import dev.cm4ker.meshnet.app.ui.screens.computeNodeClock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RepeaterCardParityTest {

    @After
    fun restoreDefaultLang() {
        OmmeshI18n.setLanguageOverride(OmmeshI18n.LANG_RU)
    }

    @Test
    fun i18nBundlesSwitchCleanlyBetweenRussianAndEnglish() {
        OmmeshI18n.setLanguageOverride(OmmeshI18n.LANG_RU)
        assertEquals("Войти", OmmeshI18n.t("mesh.profile.signIn"))
        assertEquals("Батарея и датчики", OmmeshI18n.t("node.readings.sensors"))
        assertEquals("1 пакет", OmmeshI18n.t("node.status.queuePackets", count = 1))
        assertEquals("2 пакета", OmmeshI18n.t("node.status.queuePackets", count = 2))
        assertEquals("5 пакетов", OmmeshI18n.t("node.status.queuePackets", count = 5))
        assertEquals("12\u00A0дн. 4\u00A0ч", NodeReadingsMath.durationRu(12 * 86_400L + 4 * 3600L))

        OmmeshI18n.setLanguageOverride(OmmeshI18n.LANG_EN)
        assertEquals("Sign in", OmmeshI18n.t("mesh.profile.signIn"))
        assertEquals("Battery and sensors", OmmeshI18n.t("node.readings.sensors"))
        assertEquals("1 packet", OmmeshI18n.t("node.status.queuePackets", count = 1))
        assertEquals("2 packets", OmmeshI18n.t("node.status.queuePackets", count = 2))
        assertEquals("5 packets", OmmeshI18n.t("node.status.queuePackets", count = 5))
        assertEquals("12\u00A0d 4\u00A0h", NodeReadingsMath.durationRu(12 * 86_400L + 4 * 3600L))
        assertEquals("Power supply", NodeReadingsMath.setTitleRu(2, listOf(
            LppReadingRecord(channel = 2, type = "voltage", value = 12.0),
            LppReadingRecord(channel = 2, type = "current", value = 0.25)
        )))
        assertEquals("4.15 → 4.05 V", NodeReadingsMath.batteryWeekRange(listOf(
            BatterySampleRecord(atMs = 1_000L, mv = 4150),
            BatterySampleRecord(atMs = 2_000L, mv = 4050)
        )))
    }

    @Test
    fun parseMetaJsonDeserializesAllRepeaterCardFields() {
        val key = "dd".repeat(32)
        val json = """
            {
              "status": "ready",
              "logins": {
                "$key": {
                  "ok": true,
                  "role": 3,
                  "firmwareLevel": 2,
                  "serverTime": 1760000000,
                  "clock": { "drift": 142, "atMs": 1760000500000, "reset": false },
                  "atMs": 1760000100000
                }
              },
              "nodeStats": {
                "$key": {
                  "stats": {
                    "batteryMv": 4080,
                    "txQueueLen": 0,
                    "noiseFloor": -112,
                    "lastRssi": -98,
                    "packetsRecv": 48213,
                    "packetsSent": 21907,
                    "airTimeSecs": 22080,
                    "upTimeSecs": 1051200,
                    "sentFlood": 19204,
                    "sentDirect": 2703,
                    "recvFlood": 41880,
                    "recvDirect": 6333,
                    "errEvents": 0,
                    "lastSnr": 6.25,
                    "directDups": 88,
                    "floodDups": 9412,
                    "rxAirTimeSecs": 111600,
                    "recvErrors": 1480
                  },
                  "atMs": 1760000200000
                }
              },
              "nodeStatsRaw": {
                "$key": { "rawLen": 18, "atMs": 1760000205000 }
              },
              "statusHistory": {
                "$key": [
                  { "atMs": 1760000100000, "batteryMv": 4100, "noiseFloor": -113 },
                  { "atMs": 1760000200000, "batteryMv": 4060, "noiseFloor": -111 }
                ]
              },
              "batteryHistory": {
                "$key": [
                  { "atMs": 1760000100000, "mv": 4120, "n": 2 },
                  { "atMs": 1760000200000, "mv": 4060, "n": 1 }
                ]
              },
              "readingHistory": {
                "$key": {
                  "2:voltage": [
                    { "atMs": 1760000100000, "value": 12.40 },
                    { "atMs": 1760000200000, "value": 12.55 }
                  ]
                }
              },
              "ownerInfo": {
                "$key": { "firmware": "v1.18.0-rs", "name": "Marksa", "owner": "Omsk club", "atMs": 1760000250000 }
              },
              "nodeMcrs": {
                "$key": { "version": 3, "board": 1, "role": 1, "counter": 42, "caps": 82432, "productVersion": "1.18.0-rs", "atMs": 1760000260000 }
              },
              "accessLists": {
                "$key": {
                  "entries": [
                    { "prefix": "111111111111", "permissions": 3 },
                    { "prefix": "aaaaaaaaaaaa", "permissions": 2 }
                  ],
                  "atMs": 1760000270000
                }
              },
              "nodeSettings": {
                "$key": {
                  "tx": { "value": "22", "atMs": 1760000280000 },
                  "radio": { "value": "869.525,250.0,11,5", "atMs": 1760000280000 }
                }
              },
              "nodeNeighboursMeta": {
                "$key": { "total": 14, "order": 2, "atMs": 1760000290000 }
              },
              "remoteActive": {
                "id": "r1",
                "key": "$key",
                "label": "status",
                "startedAtMs": 1760000300000,
                "untilMs": 1760000315000
              }
            }
        """.trimIndent()

        val snap = SessionSnapshot.fromMetaJson(json)
        val login = snap.logins[key]
        assertNotNull(login)
        assertTrue(login!!.isAdmin)
        assertEquals(2, login.firmwareLevel)
        assertEquals(142L, login.clock?.drift)

        val stats = snap.nodeStats[key]?.stats
        assertNotNull(stats)
        assertEquals(4080, stats!!.batteryMv)
        assertEquals(-112, stats.noiseFloor)
        assertEquals(1480L, stats.recvErrors)

        assertEquals(18, snap.nodeStatsRaw[key]?.rawLen)
        assertEquals(2, snap.statusHistory[key]?.size)
        assertEquals(2, snap.batteryHistory[key]?.size)
        assertEquals(2, snap.readingHistory[key]?.get("2:voltage")?.size)
        assertEquals("v1.18.0-rs", snap.ownerInfo[key]?.firmware)
        assertEquals(42L, snap.nodeMcrs[key]?.counter)
        assertEquals(2, snap.accessLists[key]?.entries?.size)
        assertEquals("22", snap.nodeSettings[key]?.get("tx")?.value)
        assertEquals(2, snap.nodeNeighboursMeta[key]?.order)
        assertEquals("status", snap.remoteActive?.label)
        assertEquals(1760000315000L, snap.remoteActive?.untilMs)
    }

    @Test
    fun steadyMvAveragesHalfHourWindowWeightedByCount() {
        val t0 = 1_760_000_000_000L
        val samples = listOf(
            BatterySampleRecord(atMs = t0 - 40 * 60_000L, mv = 3500, n = 5), // outside 30m window
            BatterySampleRecord(atMs = t0 - 10 * 60_000L, mv = 4000, n = 2),
            BatterySampleRecord(atMs = t0, mv = 4060, n = 1)
        )
        // (4000*2 + 4060*1) / 3 = 4020
        assertEquals(4020, NodeReadingsMath.steadyMv(samples, 4060))
        assertEquals(3990, NodeReadingsMath.steadyMv(emptyList(), 3990))
    }

    @Test
    fun readingsMathFormatsDurationWeekRangePowerAndErrors() {
        dev.cm4ker.meshnet.app.text.OmmeshI18n.setLanguageOverride(dev.cm4ker.meshnet.app.text.OmmeshI18n.LANG_RU)
        assertEquals("12\u00A0дн. 4\u00A0ч", NodeReadingsMath.durationRu(12 * 86_400L + 4 * 3600L))
        assertEquals("3\u00A0ч 15\u00A0мин", NodeReadingsMath.durationRu(3 * 3600L + 15 * 60L))
        assertEquals("5\u00A0мин", NodeReadingsMath.durationRu(300L))

        val falling = listOf(
            BatterySampleRecord(atMs = 1_000L, mv = 4150),
            BatterySampleRecord(atMs = 2_000L, mv = 4050)
        )
        assertEquals("4,15 → 4,05 В", NodeReadingsMath.batteryWeekRange(falling))

        val steady = listOf(
            BatterySampleRecord(atMs = 1_000L, mv = 4050),
            BatterySampleRecord(atMs = 2_000L, mv = 4054)
        )
        assertEquals("4,05 В", NodeReadingsMath.batteryWeekRange(steady))

        val readings = listOf(
            LppReadingRecord(channel = 2, type = "voltage", value = 12.0),
            LppReadingRecord(channel = 2, type = "current", value = 0.25),
            LppReadingRecord(channel = 2, type = "power", value = 0.0)
        )
        assertEquals(3.0, NodeReadingsMath.powerWatts(2, 0.0, readings), 0.001)
        assertEquals("Питание", NodeReadingsMath.setTitleRu(2, readings))
        assertEquals("Само радио", NodeReadingsMath.setTitleRu(1, readings))

        assertNull(NodeReadingsMath.errorShare(0, 1000))
        assertEquals(10.0, NodeReadingsMath.errorShare(100, 900)!!, 0.001)
    }

    @Test
    fun clockAndHeardAtFollowWebSemantics() {
        val loginFromServer = LoginRecord(
            ok = true,
            role = 3,
            serverTime = 1_760_000_000L,
            atMs = 1_760_000_050_000L
        )
        val c1 = computeNodeClock(loginFromServer)
        assertNotNull(c1)
        assertEquals(50L, c1!!.drift)
        assertEquals("login", c1.from)

        val loginWithReply = loginFromServer.copy(
            clock = ClockReadingRecord(drift = -90L, atMs = 1_760_000_100_000L, reset = false)
        )
        val c2 = computeNodeClock(loginWithReply)!!
        assertEquals(-90L, c2.drift)
        assertEquals("reply", c2.from)

        val loginReset = loginFromServer.copy(
            clock = ClockReadingRecord(drift = 1000L, atMs = 1_760_000_200_000L, reset = true)
        )
        assertEquals("reset", computeNodeClock(loginReset)!!.from)
        assertFalse(LoginRecord(ok = true, role = 0, atMs = 1L).isAdmin)
        assertTrue(LoginRecord(ok = true, role = null, atMs = 1L).isAdmin)

        // Future advert timestamp is clamped to radio's own lastMod timestamp
        val contact = ContactRecord(
            publicKey = "dd".repeat(32),
            type = 2,
            flags = 0,
            outPathLen = 0,
            outPath = "",
            name = "Marksa",
            lastAdvert = 2_000_000_000L,
            lat = 54.935,
            lon = 73.389,
            lastMod = 1_760_000_000L
        )
        assertEquals(1_760_000_000_000L, computeHeardAtMs(contact))
    }

    @Test
    fun statusBatteryExtractsOnlyBatterySamples() {
        val hist = listOf(
            StatusSampleRecord(atMs = 1L, batteryMv = 4100, noiseFloor = -112),
            StatusSampleRecord(atMs = 2L, batteryMv = null, noiseFloor = -111),
            StatusSampleRecord(atMs = 3L, batteryMv = 4080, noiseFloor = null)
        )
        val batt = NodeReadingsMath.statusBattery(hist)
        assertEquals(2, batt.size)
        assertEquals(4100, batt[0].mv)
        assertEquals(4080, batt[1].mv)
    }
}
