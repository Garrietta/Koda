package com.ivor.ivormusic.data.crate

import com.ivor.ivormusic.data.Song
import kotlin.math.exp

/** Whether [genre] and [word] name the same kind of music, one perhaps more exactly: "neo soul" and "soul". */
internal fun sameKind(genre: String, word: String): Boolean = word.isNotBlank() && (genre.contains(word) || word.contains(genre))

/**
 * A crate with the sums done: every song's pace and fit, and where its pace
 * falls among the rest. Built once when the crate changes, on a background
 * thread, so picking from it is only comparing numbers. [sounds] is what is
 * known about artists whose songs nothing is known about.
 */
class CrateReading(val crate: TasteCrate, private val sounds: ArtistSounds = ArtistSounds.NONE) {

    /** One song with everything the picker compares it by. */
    class Read(
        val entry: CrateSong,
        /** How well it suits this listener, 0 to 1. */
        val fit: Double,
        val pace: Pace?,
        val artist: String,
        /** What kind of music it is: as it was described, or as its artist usually plays. In lower case. */
        val genre: String?,
    ) {
        /** Its pace as a place among this listener's songs: 0 the calmest, 1 the liveliest. Null when unknown. */
        var place: Float? = null
            internal set
        val id: String get() = entry.id
    }

    private val energies = Ranks(crate.songs.mapNotNull { it.measured?.energy })
    private val toldEnergies = Ranks(crate.songs.mapNotNull { it.toldEnergy })
    private val loveById: Map<String, Float> = crate.songs.associate { it.id to it.love }

    /** A song with what has to be known of it before it can be compared with the others. */
    private class Own(val song: CrateSong, val artist: String, val genre: String?, val pace: Pace?)

    private val own: List<Own> = crate.songs.map { song ->
        Own(song, artistKey(song.song.artist), (song.genre ?: sounds.of(song.song.artist)?.genre)?.lowercase(), ownPace(song))
    }

    /** What the crate says about each genre, 0 to 1, from the songs the listener plays. */
    private val genreLove: Map<String, Double> = run {
        val sums = HashMap<String, Double>()
        for (one in own) {
            if (one.song.isNew || one.genre == null) continue
            sums.merge(one.genre, (one.song.love + if (one.song.liked) 0.3f else 0.05f).toDouble(), Double::plus)
        }
        val most = sums.values.maxOrNull() ?: return@run emptyMap()
        sums.mapValues { (_, sum) -> sum / most }
    }

    // The AI's reading of the listener, kept from the last time it was asked.
    private val core = crate.portrait?.core.orEmpty().map { it.lowercase() }
    private val edges = crate.portrait?.edges.orEmpty().map { it.lowercase() }
    private val avoid = crate.portrait?.avoid.orEmpty().map { it.lowercase() }

    // How an artist, or a genre, sounds here: the middle one of its songs whose tempo is known.
    private val byArtist: Map<String, Pace> = usual(2) { it.artist.ifBlank { null } }
    private val byGenre: Map<String, Pace> = usual(3) { it.genre }

    val songs: List<Read>
    private val byId: Map<String, Read>

    /** Every known level, in order, which is what a place is a place among. */
    private val levels: FloatArray

    init {
        songs = own.map { one ->
            Read(
                entry = one.song,
                fit = fitOf(one.song, one.artist, one.genre),
                pace = settled(one.pace, one.artist, one.genre, one.song.song),
                artist = one.artist,
                genre = one.genre,
            )
        }
        byId = songs.associateBy { it.id }
        levels = songs.mapNotNull { it.pace?.level }.sorted().toFloatArray()
        songs.forEach { read -> read.place = read.pace?.let { placeOf(it.level) } }
    }

    /** How many songs have a tempo that was measured or told, not guessed. */
    val paced: Int = own.count { it.pace.hasTempo() }

    val fresh: Int = crate.songs.count { it.isNew }

    private fun Pace?.hasTempo(): Boolean = this?.bpm != null && sure >= SURE_TEMPO

    private fun usual(least: Int, key: (Own) -> String?): Map<String, Pace> = own
        .filter { it.pace.hasTempo() }
        .groupBy(key)
        .mapNotNull { (name, songs) ->
            if (name == null || songs.size < least) null
            else name to songs.map { it.pace!! }.sortedBy { it.level }[songs.size / 2].copy(sure = 0.24f)
        }.toMap()

    /**
     * [pace], as far as it is known, or what stands in for it: the artist's
     * other songs, what the artist usually sounds like, others of the genre, or
     * a word in the title. All of those say themselves that they are guesses.
     */
    private fun settled(pace: Pace?, artist: String, genre: String?, song: Song): Pace? {
        if (pace.hasTempo()) return pace
        val inTitle = paceFromTitle(song.title)
        val guess = (byArtist[artist] ?: sounds.of(song.artist)?.pace ?: genre?.let(byGenre::get)?.copy(sure = 0.18f))
            // "Acoustic" or "Remix" says how this one differs from their others.
            ?.let { usual -> if (inTitle == null) usual else usual.copy(level = (usual.level + inTitle.level) / 2) }
            ?: inTitle
        return when {
            pace == null -> guess
            guess == null -> pace
            // Loudness alone, or a beat that was hardly there, says little about
            // pace, and an artist's usual sound little about this song. They are
            // wrong in different ways.
            else -> pace.copy(level = (pace.level + guess.level) / 2)
        }
    }

    operator fun get(songId: String?): Read? = songId?.let(byId::get)

    /** The pace of a song that may not be in the crate, from what was [measured] of it or from its artist's others. */
    fun paceFor(song: Song?, measured: SongPace? = null): Pace? {
        if (song == null) return null
        val known = this[song.id]
        val direct = measured?.let { paceOf(withRank(it), known?.entry?.toldBpm, known?.entry?.toldEnergy) }
        if (direct == null && known?.pace != null) return known.pace
        return settled(direct, artistKey(song.artist), known?.genre ?: sounds.of(song.artist)?.genre?.lowercase(), song)
    }

    /** Where [level] falls among this listener's songs, 0 to 1. */
    fun placeOf(level: Float): Float {
        if (levels.size < 2) return 0.5f
        val at = levels.binarySearch(level)
        val below = if (at < 0) -at - 1 else at
        return (below.toFloat() / (levels.size - 1)).coerceIn(0f, 1f)
    }

    private fun withRank(pace: SongPace): SongPace = pace.copy(energy = pace.energy?.let(energies::evened))

    private fun ownPace(song: CrateSong): Pace? =
        paceOf(song.measured?.let(::withRank), song.toldBpm, song.toldEnergy?.let(toldEnergies::evened))

    /**
     * How well a song suits the listener. For one they play, how much they
     * play it. For one they have not heard, how many of the songs they love it
     * stands beside and how near, whether they play its artist, what its genre
     * means to them, and what the AI made of the song and of the listener -
     * whichever of these are known.
     */
    private fun fitOf(song: CrateSong, artist: String, genre: String?): Double {
        val artistLove = crate.artists[artist]?.toDouble() ?: 0.0
        val left = when {
            song.skipped == 0 -> 1.0
            song.finished >= song.skipped -> 0.9
            else -> 0.55 / song.skipped
        }
        if (!song.isNew) {
            val own = 0.35 + 0.65 * song.love
            val liked = if (song.liked) 0.15 else 0.0
            return ((own + liked + 0.15 * artistLove) / 1.1).coerceIn(0.05, 1.0) * left
        }
        var sum = 0.0
        var weight = 0.0
        fun count(value: Double, share: Double) {
            sum += value * share
            weight += share
        }
        if (song.near.isNotEmpty()) {
            val votes = song.near.entries.sumOf { (seed, rank) ->
                (0.4 + 0.6 * (loveById[seed] ?: 0.3f)) * (1.0 - (rank - 1).coerceIn(0, 30) / 40.0)
            }
            count(1.0 - exp(-votes * 0.75), 0.5)
        }
        song.toldFit?.let { count(it.toDouble(), 0.4) }
        var suits = 1.0
        if (genre != null) {
            count(genreLove[genre] ?: 0.25, 0.15)
            when {
                core.any { sameKind(genre, it) } -> count(1.0, 0.15)
                avoid.any { sameKind(genre, it) } -> suits = 0.5
                edges.any { sameKind(genre, it) } -> count(0.75, 0.1)
            }
        }
        count(artistLove, if (artistLove > 0.0) 0.3 else 0.08)
        return (sum / weight).coerceIn(0.05, 1.0) * left * suits
    }

    /**
     * Spreads a set of readings evenly over 0 to 1. The phone's energies and
     * the AI's are on scales of their own, and one listener's music can sit in
     * a narrow part of either; what matters is which song is livelier.
     */
    private class Ranks(values: List<Float>) {
        private val sorted = values.sorted().toFloatArray()

        fun evened(value: Float): Float {
            if (sorted.size < ENOUGH) return value
            var low = 0
            var high = sorted.size
            while (low < high) {
                val mid = (low + high) / 2
                if (sorted[mid] < value) low = mid + 1 else high = mid
            }
            // Half the rank and half the reading: three loud songs in a row are
            // still three loud songs.
            return 0.5f * value + 0.5f * (low.toFloat() / (sorted.size - 1)).coerceIn(0f, 1f)
        }

        private companion object {
            const val ENOUGH = 20
        }
    }
}
