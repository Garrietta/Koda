package com.ivor.ivormusic.service

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.ivor.ivormusic.R
import com.ivor.ivormusic.data.AiDjMix
import com.ivor.ivormusic.data.DjSteer
import com.ivor.ivormusic.data.DownloadedPlaylist
import com.ivor.ivormusic.data.EpisodeProgress
import com.ivor.ivormusic.data.EpisodeProgressRepository
import com.ivor.ivormusic.data.PlayHistoryEntry
import com.ivor.ivormusic.data.PlaylistDisplayItem
import com.ivor.ivormusic.data.PodcastEpisode
import com.ivor.ivormusic.data.PodcastFeed
import com.ivor.ivormusic.data.PodcastRepository
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.SongSource
import com.ivor.ivormusic.data.UserPlaylist
import com.ivor.ivormusic.data.newestEpisodes
import com.ivor.ivormusic.data.onRepeat
import com.ivor.ivormusic.util.KLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.LinkedHashMap

/**
 * Where the browse tree reads from. Each is asked when a menu opens, so the
 * car sees what the phone would.
 */
internal class MusicBrowseSources(
    val downloadedSongs: () -> List<Song>,
    /** Songs liked on this device. */
    val deviceLikes: () -> List<Song>,
    val signedIn: () -> Boolean,
    /** The account's likes as last seen by the app, for before the network answers. */
    val savedAccountLikes: suspend () -> List<Song>,
    val accountLikes: suspend () -> List<Song>,
    val recommendations: suspend () -> List<Song>,
    val devicePlaylists: suspend () -> List<UserPlaylist>,
    val savedPlaylists: suspend () -> List<PlaylistDisplayItem>,
    val accountPlaylists: suspend () -> List<PlaylistDisplayItem>,
    val hiddenPlaylistIds: () -> Set<String>,
    val playlistSongs: suspend (String) -> List<Song>,
    val downloadedPlaylists: () -> List<DownloadedPlaylist>,
    val history: suspend () -> List<PlayHistoryEntry>,
    /** Null while the device's own music is switched off in Settings. */
    val deviceSongs: suspend () -> List<Song>?,
    val search: suspend (String) -> List<Song>,
    val podcasts: () -> PodcastRepository,
    val episodeProgress: () -> Map<String, EpisodeProgress>,
    val dj: () -> CarDj,
    val now: () -> Long = System::currentTimeMillis,
)

/**
 * What tapping a row plays. [radio] asks for songs like the first to follow
 * it, for a song that has no list of its own.
 */
internal data class BrowseQueue(
    val songs: List<Song>,
    val startIndex: Int = 0,
    val startPositionMs: Long = 0L,
    val shuffle: Boolean = false,
    val djMix: Boolean = false,
    val radio: Boolean = false,
)

/**
 * The media browse tree Android Auto and other media browsers walk, and what
 * each row of it plays.
 *
 * Four tabs, because that is all a car shows: a fifth is folded into a "More"
 * menu [scar, December 2026: the DJ and Podcasts were]. **Home** is a page of
 * things to play, **Library** what is kept, then the **DJ** and **Podcasts**.
 * A menu with nothing in it is left out rather than opened onto "No items",
 * and one part of a page failing leaves the rest of it.
 *
 * Every store is read through a service-owned, bounded cache. Blocking
 * repository work outlives a timed-out waiter, so another Auto request joins
 * it instead of duplicating it.
 *
 * A profile switch bumps [generation]; any request started under the old one
 * is answered with an error rather than the old profile's library.
 *
 * Main-thread owned, apart from the caches' own loaders on [ioScope].
 *
 * @param songCache and [localSongCache] stand in for the default caches in
 *   tests, which fill them directly instead of loading from repositories.
 */
@UnstableApi
internal class MusicBrowseTree(
    private val context: Context,
    private val mainScope: CoroutineScope,
    ioScope: CoroutineScope,
    private val sources: MusicBrowseSources,
    private val notifyChildrenChanged: (parentId: String, itemCount: Int) -> Unit,
    songCache: MediaBrowseCache<String, List<Song>>? = null,
    localSongCache: MediaBrowseCache<String, List<Song>>? = null,
) {
    private val browseSongs: MediaBrowseCache<String, List<Song>> = songCache ?: MediaBrowseCache(ioScope,
        ttlForValue = { if (it.isEmpty()) 15_000L else 5 * 60 * 1000L },
        onUpdated = ::announce)
    private val browsePlaylists: MediaBrowseCache<String, List<PlaylistDisplayItem>> = MediaBrowseCache(ioScope,
        ttlForValue = { if (it.isEmpty()) 15_000L else 5 * 60 * 1000L },
        onUpdated = ::announce)
    // A stalled online load must not occupy the slots needed to read local music.
    private val localBrowseSongs: MediaBrowseCache<String, List<Song>> = localSongCache ?: MediaBrowseCache(ioScope,
        ttlForValue = { if (it.isEmpty()) 5_000L else 60_000L },
        onUpdated = ::announce)

    /**
     * Tells a browser that a list it was given has moved on. Only then: the
     * first answer went to whoever asked, and announcing that one too made
     * the car load every menu twice, jumping back to its top.
     */
    private fun <T> announce(update: MediaBrowseCache.Update<String, List<T>>) {
        if (!update.late && (update.previous == null || update.previous == update.value)) return
        mainScope.launch {
            when (update.key) {
                ACCOUNT_LIKES -> tell(CarBrowseIds.LIKED)
                ACCOUNT_PLAYLISTS -> tell(CarBrowseIds.LIBRARY)
                CarBrowseIds.RECOMMENDED -> { tell(CarBrowseIds.RECOMMENDED); tell(CarBrowseIds.HOME) }
                CarBrowseIds.RECENT, CarBrowseIds.ON_REPEAT -> { tell(update.key); tell(CarBrowseIds.HOME) }
                else -> if (CarBrowseIds.searchQuery(update.key) == null) tell(update.key)
            }
        }
    }

    // The count is only a hint, and what a page holds is not known until it is asked for.
    private fun tell(parentId: String) = notifyChildrenChanged(parentId, Int.MAX_VALUE)

    /** Something the user did on the phone changed what these menus hold. */
    fun changed(vararg parentIds: String) {
        parentIds.forEach { id ->
            localBrowseSongs.expire(id)
            tell(id)
        }
    }

    private data class SearchKey(val browser: MediaSession.ControllerInfo, val query: String)

    // Retain terminal errors too so the legacy completion notification does
    // not trigger another network attempt on failure.
    private val searchResults = object : LinkedHashMap<SearchKey, LibraryResult<ImmutableList<MediaItem>>>(32, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<SearchKey, LibraryResult<ImmutableList<MediaItem>>>,
        ): Boolean = size > 32
    }

    /** Bumped on every profile switch; a request that sees it change gives up. */
    var generation = 0L
        private set

    /** Forget everything the old profile's library put in the tree, and have browsers ask again. */
    fun invalidate() {
        generation++
        browseSongs.clear()
        localBrowseSongs.clear()
        browsePlaylists.clear()
        searchResults.clear()
        listOf(
            CarBrowseIds.HOME, CarBrowseIds.LIBRARY, CarBrowseIds.DJ, CarBrowseIds.LIKED,
            CarBrowseIds.RECENT, CarBrowseIds.ON_REPEAT, CarBrowseIds.RECOMMENDED,
        ).forEach(::tell)
    }

    fun onDisconnected(controller: MediaSession.ControllerInfo) {
        searchResults.keys.removeAll { it.browser == controller }
    }

    // --- Callback answers ---

    fun libraryRoot(): ListenableFuture<LibraryResult<MediaItem>> =
        Futures.immediateFuture(
            LibraryResult.ofItem(
                buildRootItem(),
                MediaLibraryService.LibraryParams.Builder().setExtras(contentStyleExtras(GRID_ITEM, LIST_ITEM)).build(),
            )
        )

    /**
     * One row by its id. Clients use this to restore state after
     * reconnecting; the default answer is an error, which some browsers treat
     * as "this app's tree is gone".
     */
    fun item(mediaId: String): ListenableFuture<LibraryResult<MediaItem>> {
        if (mediaId == CarBrowseIds.ROOT) {
            return Futures.immediateFuture(LibraryResult.ofItem(buildRootItem(), null))
        }
        return browseResult {
            val row = CarBrowseIds.parseSong(mediaId)
            val found = rootItems().firstOrNull { it.mediaId == mediaId }
                ?: listEntry(mediaId)
                ?: CarBrowseIds.shuffledList(mediaId)?.let(::shuffleRow)
                ?: (if (mediaId.startsWith("AIDJ")) djItems().firstOrNull { it.mediaId == mediaId } else null)
                ?: findSong(mediaId)?.let { toBrowseItem(it, mediaId) }
            found?.let { LibraryResult.ofItem(it, null) }
                ?: LibraryResult.ofError(SessionResult.RESULT_ERROR_BAD_VALUE)
        }
    }

    fun children(
        parentId: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        if (page < 0 || pageSize <= 0) {
            return Futures.immediateFuture(LibraryResult.ofError(SessionResult.RESULT_ERROR_BAD_VALUE))
        }
        // Never waits on anything: it is the first thing a car asks for.
        if (parentId == CarBrowseIds.ROOT) {
            return Futures.immediateFuture(LibraryResult.ofItemList(mediaBrowsePage(rootItems(), page, pageSize), params))
        }
        return browseResult {
            LibraryResult.ofItemList(mediaBrowsePage(childrenOf(parentId), page, pageSize), params)
        }
    }

    fun search(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> = mainScope.future {
        val started = generation
        val result = loadSearch(query, params)
        if (started != generation) {
            // Complete the legacy request, but never expose the old profile.
            session.notifySearchResultChanged(browser, query, 0, params)
            return@future LibraryResult.ofError(SessionResult.RESULT_ERROR_INVALID_STATE)
        }
        searchResults[SearchKey(browser, query.trim())] = result
        // Required even for zero results/errors. Media3's legacy bridge
        // ignores the returned future and waits for this notification.
        session.notifySearchResultChanged(browser, query, result.value?.size ?: 0, params)
        if (result.resultCode == LibraryResult.RESULT_SUCCESS) LibraryResult.ofVoid()
        else LibraryResult.ofError(result.resultCode)
    }

    fun searchResult(
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = browseResult {
        if (page < 0 || pageSize <= 0) {
            return@browseResult LibraryResult.ofError(SessionResult.RESULT_ERROR_BAD_VALUE)
        }
        val result = searchResults[SearchKey(browser, query.trim())]
            ?: loadSearch(query, params)
        val items = result.value
        if (result.resultCode != LibraryResult.RESULT_SUCCESS || items == null) {
            LibraryResult.ofError(result.resultCode)
        } else {
            LibraryResult.ofItemList(mediaBrowsePage(items, page, pageSize), params)
        }
    }

    // --- Playing what was tapped ---

    /**
     * What a tap on [mediaId] plays: a song starts its list from there, a
     * shuffle or DJ row plays its own. Null for an id that is none of these.
     */
    suspend fun queueFor(mediaId: String): BrowseQueue? {
        CarBrowseIds.shuffledList(mediaId)?.let { return shuffled(songsOf(it)) }
        if (mediaId == CarBrowseIds.DJ_TODAY) {
            // No set to be had is not a reason to answer a tap with silence.
            return sources.dj().todayOrNew()?.let { djQueue(it) } ?: likedShuffle()
        }
        CarBrowseIds.turnOf(mediaId)?.let { steer ->
            return sources.dj().turn(steer).takeIf { it.isNotEmpty() }?.let { BrowseQueue(it, djMix = true) }
                ?: queueFor(CarBrowseIds.DJ_TODAY)
        }
        if (mediaId.startsWith(CarBrowseIds.DJ_SET_PREFIX)) {
            val madeAt = mediaId.removePrefix(CarBrowseIds.DJ_SET_PREFIX).toLongOrNull()
            return sources.dj().pastSets().firstOrNull { it.madeAt == madeAt }?.let { djQueue(it.mix) }
        }
        val row = CarBrowseIds.parseSong(mediaId)
        val listId = row.listId ?: return findSong(mediaId)?.let(::single)
        val songs = songsOf(listId)
        // The list can have changed since the car drew it.
        val index = if (songs.getOrNull(row.index)?.id == row.songId) row.index else songs.indexOfFirst { it.id == row.songId }
        if (index < 0) return findSong(row.songId)?.let(::single)
        val song = songs[index]
        return when {
            // Results are a list of different answers to one question, not a list to listen through.
            CarBrowseIds.searchQuery(listId) != null -> single(song)
            else -> BrowseQueue(songs.map(::forPlayback), index, resumePositionOf(song))
        }
    }

    /** What "play [query]" plays, or null when nothing matches. An empty query is "play something". */
    suspend fun queueForVoice(query: String): BrowseQueue? {
        val asked = normalized(query)
        if (asked.isEmpty()) return likedShuffle() ?: songsOf(CarBrowseIds.RECENT).takeIf { it.isNotEmpty() }?.let { BrowseQueue(it) }
        if (asked in DJ_WORDS) return queueFor(CarBrowseIds.DJ_TODAY)
        if (asked in LIKED_WORDS) return likedShuffle()
        val playlist = quietly { playlists().firstOrNull { normalized(it.name) == asked.removeSuffix(" playlist") } }
        if (playlist != null) {
            quietly { songsOf(CarBrowseIds.PLAYLIST_PREFIX + playlist.id) }
                ?.takeIf { it.isNotEmpty() }?.let { return BrowseQueue(it.map(::forPlayback)) }
        }
        val feed = quietly { feeds().firstOrNull { normalized(it.title) == asked.removeSuffix(" podcast") } }
        if (feed != null) {
            val episodes = songsOf(CarBrowseIds.FEED_PREFIX + feed.id)
            // The newest one not yet heard, picked up where it was left.
            val next = episodes.indexOfFirst { progressOf(it)?.completed != true }.coerceAtLeast(0)
            if (episodes.isNotEmpty()) return BrowseQueue(episodes.map(::forPlayback), next, resumePositionOf(episodes[next]))
        }
        return searchSongs(query).firstOrNull()?.let(::single)
    }

    private suspend fun likedShuffle(): BrowseQueue? = shuffled(songsOf(CarBrowseIds.LIKED))

    private fun shuffled(songs: List<Song>): BrowseQueue? = songs.takeIf { it.isNotEmpty() }
        ?.let { BrowseQueue(it.map(::forPlayback), startIndex = it.indices.random(), shuffle = true) }

    private suspend fun djQueue(mix: AiDjMix): BrowseQueue? =
        sources.dj().queueOf(mix).takeIf { it.isNotEmpty() }?.let { BrowseQueue(it, djMix = true) }

    private fun single(song: Song) = BrowseQueue(
        listOf(forPlayback(song)), startPositionMs = resumePositionOf(song), radio = song.source == SongSource.YOUTUBE,
    )

    /** A downloaded episode plays from its file. Songs are matched to theirs when they are resolved. */
    private fun forPlayback(song: Song): Song =
        if (song.source != SongSource.PODCAST) song else sources.downloadedSongs().firstOrNull { it.id == song.id } ?: song

    private fun progressOf(song: Song): EpisodeProgress? =
        if (song.id.startsWith(EpisodeProgressRepository.PODCAST_SONG_ID_PREFIX)) {
            sources.episodeProgress()[song.id.removePrefix(EpisodeProgressRepository.PODCAST_SONG_ID_PREFIX)]
        } else null

    private fun resumePositionOf(song: Song): Long = progressOf(song)
        ?.takeIf { !it.completed && it.positionMs >= EpisodeProgressRepository.RESUME_THRESHOLD_MS }?.positionMs ?: 0L

    // --- Lookups shared with playback ---

    /** A song the tree has already loaded, without touching the network. */
    fun cachedSong(videoId: String): Song? {
        return (browseSongs.values() + localBrowseSongs.values()).asSequence()
            .flatten().firstOrNull { it.id == videoId }
    }

    /** A song, by its own id or a row's, looked up across every store the tree serves. */
    suspend fun findSong(mediaId: String): Song? {
        val id = CarBrowseIds.songId(mediaId)
        cachedSong(id)?.let { return it }
        // The row says which list it was drawn from, and that list has it.
        CarBrowseIds.parseSong(mediaId).listId?.let { list ->
            quietly { songsOf(list) }?.firstOrNull { it.id == id }?.let { return it }
        }
        if (id.startsWith(EpisodeProgressRepository.PODCAST_SONG_ID_PREFIX)) {
            val episodeId = id.removePrefix(EpisodeProgressRepository.PODCAST_SONG_ID_PREFIX)
            episodes().firstOrNull { it.id == episodeId }?.let { return songOf(it) }
        }
        sources.downloadedSongs().firstOrNull { it.id == id }?.let { return it }
        sources.deviceLikes().firstOrNull { it.id == id }?.let { return it }
        quietly { songsOf(CarBrowseIds.RECENT) }?.firstOrNull { it.id == id }?.let { return it }
        return songsOf(CarBrowseIds.LOCAL_SONGS).firstOrNull { it.id == id }
    }

    suspend fun searchSongs(query: String): List<Song> =
        if (query.isBlank()) emptyList() else browseSongs.get(CarBrowseIds.search(query)) { sources.search(query.trim()) }

    // --- The lists ---

    /** The songs of a list, as its page shows them and as a tap on one queues them. */
    suspend fun songsOf(listId: String): List<Song> = when (listId) {
        CarBrowseIds.LIKED -> likedSongs()
        CarBrowseIds.DOWNLOADS -> sources.downloadedSongs()
        CarBrowseIds.RECOMMENDED -> browseSongs.get(listId) { sources.recommendations() }
        CarBrowseIds.RECENT -> localBrowseSongs.get(listId) { recentlyPlayedSongs() }
        CarBrowseIds.ON_REPEAT -> localBrowseSongs.get(listId) {
            onRepeat(sources.history(), sources.now(), limit = ON_REPEAT_LIMIT).filter { it.source == SongSource.YOUTUBE }.map(::songOf)
        }
        CarBrowseIds.LOCAL_SONGS -> localBrowseSongs.get(listId) { sources.deviceSongs().orEmpty() }
        CarBrowseIds.CONTINUE_EPISODES -> continueEpisodes().map { songOf(it) }
        CarBrowseIds.NEW_EPISODES -> newEpisodes().map { songOf(it) }
        else -> {
            val query = CarBrowseIds.searchQuery(listId)
            when {
                query != null -> librarySongsFor(query).let { mine -> mine + searchSongs(query).filterNot { s -> mine.any { it.id == s.id } } }
                listId.startsWith(CarBrowseIds.FEED_PREFIX) -> {
                    val feedId = listId.removePrefix(CarBrowseIds.FEED_PREFIX)
                    podcasts().episodesByFeed.value[feedId].orEmpty().map { songOf(it) }
                }
                else -> {
                    require(listId.startsWith(CarBrowseIds.PLAYLIST_PREFIX)) { "Unknown browse list" }
                    playlistSongs(listId.removePrefix(CarBrowseIds.PLAYLIST_PREFIX))
                }
            }
        }
    }

    /**
     * Liked Songs as the phone shows them: what was liked on this device and
     * what the account likes. [scar, December 2026] Only the first was read,
     * so someone whose likes live on their account opened an empty list, with
     * the same songs sitting under Playlists as "Your Likes".
     *
     * The app keeps the account's likes on disk; those are shown at once and
     * the live list replaces them if it differs.
     */
    private suspend fun likedSongs(): List<Song> {
        val account = when {
            !sources.signedIn() -> emptyList()
            browseSongs.peek(ACCOUNT_LIKES) != null -> accountLikes()
            else -> {
                val saved = quietly { sources.savedAccountLikes() }.orEmpty()
                if (saved.isEmpty()) accountLikes() else {
                    mainScope.launch {
                        val fresh = quietly { accountLikes() } ?: return@launch
                        if (fresh.map { it.id } != saved.map { it.id }) tell(CarBrowseIds.LIKED)
                    }
                    saved
                }
            }
        }
        return (sources.deviceLikes() + account).distinctBy { it.id }
    }

    private suspend fun accountLikes(): List<Song> = browseSongs.get(ACCOUNT_LIKES) {
        // An empty answer is a failed one more often than no likes at all.
        sources.accountLikes().ifEmpty { sources.savedAccountLikes() }
    }

    private suspend fun playlistSongs(playlistId: String): List<Song> {
        if (playlistId == LIKED_PLAYLIST_ID) return likedSongs()
        sources.devicePlaylists().firstOrNull { it.id == playlistId }?.let { return it.songs }
        fun offline() = sources.downloadedPlaylists().firstOrNull { it.id == playlistId }
            ?.offlineSongs(sources.downloadedSongs()).orEmpty()
        return try {
            browseSongs.get(CarBrowseIds.PLAYLIST_PREFIX + playlistId) { sources.playlistSongs(playlistId) }.ifEmpty { offline() }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            offline().ifEmpty { throw e }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            offline().ifEmpty { throw e }
        }
    }

    /** Every playlist the phone's Library lists, in its order: made here, saved, then the account's. */
    private suspend fun playlists(): List<PlaylistDisplayItem> {
        val device = quietly { sources.devicePlaylists() }.orEmpty().map { it.toDisplayItem() }
        val saved = quietly { sources.savedPlaylists() }.orEmpty()
        val account = if (!sources.signedIn()) emptyList() else {
            // Late, the list still opens with what is on the phone, and the cache announces the rest.
            withTimeoutOrNull(PART_WAIT_MS) { quietly { browsePlaylists.get(ACCOUNT_PLAYLISTS) { sources.accountPlaylists() } } }
                ?: browsePlaylists.peek(ACCOUNT_PLAYLISTS) ?: emptyList<PlaylistDisplayItem>().also { announceWhenLoaded() }
        }
        val hidden = sources.hiddenPlaylistIds()
        return (device + saved + account).distinctBy { it.id }
            // The account's likes are Liked Songs, which has a row of its own.
            .filterNot { it.id == LIKED_PLAYLIST_ID || it.id == "VL$LIKED_PLAYLIST_ID" || it.id in hidden }
    }

    private fun announceWhenLoaded() {
        mainScope.launch {
            val loaded = quietly { browsePlaylists.get(ACCOUNT_PLAYLISTS) { sources.accountPlaylists() } }
            if (!loaded.isNullOrEmpty()) tell(CarBrowseIds.LIBRARY)
        }
    }

    /**
     * Listening history as playable songs, newest first, deduplicated so a
     * song played ten times appears once. Device-local plays are skipped:
     * history stores ids but not their content URIs, and a local id pushed
     * through YouTube stream resolution just dead-ends.
     */
    private suspend fun recentlyPlayedSongs(): List<Song> = sources.history()
        .filter { it.source == SongSource.YOUTUBE }
        .distinctBy { it.songId }
        .take(RECENTLY_PLAYED_LIMIT)
        .map(::songOf)

    private fun songOf(entry: PlayHistoryEntry): Song = Song.fromYouTube(
        videoId = entry.songId,
        title = entry.title,
        artist = entry.artist,
        album = entry.album,
        duration = entry.duration,
        thumbnailUrl = entry.thumbnailUrl,
    )

    // The service can start without the app's screen ever opening, so the
    // stores a page reads are loaded first.
    private suspend fun podcasts(): PodcastRepository = sources.podcasts().also { it.ensureLoaded() }
    private suspend fun feeds(): List<PodcastFeed> = podcasts().feeds.value
    private suspend fun episodes(): List<PodcastEpisode> = podcasts().episodesByFeed.value.values.flatten()

    private suspend fun songOf(episode: PodcastEpisode): Song {
        val repository = podcasts()
        val feed = repository.feeds.value.find { it.id == episode.feedId }
        val song = repository.episodeToSong(episode, feed)
        // Most episodes have no picture of their own; the show's stands in.
        return if (song.thumbnailUrl.isNullOrBlank()) song.copy(thumbnailUrl = feed?.artworkUrl) else song
    }

    private suspend fun continueEpisodes(): List<PodcastEpisode> {
        val byId = episodes().associateBy { it.id }
        return sources.episodeProgress().values
            .filter { !it.completed && it.positionMs >= EpisodeProgressRepository.RESUME_THRESHOLD_MS }
            .sortedByDescending { it.updatedAt }
            .mapNotNull { byId[it.episodeId] }
            .take(EPISODES_LIMIT)
    }

    private suspend fun newEpisodes(): List<PodcastEpisode> {
        val progress = sources.episodeProgress()
        return newestEpisodes(podcasts().episodesByFeed.value, limit = 40)
            .filterNot { progress[it.id]?.let { p -> p.completed || p.positionMs >= EpisodeProgressRepository.RESUME_THRESHOLD_MS } == true }
            .take(EPISODES_LIMIT)
    }

    // --- The pages ---

    /** The four tabs. A car tints these icons itself, so they are plain glyphs. */
    private fun rootItems(): List<MediaItem> = listOf(
        folder(CarBrowseIds.HOME, text(R.string.car_home), playable = GRID_ITEM, artwork = AutoArtwork.iconUri(context, "home")),
        folder(CarBrowseIds.LIBRARY, text(R.string.car_library), browsable = GRID_ITEM, artwork = AutoArtwork.iconUri(context, "library")),
        folder(CarBrowseIds.DJ, text(R.string.car_dj), artwork = AutoArtwork.iconUri(context, "dj")),
        folder(CarBrowseIds.PODCASTS, text(R.string.car_podcasts), browsable = GRID_ITEM, artwork = AutoArtwork.iconUri(context, "podcasts")),
    )

    private suspend fun childrenOf(parentId: String): List<MediaItem> = when (parentId) {
        CarBrowseIds.HOME -> homeItems()
        CarBrowseIds.LIBRARY -> libraryItems()
        CarBrowseIds.PLAYLISTS -> playlists().map { playlistEntry(it) }
        CarBrowseIds.DJ -> djItems()
        CarBrowseIds.PODCASTS -> podcastItems()
        else -> {
            require(CarBrowseIds.isList(parentId)) { "Unknown browse parent" }
            val songs = songsOf(parentId)
            val shuffle = if (songs.size < 2 || parentId in UNSHUFFLED || parentId.startsWith(CarBrowseIds.FEED_PREFIX)) emptyList()
            else listOf(shuffleRow(parentId, songCount(songs.size)))
            shuffle + songs.rows(parentId)
        }
    }

    /** Something to play straight away, a few of each kind; the full lists are in the Library. */
    private suspend fun homeItems(): List<MediaItem> = buildList {
        part("DJ") {
            sources.dj().today()?.let { add(djEntry(CarBrowseIds.DJ_TODAY, it, R.string.car_group_start)) }
        }
        part("likes") {
            // Counted from what is at hand: this page does not wait for the account.
            if (sources.deviceLikes().isNotEmpty() || sources.signedIn()) {
                add(action(CarBrowseIds.shuffle(CarBrowseIds.LIKED), text(R.string.car_shuffle_liked), null, "liked", R.string.car_group_start))
            }
        }
        part("recent") { addAll(songsOf(CarBrowseIds.RECENT).rows(CarBrowseIds.RECENT, R.string.car_group_recent, HOME_ROW)) }
        part("episodes") { addAll(songsOf(CarBrowseIds.CONTINUE_EPISODES).rows(CarBrowseIds.CONTINUE_EPISODES, R.string.car_group_continue, HOME_ROW)) }
        part("on repeat") { addAll(songsOf(CarBrowseIds.ON_REPEAT).rows(CarBrowseIds.ON_REPEAT, R.string.car_on_repeat, HOME_ROW)) }
        part("picks") {
            val picks = withTimeoutOrNull(PART_WAIT_MS) { songsOf(CarBrowseIds.RECOMMENDED) }
            if (picks != null) addAll(picks.rows(CarBrowseIds.RECOMMENDED, R.string.car_quick_picks, QUICK_PICKS))
            else mainScope.launch { if (!quietly { songsOf(CarBrowseIds.RECOMMENDED) }.isNullOrEmpty()) tell(CarBrowseIds.HOME) }
        }
        part("new episodes") { addAll(songsOf(CarBrowseIds.NEW_EPISODES).rows(CarBrowseIds.NEW_EPISODES, R.string.car_new_episodes, HOME_ROW)) }
    }

    private suspend fun libraryItems(): List<MediaItem> = buildList {
        LIBRARY_LISTS.forEach { id -> part(id) { listEntry(id)?.let(::add) } }
        part("playlists") { playlists().forEach { add(playlistEntry(it, R.string.car_group_playlists)) } }
    }

    /** The Library's row for a list, or null when the list has nothing in it to open. */
    private suspend fun listEntry(id: String): MediaItem? {
        if (id.startsWith(CarBrowseIds.PLAYLIST_PREFIX)) {
            return playlists().firstOrNull { it.id == id.removePrefix(CarBrowseIds.PLAYLIST_PREFIX) }?.let { playlistEntry(it) }
        }
        if (id.startsWith(CarBrowseIds.FEED_PREFIX)) {
            return feeds().firstOrNull { it.id == id.removePrefix(CarBrowseIds.FEED_PREFIX) }?.let { feedEntry(it) }
        }
        val title = when (id) {
            CarBrowseIds.LIKED -> R.string.car_liked
            CarBrowseIds.DOWNLOADS -> R.string.car_downloaded
            CarBrowseIds.RECENT -> R.string.car_recent
            CarBrowseIds.ON_REPEAT -> R.string.car_on_repeat
            CarBrowseIds.RECOMMENDED -> R.string.car_quick_picks
            CarBrowseIds.LOCAL_SONGS -> R.string.car_on_device
            else -> return null
        }
        // Lists that would go to the network are shown without a count rather than waited for.
        val count = when (id) {
            CarBrowseIds.LIKED ->
                if (sources.signedIn() && browseSongs.peek(ACCOUNT_LIKES) == null && quietly { sources.savedAccountLikes() }.isNullOrEmpty()) null
                else likedSongs().size
            CarBrowseIds.RECOMMENDED -> null
            CarBrowseIds.LOCAL_SONGS -> withTimeoutOrNull(PART_WAIT_MS) { songsOf(id).size } ?: 0
            else -> songsOf(id).size
        }
        if (count == 0) return null
        return folder(
            id, text(title), count?.let(::songCount),
            artwork = AutoArtwork.categoryKey(id)?.let { AutoArtwork.uriFor(context, it) },
        )
    }

    private suspend fun djItems(): List<MediaItem> = buildList {
        val today = sources.dj().today()
        when {
            today != null -> add(djEntry(CarBrowseIds.DJ_TODAY, today, R.string.car_dj_today))
            sources.dj().isSetUp() ->
                add(action(CarBrowseIds.DJ_TODAY, text(R.string.car_dj_make), text(R.string.car_dj_make_sub), "dj", R.string.car_dj_today))
            // Never a dead end: the tab says what is missing and still plays music.
            else -> add(action(CarBrowseIds.shuffle(CarBrowseIds.LIKED), text(R.string.car_shuffle_liked), text(R.string.car_dj_set_up), "liked"))
        }
        part("turns") {
            if (today != null || sources.dj().isSetUp()) {
                add(turnRow(DjSteer.SLOWER, R.string.listen_dj_slower, "slower"))
                add(turnRow(DjSteer.FASTER, R.string.listen_dj_faster, "faster"))
                add(turnRow(DjSteer.SURPRISE, R.string.refrain_new, "recommended"))
                add(turnRow(DjSteer.MORE_LIKE_THIS, R.string.listen_dj_more, "repeat"))
            }
        }
        part("past sets") {
            sources.dj().pastSets().forEach { add(djEntry(CarBrowseIds.DJ_SET_PREFIX + it.madeAt, it.mix, R.string.car_dj_past)) }
        }
    }

    private suspend fun podcastItems(): List<MediaItem> = buildList {
        part("continue") { addAll(songsOf(CarBrowseIds.CONTINUE_EPISODES).rows(CarBrowseIds.CONTINUE_EPISODES, R.string.car_group_continue)) }
        part("new") { addAll(songsOf(CarBrowseIds.NEW_EPISODES).rows(CarBrowseIds.NEW_EPISODES, R.string.car_new_episodes)) }
        part("shows") { feeds().forEach { add(feedEntry(it, R.string.car_group_shows)) } }
    }

    /** One part of a page. A part that fails is left out; it does not take the page with it. */
    private suspend fun part(name: String, load: suspend () -> Unit) {
        quietly(name) { load() }
    }

    /** [block]'s answer, or null if it failed or took too long. Being cancelled itself still ends the caller. */
    private suspend fun <T> quietly(name: String = "lookup", block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        // A timeout inside is this part's failure; anything else may be the request's own end.
        currentCoroutineContext().ensureActive()
        KLog.w(TAG, "Browse $name gave up", e)
        null
    } catch (e: Exception) {
        KLog.w(TAG, "Browse $name failed", e)
        null
    }

    // --- Search ---

    private suspend fun loadSearch(
        query: String,
        params: MediaLibraryService.LibraryParams?,
    ): LibraryResult<ImmutableList<MediaItem>> {
        if (query.isBlank()) return LibraryResult.ofItemList(ImmutableList.of(), params)
        val listId = CarBrowseIds.search(query)
        val mine = quietly("library search") { librarySongsFor(query) }.orEmpty()
        val asked = normalized(query)
        val playlists = quietly("playlist search") { playlists().filter { asked in normalized(it.name) }.take(SEARCH_ROW) }.orEmpty()
        val shows = quietly("podcast search") { feeds().filter { asked in normalized(it.title) }.take(SEARCH_ROW) }.orEmpty()
        return try {
            val online = searchSongs(query).filterNot { s -> mine.any { it.id == s.id } }
            LibraryResult.ofItemList(
                mine.rows(listId, R.string.car_group_your_library) +
                    playlists.map { playlistEntry(it, R.string.car_group_playlists) } +
                    shows.map { feedEntry(it, R.string.car_podcasts) } +
                    online.rows(listId, R.string.car_group_songs, offset = mine.size),
                params,
            )
        } catch (e: Exception) {
            if (e is CancellationException) currentCoroutineContext().ensureActive()
            KLog.w(TAG, "Media browse search failed", e)
            // Offline, what is on the phone is still an answer.
            val found = mine.rows(listId, R.string.car_group_your_library) +
                playlists.map { playlistEntry(it, R.string.car_group_playlists) } +
                shows.map { feedEntry(it, R.string.car_podcasts) }
            if (found.isNotEmpty()) LibraryResult.ofItemList(found, params) else LibraryResult.ofError(SessionResult.RESULT_ERROR_IO)
        }
    }

    /** The user's own songs that match, which need no network: likes, downloads and recent plays. */
    private suspend fun librarySongsFor(query: String): List<Song> {
        val asked = normalized(query)
        if (asked.isEmpty()) return emptyList()
        val saved = browseSongs.peek(ACCOUNT_LIKES) ?: if (sources.signedIn()) sources.savedAccountLikes() else emptyList()
        return (sources.downloadedSongs() + sources.deviceLikes() + saved + songsOf(CarBrowseIds.RECENT))
            .distinctBy { it.id }
            .filter { asked in normalized("${it.title} ${it.artist}") || asked in normalized("${it.artist} ${it.title}") }
            .take(SEARCH_ROW)
    }

    // --- Rows ---

    private fun List<Song>.rows(listId: String, group: Int? = null, limit: Int = Int.MAX_VALUE, offset: Int = 0): List<MediaItem> =
        take(limit).mapIndexed { index, song ->
            toBrowseItem(song, CarBrowseIds.song(listId, index + offset, song.id), group?.let(::text))
        }

    private fun toBrowseItem(song: Song, mediaId: String, group: String? = null): MediaItem {
        val extras = contentStyleExtras(LIST_ITEM, LIST_ITEM, group)
        progressOf(song)?.let { progress ->
            extras.putInt(
                EXTRA_COMPLETION_STATUS,
                when {
                    progress.completed -> COMPLETION_FULL
                    progress.positionMs >= EpisodeProgressRepository.RESUME_THRESHOLD_MS -> COMPLETION_PARTIAL
                    else -> COMPLETION_NONE
                },
            )
            if (!progress.completed && progress.durationMs > 0) {
                extras.putDouble(EXTRA_COMPLETION_SHARE, (progress.positionMs.toDouble() / progress.durationMs).coerceIn(0.0, 1.0))
            }
        }
        val builder = MediaItem.Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(MediaMetadata.Builder()
                .setTitle(song.title)
                .setArtist(song.artist)
                .setAlbumTitle(song.album)
                .setDurationMs(song.duration.takeIf { it > 0L })
                .setArtworkUri(song.thumbnailUrl.toArtworkUri() ?: song.albumArtUri)
                .setExtras(extras)
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .build())
        return builder.build()
    }

    private fun folder(
        mediaId: String,
        title: String,
        subtitle: String? = null,
        artwork: Uri? = null,
        group: Int? = null,
        /** How the car lays out what is inside. */
        browsable: Int = LIST_ITEM,
        playable: Int = LIST_ITEM,
    ): MediaItem = MediaItem.Builder()
        .setMediaId(mediaId)
        .setMediaMetadata(MediaMetadata.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            // Without art of its own a tile gets a drawn one: head units show
            // an artless grid tile as a broken image.
            .setArtworkUri(artwork)
            .setExtras(contentStyleExtras(browsable, playable, group?.let(::text)))
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .build())
        .build()

    /** A row that plays something as it is tapped, rather than opening a list. */
    private fun action(mediaId: String, title: String, subtitle: String?, tile: String, group: Int? = null, artwork: Uri? = null): MediaItem =
        MediaItem.Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(MediaMetadata.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setArtist(subtitle)
                .setArtworkUri(artwork ?: AutoArtwork.uriFor(context, tile))
                .setExtras(contentStyleExtras(LIST_ITEM, LIST_ITEM, group?.let(::text)))
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .build())
            .build()

    private fun shuffleRow(listId: String, subtitle: String? = null): MediaItem =
        action(CarBrowseIds.shuffle(listId), text(R.string.car_shuffle), subtitle, "shuffle")

    private fun turnRow(steer: DjSteer, label: Int, tile: String): MediaItem =
        action(CarBrowseIds.turn(steer), text(label), null, tile, R.string.car_dj_turn)

    private fun djEntry(mediaId: String, mix: AiDjMix, group: Int): MediaItem =
        action(mediaId, mix.title.ifBlank { text(R.string.car_dj) }, text(R.string.car_dj_set_sub, songCount(mix.tracks.size)), "dj", group)

    private fun playlistEntry(playlist: PlaylistDisplayItem, group: Int? = null): MediaItem = folder(
        CarBrowseIds.PLAYLIST_PREFIX + playlist.id,
        playlist.name,
        if (playlist.itemCount > 0) songCount(playlist.itemCount) else playlist.uploaderName.takeIf { it.isNotBlank() },
        // A cover drawn by the app is a private file the car cannot open.
        playlist.thumbnailUrl.toArtworkUri()?.takeIf { it.scheme != "file" && it.scheme != null } ?: AutoArtwork.uriFor(context, "playlists"),
        group,
    )

    private fun feedEntry(feed: PodcastFeed, group: Int? = null): MediaItem = folder(
        CarBrowseIds.FEED_PREFIX + feed.id,
        feed.title,
        feed.description?.replace(Regex("<[^>]*>"), " ")?.trim()?.take(80),
        feed.artworkUrl.toArtworkUri() ?: AutoArtwork.uriFor(context, "podcasts"),
        group,
    )

    private fun text(id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun songCount(count: Int): String = context.resources.getQuantityString(R.plurals.car_songs, count, count)

    /** Return a terminal library error instead of an exceptional/hanging callback. */
    private fun <T : Any> browseResult(block: suspend () -> LibraryResult<T>): ListenableFuture<LibraryResult<T>> =
        mainScope.future {
            val started = generation
            try {
                val result = withTimeout(PAGE_WAIT_MS) { block() }
                if (started == generation) result
                else LibraryResult.ofError(SessionResult.RESULT_ERROR_INVALID_STATE)
            } catch (e: TimeoutCancellationException) {
                KLog.w(TAG, "Media browse request timed out", e)
                LibraryResult.ofError(SessionResult.RESULT_ERROR_IO)
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                LibraryResult.ofError(SessionResult.RESULT_ERROR_INVALID_STATE)
            } catch (e: Exception) {
                KLog.e(TAG, "Media browse request failed", e)
                LibraryResult.ofError(SessionResult.RESULT_ERROR_IO)
            }
        }

    /**
     * A usable artwork [Uri], or null when there is no artwork.
     *
     * `Uri.parse("")` yields an empty Uri rather than "no artwork", and a media
     * browser handed one tries to load it and fails. Android Auto can fail the
     * whole item on that, not just the picture, so a missing thumbnail has to
     * mean the field is absent.
     */
    private fun String?.toArtworkUri(): Uri? =
        this?.takeIf { it.isNotBlank() }?.let(Uri::parse)

    /**
     * Content style hints tell Auto how to lay out what is inside an item: as
     * a grid or a list. Set per item rather than only at the root, because the
     * root hints alone leave deeper levels to the client's default. [group] is
     * the heading the item stands under; neighbours sharing one share it.
     */
    private fun contentStyleExtras(browsableHint: Int, playableHint: Int, group: String? = null): Bundle =
        Bundle().apply {
            putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true)
            putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", browsableHint)
            putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", playableHint)
            if (group != null) putString("android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT", group)
        }

    private fun buildRootItem(): MediaItem =
        MediaItem.Builder()
            .setMediaId(CarBrowseIds.ROOT)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Root")
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .build()
            )
            .build()

    companion object {
        private const val TAG = "MusicService"

        /** Cache keys that are not menus themselves. */
        private const val ACCOUNT_LIKES = "ACCOUNT_LIKES"
        private const val ACCOUNT_PLAYLISTS = "ACCOUNT_PLAYLISTS"

        /** YouTube's playlist of the account's likes. */
        private const val LIKED_PLAYLIST_ID = "LM"

        private val LIBRARY_LISTS = listOf(
            CarBrowseIds.LIKED, CarBrowseIds.DOWNLOADS, CarBrowseIds.RECENT, CarBrowseIds.ON_REPEAT, CarBrowseIds.LOCAL_SONGS,
        )

        /** Lists whose order is the point of them. */
        private val UNSHUFFLED = setOf(CarBrowseIds.CONTINUE_EPISODES, CarBrowseIds.NEW_EPISODES)

        // Cap on the "Recently Played" browse node - a car screen does not
        // want thousands of history rows, just what you have been listening to.
        private const val RECENTLY_PLAYED_LIMIT = 50
        private const val ON_REPEAT_LIMIT = 30
        private const val EPISODES_LIMIT = 8
        private const val HOME_ROW = 6
        private const val QUICK_PICKS = 18
        private const val SEARCH_ROW = 5

        /** How long a page waits, and how long it waits for one part that comes from the network. */
        private const val PAGE_WAIT_MS = 10_000L
        private const val PART_WAIT_MS = 3_500L

        // android.media.browse.ContentStyle values: how Auto renders items.
        private const val LIST_ITEM = 1
        private const val GRID_ITEM = 2

        // androidx.media.utils.MediaConstants, for how much of an episode has been heard.
        private const val EXTRA_COMPLETION_STATUS = "android.media.extra.PLAYBACK_STATUS"
        private const val EXTRA_COMPLETION_SHARE = "androidx.media.MediaItem.Extras.COMPLETION_PERCENTAGE"
        private const val COMPLETION_NONE = 0
        private const val COMPLETION_PARTIAL = 1
        private const val COMPLETION_FULL = 2

        private val DJ_WORDS = setOf("dj", "ai dj", "the dj", "my dj", "rondo dj", "the ai dj", "my ai dj")
        private val LIKED_WORDS = setOf(
            "liked songs", "my liked songs", "liked music", "my liked music", "my likes", "your likes", "likes",
            "favorites", "my favorites", "favourites", "my favourites",
        )

        /** Names as a person says them: case, punctuation and spacing do not count. */
        internal fun normalized(text: String): String =
            text.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    }
}
