package com.ivor.ivormusic.data

import com.ivor.ivormusic.ui.home.heroCards
import com.ivor.ivormusic.ui.home.recentCards
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DjNowTest {

    private fun song(id: String, artist: String = "Artist $id") = Song.fromYouTube(id, "Song $id", artist, "", 0L, null)
    private fun item(id: String) = MusicQueueItem(id = "q-$id", song = song(id))
    private fun line(id: String, words: String) =
        MusicQueueItem(id = "q-$id", song = song(StatsRepository.DJ_INTRO_ID_PREFIX + id, words))

    private val queue = listOf(item("1"), line("a", "Here comes two."), item("2"), item("3"), line("b", "Slowing down."), item("4"))

    @Test
    fun `while the DJ talks, the song is the one being introduced`() {
        val now = djNow(queue, "q-a")
        assertEquals("2", now.song?.id)
        assertEquals("Here comes two.", now.line)
        assertEquals(listOf("3", "4"), now.upcoming.map { it.song.id })
        assertEquals(listOf(null, "Slowing down."), now.upcoming.map { it.line })
    }

    @Test
    fun `the line stays up while its song plays, and goes with it`() {
        assertEquals("Here comes two.", djNow(queue, "q-2").line)
        assertNull(djNow(queue, "q-3").line)
    }

    @Test
    fun `a queue that is not there says nothing`() {
        assertNull(djNow(queue, "gone").song)
        assertTrue(djNow(emptyList(), null).upcoming.isEmpty())
        // A line with no song after it still has its words.
        assertEquals("Goodnight.", djNow(listOf(line("z", "Goodnight.")), "q-z").line)
    }

    @Test
    fun `the carousel leaves the spoken lines out`() {
        val talking = heroCards(queue, "q-a")
        assertEquals(listOf(-1 to "1", 0 to "2", 1 to "3", 2 to "4"), talking.map { it.distance to it.song.id })
        assertEquals(listOf(0 to "1", 1 to "2", 2 to "3", 3 to "4"), heroCards(queue, "q-1").map { it.distance to it.song.id })
        assertTrue(heroCards(queue, null).isEmpty())
    }

    @Test
    fun `with nothing playing the carousel is what was played last`() {
        val cards = recentCards(listOf(song("1"), song("1"), song("2")))
        assertEquals(listOf(0, 1), cards.map { it.distance })
    }
}
