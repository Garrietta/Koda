package com.ivor.ivormusic.service

import android.net.Uri
import androidx.media3.common.MediaItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An episode is never looked up on YouTube, whatever its playback ran into. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class EpisodeStreamTest {
    private val scope = CoroutineScope(Dispatchers.Default)

    @After fun stop() = scope.cancel()

    private fun resolver(episode: Uri?) = MusicStreamResolver(
        resolveScope = scope,
        youtube = { error("YouTube was asked for an episode") },
        downloadedSongs = { emptyList() },
        cacheEnabled = { true },
        cachedSong = { null },
        episodeUri = { episode },
    )

    private fun resolved(from: String, episode: Uri? = null) = runBlocking {
        resolver(episode).resolve(MediaItem.Builder().setMediaId("podcast:e1").setUri(from).build()).await().localConfiguration?.uri.toString()
    }

    @Test fun `an episode keeps its own address when it is retried`() {
        assertEquals("https://show.example/1.mp3", resolved("https://show.example/1.mp3"))
    }

    @Test fun `an episode that lost its address gets it back`() {
        val address = Uri.parse("https://show.example/1.mp3")
        assertEquals("$address", resolved("error://resolution_failed/podcast:e1", address))
        assertEquals("$address", resolved("${MusicStreamResolver.PLACEHOLDER_PREFIX}podcast:e1", address))
    }
}
