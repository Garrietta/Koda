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
import com.ivor.ivormusic.data.crate.CrateFiller
import com.ivor.ivormusic.data.crate.CrateStore
import com.ivor.ivormusic.util.KLog
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * Fills the DJ's crate ahead of time ([CrateFiller]) and has today's set
 * waiting, so nothing is worked out when a button is pressed.
 *
 *  - Overnight: a periodic run a little before dawn ([NIGHTLY_AT]) learns from
 *    yesterday's listening, finds new songs, and writes and voices the day's
 *    sets. It only runs on a network and with the battery not low. With the
 *    DJ's daily refresh switched off it still tops the crate up, but asks no AI
 *    and leaves today's set alone.
 *  - When the app starts: if the crate has not been filled for a while, or
 *    there is no set for today (or a note to the DJ was added since), one run
 *    does it then.
 *
 * None of it needs an AI key. Runs take turns, so the night's and a launch's
 * never fill the crate at once.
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

        /** WorkManager stops a run after ten minutes; this leaves it time to put things away. */
        private const val RUN_MS = 9 * 60 * 1000L

        /** How old the crate may be before a launch tops it up. */
        private const val LAUNCH_AFTER_MS = 10 * 60 * 60 * 1000L

        /** Long enough for the first screen to have loaded what it needs. */
        private const val LAUNCH_DELAY_SECONDS = 15L

        // One build at a time across the process (transient coordination,
        // not repository state).
        private val building = Mutex()

        /**
         * Schedules the nightly run and, when the crate or today's set is due,
         * one now. Called on every app start.
         */
        suspend fun sync(context: Context) {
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

            val filledAt = CrateStore(app).current().crate.filledAt
            if (System.currentTimeMillis() - filledAt > LAUNCH_AFTER_MS || AiDjRepository(app).isCacheStale()) fillNow(app, LAUNCH_DELAY_SECONDS)
        }

        /** Tops the crate up as soon as there is a network, unless a run is already waiting or under way. */
        fun fillNow(context: Context, delaySeconds: Long = 0L) {
            val now = OneTimeWorkRequestBuilder<DjPrebuildWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(NOW_WORK, ExistingWorkPolicy.KEEP, now)
        }

        /** How long from [now] until the next [NIGHTLY_AT], at least an hour away. */
        internal fun delayUntilNextNight(now: ZonedDateTime): Duration {
            var next = now.with(NIGHTLY_AT).withSecond(0).withNano(0)
            if (!next.isAfter(now.plusHours(1))) next = ZonedDateTime.of(LocalDate.from(now).plusDays(1), NIGHTLY_AT, now.zone)
            return Duration.between(now, next)
        }

        /**
         * Fills the crate and makes today's set if it is due. [force] is the
         * night's run, which makes a new one regardless.
         */
        suspend fun prebuild(context: Context, force: Boolean) = building.withLock {
            val repository = AiDjRepository(context)
            val daily = repository.isAutoRefreshOn()
            CrateFiller(context).run(
                budgetMs = RUN_MS,
                askAi = daily,
                newSet = if (force) daily else repository.isCacheStale(),
            )
        }
    }
}
