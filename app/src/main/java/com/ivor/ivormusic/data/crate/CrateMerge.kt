package com.ivor.ivormusic.data.crate

import com.ivor.ivormusic.data.PlayHistoryEntry
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.SongSource
import com.ivor.ivormusic.data.StatsRepository
import com.ivor.ivormusic.data.isUnknownArtist
import kotlin.math.pow
import kotlin.math.sqrt

/*
 * How the crate changes: what the listener plays and likes, what is found
 * beside it, what the AI adds, and what they made of the songs they were
 * given. All of it takes a crate and returns one.
 */

/** Songs the listener already knows that are kept to pick from, and songs new to them. */
internal const val CRATE_KNOWN_MAX = 340
internal const val CRATE_NEW_MAX = 460

private const val DAY_MS = 86_400_000.0

/** This week outweighs last month, but a song played all year is still theirs. */
private const val LATELY_DAYS = 14.0
private const val ALWAYS_DAYS = 120.0
private const val ALWAYS_SHARE = 0.35

/** What a like is worth in plays. */
private const val LIKE_WORTH = 2.5

/** Neighbours a song remembers. */
private const val NEAR_MAX = 10

/** Offered this often and never heard through, or left early this often, a new song goes. */
private const val OFFERS_MAX = 6
private const val SKIPS_MAX = 2

private const val PASSED_MAX = 600
private const val EXPLORED_MAX = 400

/** Songs, rather than jingles, skits and hour-long mixes. A length of 0 is one nobody stated. */
private fun Song.isSongLength(): Boolean = duration <= 0L || duration in 50_000L..720_000L

internal fun Song.canBePicked(): Boolean =
    id.isNotBlank() && title.isNotBlank() && source != SongSource.PODCAST && !isUpload && isSongLength() &&
        !id.startsWith(StatsRepository.DJ_INTRO_ID_PREFIX)

private val REUPLOADED = Regex("""\b(lyrics|karaoke|8d audio|nightcore|reaction|tutorial|full album|\d+ ?hours?)\b""", RegexOption.IGNORE_CASE)
private val VERSION_OF = Regex("""\b(remaster(ed)?|live|version|edit|mono|stereo|remix|mix|acoustic|from|single|demo|bonus|instrumental|\d{4})\b""", RegexOption.IGNORE_CASE)

/**
 * Whether this is somebody else's song put up again, as far as its name gives
 * away: words set to it, an hour of it, or "Fleetwood Mac - The Chain" by
 * someone who is not Fleetwood Mac. What stands beside a song has a few.
 */
internal fun Song.isReuploaded(sounds: ArtistSounds): Boolean {
    if (REUPLOADED.containsMatchIn(title)) return true
    val (named, rest) = title.split(" - ", limit = 2).takeIf { it.size == 2 } ?: return false
    if (VERSION_OF.containsMatchIn(rest)) return false
    return sounds.of(named) != null && !ArtistSounds.plain(artist).contains(ArtistSounds.plain(named))
}

/** The same recording under another id, a remaster or a live cut reads as the same song. */
internal fun songKey(title: String, artist: String): String =
    title.lowercase()
        .replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), "")
        .replace(Regex("""\s+-\s+.*(remaster|live|version|edit|mono|stereo|remix|mix).*$"""), "")
        .replace(Regex("""[^\p{L}\p{N}]+"""), "") + "|" + artistKey(artist)

private fun PlayHistoryEntry.toSong(): Song = Song(
    id = songId, title = title, artist = artist, album = album, duration = duration,
    thumbnailUrl = thumbnailUrl, source = source, albumId = albumId,
)

/**
 * The listener's own songs worked out again. [owned] are songs on the phone,
 * [followed] artists they said they like. What is known about how each song
 * sounds is kept, and a song that was new until they played it stops being so.
 */
internal fun TasteCrate.withKnown(
    history: List<PlayHistoryEntry>,
    liked: List<Song>,
    owned: List<Song>,
    followed: List<String>,
    now: Long,
): TasteCrate {
    class Tally(
        var song: Song, var score: Double = 0.0, var plays: Int = 0, var last: Long = 0L,
        var liked: Boolean = false, var owned: Boolean = false,
    )

    val before = songs.associateBy { it.id }
    val tallies = LinkedHashMap<String, Tally>()
    for (entry in history) {
        if (entry.source == SongSource.PODCAST) continue
        // The history holds no file address, so a song on the phone waits for
        // its own row among [owned].
        val tally = tallies.getOrPut(entry.songId) { Tally(entry.toSong()) }
        val days = (now - entry.timestamp).coerceAtLeast(0L) / DAY_MS
        tally.score += 0.5.pow(days / LATELY_DAYS) + ALWAYS_SHARE * 0.5.pow(days / ALWAYS_DAYS)
        tally.last = maxOf(tally.last, entry.timestamp)
        tally.plays++
    }
    for (song in liked) {
        val tally = tallies.getOrPut(song.id) { Tally(song) }
        if (!tally.liked) tally.score += LIKE_WORTH
        tally.liked = true
        if (song.thumbnailUrl != null) tally.song = song
    }
    for (song in owned) {
        val tally = tallies.getOrPut(song.id) { Tally(song, score = 0.15) }
        tally.owned = true
        // The copy with a file address is the one that plays.
        tally.song = song
    }
    // The history takes a song after fifteen seconds. One that was offered,
    // tried for that long and left is not one of theirs.
    tallies.entries.removeAll { (id, tally) ->
        val old = before[id]
        old != null && old.isNew && !tally.liked && !tally.owned && old.skipped >= tally.plays
    }

    val artists = HashMap<String, Double>()
    for (tally in tallies.values) {
        if (isUnknownArtist(tally.song.artist)) continue
        artists.merge(artistKey(tally.song.artist), tally.score, Double::plus)
    }
    val mostArtist = artists.values.maxOrNull() ?: 0.0
    for (name in followed) {
        if (isUnknownArtist(name)) continue
        artists.merge(artistKey(name), if (mostArtist > 0.0) mostArtist * 0.3 else 1.0, Double::plus)
    }
    val topArtist = artists.values.maxOrNull() ?: 1.0

    val playable = tallies.values.filter {
        it.song.canBePicked() && (it.song.source != SongSource.LOCAL || it.owned)
    }
    val most = playable.maxOfOrNull { it.score }?.takeIf { it > 0.0 } ?: 1.0
    val known = playable.sortedByDescending { it.score }.take(CRATE_KNOWN_MAX).map { tally ->
        val old = before[tally.song.id]
        (old ?: CrateSong(tally.song, CrateSource.KNOWN, addedAt = now)).copy(
            song = tally.song,
            source = CrateSource.KNOWN,
            love = sqrt(tally.score / most).toFloat(),
            lastPlayedAt = maxOf(tally.last, old?.lastPlayedAt ?: 0L),
            liked = tally.liked,
        )
    }
    val knownIds = known.mapTo(HashSet()) { it.id }
    // Everything ever played counts as known, not only what is kept to pick from.
    val heardKeys = tallies.values.mapTo(HashSet()) { songKey(it.song.title, it.song.artist) }
    val fresh = songs.filter { song ->
        song.id !in knownIds && song.id !in tallies && song.source != CrateSource.KNOWN &&
            songKey(song.song.title, song.song.artist) !in heardKeys
    }
    return copy(
        songs = known + fresh,
        artists = artists.entries.sortedByDescending { it.value }.take(250)
            .associate { it.key to sqrt(it.value / topArtist).toFloat() },
    ).trimmed()
}

/** The songs YouTube Music lists beside [seedId], nearest first, each noted on the one it is beside. */
internal fun TasteCrate.withNeighbours(seedId: String, neighbours: List<Song>, now: Long): TasteCrate {
    val turnedDown = passed.toHashSet()
    val ranks = LinkedHashMap<String, Pair<Song, Int>>()
    neighbours.filter { it.id != seedId && it.canBePicked() }.forEachIndexed { index, song ->
        ranks.putIfAbsent(song.id, song to index + 1)
    }
    val here = songs.mapTo(HashSet()) { it.id }
    val keys = songs.mapTo(HashSet()) { songKey(it.song.title, it.song.artist) }
    val updated = songs.map { entry ->
        val rank = ranks[entry.id]?.second ?: return@map entry
        entry.copy(near = (entry.near + (seedId to rank)).entries.sortedBy { it.value }.take(NEAR_MAX).associate { it.key to it.value })
    }
    val added = ranks.values.filter { (song, _) ->
        song.id !in here && song.id !in turnedDown && keys.add(songKey(song.title, song.artist))
    }.map { (song, rank) -> CrateSong(song, CrateSource.NEAR, addedAt = now, near = mapOf(seedId to rank)) }
    val fetched = (explored + (seedId to now)).entries.sortedByDescending { it.value }.take(EXPLORED_MAX).associate { it.key to it.value }
    return copy(songs = updated + added, explored = fetched).trimmed()
}

/** What the AI said about one song. */
data class Told(
    val bpm: Float? = null,
    val energy: Float? = null,
    val mood: String? = null,
    val genre: String? = null,
    val year: Int? = null,
    val fit: Float? = null,
    val line: String? = null,
)

private fun CrateSong.with(told: Told): CrateSong = copy(
    toldBpm = told.bpm ?: toldBpm,
    toldEnergy = told.energy ?: toldEnergy,
    mood = told.mood ?: mood,
    genre = told.genre ?: genre,
    year = told.year ?: year,
    toldFit = told.fit ?: toldFit,
    line = told.line ?: line,
)

/** [told] by song id, noted on the songs already here. */
internal fun TasteCrate.withTold(told: Map<String, Told>): TasteCrate =
    copy(songs = songs.map { entry -> told[entry.id]?.let(entry::with) ?: entry })

/** Songs found for the listener, by the AI or by something they asked for, with what was said of each. */
internal fun TasteCrate.withFound(found: List<Pair<Song, Told>>, source: CrateSource, now: Long): TasteCrate {
    val turnedDown = if (source == CrateSource.ASKED) emptySet() else passed.toHashSet()
    val saying = found.filter { it.first.canBePicked() }.associateBy({ it.first.id }, { it })
    val here = songs.mapTo(HashSet()) { it.id }
    val keys = songs.filterNot { it.isNew }.mapTo(HashSet()) { songKey(it.song.title, it.song.artist) }
    val updated = songs.map { entry -> saying[entry.id]?.let { entry.with(it.second) } ?: entry }
    val added = saying.values.filter { (song, _) ->
        song.id !in here && song.id !in turnedDown &&
            // What they asked for by name may well be a song they know.
            (source == CrateSource.ASKED || keys.add(songKey(song.title, song.artist)))
    }.map { (song, told) -> CrateSong(song, source, addedAt = now).with(told) }
    return copy(songs = updated + added).trimmed()
}

/** Paces measured or found since, by song id. */
internal fun TasteCrate.withPaces(paceOf: (String) -> SongPace?): TasteCrate {
    var changed = false
    val updated = songs.map { entry ->
        val pace = paceOf(entry.id) ?: return@map entry
        if (pace == entry.measured) entry else entry.copy(measured = pace).also { changed = true }
    }
    return if (changed) copy(songs = updated) else this
}

/** [ids] were put in the queue, so others go first for a while. */
internal fun TasteCrate.offered(ids: Collection<String>, now: Long): TasteCrate {
    val set = ids.toHashSet()
    return copy(songs = songs.map { if (it.id in set) it.copy(offeredAt = now, offers = it.offers + 1) else it })
}

/** [song] was heard through, or left early. */
internal fun TasteCrate.heard(song: Song, finished: Boolean, now: Long): TasteCrate {
    if (!song.canBePicked()) return this
    val entry = songs.firstOrNull { it.id == song.id }
    if (entry == null) {
        // One they finished without the crate's help is theirs now. One they
        // left that was never in here says nothing worth keeping.
        if (!finished || song.source == SongSource.LOCAL) return this
        return copy(songs = songs + CrateSong(song, CrateSource.KNOWN, addedAt = now, love = 0.1f, lastPlayedAt = now, finished = 1)).trimmed()
    }
    val updated = entry.copy(
        finished = entry.finished + if (finished) 1 else 0,
        skipped = entry.skipped + if (finished) 0 else 1,
        lastPlayedAt = now,
        source = if (finished) CrateSource.KNOWN else entry.source,
        love = if (finished) maxOf(entry.love, 0.1f) else entry.love,
    )
    // Leaving a new song is not having played it, or it would count as known.
    val kept = if (!finished && entry.isNew) updated.copy(lastPlayedAt = 0L, offeredAt = now) else updated
    return copy(songs = songs.map { if (it.id == song.id) kept else it }).trimmed()
}

/** Within bounds, the songs least worth having gone first, and those turned down remembered. */
internal fun TasteCrate.trimmed(): TasteCrate {
    val (fresh, known) = songs.distinctBy { it.id }.partition { it.isNew }
    val (done, open) = fresh.partition { it.skipped >= SKIPS_MAX || it.offers >= OFFERS_MAX }
    val keptKnown = if (known.size <= CRATE_KNOWN_MAX) known else known.sortedByDescending { it.love + if (it.liked) 0.2f else 0f }.take(CRATE_KNOWN_MAX)
    val keptFresh = if (open.size <= CRATE_NEW_MAX) open else {
        val reading = CrateReading(copy(songs = keptKnown + open))
        // What the AI chose and what was asked for cost the most to find.
        open.sortedByDescending { (reading[it.id]?.fit ?: 0.0) + if (it.source == CrateSource.NEAR) 0.0 else 0.1 }.take(CRATE_NEW_MAX)
    }
    return copy(
        songs = keptKnown + keptFresh,
        passed = if (done.isEmpty()) passed else (done.map { it.id } + passed).distinct().take(PASSED_MAX),
    )
}
