package com.ivor.ivormusic.data.crate

import com.ivor.ivormusic.data.DjSteer
import com.ivor.ivormusic.data.Song
import kotlin.math.abs
import kotlin.math.exp
import kotlin.random.Random

/** What the picker is told about the moment it picks for. */
data class CrateMoment(
    val now: Long,
    /** The song playing, and its pace where the phone has measured it. */
    val song: Song? = null,
    val pace: SongPace? = null,
    /** Songs not to bring back: the queue so far, and what this session has already offered. */
    val leaveOut: Set<String> = emptySet(),
    /** Artists the listener has been skipping, by [artistKey]. */
    val tiredOf: Set<String> = emptySet(),
    /** How much of a list may be songs the listener already knows, 0 to 1. */
    val known: Double = 0.6,
)

/**
 * Where the music was pointed, kept so that what follows goes on the same way.
 * [from] and [settle] are places among the listener's songs, 0 the calmest.
 */
data class Course(
    val steer: DjSteer? = null,
    val from: Float? = null,
    val settle: Float? = null,
    /** The song it was pointed from. */
    val seed: Song? = null,
    val plan: SetPlan? = null,
    /** Songs a typed request came to, best first; empty when there was none. */
    val asked: List<String> = emptyList(),
)

/** Songs in the order to play them, and the course they keep. */
data class Picked(val songs: List<CrateReading.Read>, val course: Course)

/**
 * Picks songs from the crate and puts them in order: a shuffle, but one that
 * knows what it is for.
 *
 * Each place in the list is drawn from the ten best songs for it, weighted, so
 * asking twice does not give the same list twice. What makes a song good for a
 * place is how well it fits the listener, how near it is to the pace wanted
 * there, how it follows the song before it, and how lately it was played or
 * offered. An artist does not come round again for a few songs.
 *
 * It touches no network and no files, and takes a few milliseconds.
 */
object CratePicker {

    /** A turn needs at least this many songs that really answer it; with fewer, the caller looks elsewhere. */
    const val ENOUGH = 6

    /** Songs drawn from for each place. */
    private const val DRAW = 10

    /** Songs between two by one artist. */
    private const val ARTIST_GAP = 4

    private const val HOUR = 60 * 60 * 1000L
    private const val DAY = 24 * HOUR

    /** What a list is for: the pace wanted at each place, and how much each song belongs in it at all. */
    private class Aim(
        val count: Int,
        val known: Double,
        val place: ((Int) -> Float)? = null,
        val reach: Float = 0.13f,
        val belongs: (CrateReading.Read) -> Double = { 1.0 },
    )

    /**
     * A turn from the song playing. [last] is the course already being kept:
     * asked for Slower twice, the second is slower than the first.
     */
    fun steer(
        reading: CrateReading,
        steer: DjSteer,
        moment: CrateMoment,
        count: Int,
        last: Course? = null,
        random: Random = Random.Default,
    ): Picked = when (steer) {
        DjSteer.SLOWER, DjSteer.FASTER -> turnPace(reading, steer, moment, count, last, random)
        DjSteer.SURPRISE -> somethingNew(reading, moment, count, random)
        DjSteer.MORE_LIKE_THIS -> moreLike(reading, moment, count, random)
    }

    private fun turnPace(
        reading: CrateReading,
        steer: DjSteer,
        moment: CrateMoment,
        count: Int,
        last: Course?,
        random: Random,
    ): Picked {
        val slower = steer == DjSteer.SLOWER
        val pace = reading.paceFor(moment.song, moment.pace)
        val here = pace?.let { reading.placeOf(it.level) } ?: 0.5f
        val from = last?.takeIf { it.steer == steer }?.settle ?: here
        // Over half of the way to the end of the scale, and never a nudge too
        // small to hear.
        val end = if (slower) 0.03f else 0.97f
        val way = ((end - from) * 0.55f).let { if (abs(it) < 0.12f) (end - from) else it }
        val settle = from + way
        val course = Course(steer, from, settle, moment.song)
        val now = pace?.bpm?.takeIf { pace.sure >= 0.5f }
        return Picked(
            pick(
                reading, moment, random,
                Aim(
                    count, moment.known,
                    place = { index -> from + way * ((index + 1.5f) / 3.5f).coerceAtMost(1f) },
                    belongs = { read -> if (goesTheWay(read, slower, from, now)) 1.0 else 0.0 },
                ),
            ),
            course,
        )
    }

    /** Whether [read] is on the [slower] or the faster side of where the music stands. */
    private fun goesTheWay(read: CrateReading.Read, slower: Boolean, from: Float, bpm: Float?): Boolean {
        val place = read.place ?: return false
        // At the calmest of their songs already, the calmest few are still the answer.
        if (if (slower) from < 0.1f else from > 0.9f) return if (slower) place <= 0.1f else place >= 0.9f
        if (if (slower) place > from - 0.02f else place < from + 0.02f) return false
        // The tempo has the last word: a quiet song that is quicker than this
        // one is not what Slower means.
        val own = read.pace?.takeIf { it.sure >= 0.5f }?.bpm ?: return true
        if (bpm == null) return true
        return if (slower) own <= bpm * 1.02f else own >= bpm * 0.98f
    }

    /**
     * Songs the listener has never played. One of the best of them leads, and
     * about half of what follows keeps its company, so it is somewhere new
     * rather than a handful of strangers.
     */
    private fun somethingNew(reading: CrateReading, moment: CrateMoment, count: Int, random: Random): Picked {
        val fresh = reading.songs.filter { it.entry.isNew && it.id !in moment.leaveOut && it.artist !in moment.tiredOf }
        val lead = drawFrom(fresh.map { it to weigh(it, moment, null, null) }, random)
        val start = reading.paceFor(moment.song, moment.pace)?.let { reading.placeOf(it.level) }
        val songs = pick(
            reading, moment, random,
            Aim(count, known = 0.0, belongs = { read ->
                when {
                    !read.entry.isNew -> 0.0
                    lead != null && keepsCompany(read, lead) -> 1.7
                    else -> 1.0
                }
            }),
            opening = lead,
            start = start,
        )
        return Picked(songs, Course(DjSteer.SURPRISE, start, null, moment.song))
    }

    /** What YouTube Music puts beside this song first, then whatever shares its artist, genre and pace. */
    private fun moreLike(reading: CrateReading, moment: CrateMoment, count: Int, random: Random): Picked {
        val song = moment.song ?: return Picked(emptyList(), Course(DjSteer.MORE_LIKE_THIS))
        val own = reading[song.id]
        val artist = artistKey(song.artist)
        val pace = reading.paceFor(song, moment.pace)
        val here = pace?.let { reading.placeOf(it.level) }
        fun likeness(read: CrateReading.Read): Double {
            val rank = read.entry.near[song.id]
            val beside = own?.entry?.near?.keys.orEmpty()
            var like = 0.0
            if (rank != null) like += 2.4 - 1.2 * (rank - 1).coerceAtMost(24) / 24.0
            if (own != null && own.entry.near[read.id] != null) like += 1.4
            val shared = beside.count { it in read.entry.near }
            if (shared > 0) like += (0.5 * shared).coerceAtMost(1.2)
            if (read.artist == artist) like += 0.8
            if (own?.entry?.genre != null && read.entry.genre.equals(own.entry.genre, ignoreCase = true)) like += 0.7
            return like
        }
        val like = reading.songs.associate { it.id to likeness(it) }
        val close = like.count { (id, value) -> value >= 0.7 && id !in moment.leaveOut && id != song.id }
        val course = Course(DjSteer.MORE_LIKE_THIS, here, here, song)
        if (close < ENOUGH) return Picked(emptyList(), course)
        return Picked(
            pick(
                reading, moment, random,
                Aim(
                    minOf(count, close), known = (moment.known - 0.1).coerceAtLeast(0.0),
                    place = here?.let { place -> { _: Int -> place } },
                    reach = 0.24f,
                    belongs = { read -> like.getValue(read.id).takeIf { it >= 0.7 } ?: 0.0 },
                ),
            ),
            course,
        )
    }

    /** A whole set in the shape of [plan]. */
    fun set(reading: CrateReading, plan: SetPlan, moment: CrateMoment, count: Int, random: Random = Random.Default): Picked {
        val genres = plan.genres.map { it.lowercase() }
        val moods = plan.moods.map { it.lowercase() }
        val artists = plan.artists.map(::artistKey).toSet()
        val named = genres.isNotEmpty() || moods.isNotEmpty() || artists.isNotEmpty()
        val peakAt = (count * 0.6f).coerceAtLeast(1f)
        return Picked(
            pick(
                reading, moment, random,
                Aim(
                    count, moment.known,
                    place = { index ->
                        if (index < peakAt) plan.from + (plan.peak - plan.from) * (index / peakAt)
                        else plan.peak + (plan.to - plan.peak) * ((index - peakAt) / (count - peakAt).coerceAtLeast(1f))
                    },
                    reach = 0.18f,
                    belongs = { read ->
                        when {
                            !named -> 1.0
                            read.artist in artists -> 2.0
                            genres.any { said(read.entry.genre, it) } -> 2.0
                            moods.any { said(read.entry.mood, it) } -> 1.6
                            // Songs nobody has described are not ruled out by it.
                            read.entry.genre == null -> 0.7
                            else -> 0.45
                        }
                    },
                ),
            ),
            Course(from = plan.from, settle = plan.to, plan = plan),
        )
    }

    /** What [songIds] came to for a typed request, put in a listening order. */
    fun asked(reading: CrateReading, songIds: List<String>, moment: CrateMoment, count: Int, random: Random = Random.Default): Picked {
        val rank = songIds.withIndex().associate { (index, id) -> id to index }
        val songs = pick(
            reading, moment, random,
            Aim(minOf(count, rank.size), moment.known.coerceAtMost(0.5), belongs = { read ->
                rank[read.id]?.let { 1.5 - 1.0 * it / rank.size } ?: 0.0
            }),
        )
        return Picked(songs, Course(asked = songIds))
    }

    /** More of the same, for a session that is running short. */
    fun onward(reading: CrateReading, course: Course, moment: CrateMoment, count: Int, random: Random = Random.Default): List<CrateReading.Read> {
        val asked = if (course.asked.isEmpty()) emptyList() else asked(reading, course.asked, moment, count, random).songs
        if (asked.size >= ENOUGH) return asked
        val settle = course.settle
        return when (course.steer) {
            DjSteer.SURPRISE -> somethingNew(reading, moment, count, random).songs
            DjSteer.MORE_LIKE_THIS -> moreLike(reading, moment.copy(song = course.seed ?: moment.song, pace = null), count, random).songs
            else -> emptyList()
        }.ifEmpty {
            pick(
                reading, moment, random,
                Aim(count, moment.known, place = settle?.let { place -> { _: Int -> place } }, reach = 0.2f),
            )
        }
    }

    private fun pick(
        reading: CrateReading,
        moment: CrateMoment,
        random: Random,
        aim: Aim,
        opening: CrateReading.Read? = null,
        start: Float? = null,
    ): List<CrateReading.Read> {
        val from = reading.songs.mapNotNull { read ->
            if (read.id == moment.song?.id || read.id in moment.leaveOut || read.artist in moment.tiredOf) return@mapNotNull null
            val belongs = aim.belongs(read)
            if (belongs <= 0.0) null else read to belongs
        }
        val left = from.toMutableList()
        val out = ArrayList<CrateReading.Read>(aim.count)
        opening?.let { first ->
            out += first
            left.removeAll { it.first.id == first.id }
        }
        var knownSoFar = out.count { !it.entry.isNew }
        // Two at a time in one list by one artist is company; more is a takeover.
        val perArtist = HashMap<String, Int>()
        out.forEach { perArtist.merge(it.artist, 1, Int::plus) }
        while (out.size < aim.count && left.isNotEmpty()) {
            val index = out.size
            val wanted = aim.place?.invoke(index)
            val before = out.lastOrNull()?.place ?: start
            val knownDue = (index + 1) * aim.known - knownSoFar
            val gap = out.takeLast(ARTIST_GAP).mapTo(HashSet()) { it.artist }
            if (out.size < ARTIST_GAP) moment.song?.let { gap += artistKey(it.artist) }
            val weighed = left.map { (read, belongs) ->
                var weight = belongs * weigh(read, moment, wanted, aim.reach)
                if (wanted == null && before != null) weight *= follows(read, before)
                // The side that is owed a song is preferred, not insisted on:
                // a crate with nothing new in it still plays.
                if (aim.known > 0.0 && aim.known < 1.0) weight *= if ((knownDue >= 0.5) == !read.entry.isNew) 1.0 else 0.12
                if (read.artist in gap) weight *= 0.004
                when (perArtist[read.artist] ?: 0) {
                    0, 1 -> Unit
                    2 -> weight *= 0.3
                    else -> weight *= 0.06
                }
                read to weight
            }
            val chosen = drawFrom(weighed, random) ?: break
            out += chosen
            left.removeAll { it.first.id == chosen.id }
            if (!chosen.entry.isNew) knownSoFar++
            perArtist.merge(chosen.artist, 1, Int::plus)
        }
        return out
    }

    /** How good a song is for a place wanted at pace [wanted], leaving out what came before it. */
    private fun weigh(read: CrateReading.Read, moment: CrateMoment, wanted: Float?, reach: Float?): Double {
        val suits = (0.12 + read.fit).let { it * it }
        val near = when {
            wanted == null || reach == null -> 1.0
            else -> {
                val place = read.place
                val sure = read.pace?.sure ?: 0f
                if (place == null) 0.1
                else bell((place - wanted) / reach) * (0.4 + 0.6 * sure)
            }
        }
        return suits * near * rested(read.entry, moment.now)
    }

    /** A small step in pace is easier on the ear than a jump, but a jump is not forbidden. */
    private fun follows(read: CrateReading.Read, before: Float): Double {
        val place = read.place ?: return 0.6
        return 0.35 + 0.65 * bell((place - before) / 0.25f)
    }

    private fun bell(distance: Float): Double = exp(-0.5 * distance * distance)

    /** Songs played or offered lately wait their turn. */
    private fun rested(entry: CrateSong, now: Long): Double {
        val played = now - entry.lastPlayedAt
        val offered = now - entry.offeredAt
        val fromPlay = when {
            entry.lastPlayedAt == 0L -> 1.0
            played < 3 * HOUR -> 0.03
            played < DAY -> 0.25
            played < 3 * DAY -> 0.6
            played < 10 * DAY -> 0.85
            else -> 1.0
        }
        val fromOffer = when {
            entry.offeredAt == 0L -> 1.0
            offered < 6 * HOUR -> 0.12
            offered < DAY -> 0.4
            offered < 3 * DAY -> 0.7
            else -> 0.95
        }
        // Offered again and again and never taken up is an answer too.
        val ignored = if (entry.isNew && entry.offers >= 3) 0.5 else 1.0
        return fromPlay * fromOffer * ignored
    }

    private fun keepsCompany(read: CrateReading.Read, lead: CrateReading.Read): Boolean =
        read.artist == lead.artist ||
            (read.entry.genre != null && read.entry.genre.equals(lead.entry.genre, ignoreCase = true)) ||
            read.entry.near.keys.any { it in lead.entry.near }

    private fun said(text: String?, word: String): Boolean =
        text != null && word.isNotBlank() && text.lowercase().let { it.contains(word) || word.contains(it) }

    private fun drawFrom(weighed: List<Pair<CrateReading.Read, Double>>, random: Random): CrateReading.Read? {
        val best = weighed.filter { it.second > 0.0 }.sortedByDescending { it.second }.take(DRAW)
        val total = best.sumOf { it.second }
        if (total <= 0.0) return null
        var at = random.nextDouble() * total
        for ((read, weight) in best) {
            at -= weight
            if (at <= 0.0) return read
        }
        return best.last().first
    }
}
