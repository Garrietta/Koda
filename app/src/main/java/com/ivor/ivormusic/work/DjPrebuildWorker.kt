package com.ivor.ivormusic.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.ivor.ivormusic.data.AiDjRepository
import com.ivor.ivormusic.data.DjVoiceRepository
import com.ivor.ivormusic.data.LikedSongsRepository
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.SongSource
import com.ivor.ivormusic.data.StatsRepository
import com.ivor.ivormusic.util.KLog
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * Keeps an AI DJ set built and voiced ahead of time, so the DJ plays the
 * moment it is asked for.
 *
 *  - Overnight: a periodic run a little before dawn ([NIGHTLY_AT]) builds a
 *    fresh set from yesterday's listening and synthesizes every spoken
 *    intro, so a new set is waiting in the morning. It only runs on a
 *    network and with the battery not low, and it follows the DJ's daily
 *    refresh switch.
 *  - Whenever the app starts: if there is no set, or the cached one is due
 *    (a day old, or a note was added since), one run builds it then.
 *
 * Every run goes through [prebuild], which takes one at a time across the
 * process, so the night run and a launch run never build two sets at once.
 */
class DjPrebuildWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        val force = inputData.getBoolean(KEY_FORCE, false)
        return try {
            prebuild(applicationContext, force)
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.w(TAG, "DJ prebuild failed", e)
            // A failed night waits for the next one; a failed launch run for the next launch.
            Result.success()
        }
    }

    companion object {
        private const val TAG = "DjPrebuild"
        private const val NIGHTLY_WORK = "dj_prebuild_nightly"
        private const val NOW_WORK = "dj_prebuild_now"
        private const val KEY_FORCE = "force"

        /** When the night's set is built: early enough to be ready at breakfast, late enough to know the day's listening. */
        private val NIGHTLY_AT: LocalTime = LocalTime.of(4, 0)

        /** The most recent plays the set is built from, as on the DJ page. */
        private const val RECENT_PLAYS = 30

        // One build at a time across the process (transient coordination,
        // not repository state).
        private val building = Mutex()

        /**
         * Schedules the nightly build and, if the cached set is missing or
         * due, a build now. Called on every app start.
         */
        fun sync(context: Context) {
            val app = context.applicationContext
            val manager = WorkManager.getInstance(app)
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()
            val nightly = PeriodicWorkRequestBuilder<DjPrebuildWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(delayUntilNextNight(ZonedDateTime.now()).toMillis(), TimeUnit.MILLISECONDS)
                .setConstraints(constraints)
                .setInputData(workDataOf(KEY_FORCE to true))
                .build()
            // KEEP: scheduled once, so starting the app never moves the night run.
            manager.enqueueUniquePeriodicWork(NIGHTLY_WORK, ExistingPeriodicWorkPolicy.KEEP, nightly)

            val repository = AiDjRepository(app)
            if (repository.hasApiKey.value && repository.isCacheStale()) {
                val now = OneTimeWorkRequestBuilder<DjPrebuildWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build()
                manager.enqueueUniqueWork(NOW_WORK, ExistingWorkPolicy.KEEP, now)
            }
        }

        /** How long from [now] until the next [NIGHTLY_AT], at least an hour away. */
        internal fun delayUntilNextNight(now: ZonedDateTime): Duration {
            var next = now.with(NIGHTLY_AT).withSecond(0).withNano(0)
            if (!next.isAfter(now.plusHours(1))) next = ZonedDateTime.of(LocalDate.from(now).plusDays(1), NIGHTLY_AT, now.zone)
            return Duration.between(now, next)
        }

        /**
         * Builds a set and voices it, unless one is cached and not due
         * ([force] builds regardless, as the night run does). Nothing
         * happens without an API key, or at night with the daily refresh
         * switched off.
         */
        suspend fun prebuild(context: Context, force: Boolean) = building.withLock {
            val repository = AiDjRepository(context)
            if (!repository.hasApiKey.value) return@withLock
            if (force && !repository.autoRefresh.value) return@withLock
            // Another instance may have saved a set since this one was made.
            repository.reloadCachedMix()
            if (!force && !repository.isCacheStale()) return@withLock

            val recent = recentPlays(context)
            val liked = LikedSongsRepository(context).likedSongs.value
            val mix = repository.generateInstantMix(recent, liked).getOrElse {
                KLog.w(TAG, "DJ prebuild: generation failed: ${it.message}")
                return@withLock
            }
            repository.cacheMix(mix)
            if (repository.djVoiceEnabled.value) {
                val voiced = DjVoiceRepository(context).warmupMix(mix)
                KLog.i(TAG, "DJ prebuild: ${mix.tracks.size} tracks, ${voiced.lines} lines, ${voiced.failed} failed")
            }
        }

        /** The latest plays, newest first, without podcasts: the same pool the DJ page builds from. */
        private suspend fun recentPlays(context: Context): List<Song> {
            val seen = HashSet<String>()
            val out = mutableListOf<Song>()
            for (entry in StatsRepository(context).loadHistory()) {
                if (entry.source == SongSource.PODCAST) continue
                if (!seen.add(entry.songId)) continue
                out += Song.fromYouTube(
                    videoId = entry.songId,
                    title = entry.title,
                    artist = entry.artist,
                    album = entry.album,
                    duration = entry.duration,
                    thumbnailUrl = entry.thumbnailUrl,
                )
                if (out.size >= RECENT_PLAYS) break
            }
            return out
        }
    }
}
