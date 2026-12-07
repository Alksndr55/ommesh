package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.model.AllowedRepeatFreq
import dev.cm4ker.meshnet.app.model.AutoAddConfig
import dev.cm4ker.meshnet.app.model.DeviceInfo
import dev.cm4ker.meshnet.app.model.DomainHelpers
import dev.cm4ker.meshnet.app.model.ParsedPastedKey
import dev.cm4ker.meshnet.app.model.RadioTuning
import dev.cm4ker.meshnet.app.model.RawProtocolFrame
import dev.cm4ker.meshnet.app.model.RestorePlanSummary
import dev.cm4ker.meshnet.app.model.SelfInfo
import dev.cm4ker.meshnet.app.model.SensorThreshold
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SqliteImportResult
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionModelsTest {

    @Test
    fun selfInfoAndDeviceInfoSerializeAndParseAllNewFields() {
        val self = SelfInfo(
            advType = 1,
            txPower = 20,
            maxTxPower = 22,
            publicKey = "ab".repeat(32),
            lat = 54.9914,
            lon = 73.3686,
            frequencyKhz = 868_731L,
            bandwidthHz = 62_500L,
            spreadingFactor = 8,
            codingRate = 8,
            name = "Omsk-1",
            telemetryModeBase = 2,
            telemetryModeLocation = 1,
            telemetryModeEnvironment = 3,
            manualAddContacts = 1,
            advertLocPolicy = 2,
            multiAcks = 1
        )
        val dev = DeviceInfo(
            firmwareVerCode = 14,
            maxContacts = 100,
            maxChannels = 8,
            buildDate = "2026-11-30",
            manufacturer = "Heltec",
            firmwareVersion = "v1.18.0",
            repeatEnabled = true,
            pathHashMode = 1,
            blePin = 654321
        )

        // DeviceInfo.toJson strips blePin by default for cached offline storage
        val cachedDevObj = JSONObject(dev.toJson(includeBlePin = false))
        assertEquals(0, cachedDevObj.getInt("blePin"))
        val fullDevObj = JSONObject(dev.toJson(includeBlePin = true))
        assertEquals(654321, fullDevObj.getInt("blePin"))

        val metaJson = """
            {
              "status": "ready",
              "selfInfo": ${self.toJson()},
              "deviceInfo": ${dev.toJson(includeBlePin = true)}
            }
        """.trimIndent()
        val snap = SessionSnapshot.fromMetaJson(metaJson)
        val parsedSelf = snap.selfInfo!!
        assertEquals(1, parsedSelf.manualAddContacts)
        assertEquals(2, parsedSelf.telemetryModeBase)
        assertEquals(1, parsedSelf.telemetryModeLocation)
        assertEquals(3, parsedSelf.telemetryModeEnvironment)
        assertEquals(2, parsedSelf.advertLocPolicy)
        assertEquals(1, parsedSelf.multiAcks)
        assertEquals(654321, snap.deviceInfo?.blePin)
    }

    @Test
    fun sessionSnapshotParsesAllWave1AAnd2AMetaFields() {
        val peerKey = "11".repeat(32)
        val sensorKey = "22".repeat(32)
        val privHex = "ff".repeat(64)
        val json = """
            {
              "status": "ready",
              "exportedPrivateKey": "$privHex",
              "autoAddConfig": { "config": 7, "maxHops": 3 },
              "allowedRepeatFreqs": [
                { "lowerKhz": 868000, "upperKhz": 868600 },
                { "lowerKhz": 869400, "upperKhz": 869650 }
              ],
              "customVars": { "gps": "1", "tz": "+6" },
              "tuning": { "rxDelayBase": 1.25, "airtimeFactor": 0.85 },
              "sendTries": 4,
              "sharedAt": 1730000123456,
              "resyncProgress": {
                "step": "contacts",
                "done": 12,
                "total": 40,
                "running": true,
                "newContacts": 3,
                "newMessages": 9,
                "error": null
              },
              "removedContacts": {
                "$peerKey": {
                  "contact": {
                    "publicKey": "$peerKey",
                    "type": 1,
                    "flags": 0,
                    "outPathLen": 255,
                    "outPath": "",
                    "name": "Ghost",
                    "lastAdvert": 1700000000,
                    "lat": 55.0,
                    "lon": 73.3,
                    "lastMod": 1700000000
                  },
                  "atMs": 1730000555000,
                  "by": "user"
                }
              },
              "wifiState": {
                "ssid": "MeshLab",
                "enabled": true,
                "connected": true,
                "ip": "192.168.1.44",
                "pending": false,
                "password": "secret"
              },
              "sensorSeries": {
                "$sensorKey": {
                  "windowSecs": 86400,
                  "time": 1730000600,
                  "series": [
                    {
                      "channel": 1,
                      "lppType": 103,
                      "min": 21.5,
                      "max": 22.0,
                      "avg": 21.75,
                      "points": [
                        { "atMs": 1730000000000, "value": 21.5 },
                        { "atMs": 1730000600000, "value": 22.0 }
                      ]
                    }
                  ],
                  "atMs": 1730000605000
                }
              },
              "sensorWatches": {
                "$sensorKey": {
                  "tag": 42,
                  "state": "on",
                  "thresholds": [
                    { "channel": 1, "type": "temperature", "delta": 0.5 }
                  ],
                  "askedAtMs": 1730000700000
                }
              },
              "unreadReactionCounts": { "ch:0": 3, "c:$peerKey": 1 },
              "unreadReactionMsgIds": { "ch:0": ["m-1", "m-2"] },
              "contactsCursor": 1730000999
            }
        """.trimIndent()

        val snap = SessionSnapshot.fromMetaJson(json)
        assertEquals(privHex, snap.exportedPrivateKey)
        assertEquals(AutoAddConfig(config = 7, maxHops = 3), snap.autoAddConfig)
        assertEquals(
            listOf(
                AllowedRepeatFreq(868_000, 868_600),
                AllowedRepeatFreq(869_400, 869_650)
            ),
            snap.allowedRepeatFreqs
        )
        assertEquals(mapOf("gps" to "1", "tz" to "+6"), snap.customVars)
        assertEquals(RadioTuning(1.25, 0.85), snap.tuning)
        assertEquals(4, snap.sendTries)
        assertEquals(1730000123456L, snap.sharedAt)

        val rp = snap.resyncProgress!!
        assertEquals("contacts", rp.step)
        assertEquals(12, rp.done)
        assertEquals(40, rp.total)
        assertTrue(rp.running)
        assertEquals(3, rp.newContacts)
        assertEquals(9, rp.newMessages)
        assertNull(rp.error)

        val rem = snap.removedContacts[peerKey]!!
        assertEquals("Ghost", rem.contact.name)
        assertEquals(1730000555000L, rem.atMs)
        assertEquals("user", rem.by)

        val wifi = snap.wifiState!!
        assertEquals("MeshLab", wifi.ssid)
        assertTrue(wifi.enabled)
        assertTrue(wifi.connected)
        assertEquals("192.168.1.44", wifi.ip)
        assertFalse(wifi.pending)
        assertEquals("secret", wifi.password)

        val series = snap.sensorSeries[sensorKey]!!
        assertEquals(86400, series.windowSecs)
        assertEquals(1, series.series.size)
        assertEquals(103, series.series[0].lppType)
        assertEquals(2, series.series[0].points.size)
        assertEquals(22.0, series.series[0].points[1].value, 1e-6)

        val watch = snap.sensorWatches[sensorKey]!!
        assertEquals("on", watch.state)
        assertEquals(1, watch.thresholds.size)
        assertEquals("temperature", watch.thresholds[0].type)
        assertEquals(0.5, watch.thresholds[0].delta, 1e-6)

        assertEquals(mapOf("ch:0" to 3, "c:$peerKey" to 1), snap.unreadReactionCounts)
        assertEquals(mapOf("ch:0" to listOf("m-1", "m-2")), snap.unreadReactionMsgIds)
        assertEquals(1730000999, snap.contactsCursor)
    }

    @Test
    fun sensorThresholdListSerializesCleanJson() {
        val json = SensorThreshold.listToJson(
            listOf(SensorThreshold(channel = 2, type = "voltage", delta = 0.1))
        )
        assertTrue(json.contains("\"channel\":2"))
        assertTrue(json.contains("\"type\":\"voltage\""))
        assertTrue(json.contains("\"delta\":0.1"))
    }

    @Test
    fun rawProtocolFramesRestorePlanAndSqliteImportParseCleanly() {
        val frames = RawProtocolFrame.parseListJson(
            """
            [
              { "atMs": 1730000001000, "direction": "tx", "hex": "0103", "kind": "AppStart" },
              { "atMs": 1730000002000, "direction": "rx", "hex": "0501", "kind": "SelfInfo" }
            ]
            """.trimIndent()
        )
        assertEquals(2, frames.size)
        assertEquals("tx", frames[0].direction)
        assertEquals("0103", frames[0].hex)
        assertEquals("SelfInfo", frames[1].kind)

        val plan = RestorePlanSummary.fromJson(
            """
            {
              "savedMs": 1730000100000,
              "sameRadio": false,
              "radioName": "Omsk-1",
              "radioKey": "${"aa".repeat(32)}",
              "hasPrivateKey": true,
              "contactsToAdd": 18,
              "room": 40,
              "overflow": 0,
              "channelsToAdd": 2,
              "totalChannels": 4,
              "messages": 512,
              "chats": 7,
              "availableParts": ["key", "settings", "channels", "contacts", "chats", "app"]
            }
            """.trimIndent()
        )
        assertNotNull(plan)
        assertEquals("Omsk-1", plan!!.radioName)
        assertFalse(plan.sameRadio)
        assertTrue(plan.hasPrivateKey)
        assertEquals(2, plan.channelsToAdd)
        assertEquals(512, plan.messages)
        assertEquals(40, plan.room)
        assertEquals(6, plan.availableParts.size)

        val imp = SqliteImportResult.fromJson(
            """
            {
              "ok": true,
              "radioKey": "${"bb".repeat(32)}",
              "contactsAdded": 14,
              "channelsAdded": 3,
              "messagesAdded": 420,
              "consoleSkipped": 5
            }
            """.trimIndent()
        )
        assertTrue(imp.ok)
        assertEquals(14, imp.contactsAdded)
        assertEquals(3, imp.channelsAdded)
        assertEquals(420, imp.messagesAdded)
        assertEquals(5, imp.consoleSkipped)
        assertNull(imp.error)

        val badImp = SqliteImportResult.fromJson("not-json")
        assertFalse(badImp.ok)
        assertNotNull(badImp.error)
    }

    @Test
    fun domainHelpersParsePastedKeySupportsAllThreeRustVariants() {
        val hex64 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val hex32 = "00112233445566778899aabbccddeeff"
        val hex128 = hex64 + "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"

        // 1. Contact variant (raw + URI with coordinates & type)
        val cRaw = DomainHelpers.parsePastedKey(hex64) as ParsedPastedKey.Contact
        assertEquals(hex64, cRaw.publicKey)
        assertNull(cRaw.lat)
        assertNull(cRaw.lon)

        val cUri = DomainHelpers.parsePastedKey(
            "meshcore://contact?public_key=$hex64&name=Marksa&type=2&lat=54.935&lon=73.389"
        ) as ParsedPastedKey.Contact
        assertEquals(hex64, cUri.publicKey)
        assertEquals("Marksa", cUri.name)
        assertEquals(2, cUri.kind)
        assertEquals(54.935, cUri.lat!!, 1e-5)
        assertEquals(73.389, cUri.lon!!, 1e-5)

        // 2. Channel variant (raw + URI)
        val chRaw = DomainHelpers.parsePastedKey(hex32) as ParsedPastedKey.Channel
        assertEquals(hex32, chRaw.secretHex)
        assertTrue(chRaw.isChannelSecret)

        val chUri = DomainHelpers.parsePastedKey(
            "meshcore://channel?name=Ops&secret=$hex32"
        ) as ParsedPastedKey.Channel
        assertEquals("Ops", chUri.name)
        assertEquals(hex32, chUri.secretHex)

        // 3. PrivateKey variant (128-hex Ed25519 expanded key)
        val pk = DomainHelpers.parsePastedKey(hex128) as ParsedPastedKey.PrivateKey
        assertTrue(pk.isPrivateKey)

        // Invalid input
        assertNull(DomainHelpers.parsePastedKey("hello world"))
    }
}
