package com.ivor.ivormusic.data.crate

import android.content.Context
import com.ivor.ivormusic.data.AudioProfileStore
import com.ivor.ivormusic.data.TrackLoudnessStore
import com.ivor.ivormusic.data.replaceText
import com.ivor.ivormusic.util.KLog
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Tempo and energy measured from songs' audio, kept so that each is measured
 * once.
 *
 * Like [TrackLoudnessStore] it is about the recording and not about anyone, so
 * it is one file for the phone, outlives a song's time in the crate, and is a
 * plain file with a copy in memory rather than state anything observes.
 */
object SongPaceStore {
    private const val TAG = "SongPaceStore"
    internal const val FILE_NAME = "song_pace.json"
    private const val MAX_ENTRIES = 4000

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), SongPace.serializer())
    private val lock = Mutex()

    @Volatile private var held: Map<String, SongPace>? = null

    /** AutoMix's own measurements, read once and read again only when [known] is asked to. */
    @Volatile private var profiles: AudioProfileStore? = null

    private suspend fun loaded(context: Context): Map<String, SongPace> = held ?: lock.withLock {
        held ?: withContext(Dispatchers.IO) {
            val file = File(context.applicationContext.filesDir, FILE_NAME)
            try {
                if (file.exists()) json.decodeFromString(serializer, file.readText()) else emptyMap()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                KLog.w(TAG, "Unreadable paces, starting again", e)
                emptyMap()
            }.also { held = it }
        }
    }

    suspend fun get(context: Context, songId: String): SongPace? = loaded(context)[songId]

    suspend fun putAll(context: Context, paces: Map<String, SongPace>) {
        if (paces.isEmpty()) return
        val before = loaded(context)
        lock.withLock {
            val merged = LinkedHashMap(held ?: before)
            paces.forEach { (id, pace) ->
                merged.remove(id)
                merged[id] = pace
            }
            // Newest last, so the oldest measurements are the ones that go.
            val kept = if (merged.size <= MAX_ENTRIES) merged
            else merged.entries.drop(merged.size - MAX_ENTRIES).associateTo(LinkedHashMap()) { it.key to it.value }
            held = kept
            withContext(Dispatchers.IO) {
                try {
                    File(context.applicationContext.filesDir, FILE_NAME).replaceText(json.encodeToString(serializer, kept))
                } catch (e: java.io.IOException) {
                    KLog.w(TAG, "Could not save paces", e)
                }
            }
        }
    }

    /**
     * Everything the phone already knows about how songs sound, without
     * measuring anything: what was measured here, else what AutoMix heard at a
     * song's opening, else how loud YouTube says it is mastered, which says
     * something about its energy and nothing about its tempo. [again] reads
     * AutoMix's file afresh, which is for work in the background: it is large.
     */
    suspend fun known(context: Context, songIds: Collection<String>, again: Boolean = false): Map<String, SongPace> {
        val own = loaded(context)
        val profiles = profiles?.takeIf { !again } ?: AudioProfileStore(context).apply { warm() }.also { profiles = it }
        return songIds.mapNotNull { id ->
            val measured = own[id]
            if (measured?.bpm != null) return@mapNotNull id to measured
            val loudness = TrackLoudnessStore.loudnessDb(context, id)?.let(::energyFromLoudness)
            val opening = profiles.peek(id)?.takeIf { it.bpm != null && it.tempoConfidence >= OPENING_SURE }
            val pace = when {
                opening != null -> SongPace(opening.bpm, OPENING_COUNTS, measured?.energy ?: loudness)
                measured != null -> measured
                loudness != null -> SongPace(energy = loudness)
                else -> return@mapNotNull null
            }
            id to pace
        }.toMap()
    }

    /**
     * AutoMix hears fifteen seconds of an opening, which often has no beat yet,
     * and listens for something else: where to lay one song over another. What
     * it made of the tempo will do until the song itself has been listened to.
     */
    private const val OPENING_SURE = 0.3f
    private const val OPENING_COUNTS = 0.2f

    /** [db] is a song's loudness against YouTube's target: about 5 for a loud record, -10 for a quiet one. */
    internal fun energyFromLoudness(db: Float): Float = ((db + 13f) / 19f).coerceIn(0.05f, 0.95f)
}
