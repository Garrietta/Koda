package com.ivor.ivormusic.service

import android.content.Context
import com.ivor.ivormusic.data.AiDjMix
import com.ivor.ivormusic.data.AiDjRepository
import com.ivor.ivormusic.data.crate.CrateDj
import com.ivor.ivormusic.data.DjPastSet
import com.ivor.ivormusic.data.DjSteer
import com.ivor.ivormusic.data.DjVoiceRepository
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.StatsRepository
import com.ivor.ivormusic.data.crate.Course
import com.ivor.ivormusic.data.djRecentPool
import com.ivor.ivormusic.data.PlayHistoryEntry
import com.ivor.ivormusic.util.KLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the car can play from the AI DJ. */
internal interface CarDj {
    /** Whether the DJ has anything to make a set of. */
    suspend fun isSetUp(): Boolean
    suspend fun today(): AiDjMix?
    suspend fun pastSets(): List<DjPastSet>

    /** Today's set, or with none one put together now from the songs already picked for the listener. */
    suspend fun todayOrNew(): AiDjMix?

    /** Songs that turn the music from the one playing, with what the DJ says of it. Empty when it has no answer. */
    suspend fun turn(steer: DjSteer): List<Song>

    /**
     * [mix] as a queue. Only voice lines already recorded are in it: saying
     * the rest would keep the car waiting for every line of the set.
     */
    suspend fun queueOf(mix: AiDjMix): List<Song>
}

internal class StoredCarDj(
    private val context: Context,
    private val scope: CoroutineScope,
    private val history: suspend () -> List<PlayHistoryEntry>,
    private val liked: suspend () -> List<Song>,
    private val playing: suspend () -> Song?,
) : CarDj {
    // Read through a fresh instance each time: the app's own screens save
    // sets through theirs.
    private fun repository() = AiDjRepository(context)
    private val crateDj by lazy { CrateDj(context) }
    private var making: Deferred<AiDjMix?>? = null

    /** Which way the last turn went, so that Slower again is slower still. */
    private var course: Course? = null

    override suspend fun isSetUp(): Boolean = crateDj.isReady() || repository().getApiKey().isNotBlank()

    override suspend fun today(): AiDjMix? = withContext(Dispatchers.IO) {
        repository().cachedMix.value?.takeIf { it.tracks.isNotEmpty() }
    }

    override suspend fun pastSets(): List<DjPastSet> = withContext(Dispatchers.IO) { repository().pastSets() }

    override suspend fun todayOrNew(): AiDjMix? {
        today()?.let { return it }
        crateDj.nextSet()?.let { set ->
            repository().cacheMix(set)
            return set
        }
        // Only a listener whose crate is still empty waits for the AI.
        if (!repository().canAskGemini()) return null
        // Left running past the wait, so a set that took too long is there next time.
        val work = making?.takeIf { it.isActive } ?: scope.async {
            try {
                val repository = repository()
                repository.generateInstantMix(djRecentPool(history()), liked()).getOrNull()
                    ?.also { repository.cacheMix(it) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                KLog.w("CarDj", "Could not make a set", e)
                null
            }
        }.also { making = it }
        return withTimeoutOrNull(MAKE_WAIT_MS) { work.await() }
    }

    override suspend fun turn(steer: DjSteer): List<Song> {
        val song = playing()?.takeIf { !it.id.startsWith(StatsRepository.DJ_INTRO_ID_PREFIX) }
        val turn = crateDj.turn(steer, song, setOfNotNull(song?.id), last = course, count = TURN_SONGS) ?: return emptyList()
        course = turn.course
        return queueOf(turn.mix)
    }

    override suspend fun queueOf(mix: AiDjMix): List<Song> =
        if (repository().isDjVoiceOn()) DjVoiceRepository(context).buildQueueWithIntros(mix, synthesizeMissing = false)
        else mix.tracks.map { it.song }

    private companion object {
        const val MAKE_WAIT_MS = 12_000L

        /** Nobody adds to the queue while the phone's screen is off, so a drive's worth goes in at once. */
        const val TURN_SONGS = 40
    }
}
