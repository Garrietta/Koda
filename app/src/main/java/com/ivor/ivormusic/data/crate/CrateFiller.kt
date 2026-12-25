package com.ivor.ivormusic.data.crate

import android.content.Context
import android.os.SystemClock
import com.ivor.ivormusic.data.AiDjMix
import com.ivor.ivormusic.data.AiDjRepository
import com.ivor.ivormusic.data.DjPastSet
import com.ivor.ivormusic.data.DjTalk
import com.ivor.ivormusic.data.DjVoiceRepository
import com.ivor.ivormusic.data.DownloadRepository
import com.ivor.ivormusic.data.LibraryCache
import com.ivor.ivormusic.data.LikedSongsRepository
import com.ivor.ivormusic.data.SessionManager
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.SongRepository
import com.ivor.ivormusic.data.SongSource
import com.ivor.ivormusic.data.StatsRepository
import com.ivor.ivormusic.data.TasteProfileStore
import com.ivor.ivormusic.data.ThemePreferences
import com.ivor.ivormusic.data.YouTubeRateLimit
import com.ivor.ivormusic.data.YouTubeRepository
import com.ivor.ivormusic.util.KLog
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Fills the crate ahead of time, so that nothing has to be worked out when a
 * button is pressed.
 *
 * It works from the inside out, saving after each step, and no step needs the
 * one before it to have gone well ([run] is the order of them):
 *
 * 1. What the listener plays and likes, from the phone alone.
 * 2. What YouTube Music puts beside the songs they love. A song that stands
 *    beside several of them is very likely one for them.
 * 3. The AI, when there is a key and it is answering: new songs, how they
 *    feel, ideas for sets, the DJ's lines. A refusal costs nothing but this.
 * 4. Sets for the coming parts of the day, put in order, written and voiced.
 * 5. Tempo, by listening to a few seconds of the songs most likely to be
 *    played: those on the phone, then a few of the others on Wi-Fi.
 *
 * Everything asked of YouTube here is work nobody is waiting for, so it stands
 * down whenever [YouTubeRateLimit] says to and never runs in Local Only.
 */
class CrateFiller(context: Context) {

    private val app = context.applicationContext
    private val store = CrateStore(app)
    private val aiDj by lazy { AiDjRepository(app) }
    private val youtube by lazy { YouTubeRepository(app) }
    private val voice by lazy { DjVoiceRepository(app) }
    private val dj by lazy { CrateDj(app) }

    /** The listener's own songs and what the phone knows of how they sound. No network. */
    suspend fun refreshKnown(): CrateReading {
        val history = StatsRepository(app).loadHistory()
        val stated = TasteProfileStore(app).current()
        val account = if (SessionManager(app).isLoggedIn()) LibraryCache(app).loadCachedLikedSongs() else emptyList()
        val chosen = stated.songs.map { Song.fromYouTube(it.id, it.title, it.artist, "", 0L, it.thumbnailUrl) }
        val liked = (LikedSongsRepository(app).likedSongs.value + account + chosen).distinctBy { it.id }
        val owned = DownloadRepository.getInstance(app).downloadedSongs.value + deviceSongs()
        // The first time, everything the DJ found for the listener before there
        // was a crate is in its past sets, already matched to songs.
        val before = if (store.current().crate.isEmpty) foundBefore() else emptyList()
        val now = System.currentTimeMillis()
        val reading = store.update { crate ->
            crate.withKnown(history, liked, owned, stated.artists.map { it.name }, now)
                .withFound(before, CrateSource.AI, now)
                .copy(knownAt = now)
        }
        val paces = SongPaceStore.known(app, reading.songs.map { it.id }, again = true)
        return store.update { it.withPaces(paces::get) }
    }

    /** Songs from the DJ's earlier sets, with what it said about them. */
    private suspend fun foundBefore(): List<Pair<Song, Told>> =
        (listOfNotNull(aiDj.cachedMix.value?.tracks) + aiDj.pastSets().map { it.tracks }).flatten()
            .distinctBy { it.song.id }
            // Most lines were written for the place a song had in its set.
            .map { it.song to Told(fit = 0.72f) }

    private suspend fun deviceSongs(): List<Song> {
        val settings = ThemePreferences(app)
        if (!settings.loadLocalSongs.value) return emptyList()
        return try {
            SongRepository(app).getSongs(settings.excludedFolders.value, settings.manualScanEnabled.value).filter { it.canBePicked() }.take(DEVICE_SONGS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.w(TAG, "Could not read the songs on the phone", e)
            emptyList()
        }
    }

    /**
     * Tops the crate up from everywhere it can, in no more than [budgetMs].
     *
     * [askAi] allows step 3; it is the listener's daily refresh switch. A new
     * set replaces today's when [newSet] says so or there is none.
     */
    suspend fun run(budgetMs: Long, askAi: Boolean, newSet: Boolean) = filling.withLock {
        val until = SystemClock.elapsedRealtime() + budgetMs
        _isFilling.value = true
        try {
            val first = store.current().crate.filledAt == 0L
            step("known songs") { refreshKnown() }
            if (!ThemePreferences.isLocalOnly(app)) {
                step("neighbours") { exploreNeighbours(if (first) FIRST_SEEDS else SEEDS, until) }
                // Something to play before the slower steps, for a crate that has just begun.
                if (aiDj.reloadCachedMix() == null) step("a first set") { dj.nextSet()?.let { aiDj.cacheMix(it) } }
                if (askAi && aiDj.canAskGemini() && due(store.current().crate.curatedAt, CURATE_EVERY_MS)) step("the AI's songs") { curate() }
                if (askAi && aiDj.canAskGemini()) step("the AI's descriptions") { describe() }
            }
            store.update(writeNow = true) { it.copy(filledAt = System.currentTimeMillis()) }
            step("sets") { makeSets(newSet, askAi) }
            step("voice") { voiceAhead() }
            step("tempos") { measure(until) }
        } finally {
            _isFilling.value = false
        }
    }

    private suspend fun step(name: String, work: suspend () -> Unit) {
        val from = SystemClock.elapsedRealtime()
        try {
            work()
            val reading = store.current()
            KLog.i(TAG, "$name: ${SystemClock.elapsedRealtime() - from}ms; ${reading.songs.size} songs, ${reading.fresh} new, ${reading.paced} with a tempo")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // One step failing is no reason to lose the others.
            KLog.w(TAG, "$name failed", e)
        }
    }

    private fun mayAsk(): Boolean = !YouTubeRateLimit.isHeld() && !ThemePreferences.isLocalOnly(app)

    private fun due(last: Long, every: Long): Boolean = System.currentTimeMillis() - last > every

    // --- 2. What stands beside the songs they love ---

    private suspend fun exploreNeighbours(most: Int, until: Long) {
        val now = System.currentTimeMillis()
        val reading = store.current()
        val seeds = reading.songs
            .filter { it.entry.song.source == SongSource.YOUTUBE && !it.entry.isNew }
            .filter { now - (reading.crate.explored[it.id] ?: 0L) > EXPLORE_EVERY_MS }
            // The most played first, with enough chance in it that a favorite
            // from the middle of the list gets its turn.
            .sortedByDescending { it.entry.love + Random.nextFloat() * 0.35f }
            .let { candidates ->
                val perArtist = HashMap<String, Int>()
                candidates.filter { perArtist.merge(it.artist, 1, Int::plus)!! <= 2 }
            }
            .take(most)
        for (seed in seeds) {
            if (!mayAsk() || SystemClock.elapsedRealtime() > until) return
            exploreFrom(seed.id)
            delay(PAUSE_MS)
        }
    }

    private suspend fun exploreFrom(songId: String) {
        val sounds = ArtistSounds.of(app)
        val beside = youtube.getRelatedSongs(songId, NEIGHBOURS).filterNot { it.isReuploaded(sounds) }
        if (beside.isEmpty()) return
        val now = System.currentTimeMillis()
        val reading = store.update { it.withNeighbours(songId, beside, now) }
        val paces = SongPaceStore.known(app, beside.map { it.id }.filter { reading[it] != null })
        store.update { it.withPaces(paces::get) }
    }

    /**
     * Learns from [song] while it plays: fetches what stands beside it, unless
     * that was done lately. It is one small request, and it makes More like
     * this ready for the song somebody is listening to.
     */
    suspend fun learnFrom(song: Song) {
        if (song.source != SongSource.YOUTUBE || !song.canBePicked() || !mayAsk()) return
        val explored = store.current().crate.explored[song.id] ?: 0L
        if (!due(explored, EXPLORE_EVERY_MS)) return
        step("beside ${song.id}") { exploreFrom(song.id) }
    }

    // --- 3. The AI, ahead of time ---

    private suspend fun curate() {
        val reading = store.current()
        val stated = TasteProfileStore(app).current()
        val brief = aiDj.isSafeTokenMode()
        val prompt = CrateCurator.curatePrompt(
            reading, aiDj.persona(), aiDj.notes(),
            likes = stated.genres.map { it.title } + stated.artists.take(12).map { it.name },
            brief = brief,
        )
        val written = aiDj.askGemini(prompt, maxOutputTokens = if (brief) 8_192 else 14_336, temperature = 0.95).getOrElse {
            KLog.w(TAG, "The AI did not answer: ${it.message}")
            return
        }
        val curation = CrateCurator.readCuration(written)
        if (curation.isEmpty) {
            KLog.w(TAG, "The AI's answer had nothing in it (${written.length} characters)")
            return
        }
        // Its words are kept at once; its songs have to be found first.
        store.update(writeNow = true) { crate ->
            crate.copy(
                portrait = curation.portrait ?: crate.portrait,
                plans = (curation.plans + crate.plans.filter { it.usedAt == 0L }).distinctBy { it.title }.take(PLANS_KEPT),
                turns = crate.turns + curation.turns,
                curatedAt = System.currentTimeMillis(),
            )
        }
        val found = mutableListOf<Pair<Song, Told>>()
        for (named in curation.songs) {
            if (!mayAsk()) break
            val match = matchFor(named.title, named.artist, youtube.search("${named.title} ${named.artist}", YouTubeRepository.FILTER_SONGS))
            if (match != null) found += match to named.told
            if (found.size % 8 == 7) store.update { it.withFound(found, CrateSource.AI, System.currentTimeMillis()) }
        }
        store.update(writeNow = true) { it.withFound(found, CrateSource.AI, System.currentTimeMillis()) }
        KLog.i(TAG, "The AI named ${curation.songs.size} songs, ${found.size} found; ${curation.plans.size} ideas for sets")
    }

    /** How the songs most likely to be played sound, for those the AI has not described. */
    private suspend fun describe() {
        val brief = aiDj.isSafeTokenMode()
        repeat(if (brief) 1 else 2) {
            if (!aiDj.canAskGemini()) return
            val without = store.current().songs.filter { it.entry.genre == null && it.entry.toldBpm == null }
            val known = without.filter { !it.entry.isNew }.sortedByDescending { it.entry.love }
            val fresh = without.filter { it.entry.isNew }.sortedByDescending { it.fit }
            val songs = alternate(known, fresh).take(if (brief) 80 else 120).map { it.entry.song }
            if (songs.size < 5) return
            val written = aiDj.askGemini(CrateCurator.tagPrompt(songs), maxOutputTokens = 8_192, temperature = 0.2).getOrElse { return }
            val told = CrateCurator.readTags(written, songs)
            store.update(writeNow = true) { it.withTold(told) }
            KLog.i(TAG, "The AI described ${told.size} of ${songs.size} songs")
        }
    }

    // --- 5. Listening for the tempo ---

    private suspend fun measure(until: Long) {
        val meter = PaceMeter(app, youtube)
        val tried = tried(app)
        val without = store.current().songs.filter { it.id !in tried && SongPaceStore.get(app, it.id)?.bpm == null }
        // What is on the phone already is listened to first, on any network:
        // it costs nobody anything.
        val (here, away) = alternate(
            without.filter { it.entry.isNew }.sortedByDescending { it.fit },
            without.filter { !it.entry.isNew }.sortedByDescending { it.entry.love },
        ).partition { meter.holds(it.entry.song) }
        listen(here, meter, tried, pauseMs = 0L) { SystemClock.elapsedRealtime() < until }
        // Each of the others asks YouTube for a stream. A listener's own
        // playback asks for the same thing, so this takes few and takes its
        // time, and stops at the first sign of being unwelcome.
        listen(away.take(MEASURE_AWAY), meter, tried, pauseMs = AWAY_PAUSE_MS) {
            SystemClock.elapsedRealtime() < until && mayAsk() && !YouTubeRepository.isBotCheckVerdictActive() && !ThemePreferences.isNetworkMetered(app)
        }
    }

    private suspend fun listen(songs: List<CrateReading.Read>, meter: PaceMeter, tried: MutableSet<String>, pauseMs: Long, mayGoOn: () -> Boolean) {
        val batch = HashMap<String, SongPace>()
        val unreadable = mutableListOf<String>()
        var heard = 0
        suspend fun keep() {
            if (batch.isEmpty()) return
            SongPaceStore.putAll(app, batch)
            val measured = HashMap(batch)
            batch.clear()
            store.update(writeNow = true) { it.withPaces(measured::get) }
        }
        try {
            for (read in songs) {
                if (!mayGoOn()) break
                val pace = meter.measure(read.entry.song)
                when {
                    pace == null -> unreadable += read.id
                    else -> {
                        heard++
                        batch[read.id] = pace
                        // No beat to find in it: not worth the same bytes tomorrow.
                        if (pace.bpm == null) tried += read.id
                    }
                }
                if (batch.size >= 8) keep()
                delay(pauseMs)
            }
        } finally {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                keep()
                // With others read well, it was the song and not the connection.
                if (heard > unreadable.size) tried += unreadable
                saveTried(app, tried)
            }
        }
        if (songs.isNotEmpty()) KLog.i(TAG, "Listened to $heard songs, ${unreadable.size} would not open, of ${songs.size}")
    }

    // --- 4. Sets written in advance ---

    /**
     * Makes today's set when [newSet], and leaves others waiting for the parts
     * of the day still to come, so "New set" has one written and voiced to
     * hand over. The songs are put in order here on the phone; the AI is only
     * asked what to say between them, and without it the DJ's own lines are
     * used.
     */
    private suspend fun makeSets(newSet: Boolean, askAi: Boolean) {
        val titles = aiDj.pastSets().map { it.title } + listOfNotNull(aiDj.reloadCachedMix()?.title)
        val now = DayPart.at(java.time.LocalTime.now().hour)
        // Made at four in the morning, today's set is for the morning.
        val today = if (now == DayPart.NIGHT) DayPart.MORNING else now
        val later = DayPart.entries.dropWhile { it != today }.drop(1)
        val waiting = store.current().crate.ready
        val wanted = buildList {
            if (newSet) add(today)
            addAll(later.filter { part -> waiting.none { it.part == part } })
        }
        if (wanted.isEmpty()) return
        val used = titles.toMutableList()
        val arranged = wanted.mapNotNull { part -> dj.arrange(part, used)?.also { used += it.plan.title }?.let { part to it } }
        if (arranged.isEmpty()) return
        val talk = if (aiDj.isDjVoiceOn()) aiDj.talkNow() else DjTalk.NEVER
        val lines = if (talk != DjTalk.NEVER && askAi && aiDj.canAskGemini()) {
            aiDj.askGemini(
                CrateCurator.linesPrompt(arranged.map { (_, set) -> set.plan.title to set.songs }, aiDj.persona(), aiDj.notes(), talk),
                maxOutputTokens = 6_144,
            ).map(CrateCurator::readLines).getOrDefault(emptyList())
        } else emptyList()
        val reading = store.current()
        val sets = arranged.mapIndexed { index, (part, set) ->
            val written = lines.getOrNull(index).orEmpty()
            val tracks = if (written.isNotEmpty()) CrateCurator.speak(set.songs, written, set.plan.opening, talk)
            else CrateLines.speak(set.songs, set.plan.opening, talk, seedArtist = { song ->
                song.near.entries.minByOrNull { it.value }?.key?.let { reading[it] }?.entry?.song?.artist
            })
            part to AiDjMix(set.plan.title, tracks)
        }
        val madeAt = System.currentTimeMillis()
        val rest = if (!newSet) sets else {
            sets.firstOrNull { it.first == today }?.let { aiDj.cacheMix(it.second) }
            sets.filter { it.first != today }
        }
        store.update(writeNow = true) { crate ->
            crate.copy(ready = (crate.ready + rest.map { (part, mix) -> ReadySet(DjPastSet(mix.title, madeAt, mix.tracks), part) }).takeLast(READY_KEPT))
        }
    }

    /** Has the DJ say its lines now, so they are only played later: today's set, the ones waiting, and what it says at each turn. */
    private suspend fun voiceAhead() {
        if (!aiDj.isDjVoiceOn() || aiDj.talkNow() == DjTalk.NEVER) return
        aiDj.reloadCachedMix()?.let { voice.warmupMix(it) }
        val crate = store.current().crate
        for (steer in com.ivor.ivormusic.data.DjSteer.entries) {
            crate.turns[steer.name].orEmpty().ifEmpty { CrateLines.of(steer) }.forEach { voice.voice(it, again = true) }
        }
        crate.ready.forEach { voice.warmupMix(it.set.mix) }
    }

    private fun <T> alternate(first: List<T>, second: List<T>): List<T> = buildList {
        for (index in 0 until maxOf(first.size, second.size)) {
            first.getOrNull(index)?.let(::add)
            second.getOrNull(index)?.let(::add)
        }
    }

    companion object {
        private const val TAG = "CrateFiller"
        private const val HOUR_MS = 60 * 60 * 1000L

        /** Songs whose neighbours are fetched in one run, and in the first. */
        private const val SEEDS = 10
        private const val FIRST_SEEDS = 18
        private const val NEIGHBOURS = 25

        /** A song's neighbours change slowly. */
        private const val EXPLORE_EVERY_MS = 21 * 24 * HOUR_MS
        private const val CURATE_EVERY_MS = 20 * HOUR_MS

        /** Songs fetched to be listened to in one run, about a third of a megabyte each, and the pause between two. */
        private const val MEASURE_AWAY = 60
        private const val AWAY_PAUSE_MS = 1_200L

        /** Between two requests nobody is waiting for. */
        private const val PAUSE_MS = 350L

        private const val DEVICE_SONGS = 400
        private const val PLANS_KEPT = 12
        private const val READY_KEPT = 5

        // One fill at a time across the process (coordination, not state).
        private val filling = Mutex()
        private val _isFilling = MutableStateFlow(false)

        /** Whether the crate is being filled right now, by whichever part of the app began it. */
        val isFilling: StateFlow<Boolean> = _isFilling.asStateFlow()

        private const val TRIED_PREFS = "song_pace_tried"
        private const val TRIED_KEY = "ids"

        private fun tried(context: Context): MutableSet<String> =
            HashSet(context.getSharedPreferences(TRIED_PREFS, Context.MODE_PRIVATE).getStringSet(TRIED_KEY, emptySet()).orEmpty())

        private fun saveTried(context: Context, ids: Set<String>) {
            // Forgotten now and then: a song that would not open once may later.
            context.getSharedPreferences(TRIED_PREFS, Context.MODE_PRIVATE).edit()
                .putStringSet(TRIED_KEY, if (ids.size > 1500) emptySet() else ids).apply()
        }
    }
}
