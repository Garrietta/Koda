package com.ivor.ivormusic.data.crate

import android.content.Context
import com.ivor.ivormusic.data.ProfileManager
import com.ivor.ivormusic.data.replaceText
import com.ivor.ivormusic.data.setAside
import com.ivor.ivormusic.util.KLog
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Keeps the crate: on disk per profile, and in memory for whoever picks.
 *
 * **Per profile**, beside the listening history it is read from and named the
 * same way ([ProfileManager.historyScopedFileName]): it is what one person
 * likes, and another profile's DJ must not play from it.
 *
 * **Process-wide state**, the sixteenth such store, by the rule the others
 * meet: the overnight job and the music service fill it, and the player, the
 * DJ's pages, Explore, the car and the widgets pick from it, each through an
 * instance of its own. A copy apiece would have a tap answered from last
 * week's songs until the app was restarted. [reloadForActiveProfile] lets go
 * of it on a profile switch.
 */
class CrateStore(context: Context) {

    private val appContext = context.applicationContext

    /** What is held now; empty until [current] or [update] has read the file. */
    val reading: StateFlow<CrateReading> get() = shared.asStateFlow()

    /** The active profile's crate, read from disk the first time. */
    suspend fun current(): CrateReading {
        ready()?.let { return it }
        return withContext(Dispatchers.IO) { lock.withLock { loadLocked() } }
    }

    /** What is in memory for the active profile, or null when nothing has read it yet. */
    fun ready(): CrateReading? =
        shared.value.takeIf { loadedFor == ProfileManager.requireActiveProfileId(appContext) }

    /**
     * Changes the crate and returns the new reading. It is written a moment
     * later, so a run of small changes is one write; [writeNow] is for work
     * that took a while to do.
     */
    suspend fun update(writeNow: Boolean = false, change: (TasteCrate) -> TasteCrate): CrateReading =
        withContext(Dispatchers.Default) {
            lock.withLock {
                val before = withContext(Dispatchers.IO) { loadLocked() }
                val profileId = loadedFor ?: return@withLock before
                val next = change(before.crate)
                if (next === before.crate || next == before.crate) return@withLock before
                val reading = CrateReading(next, ArtistSounds.of(appContext))
                // The profile can have been switched while this was worked out;
                // the change is still that profile's, but it is not on show.
                if (loadedFor == profileId) shared.value = reading
                pending = fileFor(appContext, profileId) to next
                if (writeNow) withContext(Dispatchers.IO) { flushLocked() } else writeSoon()
                reading
            }
        }

    private fun loadLocked(): CrateReading {
        val active = ProfileManager.requireActiveProfileId(appContext)
        if (loadedFor == active) return shared.value
        flushLocked()
        val file = fileFor(appContext, active)
        val crate = try {
            if (file.exists()) json.decodeFromString(TasteCrate.serializer(), file.readText()) else TasteCrate()
        } catch (e: IllegalArgumentException) {
            KLog.w(TAG, "Unreadable crate, starting again", e)
            file.setAside(TAG)
            TasteCrate()
        } catch (e: java.io.IOException) {
            KLog.w(TAG, "Could not read the crate", e)
            TasteCrate()
        }
        return CrateReading(crate, ArtistSounds.of(appContext)).also {
            shared.value = it
            loadedFor = active
        }
    }

    companion object {
        private const val TAG = "CrateStore"
        internal const val FILE_BASE = "taste_crate"
        private const val WRITE_AFTER_MS = 2_000L

        private val json = Json { ignoreUnknownKeys = true }
        private val lock = Mutex()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val shared = MutableStateFlow(CrateReading(TasteCrate()))
        @Volatile private var loadedFor: String? = null
        private var writing: Job? = null

        /** Not on disk yet, with the file it belongs in: a switch of profile does not move it. */
        private var pending: Pair<File, TasteCrate>? = null

        /** While a backup is being put back nothing held here is written, or it would land on top. */
        @Volatile private var handsOff = false

        private fun writeSoon() {
            writing?.cancel()
            writing = scope.launch {
                delay(WRITE_AFTER_MS)
                lock.withLock { flushLocked() }
            }
        }

        private fun flushLocked() {
            if (handsOff) return
            val (file, crate) = pending ?: return
            pending = null
            try {
                file.replaceText(json.encodeToString(TasteCrate.serializer(), crate))
            } catch (e: java.io.IOException) {
                KLog.w(TAG, "Could not save the crate", e)
            }
        }

        /** Puts anything not yet written on disk, for a backup about to read the file. */
        internal suspend fun writePending() = withContext(Dispatchers.IO) { lock.withLock { flushLocked() } }

        /**
         * Leaves the files alone from here on: a restored crate is about to
         * take the place of the one held, and the process restarts after it.
         * [handsOn] undoes it for a restore that failed.
         */
        internal suspend fun handsOff() = lock.withLock {
            writing?.cancel()
            pending = null
            handsOff = true
        }

        internal fun handsOn() {
            handsOff = false
        }

        internal fun fileFor(context: Context, profileId: String): File = File(
            context.applicationContext.filesDir,
            ProfileManager.historyScopedFileName(FILE_BASE, "json", profileId, context),
        )

        /** Forget what is held: it belongs to the profile being left. The next reader loads its own. */
        internal fun reloadForActiveProfile() {
            loadedFor = null
            shared.value = CrateReading(TasteCrate())
        }

        /** Give [toProfileId] a copy of [fromProfileId]'s crate, if it has none. */
        internal fun copyProfileData(context: Context, fromProfileId: String, toProfileId: String) {
            ProfileManager.copyScopedFile(fileFor(context, fromProfileId), fileFor(context, toProfileId))
        }
    }
}
