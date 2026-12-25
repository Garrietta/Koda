package com.ivor.ivormusic.service

import org.junit.Assert.*
import org.junit.Test

class AutoArtworkTest {
    @Test fun `every list in the library has a tile of its own`() {
        val ids = listOf("LIKED", "DOWNLOADS", "RECENT", "ON_REPEAT", "LOCAL_SONGS", "RECOMMENDED", "PLAYLISTS", "PODCASTS", "DJ")
        val keys = ids.map { AutoArtwork.categoryKey(it) }
        assertTrue(keys.none { it.isNullOrBlank() })
        assertEquals(keys.size, keys.distinct().size)
        keys.forEach { assertNotNull(it, AutoArtwork.artFor(listOf("category", "$it.png"))) }
    }

    @Test fun `every turn of the music has a tile`() {
        listOf("slower", "faster", "recommended", "repeat").forEach { assertNotNull(it, AutoArtwork.artFor(listOf("category", "$it.png"))) }
    }

    @Test fun `unknown and null ids have no tile`() {
        assertNull(AutoArtwork.categoryKey(null))
        assertNull(AutoArtwork.categoryKey("root"))
        assertNull(AutoArtwork.categoryKey("PLAYLIST_OLAK5uy_x"))
        assertNull(AutoArtwork.categoryKey(""))
    }

    @Test fun `only the pictures drawn here are served`() {
        assertEquals(AutoArtwork.Art("icon", "home"), AutoArtwork.artFor(listOf("icon", "home.png")))
        assertNull("a tab glyph has no tile", AutoArtwork.artFor(listOf("category", "home.png")))
        assertNull(AutoArtwork.artFor(listOf("category", "..", "secret")))
        assertNull(AutoArtwork.artFor(listOf("category", "../../files/cookies")))
        assertNull(AutoArtwork.artFor(emptyList()))
    }
}
