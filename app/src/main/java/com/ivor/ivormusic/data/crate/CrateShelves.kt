package com.ivor.ivormusic.data.crate

import android.content.Context
import com.ivor.ivormusic.data.ArtistItem
import com.ivor.ivormusic.data.PlaylistDisplayItem
import com.ivor.ivormusic.data.ProfileManager
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.SubgenreShelf
import com.ivor.ivormusic.data.replaceText
import com.ivor.ivormusic.util.KLog
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * The shelves that guess at what somebody will like, drawn from the crate and
 * from the last answer YouTube gave, so they are there when the page opens.
 */

/** Songs new to the listener, the best suited first but not in the same order every day. */
internal fun CrateReading.newSongs(limit: Int, random: Random = Random.Default): List<Song> {
    val perArtist = HashMap<String, Int>()
    return songs.filter { it.entry.isNew }
        // A little shuffle on top of the fit: a page that never changes reads as broken.
        .sortedByDescending { it.fit + random.nextDouble() * 0.25 - it.entry.offers * 0.05 }
        .filter { read -> perArtist.merge(read.artist, 1, Int::plus)!! <= 3 }
        .take(limit).map { it.entry.song }
}

/**
 * "Because you like ..." shelves of songs new to the listener: by genre where
 * the crate knows genres, and otherwise by the artist of theirs the songs were
 * found beside. No shelf shares a song with another.
 */
internal fun CrateReading.genreShelves(most: Int = 3, perShelf: Int = 9): List<SubgenreShelf> {
    val fresh = songs.filter { it.entry.isNew }.sortedByDescending { it.fit }
    val used = HashSet<String>()
    val shelves = mutableListOf<SubgenreShelf>()
    fun shelf(name: String, basedOn: List<String>, from: List<CrateReading.Read>) {
        val left = from.filter { it.id !in used }.take(perShelf)
        if (left.size < SHELF_LEAST || shelves.size >= most) return
        used += left.map { it.id }
        shelves += SubgenreShelf(name, basedOn, left.map { it.entry.song })
    }
    fresh.filter { it.genre != null }.groupBy { it.genre!! }
        .filterValues { it.size >= SHELF_LEAST }
        .entries.sortedByDescending { (_, reads) -> reads.take(perShelf).sumOf { it.fit } }
        .forEach { (genre, reads) ->
            val theirs = songs.filter { !it.entry.isNew && it.genre == genre }
                .sortedByDescending { it.entry.love }.map { it.entry.song.artist }.distinct().take(2)
            shelf(genreTitle(genre), theirs, reads)
        }
    if (shelves.size < most) {
        fresh.mapNotNull { read ->
            val seed = read.entry.near.entries.minByOrNull { it.value }?.key?.let { this[it] } ?: return@mapNotNull null
            if (seed.artist == read.artist) null else seed.entry.song.artist to read
        }.groupBy({ it.first }, { it.second })
            .entries.sortedByDescending { (_, reads) -> reads.take(perShelf).sumOf { it.fit } }
            .forEach { (artist, reads) -> shelf(artist, emptyList(), reads) }
    }
    return shelves
}

private const val SHELF_LEAST = 5

private val SHORT_NAMES = Regex("\\b(r&b|edm|idm|ebm|mpb|opm|uk|nyc)\\b")

/** [genre] as the name of a shelf. */
internal fun genreTitle(genre: String): String =
    genre.split(' ').joinToString(" ") { word ->
        word.replace(SHORT_NAMES) { it.value.uppercase() }
            .replace(Regex("^[a-z]-(?=[a-z])")) { it.value.uppercase() }
            .replace(Regex("(^|(?<=-))\\p{Ll}")) { it.value.uppercase() }
    }

/** What the discovery shelves last held, for the profile they were found for. */
@Serializable
internal data class SavedShelves(
    /** When the collections were found, and when Explore's own two lists were. */
    val collectionsAt: Long = 0L,
    val exploreAt: Long = 0L,
    val albums: List<PlaylistDisplayItem> = emptyList(),
    val playlists: List<PlaylistDisplayItem> = emptyList(),
    val artists: List<ArtistItem> = emptyList(),
    val newFromLiked: List<Song> = emptyList(),
    val recommended: List<Song> = emptyList(),
)

/** How long a shelf is shown before it is looked for again, behind the one on show. */
internal const val SHELF_FRESH_MS: Long = 12L * 60 * 60 * 1000

/** Keeps [SavedShelves] on disk. A copy of what YouTube answered, so it is neither backed up nor carried to another profile. */
internal class ShelfCache(context: Context) {
    private val app = context.applicationContext

    private fun file() = File(
        app.filesDir,
        ProfileManager.historyScopedFileName("saved_shelves", "json", ProfileManager.requireActiveProfileId(app), app),
    )

    suspend fun load(): SavedShelves = withContext(Dispatchers.IO) {
        try {
            file().takeIf { it.exists() }?.let { json.decodeFromString(SavedShelves.serializer(), it.readText()) } ?: SavedShelves()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            KLog.w("ShelfCache", "Unreadable shelves", e)
            SavedShelves()
        }
    }

    suspend fun save(change: (SavedShelves) -> SavedShelves) = withContext(Dispatchers.IO) {
        val target = file()
        try {
            target.replaceText(json.encodeToString(SavedShelves.serializer(), change(load())))
        } catch (e: java.io.IOException) {
            KLog.w("ShelfCache", "Could not save shelves", e)
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
