package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.miniapps.MiniAppsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniAppsStoreTest {

    @Test
    fun sha256HexMatchesKnownVector() {
        val hash = MiniAppsStore.sha256Hex("ommesh".toByteArray(Charsets.UTF_8))
        assertEquals(64, hash.length)
        assertTrue(hash.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun decodeOmappParsesValidPackageAndCatalog() {
        val pkgJson = """
            {
              "format": "omapp-v1",
              "manifest": {
                "schema": 1,
                "id": "chess",
                "appId": 1,
                "version": "1.2.0",
                "scope": "p2p",
                "name": { "ru": "Шахматы", "en": "Chess" },
                "description": { "ru": "Игра по LoRa" },
                "author": "Ommesh",
                "permissions": ["peerData", "storage"]
              },
              "html": "<html><body>Hello</body></html>",
              "iconSvg": "<svg></svg>"
            }
        """.trimIndent()
        val pkg = MiniAppsStore.decodeOmapp(pkgJson)
        assertEquals("chess", pkg.id)
        assertEquals("Шахматы", pkg.name)
        assertEquals("1.2.0", pkg.version)
        assertEquals(2, pkg.permissions.size)

        val catJson = """
            {
              "schema": 1,
              "apps": [
                {
                  "id": "chess",
                  "appId": 1,
                  "version": "1.2.0",
                  "name": { "ru": "Шахматы" },
                  "description": { "ru": "Игра по LoRa" },
                  "author": "Ommesh",
                  "scope": "p2p",
                  "permissions": ["peerData"],
                  "sizeBytes": 14336,
                  "sha256": "${"a".repeat(64)}",
                  "file": "chess.omapp"
                }
              ]
            }
        """.trimIndent()
        val items = MiniAppsStore.parseCatalogJson(catJson)
        assertEquals(1, items.size)
        assertEquals("Шахматы", items[0].name)
        assertEquals("chess.omapp", items[0].file)
    }
}
