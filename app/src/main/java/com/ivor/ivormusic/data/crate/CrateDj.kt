package com.ivor.ivormusic.data.crate

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.ivor.ivormusic.data.AiDjMix
import com.ivor.ivormusic.data.AiDjRepository
import com.ivor.ivormusic.data.AiDjTrack
import com.ivor.ivormusic.data.CacheManager
import com.ivor.ivormusic.data.DjSteer
import com.ivor.ivormusic.data.DjTalk
import com.ivor.ivormusic.data.DownloadRepository
import com.ivor.ivormusic.data.IncognitoMode
import com.ivor.ivormusic.data.NotInterestedRepository
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.SongSource
import com.ivor.ivormusic.data.ThemePreferences
import com.ivor.ivormusic.data.YouTubeRepository
import com.ivor.ivormusic.util.KLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Songs chosen for a turn of the music or a whole set, with what the DJ says, and the course they keep. */
class DjTurn(
    val title: String,
    val tracks: List<AiDjTrack>,
    val course: Course,
    /** The tempo it settles at, where enough of its songs have a known one. */
    val bpm: Int? = null,
) {
    val mix: AiDjMix get() = AiDjMix(title, tracks)
}

/**
 * The DJ as every screen, the car and the player use it: it answers from the
 * crate, on the phone, in the time it takes to look. No call here waits for an
 * AI. Only [ask] may go to YouTube Music, and only for something the crate has
 * nothing of.
 *
 * What makes the answers good - the songs, their paces, the lines, whole sets
 * written in advance - is put in the crate beforehand by [CrateFiller].
 */
class CrateDj(context: Context) {

    private val app = context.applicationContext
    private val store = CrateStore(app)
    private val aiDj by lazy { AiDjRepository(app) }
    private val youtube by lazy { YouTubeRepository(app) }
    private val notInterested by lazy { NotInterestedRepository(app) }

    val reading: StateFlow<CrateReading> get() = store.reading

    /** Whether there is enough here to make a set of. */
    suspend fun isReady(): Boolean = store.current().songs.size >= CratePicker.ENOUGH

    /**
     * Turns the music from [song]. [leaveOut] are songs already heard and
     * [tiredOf] artists being skipped; [last] is the course being kept, so a
     * second Slower goes further than the first. Null when the crate has too
     * little to answer with.
     */
    suspend fun turn(
        steer: DjSteer,
        song: Song?,
        leaveOut: Set<String>,
        tiredOf: Set<String> = emptySet(),
        last: Course? = null,
        count: Int = TURN_SONGS,
    ): DjTurn? = withContext(Dispatchers.Default) {
        val reading = store.current()
        val moment = momentFor(reading, song, leaveOut, tiredOf)
        val picked = CratePicker.steer(reading, steer, moment, count, last)
        if (picked.songs.size < CratePicker.ENOUGH) {
            KLog.d(TAG, "${steer.name}: ${picked.songs.size} songs from ${reading.songs.size}, ${reading.paced} with a tempo; not enough")
            return@withContext null
        }
        KLog.d(TAG, "${steer.name}: ${picked.songs.size} songs from ${reading.songs.size}, ${reading.paced} with a tempo")
        val opening = CrateLines.turn(steer, reading.crate.turns)
        offered(picked.songs, moment.now)
        DjTurn(CrateLines.title(steer, song?.title), speak(reading, picked.songs, opening), picked.course, settledBpm(picked.songs))
    }

    /** The middle tempo of the songs after the first two, which are still on their way there. */
    private fun settledBpm(songs: List<CrateReading.Read>): Int? =
        songs.drop(2).take(8).mapNotNull { read -> read.pace?.takeIf { it.sure >= SURE_TEMPO }?.bpm }.sorted()
            .takeIf { it.size >= 3 }?.let { it[it.size / 2].toInt() }

    /** More songs on the same [course], for a session running short. Empty when the crate has nothing left to give. */
    suspend fun onward(course: Course, playing: Song?, leaveOut: Set<String>, tiredOf: Set<String>, count: Int = TURN_SONGS): List<AiDjTrack> =
        withContext(Dispatchers.Default) {
            val reading = store.current()
            val moment = momentFor(reading, playing, leaveOut, tiredOf)
            val songs = CratePicker.onward(reading, course, moment, count)
            if (songs.isEmpty()) return@withContext emptyList()
            offered(songs, moment.now)
            speak(reading, songs, opening = null)
        }

    /** The next set: one written and waiting for this part of the day, or one put together now. */
    suspend fun nextSet(lastTitles: List<String> = emptyList()): AiDjMix? = withContext(Dispatchers.Default) {
        val part = DayPart.at(java.time.LocalTime.now().hour)
        val reading = store.current()
        val waiting = reading.crate.ready.firstOrNull { (it.part == null || it.part == part) && it.set.title !in lastTitles }
        if (waiting != null) {
            val now = System.currentTimeMillis()
            store.update { crate -> crate.copy(ready = crate.ready - waiting).offered(waiting.set.tracks.map { it.song.id }, now) }
            return@withContext waiting.set.mix
        }
        val arranged = arrange(part, lastTitles) ?: return@withContext null
        arranged.plan.let { plan -> AiDjMix(plan.title, speak(store.current(), arranged.songs, plan.opening)) }
    }

    /** A set's songs in order, before anybody has written anything for it. */
    internal class Arranged(val plan: SetPlan, val songs: List<CrateReading.Read>)

    /** Picks and orders a set for [part] of the day. */
    internal suspend fun arrange(part: DayPart, lastTitles: List<String>, count: Int = SET_SONGS): Arranged? {
        val reading = store.current()
        val plan = CrateLines.plan(reading.crate.plans, part, lastTitles)
        val moment = momentFor(reading, null, emptySet(), emptySet())
        val songs = CratePicker.set(reading, plan, moment, count).songs
        if (songs.size < CratePicker.ENOUGH) return null
        store.update { crate ->
            crate.copy(plans = crate.plans.map { if (it.title == plan.title) it.copy(usedAt = moment.now) else it })
                .offered(songs.map { it.id }, moment.now)
        }
        return Arranged(plan, songs)
    }

    /**
     * A set for whatever the listener typed. What the crate holds answers at
     * once; for anything it has little of, YouTube Music is searched, which
     * takes a second or two, and what it finds is kept for the next time.
     */
    suspend fun ask(request: String, leaveOut: Set<String>, tiredOf: Set<String>, count: Int = TURN_SONGS): DjTurn? = withContext(Dispatchers.Default) {
        val key = askKey(request)
        var reading = store.current()
        fun held(crate: CrateReading) = crate.crate.asks[key].orEmpty().filter { crate[it] != null }
        val kept = held(reading)
        var ids = if (kept.size >= ASK_ENOUGH) kept else (kept + answersTo(reading, readAsk(request))).distinct()
        if (ids.size < ASK_ENOUGH) {
            val found = lookUp(request)
            if (found.isNotEmpty()) {
                reading = keep { it.withFound(found.map { song -> song to Told() }, CrateSource.ASKED, System.currentTimeMillis()).keeping(key, ids + found.map { song -> song.id }) }
                ids = held(reading).ifEmpty { ids }
            }
        }
        val moment = momentFor(reading, null, leaveOut, tiredOf)
        val picked = CratePicker.asked(reading, ids, moment, count)
        if (picked.songs.size < CratePicker.ENOUGH) return@withContext null
        offered(picked.songs, moment.now)
        val title = request.trim().replaceFirstChar { it.uppercase() }.take(60)
        DjTurn(title, speak(reading, picked.songs, "You asked for ${request.trim().take(80)}. Here's how I hear it."), picked.course)
    }

    /** Keeps what the AI found for [request], for the rest of the session and the next time it is asked. */
    internal suspend fun keepAnswer(request: String, songs: List<Song>): Course {
        val ids = songs.map { it.id }
        keep { it.withFound(songs.map { song -> song to Told() }, CrateSource.ASKED, System.currentTimeMillis()).keeping(askKey(request), ids) }
        return Course(asked = ids)
    }

    /** Changes the crate for good, or in incognito only for the answer being given: what was asked there is not written down. */
    private suspend fun keep(change: (TasteCrate) -> TasteCrate): CrateReading =
        if (IncognitoMode.isEnabled(app)) CrateReading(change(store.current().crate), ArtistSounds.of(app)) else store.update(writeNow = true, change = change)

    private fun TasteCrate.keeping(key: String, ids: List<String>): TasteCrate =
        copy(asks = (mapOf(key to ids.distinct().take(80)) + asks.filterKeys { it != key }).entries.take(ASKS_KEPT).associate { it.key to it.value })

    private suspend fun lookUp(request: String): List<Song> {
        if (ThemePreferences.isLocalOnly(app) || !isOnline()) return emptyList()
        return coroutineScope {
            // A playlist somebody made for exactly this is the best answer
            // there is; songs that merely have the words in their names, the next.
            val playlist = async(Dispatchers.IO) {
                withTimeoutOrNull(LOOK_UP_MS) {
                    youtube.searchPlaylists(request).firstOrNull { it.id.isNotBlank() }?.let { youtube.getPlaylist(it.id).take(60) }
                }.orEmpty()
            }
            val songs = async(Dispatchers.IO) { withTimeoutOrNull(LOOK_UP_MS) { youtube.search(request, YouTubeRepository.FILTER_SONGS) }.orEmpty() }
            val listed = playlist.await()
            (if (listed.size >= ASK_ENOUGH) listed else listed + songs.await()).distinctBy { it.id }
                .also { if (listed.size >= ASK_ENOUGH) songs.cancel() }
        }
    }

    private suspend fun offered(songs: List<CrateReading.Read>, now: Long) {
        if (IncognitoMode.isEnabled(app)) return
        store.update { it.offered(songs.map { read -> read.id }, now) }
    }

    private fun speak(reading: CrateReading, songs: List<CrateReading.Read>, opening: String?): List<AiDjTrack> {
        val talk = if (aiDj.isDjVoiceOn()) aiDj.talkNow() else DjTalk.NEVER
        return CrateLines.speak(songs, opening, talk, seedArtist = { song ->
            song.near.entries.minByOrNull { it.value }?.key?.let { reading[it] }?.entry?.song?.artist
        })
    }

    private suspend fun momentFor(reading: CrateReading, song: Song?, leaveOut: Set<String>, tiredOf: Set<String>): CrateMoment {
        val unwanted = HashSet(leaveOut)
        reading.songs.forEach { if (notInterested.isSongFiltered(it.entry.song)) unwanted += it.id }
        if (!isOnline() || ThemePreferences.isLocalOnly(app)) {
            // Without a network only what is on the phone will play.
            val here = DownloadRepository.getInstance(app).downloadedSongs.value.mapTo(HashSet()) { it.id }
            reading.songs.forEach {
                if (it.entry.song.source != SongSource.LOCAL && it.id !in here && !CacheManager.isFullyCached(it.id)) unwanted += it.id
            }
        }
        return CrateMoment(
            now = System.currentTimeMillis(),
            song = song,
            pace = song?.let { SongPaceStore.known(app, listOf(it.id))[it.id] },
            leaveOut = unwanted,
            tiredOf = tiredOf.mapTo(HashSet(), ::artistKey),
            known = aiDj.balanceNow().familiar,
        )
    }

    private fun isOnline(): Boolean {
        val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = manager.activeNetwork ?: return false
        return manager.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    companion object {
        private const val TAG = "CrateDj"

        /** Songs a turn puts in the queue; the session adds more before they run out. */
        const val TURN_SONGS = 20

        /** Songs in a set. */
        const val SET_SONGS = 40

        /** With fewer than this, a typed request is looked up as well. */
        private const val ASK_ENOUGH = 10
        private const val ASKS_KEPT = 40
        private const val LOOK_UP_MS = 5_000L
    }
}
