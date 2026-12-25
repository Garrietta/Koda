package com.ivor.ivormusic.data.crate

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.ivor.ivormusic.data.AudioProfiler
import com.ivor.ivormusic.data.CacheManager
import com.ivor.ivormusic.data.DownloadRepository
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.SongSource
import com.ivor.ivormusic.data.ThemePreferences
import com.ivor.ivormusic.data.YouTubeRepository

/**
 * Listens to eighteen seconds of a song, so the DJ knows how fast it is before
 * offering it.
 *
 * What is on the phone is read from there. The rest comes from the smallest
 * stream YouTube has, a few hundred kilobytes a song, and is not kept: the
 * playback cache holds what was listened to, and filling it with snippets
 * would push that out.
 */
@OptIn(UnstableApi::class)
internal class PaceMeter(
    private val context: Context,
    private val youtube: YouTubeRepository,
) {
    private fun fileOf(song: Song): Uri? = song.uri?.takeIf { song.source == SongSource.LOCAL }
        ?: DownloadRepository.getInstance(context).downloadedSongs.value.firstOrNull { it.id == song.id }?.uri

    /** Whether [song] can be listened to without the network. */
    fun holds(song: Song): Boolean = fileOf(song) != null || CacheManager.isFullyCached(song.id)

    suspend fun measure(song: Song): SongPace? {
        val length = song.duration.takeIf { it > 0L } ?: USUAL_LENGTH_MS
        val file = fileOf(song)
        if (file != null) return AudioProfiler.measurePace(song.id, context, file, length)
        if (song.source != SongSource.YOUTUBE) return null
        if (CacheManager.isFullyCached(song.id)) {
            return playing(song.id, Uri.parse(CACHED + song.id), length, positionMs = null)
        }
        val url = youtube.getDownloadAudioStreamUrl(song.id, ThemePreferences.DOWNLOAD_MUSIC_QUALITY_SAVER).getOrNull() ?: return null
        val uri = Uri.parse(url)
        val bytes = uri.getQueryParameter("clen")?.toLongOrNull()?.takeIf { it > 0L } ?: return null
        return AudioProfiler.measurePace(
            song.id, context, uri, length,
            data = BlockDataSource(CacheManager.createPerClientHttpFactory(context), uri, song.id, bytes),
        )
    }

    /**
     * The song being played, from what playback has already fetched: the
     * eighteen seconds before [positionMs], or its middle when it is held
     * whole. Null when the cache has nothing to read, which is not worth
     * going to the network for.
     */
    suspend fun playing(songId: String, uri: Uri, durationMs: Long, positionMs: Long?): SongPace? {
        if (uri.scheme != "http" && uri.scheme != "https") {
            return AudioProfiler.measurePace(songId, context, uri, durationMs)
        }
        val factory = CacheManager.createCacheDataSourceFactory(context, writeEnabled = false) ?: return null
        val bytes = uri.getQueryParameter("clen")?.toLongOrNull()?.takeIf { it > 0L }
            ?: CacheManager.getCachedLength(songId).takeIf { it > 0L } ?: return null
        return AudioProfiler.measurePace(
            songId, context, uri, durationMs,
            data = BlockDataSource(factory, uri, songId, bytes),
            fromMs = positionMs?.let { (it - HEARD_MS).coerceAtLeast(0L) },
        )
    }

    private companion object {
        /** For a song whose length nobody stated. */
        const val USUAL_LENGTH_MS = 180_000L

        /** How far behind the playhead to start: the stretch measured, and a second to spare. */
        const val HEARD_MS = 19_000L

        /** The address the player uses for a song held whole in the cache. */
        const val CACHED = com.ivor.ivormusic.service.MusicStreamResolver.CACHED_PREFIX
    }
}
