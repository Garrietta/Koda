package com.ivor.ivormusic.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DjDirectionTest {

    @Test
    fun `the familiar share follows the balance`() {
        assertEquals(17, djFamiliarCount(20, DjBalance.FAMILIAR))
        assertEquals(12, djFamiliarCount(20, DjBalance.BALANCED))
        assertEquals(6, djFamiliarCount(20, DjBalance.NEW))
    }

    @Test
    fun `unknown stored choices fall back to the usual set`() {
        assertEquals(DjBalance.BALANCED, DjBalance.fromId("gone"))
        assertEquals(DjTalk.NORMAL, DjTalk.fromId(null))
        DjBalance.entries.forEach { assertEquals(it, DjBalance.fromId(it.id)) }
        DjTalk.entries.forEach { assertEquals(it, DjTalk.fromId(it.id)) }
    }

    @Test
    fun `a nudge names the song it was given on`() {
        for (steer in DjSteer.entries) {
            assertTrue(djSteerDirection(steer, "Low Sun", "Marigold Hour").contains("\"Low Sun\" by Marigold Hour"))
            // With nothing playing, no empty quotes and no "null".
            val bare = djSteerDirection(steer, null, null)
            assertFalse(bare.contains("\"") || bare.contains("null"))
        }
        assertFalse(djSteerDirection(DjSteer.SLOWER, "Low Sun", "").contains(" by "))
    }

    @Test
    fun `a request is tidied and cannot close its own quotes`() {
        assertEquals("rainy 'night' jazz", cleanDjRequest("  rainy \"night\"\n jazz "))
        assertNull(cleanDjRequest("  \n "))
        assertEquals(DJ_REQUEST_MAX_CHARS, cleanDjRequest("a".repeat(900))!!.length)
    }

    @Test
    fun `the day's set carries no direction`() {
        assertEquals("", djDirectionBlock(null, null))
        assertTrue(djDirectionBlock(null, "slow jazz").contains("\"slow jazz\""))
        assertTrue(djDirectionBlock("Bring it down.", null).contains("Bring it down."))
    }

    @Test
    fun `every talk level has a rule of its own`() {
        assertEquals(DjTalk.entries.size, DjTalk.entries.map(::djTalkRule).toSet().size)
    }

    private fun set(title: String, vararg ids: String) =
        DjPastSet(title, 1L, ids.map { AiDjTrack(Song.fromYouTube(it, it, "Artist", "", 0L, null), null) })

    @Test
    fun `past sets are newest first, never twice, and capped`() {
        val first = withPastSet(emptyList(), set("A", "1", "2"))
        val again = withPastSet(withPastSet(first, set("B", "3")), set("A", "1", "2"))
        assertEquals(listOf("A", "B"), again.map { it.title })
        // The same name over different songs is another set.
        assertEquals(3, withPastSet(again, set("A", "9")).size)
        assertEquals(again, withPastSet(again, set("Empty")))
        var many = emptyList<DjPastSet>()
        repeat(20) { many = withPastSet(many, set("Set $it", "$it")) }
        assertEquals(DJ_PAST_SETS_MAX, many.size)
        assertEquals("Set 19", many.first().title)
    }
}
