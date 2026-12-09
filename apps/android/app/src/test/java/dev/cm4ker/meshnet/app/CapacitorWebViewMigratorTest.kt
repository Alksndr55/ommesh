package dev.cm4ker.meshnet.app

import android.content.SharedPreferences
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.session.AppSettingsStore
import dev.cm4ker.meshnet.app.session.CapacitorMigrationConverter
import dev.cm4ker.meshnet.app.session.CapacitorWebViewMigrator
import dev.cm4ker.meshnet.app.session.importVerifiedLegacyRadio
import dev.cm4ker.meshnet.app.session.DraftsStore
import dev.cm4ker.meshnet.app.session.ExtractedRadioHistory
import dev.cm4ker.meshnet.app.session.OmmeshAppPrefs
import dev.cm4ker.meshnet.app.session.RadioDbStore
import dev.cm4ker.meshnet.core.Session
import dev.cm4ker.meshnet.core.SessionAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class CapacitorWebViewMigratorTest {
    private lateinit var prefs: FakeSharedPreferences
    private lateinit var draftsPrefs: FakeSharedPreferences

    @Before
    fun setUp() {
        prefs = FakeSharedPreferences()
        draftsPrefs = FakeSharedPreferences()
        AppSettingsStore.init(prefs)
        DraftsStore.init(draftsPrefs)
    }

    @Test
    fun convertsChunkedPersistedStateAndImportsIntoRealRustSessionSqlite() {
        val aliceKey = "a".repeat(64)
        val radioKey = "b".repeat(64)
        val headJson = """
            {
              "contacts": {
                "$aliceKey": {
                  "key": "$aliceKey",
                  "prefix": "aaaaaaaaaaaa",
                  "type": 1,
                  "flags": 1,
                  "outPathLen": 1,
                  "outPath": "cc",
                  "name": "Alice",
                  "lastAdvert": 1700000100,
                  "lat": 55.02,
                  "lon": 73.37,
                  "lastMod": 1700000200,
                  "lastHeardAt": 1700000200000,
                  "pathSince": 1700000150000
                }
              },
              "contactsCursor": 1700000200,
              "channels": [
                { "index": 0, "name": "Public", "secret": "8b3387e9c5cdea6ac9e5edbaa115cd72" },
                { "index": 3, "name": "#omsk", "secret": "11223344556677889900aabbccddeeff" }
              ],
              "unread": { "ch:3": 2 },
              "logins": {
                "$aliceKey": { "ok": true, "role": 2, "serverTime": 1700000300, "firmwareLevel": 4, "at": 1700000300000 }
              },
              "channelRegions": {
                "11223344556677889900aabbccddeeff": "omsk"
              },
              "parts": 2
            }
        """.trimIndent()

        val chunk0 = """
            [
              {
                "id": "m-1",
                "conversation": "c:$aliceKey",
                "direction": "in",
                "text": "Привет с Capacitor!",
                "sender": "Alice",
                "senderPrefix": "aaaaaaaaaaaa",
                "timestamp": 1700000110,
                "receivedAt": 1700000110500,
                "snr": 7.5,
                "hops": 1,
                "txtType": 0,
                "status": null,
                "ackTag": null,
                "roundTripMs": null,
                "flood": false,
                "attempt": 0,
                "error": null,
                "echoes": [{ "path": ["cc"], "snr": 6.25 }],
                "route": ["cc"]
              }
            ]
        """.trimIndent()

        val chunk1 = """
            [
              {
                "id": "m-2",
                "conversation": "ch:3",
                "direction": "out",
                "text": "Privet v #omsk",
                "original": "Привет в #omsk",
                "sender": null,
                "senderPrefix": null,
                "timestamp": 1700000220,
                "receivedAt": 1700000220900,
                "sentAt": 1700000220,
                "snr": null,
                "hops": null,
                "txtType": 0,
                "status": "delivered",
                "ackTag": 4242,
                "roundTripMs": 610,
                "flood": true,
                "attempt": 1,
                "error": null,
                "echoes": [{ "path": ["dd", "ee"], "snr": 4.5 }],
                "route": null,
                "reactions": [
                  { "emoji": "🔥", "by": "Alice", "at": 1700000230000, "unread": true },
                  { "emoji": "👍", "by": null, "at": 1700000240000, "relays": 2 }
                ]
              }
            ]
        """.trimIndent()

        val extracted = ExtractedRadioHistory(
            radioKey = radioKey,
            headJson = headJson,
            messageChunks = mapOf(0 to chunk0, 1 to chunk1),
            isLegacyWhole = false
        )

        val (snapJson, msgCount, cc) = CapacitorMigrationConverter.buildSessionSnapshot(extracted)
        assertEquals(2, msgCount)
        assertEquals(1, cc.first)
        assertEquals(2, cc.second)

        val dbFile = File.createTempFile("ommesh_cap_mig_", ".db")
        try {
            assertTrue(importVerifiedLegacyRadio(dbFile.absolutePath, snapJson))
            // A retry after partial multi-radio progress must not duplicate records.
            assertTrue(importVerifiedLegacyRadio(dbFile.absolutePath, snapJson))
            // SQLite cannot open a child path under a regular file. A RAM-only merge is not a migration.
            assertFalse(importVerifiedLegacyRadio(File(dbFile, "cannot-open.db").absolutePath, snapJson))

            // Reopen SQLite from scratch to verify full on-disk persistence
            val reopened = Session(dbFile.absolutePath, "Ommesh Android Test")
            val meta = SessionSnapshot.fromMetaJson(reopened.metaSnapshotJson(), emptyMap())
            assertEquals(1, meta.contacts.size)
            assertEquals("Alice", meta.contacts.first().name)
            assertEquals(aliceKey, meta.contacts.first().publicKey)

            // Exact channel indices must survive (0 and 3, not renumbered to 0 and 1!)
            assertEquals(2, meta.channels.size)
            val ch3 = meta.channels.firstOrNull { it.index == 3 }
            assertNotNull("Channel slot 3 must be preserved", ch3)
            assertEquals("#omsk", ch3!!.name)

            assertEquals("omsk", meta.channelRegions["11223344556677889900aabbccddeeff"])
            assertEquals(true, meta.logins[aliceKey]?.ok)
            assertEquals(2, meta.logins[aliceKey]?.role)

            val allMsgs = reopened.allMessagesPage(0u, 100u)
            assertEquals(2, allMsgs.size)
            val dm = allMsgs.first { it.id == "m-1" }
            assertEquals("c:$aliceKey", dm.conversation)
            assertEquals("Привет с Capacitor!", dm.text)
            assertEquals("Alice", dm.senderName)
            assertEquals("cc", dm.routeHex)

            val chMsg = allMsgs.first { it.id == "m-2" }
            assertEquals("ch:3", chMsg.conversation)
            assertEquals("Привет в #omsk", chMsg.original)
            assertEquals(610u, chMsg.roundTripMs)
            assertTrue(chMsg.echoesJson.contains("\"dd\"") && chMsg.echoesJson.contains("\"ee\""))
            assertEquals(2, chMsg.reactions.size)
            assertTrue(chMsg.reactions.any { it.emoji == "🔥" && it.by == "Alice" && it.unread && !it.mine })
            assertTrue(chMsg.reactions.any { it.emoji == "👍" && it.mine && it.relays == 2u })
            reopened.close()
        } finally {
            dbFile.delete()
            File(dbFile.absolutePath + "-wal").delete()
            File(dbFile.absolutePath + "-shm").delete()
        }
    }

    @Test
    fun aLoginOnlyRadioIsNotMistakenForEmptyAndImportedAliasesDoNotOverwrite() {
        val key = "a".repeat(64)
        val head = """{"logins":{"peer":{"ok":true,"at":1000}}}"""
        val entry = ExtractedRadioHistory(key, head, isLegacyWhole = true)
        val prepared = CapacitorMigrationConverter.buildAllRadioSnapshots(mapOf(key to entry), emptyMap())
        assertEquals(setOf(key), prepared.snapshotsByRadioKey.keys)
        val aliases = mapOf(key to entry, key.uppercase() to entry.copy(radioKey = key.uppercase()))
        assertTrue(runCatching { CapacitorMigrationConverter.buildAllRadioSnapshots(aliases, emptyMap()) }
            .exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun failedCompletionCommitCannotLookSuccessfulOnImmediateRetry() {
        val backing = FakeSharedPreferences()
        val failing = object : SharedPreferences by backing {
            override fun edit(): SharedPreferences.Editor {
                val delegate = backing.edit()
                return object : SharedPreferences.Editor by delegate {
                    override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor {
                        delegate.putBoolean(key, value)
                        return this
                    }
                    override fun commit(): Boolean {
                        delegate.apply() // Android updates its memory map even on a failed disk write
                        return false
                    }
                }
            }
        }
        assertFalse(CapacitorWebViewMigrator.recordCompletion(failing))
        assertFalse(backing.getBoolean("capacitor_migrated_v2", false))
        assertFalse(backing.getBoolean("capacitor_migrated_v3", false))
        assertTrue(CapacitorWebViewMigrator.recordCompletion(backing))
        assertTrue(backing.getBoolean("capacitor_migrated_v3", false))
    }

    @Test
    fun automaticRetriesPauseWithoutBeingReportedAsComplete() {
        assertEquals(CapacitorWebViewMigrator.State.AUTOMATIC, CapacitorWebViewMigrator.classify(false, 2, true))
        assertEquals(CapacitorWebViewMigrator.State.PAUSED, CapacitorWebViewMigrator.classify(false, 3, true))
        assertEquals(CapacitorWebViewMigrator.State.NOT_NEEDED, CapacitorWebViewMigrator.classify(true, 3, true))
        assertEquals(CapacitorWebViewMigrator.State.NOT_NEEDED, CapacitorWebViewMigrator.classify(false, 0, false))
    }

    @Test
    fun picksLastConnectedRealRadioOverDemoAndOlderRadios() {
        val oldKey = "1".repeat(64)
        val lastKey = "2".repeat(64)
        val extracted = mapOf(
            "demo" to ExtractedRadioHistory("demo", """{"messages":[{"receivedAt":9999999999999}]}""", isLegacyWhole = true),
            oldKey to ExtractedRadioHistory(oldKey, """{"messages":[{"receivedAt":2000}]}""", isLegacyWhole = true),
            lastKey to ExtractedRadioHistory(lastKey, """{"messages":[{"receivedAt":1000}]}""", isLegacyWhole = true)
        )
        val ls = mapOf(
            "meshnet.link.last" to """{"connectorId":"capacitor-ble","device":{"id":"AA:BB:CC:DD:EE:FF","name":"PKIO","radioKey":"$lastKey"}}"""
        )
        assertEquals(lastKey, CapacitorMigrationConverter.pickPrimaryRadioKey(extracted, ls))

        // Without meshnet.link.last, picks newest real 64-hex radio over demo
        assertEquals(oldKey, CapacitorMigrationConverter.pickPrimaryRadioKey(extracted, emptyMap()))
    }

    @Test
    fun appliesCapacitorLocalStorageToNativeStoresAndLastRadio() {
        val radioKey = "c".repeat(64)
        val ls = mapOf(
            "meshnet.theme" to "amber",
            "meshnet.language" to "ru",
            "meshnet.textSize" to "1.3",
            "meshnet.jumboEmoji" to "false",
            "meshnet.chatBackground" to """{"background":"space","strength":70,"scale":120,"chat":{"ch:0":"doodles"}}""",
            "meshnet.units.pressure" to "\"mmHg\"",
            "meshnet.units.temperature" to "\"F\"",
            "meshnet.lookalikes" to """{"on":true,"near":true,"cursive":false,"read":true}""",
            "meshnet.linkPreview" to "\"tap\"",
            "meshnet.openAtUnread" to "false",
            "meshnet.sendTries" to "3",
            "meshnet.chatOrder" to """{"order":"unread","channelsFirst":true}""",
            "meshnet.recentReactions" to """["🔥","❤️"]""",
            "meshnet.blocked" to """{"n:spammer":{"name":"Spammer","at":1700000000000}}""",
            "meshnet.pins" to """{"$radioKey":{"ch:3":{"at":1700000001000,"name":"#omsk"}}}""",
            "meshnet.notices" to """{
                "direct": true,
                "chats": "mentions",
                "nodes": "all",
                "apps": false,
                "sounds": {"direct":"roger","chats":"hop","nodes":"sonar","apps":"none"},
                "chat": {"ch:0":"off"},
                "chatUntil": {"ch:0":1800000000000},
                "quiet": {"hand":"always","until":0,"nightly":true,"from":1380,"to":420,"days":[1,2,3,4,5],"awake":0,"favourites":true,"mentions":true}
            }""",
            "meshnet.link.auto" to "false",
            "meshnet.relay.on" to "true",
            "meshnet.shared" to "false",
            "meshnet.followPhone" to """{"$radioKey":true}""",
            "meshnet.backups" to """{"$radioKey":1700005000000}""",
            "meshnet.news.seen" to "\"0.13.1\"",
            "meshnet.ble.known" to """[{"id":"C9:A9:11:AF:7F:3C","name":"PKIO","detail":"C9:A9:11:AF:7F:3C","rssi":-65,"radioKey":"$radioKey"}]""",
            "meshnet.tcp.known" to """[{"id":"192.168.1.50:5000","name":"Home Node","detail":"192.168.1.50:5000","rssi":null}]""",
            "meshnet.link.last" to """{"connectorId":"capacitor-ble","radioName":"PKIO","device":{"id":"C9:A9:11:AF:7F:3C","name":"PKIO","detail":"C9:A9:11:AF:7F:3C"}}""",
            "meshnet.drafts" to """{"$radioKey/ch:0":"недописанное сообщение"}"""
        )

        val (applied, draftsApplied) = CapacitorMigrationConverter.applyLocalStorage(ls, prefs, context = null)
        assertTrue(applied >= 20)
        assertEquals(1, draftsApplied)

        val p = AppSettingsStore.current
        assertEquals("catppuccin-mocha", p.themeId) // legacy "amber" -> "catppuccin-mocha"
        assertFalse(p.followSystemTheme)
        assertEquals("ru", p.language)
        assertEquals(3, p.textScaleIdx)
        assertFalse(p.followSystemTextSize)
        assertFalse(p.largeEmoji)
        assertEquals("planets", p.chatBackground) // legacy "space" -> "planets"
        assertEquals(70, p.bgStrength)
        assertEquals(120, p.bgScale)
        assertEquals("doodles", p.chatBackgroundOverrides["ch:0"])
        assertEquals(OmmeshAppPrefs.UNIT_PRESSURE_MMHG, p.unitPressure)
        assertEquals(OmmeshAppPrefs.UNIT_TEMP_F, p.unitTemp)
        assertTrue(p.lookalikesNear)
        assertEquals(OmmeshAppPrefs.PREVIEW_TAP, p.previewMode)
        assertFalse(p.openAtUnread)
        assertEquals(3, p.sendTries)
        assertEquals("unread", p.chatSortOrder)
        assertTrue(p.chatChannelsFirst)
        assertEquals(listOf("🔥", "❤️"), p.recentReactions)
        assertTrue("n:spammer" in p.globalBlockedSenders)
        assertEquals("#omsk", p.pinnedByRadio[radioKey]?.get("ch:3")?.name)
        assertEquals("mentions", p.channelsLevel)
        assertEquals("all", p.nodesLevel)
        assertFalse(p.appsEnabled)
        assertEquals("roger", p.soundDirect)
        assertEquals("hop", p.soundChats)
        assertEquals("off", p.perChatNoticeLevel["ch:0"])
        assertTrue("ch:0" in p.mutedChats)
        assertEquals(1800000000000L, p.muteUntil["ch:0"])
        assertEquals("always", p.quietManualMode)
        assertEquals(OmmeshAppPrefs.QUIET_MANUAL_FOREVER, p.quietManualUntil)
        assertTrue(p.quietNightEnabled)
        assertEquals(OmmeshAppPrefs.QUIET_DAYS_WEEKDAYS, p.quietNightDays)
        assertTrue(p.quietAllowMentions)
        assertFalse(p.autoConnect)
        assertTrue(p.shareRadioEnabled)
        assertFalse(p.sharedSettingsEnabled)
        assertTrue(radioKey in p.followPhoneByRadio)
        assertEquals(1700005000000L, p.lastBackupAtByRadio[radioKey])
        assertEquals("0.13.1", p.seenNewsVersion)
        assertEquals(1, p.rememberedBle.size)
        assertEquals("C9:A9:11:AF:7F:3C", p.rememberedBle.first().address)
        assertEquals(1, p.rememberedTcp.size)
        assertEquals("192.168.1.50", p.rememberedTcp.first().host)
        assertEquals(5000, p.rememberedTcp.first().port)

        // Last radio prefs
        assertEquals("ble", prefs.getString("last_kind", null))
        assertEquals("PKIO", prefs.getString("last_name", null))
        assertEquals("C9:A9:11:AF:7F:3C", prefs.getString("last_addr", null))

        // DraftsStore
        assertEquals("недописанное сообщение", DraftsStore.get(radioKey, "ch:0"))
    }

    @Test
    fun extractsSelfInfoPublicKeyFromWireFrameAndRejectsInvalidFrames() {
        // Wire layout: [0]=0x05 (RESP_SELF_INFO), [1]=adv_type, [2]=tx_power, [3]=max_tx_power, [4..35]=32-byte pubkey
        val pubKeyBytes = ByteArray(32) { idx -> ((idx * 7 + 3) and 0xFF).toByte() }
        val expectedHex = pubKeyBytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        val validFrame = ByteArray(48)
        validFrame[0] = 0x05
        validFrame[1] = 0x01
        validFrame[2] = 22
        validFrame[3] = 22
        System.arraycopy(pubKeyBytes, 0, validFrame, 4, 32)

        assertEquals(expectedHex, RadioDbStore.extractSelfInfoPublicKeyHex(validFrame))

        // Wrong opcode
        val wrongOpcode = validFrame.clone().also { it[0] = 0x03 }
        assertNull(RadioDbStore.extractSelfInfoPublicKeyHex(wrongOpcode))

        // Truncated frame (< 36 bytes)
        assertNull(RadioDbStore.extractSelfInfoPublicKeyHex(validFrame.copyOf(35)))
        assertNull(RadioDbStore.extractSelfInfoPublicKeyHex(ByteArray(0)))

        // Normalization rules
        assertEquals(expectedHex, RadioDbStore.normalizeRadioKey(expectedHex.uppercase()))
        assertEquals(RadioDbStore.DEMO_KEY, RadioDbStore.normalizeRadioKey(" DEMO "))
        assertEquals(RadioDbStore.DEFAULT_KEY, RadioDbStore.normalizeRadioKey("   "))
        assertEquals(RadioDbStore.DEFAULT_KEY, RadioDbStore.normalizeRadioKey(null))
        assertTrue(RadioDbStore.isRealRadioKey(expectedHex))
        assertFalse(RadioDbStore.isRealRadioKey("demo"))
    }

    @Test
    fun migratesMultipleRadiosIntoIsolatedPerRadioSqliteDatabases() {
        val radioA = "a".repeat(64)
        val radioB = "b".repeat(64)
        val contactA = "1".repeat(64)
        val contactB = "2".repeat(64)

        val historyA = ExtractedRadioHistory(
            radioKey = radioA,
            headJson = """
                {
                  "contacts": {
                    "$contactA": { "key": "$contactA", "name": "Alice (Radio A)", "type": 1, "outPathLen": 255, "outPath": "" }
                  },
                  "channels": [
                    { "index": 0, "name": "Public", "secret": "8b3387e9c5cdea6ac9e5edbaa115cd72" },
                    { "index": 3, "name": "#omsk", "secret": "11111111111111111111111111111111" }
                  ],
                  "parts": 1
                }
            """.trimIndent(),
            messageChunks = mapOf(
                0 to """
                    [
                      { "id": "shared-id-1", "conversation": "ch:0", "direction": "in", "text": "Hello on Radio A Public", "sender": "Alice", "timestamp": 1700000100, "receivedAt": 1700000100000 },
                      { "id": "a-only-2", "conversation": "ch:3", "direction": "out", "text": "Only on Radio A #omsk", "timestamp": 1700000110, "receivedAt": 1700000110000, "status": "delivered" }
                    ]
                """.trimIndent()
            )
        )

        val historyB = ExtractedRadioHistory(
            radioKey = radioB,
            headJson = """
                {
                  "contacts": {
                    "$contactB": { "key": "$contactB", "name": "Bob (Radio B)", "type": 1, "outPathLen": 255, "outPath": "" }
                  },
                  "channels": [
                    { "index": 0, "name": "Public", "secret": "8b3387e9c5cdea6ac9e5edbaa115cd72" },
                    { "index": 1, "name": "#field", "secret": "22222222222222222222222222222222" }
                  ],
                  "parts": 1
                }
            """.trimIndent(),
            messageChunks = mapOf(
                0 to """
                    [
                      { "id": "shared-id-1", "conversation": "ch:0", "direction": "in", "text": "Hello on Radio B Public", "sender": "Bob", "timestamp": 1700000200, "receivedAt": 1700000200000 },
                      { "id": "b-only-2", "conversation": "c:$contactB", "direction": "out", "text": "Direct to Bob on Radio B", "timestamp": 1700000210, "receivedAt": 1700000210000, "status": "delivered" }
                    ]
                """.trimIndent()
            )
        )

        val emptyRadio = ExtractedRadioHistory(
            radioKey = "c".repeat(64),
            headJson = """{"contacts":{},"channels":[],"parts":0}"""
        )

        val ls = mapOf(
            "meshnet.link.last" to """{"connectorId":"capacitor-ble","device":{"id":"AA:BB:CC:DD:EE:FF","name":"Radio B","radioKey":"$radioB"}}"""
        )

        val prepared = CapacitorMigrationConverter.buildAllRadioSnapshots(
            extracted = linkedMapOf(radioA to historyA, radioB to historyB, "c".repeat(64) to emptyRadio),
            localStorage = ls
        )
        assertEquals(radioB, prepared.primaryRadioKey)
        assertEquals(2, prepared.snapshotsByRadioKey.size)
        assertEquals(2, prepared.totalContacts)
        assertEquals(4, prepared.totalChannels)
        assertEquals(4, prepared.totalMessages)

        val tempRoot = File.createTempFile("ommesh_multiradio_", "_dir").apply {
            delete()
            mkdirs()
        }
        try {
            for ((rk, snapJson) in prepared.snapshotsByRadioKey) {
                Session(RadioDbStore.dbPath(tempRoot, rk), "Ommesh Android Test").use { s ->
                    val actions = s.restoreBackupJson(snapJson)
                    assertTrue(actions.any { it is SessionAction.MessagesReloaded })
                    s.flushDb()
                }
            }

            // Reopen Radio A DB and verify complete isolation from Radio B
            Session(RadioDbStore.dbPath(tempRoot, radioA), "Ommesh Android Test").use { sA ->
                val metaA = SessionSnapshot.fromMetaJson(sA.metaSnapshotJson(), emptyMap())
                assertEquals(listOf("Alice (Radio A)"), metaA.contacts.map { it.name })
                assertEquals(setOf(0, 3), metaA.channels.map { it.index }.toSet())
                val msgsA = sA.allMessagesPage(0u, 100u)
                assertEquals(2, msgsA.size)
                assertTrue(msgsA.any { it.id == "shared-id-1" && it.text == "Hello on Radio A Public" })
                assertTrue(msgsA.any { it.id == "a-only-2" && it.conversation == "ch:3" })
                assertFalse(msgsA.any { it.text.contains("Radio B") })
            }

            // Reopen Radio B DB and verify complete isolation from Radio A
            Session(RadioDbStore.dbPath(tempRoot, radioB), "Ommesh Android Test").use { sB ->
                val metaB = SessionSnapshot.fromMetaJson(sB.metaSnapshotJson(), emptyMap())
                assertEquals(listOf("Bob (Radio B)"), metaB.contacts.map { it.name })
                assertEquals(setOf(0, 1), metaB.channels.map { it.index }.toSet())
                val msgsB = sB.allMessagesPage(0u, 100u)
                assertEquals(2, msgsB.size)
                assertTrue(msgsB.any { it.id == "shared-id-1" && it.text == "Hello on Radio B Public" })
                assertTrue(msgsB.any { it.id == "b-only-2" && it.conversation == "c:$contactB" })
                assertFalse(msgsB.any { it.text.contains("Radio A") })
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun migratesLegacySingleDbIntoPerRadioFileWithoutClobberingExisting() {
        val radioKey = "d".repeat(64)
        val tempRoot = File.createTempFile("ommesh_legacy_mig_", "_dir").apply {
            delete()
            mkdirs()
        }
        try {
            val legacyFile = File(tempRoot, RadioDbStore.LEGACY_DB_NAME)
            val snapJson = """
                {
                  "status": "disconnected",
                  "selfInfo": {
                    "advType": 1, "txPower": 22, "maxTxPower": 22,
                    "publicKey": "$radioKey", "lat": 0.0, "lon": 0.0,
                    "multiAcks": 0, "advertLocPolicy": 0,
                    "telemetryModeBase": 0, "telemetryModeLocation": 0, "telemetryModeEnvironment": 0,
                    "manualAddContacts": 0, "frequencyKhz": 869525, "bandwidthHz": 62500,
                    "spreadingFactor": 11, "codingRate": 5, "name": "LegacyRadio"
                  },
                  "deviceInfo": null,
                  "battery": null,
                  "contacts": [],
                  "channels": [{ "index": 0, "name": "Public", "secret": "8b3387e9c5cdea6ac9e5edbaa115cd72" }],
                  "messages": {
                    "ch:0": [
                      {
                        "id": "legacy-1", "conversation": "ch:0", "direction": "in",
                        "text": "Survived legacy migration", "senderName": "Peer",
                        "timestamp": 1700000500, "receivedAt": 1700000500000,
                        "snr": null, "hops": 0, "status": "delivered",
                        "ackTag": null, "roundTripMs": null, "error": null,
                        "attempt": 0, "sentAt": 1700000500, "flood": true,
                        "echoes": [], "reactions": []
                      }
                    ]
                  },
                  "unread": {}, "focused": null, "error": null
                }
            """.trimIndent()

            val selfJson = """
                {
                  "advType": 1, "txPower": 22, "maxTxPower": 22,
                  "publicKey": "$radioKey", "lat": 0.0, "lon": 0.0,
                  "multiAcks": 0, "advertLocPolicy": 0,
                  "telemetryModeBase": 0, "telemetryModeLocation": 0, "telemetryModeEnvironment": 0,
                  "manualAddContacts": 0, "frequencyKhz": 869525, "bandwidthHz": 62500,
                  "spreadingFactor": 11, "codingRate": 5, "name": "LegacyRadio"
                }
            """.trimIndent()

            Session(legacyFile.absolutePath, "Ommesh Android Test").use { legacySession ->
                // Simulate a real legacy session that had selfInfo before persisting meta/messages
                legacySession.resumeCached(selfJson, null)
                val actions = legacySession.restoreBackupJson(snapJson)
                assertTrue(actions.any { it is SessionAction.MessagesReloaded })
                legacySession.flushDb()
            }
            assertTrue(legacyFile.exists())

            val movedKey = RadioDbStore.migrateLegacySingleDbIfNeeded(tempRoot)
            assertEquals(radioKey, movedKey)
            assertFalse("Legacy DB should be moved away", legacyFile.exists())

            val perRadioDb = RadioDbStore.dbFile(tempRoot, radioKey)
            assertTrue("Per-radio DB must exist", perRadioDb.exists())

            Session(perRadioDb.absolutePath, "Ommesh Android Test").use { reopened ->
                val msgs = reopened.allMessagesPage(0u, 100u)
                assertEquals(1, msgs.size)
                assertEquals("Survived legacy migration", msgs.first().text)
            }

            // Re-creating a dummy legacy file must NOT clobber the already-migrated per-radio DB.
            legacyFile.writeBytes(byteArrayOf(1, 2, 3))
            var deferred: String? = null
            val secondResult = RadioDbStore.migrateLegacySingleDbIfNeeded(tempRoot, onDeferred = { deferred = it }) { null }
            assertEquals(RadioDbStore.DEFAULT_KEY, secondResult)
            assertEquals(RadioDbStore.DEFAULT_KEY, deferred)
            assertTrue("An unidentified source must remain intact", legacyFile.exists())
            Session(perRadioDb.absolutePath, "Ommesh Android Test").use { reopened ->
                assertEquals(1, reopened.allMessagesPage(0u, 100u).size)
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun migratesPerNodeBatteryTypesAntennasAndTidyWithoutOverwritingNativeChoices() {
        val nodeA = "aa".repeat(32)
        val nodeB = "bb".repeat(32)
        val nodeC = "cc".repeat(32)
        val radioKey = "11".repeat(32)

        // Pre-populate one native choice that must NOT be overwritten during backfill.
        prefs.edit().putString("battery_type_$nodeB", "lto2s").apply()

        val ls = mapOf(
            "meshnet.batteryTypes" to """{"${nodeA.uppercase()}":"lifepo4","$nodeB":"liion","$nodeC":"none","bad":"bogus"}""",
            "meshnet.antennas" to """{"$nodeA":12.5,"$nodeB":9999}""",
            "meshnet.tidy.$radioKey" to "14"
        )

        val count = CapacitorMigrationConverter.applyPerNodeLocalStorage(ls, prefs, context = null)
        assertEquals(4, count) // nodeA battery, nodeC battery, nodeA antenna, radioKey tidy
        assertEquals("lifepo4", prefs.getString("battery_type_$nodeA", null))
        assertEquals("lto2s", prefs.getString("battery_type_$nodeB", null))
        assertEquals("none", prefs.getString("battery_type_$nodeC", null))
        assertNull(prefs.getString("battery_type_bad", null))
        assertEquals(12.5f, prefs.getFloat("ant_h_$nodeA", -1f), 0.01f)
        assertFalse(prefs.contains("ant_h_$nodeB"))
        assertEquals(14, AppSettingsStore.current.tidyRuleDays(radioKey))
    }
}
