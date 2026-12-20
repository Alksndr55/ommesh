package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.location.LatLon
import dev.cm4ker.meshnet.app.model.LppReadingRecord
import dev.cm4ker.meshnet.app.model.MessageDirection
import dev.cm4ker.meshnet.app.model.MessageEcho
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.model.MessageStatus
import dev.cm4ker.meshnet.app.model.ReactionRecord
import dev.cm4ker.meshnet.app.model.SelfInfo
import dev.cm4ker.meshnet.app.model.TelemetryRecord
import dev.cm4ker.meshnet.app.session.OmmeshAppPrefs
import dev.cm4ker.meshnet.app.text.BodySegment
import dev.cm4ker.meshnet.app.text.ComposerFormatChoice
import dev.cm4ker.meshnet.app.text.TextFormat
import dev.cm4ker.meshnet.app.ui.components.ChatDisplayItem
import dev.cm4ker.meshnet.app.ui.components.ChatScrollStick
import dev.cm4ker.meshnet.app.ui.components.ChatZoom
import dev.cm4ker.meshnet.app.ui.components.ChatZoomVisibleItem
import dev.cm4ker.meshnet.app.ui.components.LinkPreviewUiState
import dev.cm4ker.meshnet.app.ui.components.MathFormulaParser
import dev.cm4ker.meshnet.app.ui.components.MathNode
import dev.cm4ker.meshnet.app.ui.components.VisibleItemMetric
import dev.cm4ker.meshnet.app.ui.components.buildChatDisplayItems
import dev.cm4ker.meshnet.app.ui.components.buildUiReactors
import dev.cm4ker.meshnet.app.ui.components.chatBackdropAlphaByte
import dev.cm4ker.meshnet.app.ui.components.chatBackdropAssetPath
import dev.cm4ker.meshnet.app.ui.components.chatBackdropTileWidthPx
import dev.cm4ker.meshnet.app.ui.components.computeMessageSpread
import dev.cm4ker.meshnet.app.ui.components.firstUnreadIncomingIndex
import dev.cm4ker.meshnet.app.ui.components.formatPlaceWords
import dev.cm4ker.meshnet.app.ui.components.formatRetryCountdown
import dev.cm4ker.meshnet.app.ui.components.furthestSeenMessageIdForRead
import dev.cm4ker.meshnet.app.ui.components.groupUiReactions
import dev.cm4ker.meshnet.app.ui.components.isDirectMessageGaveUp
import dev.cm4ker.meshnet.app.ui.components.isDirectMessageTrying
import dev.cm4ker.meshnet.app.ui.components.isMessageRetryLooping
import dev.cm4ker.meshnet.app.ui.components.parseRouteHashes
import dev.cm4ker.meshnet.app.ui.components.transmissionNoticeKey
import dev.cm4ker.meshnet.app.ui.components.placeBearingDeg
import dev.cm4ker.meshnet.app.ui.components.placeDistanceKm
import dev.cm4ker.meshnet.app.ui.components.resolveRadioGpsPosition
import dev.cm4ker.meshnet.app.ui.screens.jumboEmojiFontSp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationFeaturesTest {

    @Test
    fun queuedTextWaitsForTxAndUsesTheSharedFailureLabels() {
        assertEquals("chats.status.queuedTitle", transmissionNoticeKey(MessageStatus.QUEUED, null))
        assertEquals("chats.details.waitingTx", transmissionNoticeKey(MessageStatus.SENDING, null))
        assertNull(transmissionNoticeKey(MessageStatus.SENT, null))
        assertNull(transmissionNoticeKey(MessageStatus.DELIVERED, "Статус передачи неизвестен"))
        assertNull(transmissionNoticeKey(MessageStatus.FAILED, "some other error"))
        assertEquals("common.error.queueFull", transmissionNoticeKey(MessageStatus.FAILED, "Очередь радио заполнена"))
        assertEquals("common.error.queueExpired", transmissionNoticeKey(MessageStatus.FAILED, "Не передано: эфир не освободился за 60 секунд"))
        assertEquals("common.error.queueFailed", transmissionNoticeKey(MessageStatus.FAILED, "Радио не смогло передать сообщение"))
        assertEquals("common.error.queueUnknown", transmissionNoticeKey(MessageStatus.FAILED, "Статус передачи неизвестен"))
        assertEquals("common.error.queueDisconnected", transmissionNoticeKey(MessageStatus.FAILED, "Радио отключилось: статус передачи неизвестен"))
    }

    private fun sampleMsg(
        id: String,
        direction: MessageDirection = MessageDirection.IN,
        sender: String? = "Alice",
        status: MessageStatus = MessageStatus.DELIVERED,
        attempt: Int = 0,
        maxAttempts: Int = 0,
        nextRetryAt: Long? = null
    ) = MessageRecord(
        id = id,
        conversation = "ch:0",
        direction = direction,
        text = "msg $id",
        senderName = sender,
        timestamp = 1_700_000_000L,
        receivedAt = 1_700_000_000_000L,
        snr = 4.5,
        hops = 1,
        status = status,
        ackTag = null,
        roundTripMs = null,
        error = null,
        attempt = attempt,
        maxAttempts = maxAttempts,
        nextRetryAt = nextRetryAt
    )

    @Test
    fun mathFormulaParserHandlesCommonLatexAndFallback() {
        val simple = MathFormulaParser.parse("E = mc^2")
        assertNotNull(simple)
        assertFalse(MathFormulaParser.hasStructuralNodes(simple!!))

        val greek = MathFormulaParser.parse("\\alpha + \\beta \\le \\gamma")
        assertNotNull(greek)
        assertFalse(MathFormulaParser.hasStructuralNodes(greek!!))

        val frac = MathFormulaParser.parse("\\frac{a + b}{c^2}")
        assertNotNull(frac)
        assertTrue(MathFormulaParser.hasStructuralNodes(frac!!))

        val sqrt = MathFormulaParser.parse("\\sqrt[3]{x^2 + 1}")
        assertNotNull(sqrt)
        assertTrue(MathFormulaParser.hasStructuralNodes(sqrt!!))

        val sum = MathFormulaParser.parse("\\sum_{i=1}^{n} i^2")
        assertNotNull(sum)
        assertTrue(MathFormulaParser.hasStructuralNodes(sum!!))

        val matrix = MathFormulaParser.parse("\\begin{pmatrix} 1 & 2 \\\\ 3 & 4 \\end{pmatrix}")
        assertNotNull(matrix)
        assertTrue(MathFormulaParser.hasStructuralNodes(matrix!!))
        assertTrue(matrix is MathNode.Matrix || (matrix is MathNode.Row && matrix.items.any { it is MathNode.Matrix }))

        // Invalid syntax returns null for raw fallback
        assertNull(MathFormulaParser.parse("\\frac{a}"))
        assertNull(MathFormulaParser.parse("{unclosed"))
        assertNull(MathFormulaParser.parse("\\begin{matrix} 1 \\end{pmatrix}"))
        assertNull(MathFormulaParser.parse("   "))
    }

    @Test
    fun textFormatExtractsBareWwwBalancedParensAndNoThreeUrlCap() {
        val text = "Look at www.example.com/a, (https://en.wikipedia.org/wiki/Mesh_(network)), " +
            "https://a.example.org/1 https://b.example.org/2 https://c.example.org/3 https://d.example.org/4"
        val links = TextFormat.extractWebLinks(text)
        assertEquals(6, links.size)
        assertEquals("https://www.example.com/a", links[0].href)
        assertEquals("www.example.com/a", links[0].text)
        assertEquals("https://en.wikipedia.org/wiki/Mesh_(network)", links[1].href)

        val previewUrls = TextFormat.extractPreviewUrls(text)
        assertEquals(6, previewUrls.size)
        assertTrue(TextFormat.extractPreviewUrls("https://internal.test/secret").isEmpty())
        assertTrue(TextFormat.hasFormattingOrTokens("visit www.ommesh.ru now"))
        assertTrue(TextFormat.hasFormattingOrTokens("meet at geo:55.7558,37.6173"))
    }

    @Test
    fun textFormatSplitsCodeAndMathBlocksCleanly() {
        val msg = "Before\n```kotlin\nval x = 1\n```\nMiddle\n\$\$\\frac{1}{2}\$\$\nAfter"
        assertTrue(TextFormat.needsBlockLayout(msg))
        val segs = TextFormat.splitBodySegments(msg)
        val codeBlocks = segs.filterIsInstance<BodySegment.CodeBlock>()
        val mathBlocks = segs.filterIsInstance<BodySegment.MathBlock>()
        assertEquals(1, codeBlocks.size)
        assertTrue(codeBlocks[0].code.contains("val x = 1"))
        assertEquals(1, mathBlocks.size)
        assertEquals("\\frac{1}{2}", mathBlocks[0].tex)
        assertTrue(mathBlocks[0].display)
    }

    @Test
    fun textFormatSelectionToggleWrapsAndUnwrapsMathAndStyles() {
        val wrappedMath = TextFormat.toggleSelectionFormat("hello x+1 world", 6, 9, ComposerFormatChoice.MATH)
        assertNotNull(wrappedMath)
        assertEquals("hello \$\$x+1\$\$ world", wrappedMath!!.text)
        assertTrue(TextFormat.isSelectionFormatted(wrappedMath.text, wrappedMath.start, wrappedMath.end, ComposerFormatChoice.MATH))

        val unwrappedMath = TextFormat.toggleSelectionFormat(
            wrappedMath.text,
            wrappedMath.start,
            wrappedMath.end,
            ComposerFormatChoice.MATH
        )
        assertNotNull(unwrappedMath)
        assertEquals("hello x+1 world", unwrappedMath!!.text)
        assertFalse(TextFormat.isSelectionFormatted(unwrappedMath.text, unwrappedMath.start, unwrappedMath.end, ComposerFormatChoice.MATH))

        val wrappedBold = TextFormat.toggleSelectionFormat("hi there", 3, 8, ComposerFormatChoice.BOLD)
        assertNotNull(wrappedBold)
        assertEquals("hi **there**", wrappedBold!!.text)
        assertTrue(TextFormat.isSelectionFormatted(wrappedBold.text, wrappedBold.start, wrappedBold.end, ComposerFormatChoice.BOLD))
    }

    @Test
    fun chatBackdropHelpersHandleAllNinePatternsStrengthAndScale() {
        assertNull(chatBackdropAssetPath("none", isDark = true))
        for (id in listOf("doodles", "planets", "botanical", "science", "blocks", "expedition", "damask", "confetti")) {
            assertEquals("backgrounds/$id-dark.webp", chatBackdropAssetPath(id, isDark = true))
            assertEquals("backgrounds/$id-light.webp", chatBackdropAssetPath(id, isDark = false))
        }
        assertEquals("backgrounds/doodles-dark.webp", chatBackdropAssetPath("mesh", isDark = true))
        assertEquals(0, chatBackdropAlphaByte(0))
        assertEquals(255, chatBackdropAlphaByte(100))
        assertTrue(chatBackdropTileWidthPx(160, 2f) > chatBackdropTileWidthPx(80, 2f))
    }

    @Test
    fun messageSpreadAndRouteHashParsingMatchWebEchoes() {
        val echoes = listOf(
            MessageEcho(snr = -2.0, hops = 1, pathHex = "aa", path = listOf("aa")),
            MessageEcho(snr = 6.5, hops = 1, pathHex = "bb", path = listOf("bb")),
            MessageEcho(snr = 1.0, hops = 2, pathHex = "aa cc", path = listOf("aa", "cc")),
            MessageEcho(snr = -4.0, hops = 3, pathHex = "bb dd ee", path = listOf("bb", "dd", "ee"))
        )
        val spread = computeMessageSpread(echoes)
        assertEquals(listOf("bb", "aa"), spread.first.map { it.hash })
        assertEquals(6.5, spread.first[0].snr!!, 0.001)
        assertEquals(listOf("cc", "dd", "ee"), spread.further)
        assertEquals(3, spread.farthest)
        assertEquals(2, spread.chains.size)

        assertNull(parseRouteHashes(null))
        assertEquals(emptyList<String>(), parseRouteHashes(""))
        assertEquals(listOf("ab", "cd", "ef"), parseRouteHashes("AB  cd ef"))
    }

    @Test
    fun firstUnreadIncomingIndexCountsOnlyIncomingMessages() {
        val msgs = listOf(
            sampleMsg("1", MessageDirection.IN),
            sampleMsg("2", MessageDirection.OUT),
            sampleMsg("3", MessageDirection.IN),
            sampleMsg("4", MessageDirection.OUT),
            sampleMsg("5", MessageDirection.IN)
        )
        assertEquals(4, firstUnreadIncomingIndex(msgs, 1))
        assertEquals(2, firstUnreadIncomingIndex(msgs, 2))
        assertEquals(0, firstUnreadIncomingIndex(msgs, 3))
        assertEquals(-1, firstUnreadIncomingIndex(msgs, 0))
    }

    @Test
    fun retryCountdownAndStatusPredicates() {
        assertEquals("0:00", formatRetryCountdown(0))
        assertEquals("0:06", formatRetryCountdown(5_100))
        assertEquals("2:05", formatRetryCountdown(125_000))

        val loopingDm = sampleMsg(
            "m1",
            direction = MessageDirection.OUT,
            status = MessageStatus.UNCONFIRMED,
            attempt = 1,
            maxAttempts = 5,
            nextRetryAt = 9_999_999_999_000L
        )
        assertTrue(isMessageRetryLooping(loopingDm))
        assertTrue(isDirectMessageTrying(loopingDm, isDirect = true))
        assertFalse(isDirectMessageGaveUp(loopingDm, isDirect = true))

        val gaveUpDm = sampleMsg(
            "m2",
            direction = MessageDirection.OUT,
            status = MessageStatus.UNCONFIRMED,
            attempt = 4,
            maxAttempts = 5,
            nextRetryAt = null
        )
        assertFalse(isMessageRetryLooping(gaveUpDm))
        assertFalse(isDirectMessageTrying(gaveUpDm, isDirect = true))
        assertTrue(isDirectMessageGaveUp(gaveUpDm, isDirect = true))
    }

    @Test
    fun hiddenRunsFoldAndExpandBlockedSenders() {
        val msgs = listOf(
            sampleMsg("a", sender = "Alice"),
            sampleMsg("b", sender = "Spam"),
            sampleMsg("c", sender = "Spam"),
            sampleMsg("d", sender = "Bob")
        )
        val folded = buildChatDisplayItems(msgs, isBlocked = { it.senderName == "Spam" }, unfoldedRunIds = emptySet())
        assertEquals(3, folded.size)
        val run = folded[1] as ChatDisplayItem.HiddenRunItem
        assertEquals("b", run.id)
        assertEquals(2, run.count)
        assertEquals(listOf("Spam"), run.names)
        assertFalse(run.open)

        val unfolded = buildChatDisplayItems(msgs, isBlocked = { it.senderName == "Spam" }, unfoldedRunIds = setOf("b"))
        assertEquals(5, unfolded.size)
        assertTrue((unfolded[2] as ChatDisplayItem.MessageItem).fromHidden)
        assertTrue((unfolded[3] as ChatDisplayItem.MessageItem).fromHidden)
    }

    @Test
    fun reactionsGroupingPreservesRelaysUnheardWaitingAndFiltersBlocked() {
        val recs = listOf(
            ReactionRecord(emoji = "👍", by = "Me", mine = true, relays = 0, unheard = true, unread = false),
            ReactionRecord(emoji = "👍", by = "Spam", mine = false, relays = 0, unheard = false, unread = false),
            ReactionRecord(emoji = "🔥", by = "Alice", mine = false, relays = 2, unheard = false, unread = true)
        )
        val groups = groupUiReactions(recs, selfName = "Me", isChannel = true, isBlocked = { it == "Spam" })
        assertEquals(2, groups.size)
        assertEquals("👍", groups[0].emoji)
        assertEquals(1, groups[0].count)
        assertTrue(groups[0].mine)
        assertTrue(groups[0].unheard)
        assertEquals("🔥", groups[1].emoji)
        assertTrue(groups[1].unread)

        val reactors = buildUiReactors(recs, selfName = "Me", isChannel = true, isBlocked = { it == "Spam" })
        assertEquals(2, reactors.size)
        assertTrue(reactors[0].mine)
        assertEquals("Alice", reactors[1].name)
    }

    @Test
    fun radioGpsResolutionAndPlaceGeoMath() {
        val self = SelfInfo(
            advType = 1, txPower = 20, maxTxPower = 22, publicKey = "abcd",
            lat = 55.75, lon = 37.61, frequencyKhz = 869525, bandwidthHz = 250000,
            spreadingFactor = 11, codingRate = 5, name = "Radio"
        )
        val lpp = TelemetryRecord(
            readings = listOf(LppReadingRecord(channel = 1, type = "gps", lat = 55.80, lon = 37.70)),
            atMs = 1_000L
        )
        val withGps = resolveRadioGpsPosition(self, mapOf("gps" to "1"), lpp)
        assertTrue(withGps.hasGps)
        assertEquals(55.80, withGps.position!!.lat, 1e-6)

        val noGps = resolveRadioGpsPosition(self, emptyMap(), null)
        assertFalse(noGps.hasGps)
        assertEquals(55.75, noGps.position!!.lat, 1e-6)

        val dist = placeDistanceKm(55.0, 37.0, 56.0, 37.0)
        assertTrue(dist in 110.0..112.0)
        assertEquals(0.0, placeBearingDeg(55.0, 37.0, 56.0, 37.0), 1.0)
        assertEquals(90.0, placeBearingDeg(0.0, 0.0, 0.0, 1.0), 1.0)

        val wordsNoMe = formatPlaceWords(55.7558, 37.6173, rough = false, accuracyM = null, me = null, isOutgoing = false, lang = "en")
        assertEquals("55.75580, 37.61730", wordsNoMe.head)
        val wordsNear = formatPlaceWords(55.7558, 37.6173, rough = false, accuracyM = 10.0, me = LatLon(55.7558, 37.6173), isOutgoing = true, lang = "en")
        assertTrue(wordsNear.head.isNotBlank())
    }

    @Test
    fun linkPreviewUiStateAndJumboSizes() {
        val url = "https://example.com/test"
        assertTrue(LinkPreviewUiState.isShown("m1", url, OmmeshAppPrefs.PREVIEW_AUTO))
        LinkPreviewUiState.fold("m1", url)
        assertFalse(LinkPreviewUiState.isShown("m1", url, OmmeshAppPrefs.PREVIEW_AUTO))
        LinkPreviewUiState.open("m1", url)
        assertTrue(LinkPreviewUiState.isShown("m1", url, OmmeshAppPrefs.PREVIEW_AUTO))

        assertFalse(LinkPreviewUiState.isShown("m2", url, OmmeshAppPrefs.PREVIEW_TAP))
        LinkPreviewUiState.open("m2", url)
        assertTrue(LinkPreviewUiState.isShown("m2", url, OmmeshAppPrefs.PREVIEW_TAP))

        assertEquals(72, jumboEmojiFontSp(1))
        assertEquals(56, jumboEmojiFontSp(2))
        assertEquals(44, jumboEmojiFontSp(3))
    }

    @Test
    fun furthestSeenMessageIdForReadHandlesThresholdsBottomAndHiddenRuns() {
        val msgs = listOf(
            sampleMsg("m1", MessageDirection.IN, "Alice"),
            sampleMsg("m2", MessageDirection.IN, "Alice"),
            sampleMsg("m3", MessageDirection.IN, "Spammer"),
            sampleMsg("m4", MessageDirection.IN, "Spammer"),
            sampleMsg("m5", MessageDirection.IN, "Bob"),
            sampleMsg("m6", MessageDirection.OUT, null)
        )
        val items = buildChatDisplayItems(
            messages = msgs,
            isBlocked = { it.senderName == "Spammer" },
            unfoldedRunIds = emptySet()
        )
        // items: [m1 (0), m2 (1), hidden(m3..m4) (2), m5 (3), m6 (4)]
        assertEquals(5, items.size)

        // Item 1 (m2) barely peeks 10px out of 100px at bottom (viewport 0..1000) -> only m1 counts as seen!
        val peekSeen = furthestSeenMessageIdForRead(
            displayItems = items,
            visibleItems = listOf(
                VisibleItemMetric(index = 0, offset = 850, size = 100),
                VisibleItemMetric(index = 1, offset = 990, size = 100)
            ),
            viewportStartOffset = 0,
            viewportEndOffset = 1000,
            canScrollForward = true
        )
        assertEquals("m1", peekSeen)

        // Scrolling past a folded HiddenRunItem advances through its last hidden message (m4).
        val hiddenSeen = furthestSeenMessageIdForRead(
            displayItems = items,
            visibleItems = listOf(
                VisibleItemMetric(index = 1, offset = 700, size = 100),
                VisibleItemMetric(index = 2, offset = 820, size = 80)
            ),
            viewportStartOffset = 0,
            viewportEndOffset = 1000,
            canScrollForward = true
        )
        assertEquals("m4", hiddenSeen)

        // A very tall message (1600px > 1000px viewport) counts once >= viewportHeight/4 (250px) is in sight.
        val tallNotYet = furthestSeenMessageIdForRead(
            displayItems = items,
            visibleItems = listOf(
                VisibleItemMetric(index = 2, offset = 700, size = 80),
                VisibleItemMetric(index = 3, offset = 800, size = 1600)
            ),
            viewportStartOffset = 0,
            viewportEndOffset = 1000,
            canScrollForward = true
        )
        assertEquals("m4", tallNotYet)
        val tallSeen = furthestSeenMessageIdForRead(
            displayItems = items,
            visibleItems = listOf(
                VisibleItemMetric(index = 2, offset = 600, size = 80),
                VisibleItemMetric(index = 3, offset = 720, size = 1600)
            ),
            viewportStartOffset = 0,
            viewportEndOffset = 1000,
            canScrollForward = true
        )
        assertEquals("m5", tallSeen)

        // At bottom (!canScrollForward) even trailing outgoing item marks through the very end.
        val atBottom = furthestSeenMessageIdForRead(
            displayItems = items,
            visibleItems = listOf(
                VisibleItemMetric(index = 3, offset = 800, size = 100),
                VisibleItemMetric(index = 4, offset = 910, size = 100)
            ),
            viewportStartOffset = 0,
            viewportEndOffset = 1000,
            canScrollForward = false
        )
        assertEquals("m6", atBottom)
    }

    @Test
    fun chatZoomPinchScaleClampsAndPreservesSmoothRatio() {
        assertEquals(1.50f, ChatZoom.pinchScale(1.0f, 100f, 150f), 0.0001f)
        assertEquals(2.25f, ChatZoom.pinchScale(1.5f, 100f, 150f), 0.0001f)
        assertEquals(1.03f, ChatZoom.pinchScale(1.0f, 100f, 103f), 0.0001f)
        assertEquals(ChatZoom.MAX_SCALE, ChatZoom.pinchScale(1.0f, 100f, 500f), 0.0001f)
        assertEquals(ChatZoom.MIN_SCALE, ChatZoom.pinchScale(1.0f, 100f, 20f), 0.0001f)
        assertEquals(1.50f, ChatZoom.pinchScale(1.5f, 5f, 200f, minSpanPx = 10f), 0.0001f)
        assertEquals(1.00f, ChatZoom.clampScale(Float.NaN), 0.0001f)
    }

    @Test
    fun chatZoomSettleSnapsBackNearBaseScale() {
        assertNull(ChatZoom.settleScale(1.04f, 1.0f))
        assertNull(ChatZoom.settleScale(0.95f, 1.0f))
        assertNull(ChatZoom.settleScale(1.53f, 1.5f))
        assertEquals(1.80f, ChatZoom.settleScale(1.8f, 1.0f)!!, 0.0001f)
        assertEquals(1.20f, ChatZoom.settleScale(1.2f, 1.5f)!!, 0.0001f)
        assertEquals(2.60f, ChatZoom.settleScale(2.6f, 2.0f)!!, 0.0001f)
    }

    @Test
    fun chatZoomAnchorFindsItemAndCorrectsReflowDrift() {
        val before = listOf(
            ChatZoomVisibleItem(key = "m1", index = 0, offset = 100, size = 60),
            ChatZoomVisibleItem(key = "m2", index = 1, offset = 170, size = 60),
            ChatZoomVisibleItem(key = "m3", index = 2, offset = 240, size = 80)
        )
        // Midpoint of m2 is 170 + 30 = 200 (ratio = 0.5).
        val anchor = ChatZoom.findAnchor(before, targetOffsetPx = 200f)
        assertNotNull(anchor)
        assertEquals("m2", anchor!!.key)
        assertEquals(0.5f, anchor.ratio, 0.0001f)

        // After zooming to 200%, m1 grew to 120 and m2 grew to 120, pushing m2 down to offset 230.
        val after = listOf(
            ChatZoomVisibleItem(key = "m1", index = 0, offset = 100, size = 120),
            ChatZoomVisibleItem(key = "m2", index = 1, offset = 230, size = 120),
            ChatZoomVisibleItem(key = "m3", index = 2, offset = 360, size = 160)
        )
        // New midpoint of m2 is 230 + 60 = 290; needs +90px forward scroll to return to 200.
        assertEquals(90f, ChatZoom.computeAnchorCorrection(after, anchor), 0.0001f)

        // When target falls in a gap between items, findAnchor selects the closest item.
        val gapAnchor = ChatZoom.findAnchor(before, targetOffsetPx = 168f)
        assertNotNull(gapAnchor)
        assertEquals("m2", gapAnchor!!.key)
        assertEquals(0f, gapAnchor.ratio, 0.0001f)

        // Sub-half-pixel drift produces 0 correction to avoid jitter.
        val settled = listOf(
            ChatZoomVisibleItem(key = "m2", index = 1, offset = 140, size = 120)
        )
        assertEquals(0f, ChatZoom.computeAnchorCorrection(settled, anchor), 0.0001f)
    }

    @Test
    fun chatScrollStickDistanceAndThresholdTrackLiveBottom() {
        assertEquals(
            0,
            ChatScrollStick.distanceFromBottomPx(
                totalItemsCount = 0,
                lastVisibleIndex = -1,
                lastVisibleOffset = 0,
                lastVisibleSize = 0,
                viewportEndOffset = 1000,
                afterContentPadding = 60,
                canScrollForward = false
            )
        )
        assertEquals(
            0,
            ChatScrollStick.distanceFromBottomPx(
                totalItemsCount = 20,
                lastVisibleIndex = 19,
                lastVisibleOffset = 840,
                lastVisibleSize = 100,
                viewportEndOffset = 1000,
                afterContentPadding = 60,
                canScrollForward = false
            )
        )
        // Last item partially below bottom edge by 35px (including afterContentPadding).
        val dist = ChatScrollStick.distanceFromBottomPx(
            totalItemsCount = 20,
            lastVisibleIndex = 19,
            lastVisibleOffset = 875,
            lastVisibleSize = 100,
            viewportEndOffset = 1000,
            afterContentPadding = 60,
            canScrollForward = true
        )
        assertEquals(35, dist)
        assertTrue(ChatScrollStick.isWithinStickThreshold(dist, thresholdPx = 120))
        assertFalse(ChatScrollStick.isWithinStickThreshold(dist, thresholdPx = 20))

        // Last item scrolled completely below viewport.
        val offscreen = ChatScrollStick.distanceFromBottomPx(
            totalItemsCount = 20,
            lastVisibleIndex = 17,
            lastVisibleOffset = 850,
            lastVisibleSize = 100,
            viewportEndOffset = 1000,
            afterContentPadding = 60,
            canScrollForward = true
        )
        assertEquals(Int.MAX_VALUE, offscreen)
        assertFalse(ChatScrollStick.isWithinStickThreshold(offscreen, thresholdPx = 120))
    }

    @Test
    fun chatScrollStickCompensatesImeAndComposerViewportResize() {
        // Keyboard opens while pinned to bottom: advance by exact shrink delta and keep pinned.
        assertEquals(
            ChatScrollStick.ViewportResizeAction.PinToBottom(720f),
            ChatScrollStick.onViewportHeightChanged(
                prevHeightPx = 1800,
                nextHeightPx = 1080,
                pinnedToBottom = true,
                totalItemsCount = 30,
                canScrollForward = true
            )
        )
        // Multiline composer grows by 66px while typing at bottom.
        assertEquals(
            ChatScrollStick.ViewportResizeAction.PinToBottom(66f),
            ChatScrollStick.onViewportHeightChanged(
                prevHeightPx = 1080,
                nextHeightPx = 1014,
                pinnedToBottom = true,
                totalItemsCount = 30,
                canScrollForward = true
            )
        )
        // Keyboard closes while pinned to bottom: do not scroll upward away from live bottom.
        assertEquals(
            ChatScrollStick.ViewportResizeAction.None,
            ChatScrollStick.onViewportHeightChanged(
                prevHeightPx = 1080,
                nextHeightPx = 1800,
                pinnedToBottom = true,
                totalItemsCount = 30,
                canScrollForward = false
            )
        )
        // Keyboard opens while scrolled up reading history: keep message above composer in sight.
        assertEquals(
            ChatScrollStick.ViewportResizeAction.ShiftBy(720f),
            ChatScrollStick.onViewportHeightChanged(
                prevHeightPx = 1800,
                nextHeightPx = 1080,
                pinnedToBottom = false,
                totalItemsCount = 30,
                canScrollForward = true
            )
        )
        // Keyboard closes while reading history (still has content below): shift back cleanly.
        assertEquals(
            ChatScrollStick.ViewportResizeAction.ShiftBy(-720f),
            ChatScrollStick.onViewportHeightChanged(
                prevHeightPx = 1080,
                nextHeightPx = 1800,
                pinnedToBottom = false,
                totalItemsCount = 30,
                canScrollForward = true
            )
        )
        // Keyboard closes when already clamped to end: do not over-scroll upward.
        assertEquals(
            ChatScrollStick.ViewportResizeAction.None,
            ChatScrollStick.onViewportHeightChanged(
                prevHeightPx = 1080,
                nextHeightPx = 1800,
                pinnedToBottom = false,
                totalItemsCount = 30,
                canScrollForward = false
            )
        )
        // Initial layout or empty list produces no action.
        assertEquals(
            ChatScrollStick.ViewportResizeAction.None,
            ChatScrollStick.onViewportHeightChanged(0, 1800, true, 30, false)
        )
        assertEquals(
            ChatScrollStick.ViewportResizeAction.None,
            ChatScrollStick.onViewportHeightChanged(1800, 1080, true, 0, false)
        )
    }

    @Test
    fun chatScrollStickAppendAndEffectiveAtBottomHandleTypingBackgroundAndSearch() {
        // Incoming message while typing at bottom in foreground -> auto-scroll!
        assertEquals(
            ChatScrollStick.AppendAction.SCROLL_TO_BOTTOM_AND_PIN,
            ChatScrollStick.onItemsAppended(
                isSearching = false,
                isAppForeground = true,
                pinnedToBottom = true,
                currentUnread = 0,
                lastIsOutgoing = false
            )
        )
        // Incoming message while user scrolled up reading history -> stay put.
        assertEquals(
            ChatScrollStick.AppendAction.KEEP_POSITION,
            ChatScrollStick.onItemsAppended(
                isSearching = false,
                isAppForeground = true,
                pinnedToBottom = false,
                currentUnread = 0,
                lastIsOutgoing = false
            )
        )
        // Incoming message in background or with unread backlog -> unpin and do not jump past unread.
        assertEquals(
            ChatScrollStick.AppendAction.UNPIN_AND_STAY,
            ChatScrollStick.onItemsAppended(
                isSearching = false,
                isAppForeground = false,
                pinnedToBottom = true,
                currentUnread = 0,
                lastIsOutgoing = false
            )
        )
        assertEquals(
            ChatScrollStick.AppendAction.UNPIN_AND_STAY,
            ChatScrollStick.onItemsAppended(
                isSearching = false,
                isAppForeground = true,
                pinnedToBottom = true,
                currentUnread = 2,
                lastIsOutgoing = false
            )
        )
        // Outgoing message always scrolls to bottom and re-pins.
        assertEquals(
            ChatScrollStick.AppendAction.SCROLL_TO_BOTTOM_AND_PIN,
            ChatScrollStick.onItemsAppended(
                isSearching = false,
                isAppForeground = true,
                pinnedToBottom = false,
                currentUnread = 2,
                lastIsOutgoing = true
            )
        )
        // In-chat search never auto-scrolls away from matches.
        assertEquals(
            ChatScrollStick.AppendAction.KEEP_POSITION,
            ChatScrollStick.onItemsAppended(
                isSearching = true,
                isAppForeground = true,
                pinnedToBottom = true,
                currentUnread = 0,
                lastIsOutgoing = true
            )
        )

        // Effective at-bottom stays true while pinned even across 1-frame IME/append layout transitions.
        assertTrue(ChatScrollStick.effectiveAtBottom(isSearching = false, pinnedToBottom = true, layoutAtBottom = false))
        assertTrue(ChatScrollStick.effectiveAtBottom(isSearching = false, pinnedToBottom = false, layoutAtBottom = true))
        assertFalse(ChatScrollStick.effectiveAtBottom(isSearching = false, pinnedToBottom = false, layoutAtBottom = false))
        assertFalse(ChatScrollStick.effectiveAtBottom(isSearching = true, pinnedToBottom = true, layoutAtBottom = true))
    }
}
