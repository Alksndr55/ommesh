package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.text.LinkPreviewKind
import dev.cm4ker.meshnet.app.text.LinkPreviewStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkPreviewTest {

    @Test
    fun extractUrlsDeduplicatesAndStripsTrailingPunctuation() {
        val text = "Глянь https://ommesh.ru/docs, и ещё https://ommesh.ru/docs. И https://example.com/a.png!"
        val urls = LinkPreviewStore.extractUrls(text)
        assertEquals(listOf("https://ommesh.ru/docs", "https://example.com/a.png"), urls)
    }

    @Test
    fun parsePageAndFileResponses() {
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

        val fileJson = """
            {
              "kind": "file",
              "host": "s3.ommesh.ru",
              "file": { "name": "map.gpx", "ext": "gpx", "size": 20480, "mime": "application/gpx+xml" }
            }
        """.trimIndent()
        val file = LinkPreviewStore.parseJson(fileJson)
        assertNotNull(file)
        assertEquals(LinkPreviewKind.FILE, file!!.kind)
        assertEquals("GPX", file.file?.ext)
        assertEquals(20480L, file.file?.size)
        assertFalse(file.large)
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
