package com.ivor.ivormusic.data.crate

import com.ivor.ivormusic.data.Song
import kotlin.math.exp

/**
 * A crate with the sums done: every song's pace and fit, and where its pace
 * falls among the rest. Built once when the crate changes, on a background
 * thread, so picking from it is only comparing numbers.
 */
class CrateReading(val crate: TasteCrate) {

    /** One song with everything the picker compares it by. */
    class Read(
        val entry: CrateSong,
        /** How well it suits this listener, 0 to 1. */
        val fit: Double,
        val pace: Pace?,
        val artist: String,
    ) {
        /** Its pace as a place among this listener's songs: 0 the calmest, 1 the liveliest. Null when unknown. */
        var place: Float? = null
            internal set
        val id: String get() = entry.id
    }

    /** What the crate says about each genre, 0 to 1, from the songs the listener plays. */
    private val genreLove: Map<String, Double> = run {
        val sums = HashMap<String, Double>()
        for (song in crate.songs) {
            if (song.isNew) continue
            val genre = song.genre?.lowercase() ?: continue
            sums.merge(genre, (song.love + if (song.liked) 0.3f else 0.05f).toDouble(), Double::plus)
        }
        val most = sums.values.maxOrNull() ?: return@run emptyMap()
        sums.mapValues { (_, sum) -> sum / most }
    }

    private val energies = Ranks(crate.songs.mapNotNull { it.measured?.energy })
    private val toldEnergies = Ranks(crate.songs.mapNotNull { it.toldEnergy })
    private val loveById: Map<String, Float> = crate.songs.associate { it.id to it.love }

    val songs: List<Read>
    private val byId: Map<String, Read>

    /** Every known level, in order, which is what a place is a place among. */
    private val levels: FloatArray

    init {
        val own = crate.songs.map { it to ownPace(it) }
        // What an artist or a genre usually sounds like stands in for a song
        // nobody has measured yet, and says itself that it is a guess.
        fun usual(key: (CrateSong) -> String?): Map<String, Pace> = own
            .mapNotNull { (song, pace) -> key(song)?.let { k -> pace?.let { k to it } } }
            .groupBy({ it.first }, { it.second })
            .filterValues { it.size >= 2 }
            .mapValues { (_, paces) ->
                val middle = paces.sortedBy { it.level }[paces.size / 2]
                middle.copy(sure = 0.22f)
            }
        val byArtist = usual { artistKey(it.song.artist).ifBlank { null } }
        val byGenre = usual { it.genre?.lowercase() }
        songs = own.map { (song, pace) ->
            val artist = artistKey(song.song.artist)
            Read(
                entry = song,
                fit = fitOf(song, artist),
                pace = pace ?: byArtist[artist] ?: song.genre?.lowercase()?.let(byGenre::get)?.copy(sure = 0.18f)
                    ?: paceFromTitle(song.song.title),
                artist = artist,
            )
        }
        byId = songs.associateBy { it.id }
        levels = songs.mapNotNull { it.pace?.level }.sorted().toFloatArray()
        songs.forEach { read -> read.place = read.pace?.let { placeOf(it.level) } }
    }

    /** How many songs have a tempo that was measured or told, not guessed. */
    val paced: Int = crate.songs.count { it.measured?.bpm != null || it.toldBpm != null }

    val fresh: Int = crate.songs.count { it.isNew }

    operator fun get(songId: String?): Read? = songId?.let(byId::get)

    /** The pace of a song that may not be in the crate, from what was [measured] of it or from its artist's others. */
    fun paceFor(song: Song?, measured: SongPace? = null): Pace? {
        if (song == null) return null
        val known = this[song.id]
        val direct = measured?.let { paceOf(withRank(it), known?.entry?.toldBpm, known?.entry?.toldEnergy) }
        if (direct != null) return direct
        if (known?.pace != null) return known.pace
        val artist = artistKey(song.artist)
        return songs.asSequence().filter { it.artist == artist }.mapNotNull { it.pace }.toList()
            .takeIf { it.isNotEmpty() }?.let { it.sortedBy(Pace::level)[it.size / 2].copy(sure = 0.2f) }
            ?: paceFromTitle(song.title)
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
     * means to them, and what the AI thought - whichever of these are known.
     */
    private fun fitOf(song: CrateSong, artist: String): Double {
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
        song.genre?.lowercase()?.let { count(genreLove[it] ?: 0.25, 0.15) }
        count(artistLove, if (artistLove > 0.0) 0.3 else 0.08)
        return (sum / weight).coerceIn(0.05, 1.0) * left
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
