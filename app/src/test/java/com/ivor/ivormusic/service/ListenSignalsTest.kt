package com.ivor.ivormusic.service

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.ivor.ivormusic.data.MusicQueueItem
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.SongSource
import com.ivor.ivormusic.data.StatsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a skip, a song played through and a song left on the way tell the DJ. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ListenSignalsTest {
    private val settled = mutableListOf<String>()
    private val measured = mutableListOf<Pair<String, Long>>()
    private val left = mutableListOf<Pair<String, Boolean>>()
    private val signals = ListenSignals(object : ListenSignals.Report {
        override fun settled(song: Song) { settled += song.id }
        override fun underWay(song: Song, uri: Uri, durationMs: Long, positionMs: Long) { measured += song.id to positionMs }
        override fun left(song: Song, finished: Boolean) { left += song.id to finished }
    })
    private val player = mock(Player::class.java)

    private fun item(song: Song): MediaItem =
        MusicQueueItem("row-${song.id}", song).toPlaybackMediaItem().buildUpon().setUri(Uri.parse("https://example.com/${song.id}")).build()
    private fun song(id: String, source: SongSource = SongSource.YOUTUBE) = Song.fromYouTube(id, "Song $id", "Artist", "", 200_000L, null).copy(source = source)

    /** Plays [song] from [from] to [to], a second at a time, four looks to the second. */
    private fun play(song: Song, to: Long, from: Long = 0L, isPlaying: Boolean = true) {
        `when`(player.currentMediaItem).thenReturn(item(song))
        `when`(player.duration).thenReturn(200_000L)
        `when`(player.isPlaying).thenReturn(isPlaying)
        var at = from
        while (at <= to) {
            `when`(player.currentPosition).thenReturn(at)
            signals.sample(player)
            at += 250
        }
    }

    @Test fun `played through, left early, and left on the way`() {
        play(song("through"), to = 195_000L)
        play(song("early"), to = 12_000L)
        play(song("way"), to = 100_000L)
        play(song("next"), to = 1_000L)
        // A song left in the middle says neither yes nor no.
        assertEquals(listOf("through" to true, "early" to false), left)
    }

    @Test fun `a crossfade takes a song before its end and it was still heard`() {
        play(song("faded"), to = 184_000L)
        play(song("next"), to = 1_000L)
        assertEquals(listOf("faded" to true), left)
    }

    @Test fun `it learns about a song being listened to, once, and measures what has gone by`() {
        play(song("a"), to = 120_000L)
        assertEquals(listOf("a"), settled)
        assertEquals("a", measured.single().first)
        assertTrue(measured.single().second in 45_000L..46_000L)
        settled.clear()
        // One passed over in a few seconds is not worth a request.
        play(song("b"), to = 5_000L)
        play(song("c"), to = 1_000L)
        assertTrue(settled.isEmpty())
    }

    @Test fun `paused, episodes and the DJ's own voice teach it nothing`() {
        play(song("paused"), to = 60_000L, isPlaying = false)
        play(song("episode", SongSource.PODCAST), to = 120_000L)
        play(song(StatsRepository.DJ_INTRO_ID_PREFIX + "1", SongSource.LOCAL), to = 4_000L)
        play(song("next"), to = 1_000L)
        assertTrue(settled.isEmpty())
        assertTrue(left.isEmpty())
    }
}
