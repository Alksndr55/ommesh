package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.text.LinkPreviewKind
import dev.cm4ker.meshnet.app.text.LinkPreviewParsed
import dev.cm4ker.meshnet.app.text.LinkPreviewStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class LinkPreviewTest {

    @Before
    fun setUp() {
        LinkPreviewStore.clearCache(deleteDiskFile = false)
    }

    @Test
    fun extractUrlsDeduplicatesAndStripsTrailingPunctuation() {
        val text = "Глянь https://ommesh.ru/docs, и ещё https://ommesh.ru/docs. И https://example.com/a.png!"
        val urls = LinkPreviewStore.extractUrls(text)
        assertEquals(listOf("https://ommesh.ru/docs", "https://example.com/a.png"), urls)
    }

    @Test
    fun parsePageFileMarkAndRefusedResponses() {
        val pageJson = """
            {
              "kind": "page",
              "host": "ommesh.ru",
              "title": "Ommesh",
              "description": "Mesh network",
              "large": true,
              "video": true,
              "duration": 125
            }
        """.trimIndent()
        val page = LinkPreviewStore.parseJson(pageJson)
        assertNotNull(page)
        assertEquals(LinkPreviewKind.PAGE, page!!.kind)
        assertEquals("ommesh.ru", page.host)
        assertEquals("Ommesh", page.title)
        assertTrue(page.large)
        assertTrue(page.video)
        assertEquals(125, page.durationSec)

        // Legacy `ext` fallback
        val fileExtJson = """
            {
              "kind": "file",
              "host": "s3.ommesh.ru",
              "file": { "name": "map.gpx", "ext": "gpx", "size": 20480, "mime": "application/gpx+xml" }
            }
        """.trimIndent()
        val fileExt = LinkPreviewStore.parseJson(fileExtJson)
        assertNotNull(fileExt)
        assertEquals(LinkPreviewKind.FILE, fileExt!!.kind)
        assertEquals("GPX", fileExt.file?.ext)
        assertEquals("GPX", fileExt.file?.mark)
        assertEquals(20480L, fileExt.file?.size)
        assertFalse(fileExt.large)

        // Canonical `preview.ommesh.ru` `file.mark` badge field (fixes line 121 bug!)
        val fileMarkJson = """
            {
              "kind": "file",
              "host": "s3.ommesh.ru",
              "file": { "name": "firmware.bin", "mark": "bin", "size": 102400 }
            }
        """.trimIndent()
        val fileMark = LinkPreviewStore.parseJson(fileMarkJson)
        assertNotNull(fileMark)
        assertEquals("BIN", fileMark!!.file?.ext)
        assertEquals("BIN", fileMark.file?.mark)
        assertEquals(102400L, fileMark.file?.size)

        // Refused status response
        val refused = LinkPreviewStore.parseJson("""{"refused":"status 404"}""")
        assertNotNull(refused)
        assertEquals(LinkPreviewKind.NONE, refused!!.kind)
        assertEquals("status 404", refused.refused)
    }

    @Test
    fun linkAllowedEnforcesPublicInternetHostsOnly() {
        // Allowed public URLs
        assertTrue(LinkPreviewStore.linkAllowed("https://ommesh.ru/docs"))
        assertTrue(LinkPreviewStore.linkAllowed("http://example.com:80/page"))
        assertTrue(LinkPreviewStore.linkAllowed("https://example.com:443/page"))
        assertTrue(LinkPreviewStore.linkAllowed("https://1.1.1.1/dns"))
        assertTrue(LinkPreviewStore.linkAllowed("https://172.15.0.1/ok"))
        assertTrue(LinkPreviewStore.linkAllowed("https://172.32.0.1/ok"))
        assertTrue(LinkPreviewStore.linkAllowed("https://[2606:4700:4700::1111]/"))
        assertTrue(LinkPreviewStore.linkAllowed("https://[::ffff:8.8.8.8]/"))

        // Rejected schemes, credentials, ports
        assertFalse(LinkPreviewStore.linkAllowed("ftp://example.com/file"))
        assertFalse(LinkPreviewStore.linkAllowed("file:///etc/passwd"))
        assertFalse(LinkPreviewStore.linkAllowed("javascript:alert(1)"))
        assertFalse(LinkPreviewStore.linkAllowed("https://user:pass@example.com/"))
        assertFalse(LinkPreviewStore.linkAllowed("https://user@example.com/"))
        assertFalse(LinkPreviewStore.linkAllowed("https://example.com:8080/"))

        // Rejected local names
        assertFalse(LinkPreviewStore.linkAllowed("http://localhost/"))
        assertFalse(LinkPreviewStore.linkAllowed("https://app.localhost./"))
        assertFalse(LinkPreviewStore.linkAllowed("http://printer.local/"))
        assertFalse(LinkPreviewStore.linkAllowed("http://router.lan/"))
        assertFalse(LinkPreviewStore.linkAllowed("http://nas.home.arpa/"))
        assertFalse(LinkPreviewStore.linkAllowed("https://svc.internal/"))
        assertFalse(LinkPreviewStore.linkAllowed("https://singlehost/path"))

        // Rejected RFC1918 & special IPv4
        assertFalse(LinkPreviewStore.linkAllowed("http://127.0.0.1/"))
        assertFalse(LinkPreviewStore.linkAllowed("http://10.0.0.1/"))
        assertFalse(LinkPreviewStore.linkAllowed("http://172.16.0.1/"))
        assertFalse(LinkPreviewStore.linkAllowed("http://172.31.255.254/"))
        assertFalse(LinkPreviewStore.linkAllowed("http://192.168.1.1/"))
        assertFalse(LinkPreviewStore.linkAllowed("http://169.254.169.254/"))
        assertFalse(LinkPreviewStore.linkAllowed("http://100.64.0.1/"))
        assertFalse(LinkPreviewStore.linkAllowed("http://0.0.0.0/"))
        assertFalse(LinkPreviewStore.linkAllowed("http://224.0.0.1/"))

        // Rejected private/loopback IPv6
        assertFalse(LinkPreviewStore.linkAllowed("http://[::1]/"))
        assertFalse(LinkPreviewStore.linkAllowed("http://[::]/"))
        assertFalse(LinkPreviewStore.linkAllowed("http://[fe80::1]/"))
        assertFalse(LinkPreviewStore.linkAllowed("http://[fd12:3456::1]/"))
        assertFalse(LinkPreviewStore.linkAllowed("http://[fc00::1]/"))
        assertFalse(LinkPreviewStore.linkAllowed("http://[::ffff:127.0.0.1]/"))
        assertFalse(LinkPreviewStore.linkAllowed("http://[::ffff:192.168.0.1]/"))
        assertFalse(LinkPreviewStore.linkAllowed("http://[2001:db8::1]/"))
    }

    @Test
    fun diskCachePersistsAcrossRestartsAndHonorsTtl() {
        val tmpFile = File.createTempFile("ommesh_link_preview_test", ".json")
        try {
            tmpFile.delete()
            val t0 = 1_750_000_000_000L
            LinkPreviewStore.init(tmpFile, nowMs = t0)
            LinkPreviewStore.putParsed(
                url = "https://ommesh.ru/guide",
                parsed = LinkPreviewParsed(
                    kind = LinkPreviewKind.PAGE,
                    host = "ommesh.ru",
                    title = "Ommesh Guide",
                    description = "Field setup"
                ),
                nowMs = t0
            )
            LinkPreviewStore.flushDiskCache()
            assertTrue(tmpFile.exists())

            // Simulate app restart within 24h TTL
            LinkPreviewStore.clearCache(deleteDiskFile = false)
            LinkPreviewStore.init(tmpFile, nowMs = t0 + 3600_000L)
            val restored = LinkPreviewStore.peek("https://ommesh.ru/guide", nowMs = t0 + 3600_000L)
            assertNotNull(restored)
            assertEquals("Ommesh Guide", restored!!.title)

            // Past 24h TTL -> expired
            LinkPreviewStore.clearCache(deleteDiskFile = false)
            LinkPreviewStore.init(tmpFile, nowMs = t0 + LinkPreviewStore.CACHE_TTL_MS + 1000L)
            assertNull(LinkPreviewStore.peek("https://ommesh.ru/guide", nowMs = t0 + LinkPreviewStore.CACHE_TTL_MS + 1000L))
        } finally {
            tmpFile.delete()
        }
    }

    @Test
    fun autoRateLimiterCapsAtTwentyPerMinute() {
        LinkPreviewStore.resetRateLimiter()
        val t0 = 10_000_000L
        for (i in 0 until LinkPreviewStore.AUTO_RATE_LIMIT_PER_MIN) {
            assertTrue("Token $i should succeed", LinkPreviewStore.tryConsumeAutoToken(t0 + i * 100L))
        }
        assertEquals(0, LinkPreviewStore.autoQuotaRemaining(t0 + 5_000L))
        assertFalse(LinkPreviewStore.tryConsumeAutoToken(t0 + 10_000L))

        // After 60 seconds, slots reopen
        assertTrue(LinkPreviewStore.tryConsumeAutoToken(t0 + LinkPreviewStore.AUTO_RATE_WINDOW_MS + 1L))
    }

    @Test
    fun formatsDurationAndFileSize() {
        assertEquals("2:05", LinkPreviewStore.formatDuration(125))
        assertEquals("1:01:01", LinkPreviewStore.formatDuration(3661))
        assertEquals("512 Б", LinkPreviewStore.formatFileSizeRu(512))
        assertTrue(LinkPreviewStore.formatFileSizeRu(2048).contains("КБ"))
        assertTrue(LinkPreviewStore.formatFileSizeRu(2 * 1024 * 1024).contains("МБ"))
    }
}
