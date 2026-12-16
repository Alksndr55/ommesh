package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.model.ChunkedMessageList
import dev.cm4ker.meshnet.app.model.ConsoleEntryRecord
import dev.cm4ker.meshnet.app.model.MessageDirection
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.model.MessageStatus
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.text.CliCatalog
import dev.cm4ker.meshnet.app.text.CliTarget
import dev.cm4ker.meshnet.app.ui.screens.awaitCliReply
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceAndConsoleTest {
    private fun msg(i: Int, status: MessageStatus = MessageStatus.DELIVERED) = MessageRecord(
        id = "m-$i",
        conversation = "ch:0",
        direction = if (i % 2 == 0) MessageDirection.IN else MessageDirection.OUT,
        text = "Message #$i",
        senderName = "Alice",
        timestamp = 1_700_000_000L + i,
        receivedAt = 1_700_000_000_000L + i,
        snr = 7.5,
        hops = 0,
        status = status,
        ackTag = null,
        roundTripMs = null,
        error = null
    )

    @Test
    fun chunkedListHandles50kMessagesLinearly() {
        var list = ChunkedMessageList.EMPTY
        val batchSize = 500
        val total = 50_000
        val t0 = System.nanoTime()
        var i = 0
        while (i < total) {
            val batch = ArrayList<MessageRecord>(batchSize)
            for (k in 0 until batchSize) batch.add(msg(i + k))
            list = list.appendAll(batch)
            i += batchSize
        }
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        assertEquals(total, list.size)
        assertEquals("m-0", list[0].id)
        assertEquals("m-255", list[255].id)
        assertEquals("m-256", list[256].id)
        assertEquals("m-49999", list[49_999].id)
        assertTrue("50K batch append took ${elapsedMs}ms", elapsedMs < 1500L)

        // Single append at 50K boundary
        val list2 = list.append(msg(50_000, MessageStatus.SENDING))
        assertEquals(50_000, list.size) // old list untouched (persistent)
        assertEquals(50_001, list2.size)

        // O(1) tail update
        val list3 = list2.updateByIdFromEnd(msg(50_000, MessageStatus.DELIVERED))
        assertEquals(MessageStatus.SENDING, list2[50_000].status)
        assertEquals(MessageStatus.DELIVERED, list3[50_000].status)
    }

    @Test
    fun cliCatalogSuggestionsAndPrepareMatchWeb() {
        val emptyNode = CliCatalog.suggest("", CliTarget.NODE)
        assertEquals(listOf("ver", "clock", "neighbors", "get radio", "get dutycycle", "advert"), emptyNode.chips.map { it.label })

        val emptyRadio = CliCatalog.suggest("", CliTarget.RADIO)
        assertEquals(listOf("ver", "get radio", "get tx", "get name", "board"), emptyRadio.chips.map { it.label })

        val setRadio = CliCatalog.suggest("set radio ", CliTarget.NODE)
        assertTrue(setRadio.chips.isEmpty())
        assertNotNull(setRadio.hint)
        assertTrue(setRadio.hint!!.contains("869.525"))

        val assist = CliCatalog.consoleAssist("set radio ", setRadio, focused = true, dismissed = false, dismissedHint = null)
        assertFalse(assist.showList)
        assertTrue(assist.showHintBar)

        val setRepeat = CliCatalog.suggest("set repeat ", CliTarget.NODE)
        assertEquals(listOf("on", "off"), setRepeat.chips.map { it.label })

        assertEquals("set guest.password ", CliCatalog.prepareCommand("  set guest.password  "))
        assertEquals("ver", CliCatalog.prepareCommand("  ver  "))
        assertTrue(CliCatalog.isDangerous("reboot"))
        assertTrue(CliCatalog.isDangerous("set radio 869.525,250,11,5"))
        assertFalse(CliCatalog.isDangerous("get radio"))
    }

    @Test
    fun composerCostAndAirtimeMatchesWeb() {
        val cost = dev.cm4ker.meshnet.app.text.ComposerEngine.costOf(
            typedText = "sdafsdfas",
            packedText = "sdafsdfas",
            prefixText = "Demo radio: ",
            ceiling = dev.cm4ker.meshnet.app.text.ComposerEngine.CHANNEL_TEXT_LEN,
            header = dev.cm4ker.meshnet.app.text.ComposerEngine.headerBytes(isChannel = true),
            spreadingFactor = 11,
            bandwidthHz = 250_000L,
            codingRate = 5
        )
        assertEquals(9, cost.used)
        assertEquals(12, cost.prefix)
        assertEquals(143, cost.budget)
        assertEquals(0, cost.over)
        assertEquals(2, cost.blocks)
        assertEquals(37, cost.packet)
        assertTrue("Expected ~518ms airtime, got ${cost.airMs}", cost.airMs != null && cost.airMs!! in 515.0..522.0)
        assertEquals(listOf(11, 27, 43, 59, 75, 91, 107, 123, 139), dev.cm4ker.meshnet.app.text.ComposerEngine.blockEdges(155))
    }

    @Test
    fun mapFocalPointPinchZoomKeepsCentroidPinned() {
        val tilePx = 256.0 * 3.0
        val viewW = 1080.0
        val viewH = 2000.0
        var camLat = 55.00
        var camLon = 73.37
        var camZoom = 11.0
        val centroidX = 240.0 // off-center pinch far from Demo radio
        val centroidY = 380.0

        // Geographic point under fingers before zoom
        val txBefore = dev.cm4ker.meshnet.app.ui.components.OsmTileCache.lonToTileX(camLon, camZoom) + (centroidX - viewW / 2.0) / tilePx
        val tyBefore = dev.cm4ker.meshnet.app.ui.components.OsmTileCache.latToTileY(camLat, camZoom) + (centroidY - viewH / 2.0) / tilePx
        val pinnedLon = dev.cm4ker.meshnet.app.ui.components.OsmTileCache.tileXToLon(txBefore, camZoom)
        val pinnedLat = dev.cm4ker.meshnet.app.ui.components.OsmTileCache.tileYToLat(tyBefore, camZoom)

        // Zoom in 2x around (centroidX, centroidY) with zero pan
        val nextZoom = camZoom + 1.0
        val scale = Math.pow(2.0, nextZoom - camZoom)
        val newTx = txBefore * scale - (centroidX - viewW / 2.0) / tilePx
        val newTy = tyBefore * scale - (centroidY - viewH / 2.0) / tilePx
        camZoom = nextZoom
        camLon = dev.cm4ker.meshnet.app.ui.components.OsmTileCache.tileXToLon(newTx, nextZoom)
        camLat = dev.cm4ker.meshnet.app.ui.components.OsmTileCache.tileYToLat(newTy, nextZoom)

        // Verify the exact same lat/lon projects back onto (centroidX, centroidY)!
        val projX = viewW / 2.0 + (dev.cm4ker.meshnet.app.ui.components.OsmTileCache.lonToTileX(pinnedLon, camZoom) - dev.cm4ker.meshnet.app.ui.components.OsmTileCache.lonToTileX(camLon, camZoom)) * tilePx
        val projY = viewH / 2.0 + (dev.cm4ker.meshnet.app.ui.components.OsmTileCache.latToTileY(pinnedLat, camZoom) - dev.cm4ker.meshnet.app.ui.components.OsmTileCache.latToTileY(camLat, camZoom)) * tilePx
        assertTrue("Pinned X drifted: $projX vs $centroidX", kotlin.math.abs(projX - centroidX) < 0.01)
        assertTrue("Pinned Y drifted: $projY vs $centroidY", kotlin.math.abs(projY - centroidY) < 0.01)
    }

    @Test
    fun awaitCliReplyWaitsThroughWaitingAndLegacySentUntilDone() = runBlocking {
        val nodeKey = "424242424242"
        var snap = SessionSnapshot()

        val outcome = awaitCliReply(
            getSnapshot = { snap },
            nodeKey = nodeKey,
            command = "get radio",
            onSendCli = { cmd ->
                snap = SessionSnapshot(
                    consoles = mapOf(
                        nodeKey to listOf(
                            ConsoleEntryRecord(
                                id = "c1",
                                command = cmd,
                                tag = "a1",
                                reply = null,
                                status = "waiting",
                                error = null,
                                atMs = 1000L
                            )
                        )
                    )
                )
                launch {
                    delay(150)
                    // Simulate legacy `"sent"` transition before remote node answers.
                    snap = SessionSnapshot(
                        consoles = mapOf(
                            nodeKey to listOf(
                                ConsoleEntryRecord(
                                    id = "c1",
                                    command = cmd,
                                    tag = "a1",
                                    reply = null,
                                    status = "sent",
                                    error = null,
                                    atMs = 1000L
                                )
                            )
                        )
                    )
                    delay(150)
                    snap = SessionSnapshot(
                        consoles = mapOf(
                            nodeKey to listOf(
                                ConsoleEntryRecord(
                                    id = "c1",
                                    command = cmd,
                                    tag = "a1",
                                    reply = "> 868.731,62.5,7,7",
                                    status = "done",
                                    error = null,
                                    atMs = 1000L
                                )
                            )
                        )
                    )
                }
            },
            timeoutMs = 2_000L
        )

        assertTrue("Expected ok outcome after waiting/sent -> done", outcome.ok)
        assertFalse(outcome.timedOut)
        assertEquals("> 868.731,62.5,7,7", outcome.reply)
    }

    @Test
    fun mapCameraProjectionMatchesCameraProjectAcrossBearingsAndAntimeridian() {
        val cam = dev.cm4ker.meshnet.app.ui.components.MapCameraState(54.99, 73.37, 11.4)
        for (bearing in doubleArrayOf(0.0, 37.5, 180.0, 275.2)) {
            cam.bearing = bearing
            val proj = cam.snapshotProjection(1080f, 2340f, 3f)
            val points = listOf(
                54.99 to 73.37,
                55.12 to 73.58,
                54.81 to 73.11,
                55.0 to -179.5
            )
            for ((lat, lon) in points) {
                val expected = cam.project(lat, lon, 1080f, 2340f, 3f)
                val actual = proj.project(lat, lon)
                assertEquals("X mismatch at bearing=$bearing", expected.x, actual.x, 0.05f)
                assertEquals("Y mismatch at bearing=$bearing", expected.y, actual.y, 0.05f)
            }
        }
    }
}
