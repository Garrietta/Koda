package com.ivor.ivormusic.service

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Player
import com.ivor.ivormusic.data.IncognitoMode
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.SongSource
import com.ivor.ivormusic.data.StatsRepository
import com.ivor.ivormusic.data.ThemePreferences
import com.ivor.ivormusic.data.YouTubeRepository
import com.ivor.ivormusic.data.crate.CrateFiller
import com.ivor.ivormusic.data.crate.CrateStore
import com.ivor.ivormusic.data.crate.PaceMeter
import com.ivor.ivormusic.data.crate.SongPaceStore
import com.ivor.ivormusic.data.crate.heard
import com.ivor.ivormusic.data.crate.withPaces
import com.ivor.ivormusic.util.KLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What a listener does with a song, told to the DJ's crate: heard through, or
 * left early. While a song plays it also learns what stands beside it and how
 * fast it is, so the buttons that turn the music from it have their answer
 * before they are pressed.
 *
 * It looks at the player four times a second, like [LastFmPlaybackTracker],
 * rather than listening for transitions: that follows a crossfade, a skip and
 * a car's button alike, and works with the app's screens gone.
 */
internal class ListenSignals(private val report: Report) {

    /** Where what was seen goes; the service's is [CrateReport]. */
    interface Report {
        /** [song] is being listened to, rather than passed over. */
        fun settled(song: Song)

        /** Enough of [song] has gone by to tell how fast it is, up to [positionMs]. */
        fun underWay(song: Song, uri: Uri, durationMs: Long, positionMs: Long)

        /** [song] is over: played through, or left after a moment. A song left in the middle says neither. */
        fun left(song: Song, finished: Boolean)
    }

    private var occurrence: String? = null
    private var song: Song? = null
    private var durationMs = 0L
    private var positionMs = 0L
    private var ticksPlayed = 0
    private var settled = false
    private var measured = false

    fun sample(player: Player) {
        val item = player.currentMediaItem
        val id = item?.let { it.queueItemId ?: it.mediaId }
        if (id != occurrence) {
            settle()
            occurrence = id
            song = item?.toMusicQueueItem()?.song?.takeIf {
                it.source != SongSource.PODCAST && !it.isUpload && !it.id.startsWith(StatsRepository.DJ_INTRO_ID_PREFIX) && !player.isCurrentMediaItemLive
            }
            durationMs = 0L
            positionMs = 0L
            ticksPlayed = 0
            settled = false
            measured = false
        }
        val now = song ?: return
        if (player.duration != C.TIME_UNSET && player.duration > 0L) durationMs = player.duration
        if (!player.isPlaying) return
        ticksPlayed++
        positionMs = player.currentPosition
        if (!settled && ticksPlayed >= SETTLED_TICKS) {
            settled = true
            report.settled(now)
        }
        val uri = item?.localConfiguration?.uri?.takeUnless { it.toString().startsWith(MusicStreamResolver.PLACEHOLDER_PREFIX) }
        if (!measured && ticksPlayed >= SETTLED_TICKS && positionMs >= MEASURE_FROM_MS && uri != null && durationMs > 0L) {
            measured = true
            report.underWay(now, uri, durationMs, positionMs)
        }
    }

    /** Says how the song that was playing ended, once. */
    private fun settle() {
        val over = song ?: return
        song = null
        if (durationMs <= 0L || ticksPlayed < HEARD_TICKS) return
        when {
            positionMs >= durationMs * 0.8 || durationMs - positionMs <= END_MS -> report.left(over, finished = true)
            positionMs < minOf(LEFT_EARLY_MS, (durationMs * 0.3).toLong()) -> report.left(over, finished = false)
        }
    }

    private companion object {
        /** Four samples a second. */
        const val HEARD_TICKS = 4
        const val SETTLED_TICKS = 40

        /** Far enough in that the stretch behind the playhead has a beat in it. */
        const val MEASURE_FROM_MS = 45_000L

        /** A crossfade takes a song away this long before its end. */
        const val END_MS = 20_000L
        const val LEFT_EARLY_MS = 45_000L
    }
}

/** Writes [ListenSignals] into the crate, unless the listener has asked for nothing to be written down. */
internal class CrateReport(
    private val context: Context,
    private val scope: CoroutineScope,
    private val youtube: () -> YouTubeRepository,
) : ListenSignals.Report {

    private val store by lazy { CrateStore(context) }
    private val filler by lazy { CrateFiller(context) }

    private fun mayKeep(): Boolean = !IncognitoMode.isEnabled(context) && ThemePreferences.keepsMusicHistory(context)

    override fun settled(song: Song) = quietly("learning from ${song.id}") {
        if (mayKeep()) filler.learnFrom(song)
    }

    // How a song sounds is a fact about the song, so incognito does not matter here.
    override fun underWay(song: Song, uri: Uri, durationMs: Long, positionMs: Long) = quietly("the tempo of ${song.id}") {
        if (SongPaceStore.get(context, song.id)?.bpm != null) return@quietly
        val pace = PaceMeter(context, youtube()).playing(song.id, uri, durationMs, positionMs) ?: return@quietly
        SongPaceStore.putAll(context, mapOf(song.id to pace))
        store.update { crate -> crate.withPaces { id -> pace.takeIf { id == song.id } } }
    }

    override fun left(song: Song, finished: Boolean) = quietly("noting ${song.id}") {
        if (mayKeep()) store.update { it.heard(song, finished, System.currentTimeMillis()) }
    }

    private fun quietly(what: String, work: suspend () -> Unit) {
        scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                KLog.w("CrateReport", "$what failed", e)
            }
        }
    }
}
