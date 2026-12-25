package com.ivor.ivormusic.service

import com.ivor.ivormusic.data.DjSteer
import java.net.URLDecoder
import java.net.URLEncoder

/*
 * The media ids of the car's browse tree.
 *
 * A car hands back only the id of the row that was tapped, so a song's id
 * says which list it was tapped in and where it stood: that is what lets a
 * tap play the list from there rather than the one song [scar, December
 * 2026: only Liked Songs queued its list, every other song stopped after
 * itself, and a liked song tapped in a playlist jumped to Liked Songs].
 * A bare song id, from an older cached list or another browser, is still a
 * song on its own.
 */
internal object CarBrowseIds {
    const val ROOT = "root"
    const val HOME = "HOME"
    const val LIBRARY = "LIBRARY"
    const val DJ = "DJ"
    const val PODCASTS = "PODCASTS"

    const val RECOMMENDED = "RECOMMENDED"
    const val LIKED = "LIKED"
    const val DOWNLOADS = "DOWNLOADS"
    const val RECENT = "RECENT"
    const val ON_REPEAT = "ON_REPEAT"
    const val LOCAL_SONGS = "LOCAL_SONGS"
    const val CONTINUE_EPISODES = "CONTINUE_EPISODES"
    const val NEW_EPISODES = "NEW_EPISODES"

    /** No longer a tab, still answered for a car holding an older tree. */
    const val PLAYLISTS = "PLAYLISTS"
    const val PLAYLIST_PREFIX = "PLAYLIST_"
    const val FEED_PREFIX = "PODCAST_FEED_"
    const val SEARCH_PREFIX = "SEARCH_"

    /** Rows that play something by themselves. */
    const val DJ_TODAY = "AIDJ"
    const val DJ_SET_PREFIX = "AIDJ_SET_"
    private const val DJ_TURN_PREFIX = "AIDJ_TURN_"
    private const val SHUFFLE_PREFIX = "SHUFFLE|"
    private const val OLD_LIKED_SHUFFLE = "LIKED_SHUFFLE"

    private const val SEPARATOR = '|'
    private val LISTS = setOf(
        RECOMMENDED, LIKED, DOWNLOADS, RECENT, ON_REPEAT, LOCAL_SONGS, CONTINUE_EPISODES, NEW_EPISODES,
    )

    fun search(query: String): String = SEARCH_PREFIX + URLEncoder.encode(query.trim(), "UTF-8")

    fun searchQuery(listId: String): String? =
        if (listId.startsWith(SEARCH_PREFIX)) URLDecoder.decode(listId.removePrefix(SEARCH_PREFIX), "UTF-8") else null

    /** Whether [id] names a list of songs, as opposed to a tab or an action. */
    fun isList(id: String): Boolean = id in LISTS ||
        id.startsWith(PLAYLIST_PREFIX) || id.startsWith(FEED_PREFIX) || id.startsWith(SEARCH_PREFIX)

    fun song(listId: String, index: Int, songId: String): String = "$listId$SEPARATOR$index$SEPARATOR$songId"

    fun shuffle(listId: String): String = SHUFFLE_PREFIX + listId

    /** The row that turns the music [steer]'s way. */
    fun turn(steer: DjSteer): String = DJ_TURN_PREFIX + steer.name

    fun turnOf(mediaId: String): DjSteer? =
        if (!mediaId.startsWith(DJ_TURN_PREFIX)) null else DjSteer.entries.firstOrNull { it.name == mediaId.removePrefix(DJ_TURN_PREFIX) }

    /** The list a shuffle row plays, or null for any other id. */
    fun shuffledList(mediaId: String): String? = when {
        mediaId == OLD_LIKED_SHUFFLE -> LIKED
        mediaId.startsWith(SHUFFLE_PREFIX) -> mediaId.removePrefix(SHUFFLE_PREFIX).takeIf(::isList)
        else -> null
    }

    /** A song row: [listId] is null for a bare song id. */
    data class SongRow(val listId: String?, val index: Int, val songId: String)

    /**
     * Reads a song's id. Anything that does not begin with a list this tree
     * has is taken as a bare id: an episode's own id may hold the separator.
     */
    fun parseSong(mediaId: String): SongRow {
        val parts = mediaId.split(SEPARATOR, limit = 3)
        val index = parts.getOrNull(1)?.toIntOrNull()
        return if (parts.size == 3 && index != null && isList(parts[0])) SongRow(parts[0], index, parts[2])
        else SongRow(null, 0, mediaId)
    }

    fun songId(mediaId: String): String = parseSong(mediaId).songId
}
