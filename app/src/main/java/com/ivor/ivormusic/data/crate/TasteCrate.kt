package com.ivor.ivormusic.data.crate

import com.ivor.ivormusic.data.DjPastSet
import com.ivor.ivormusic.data.Song
import kotlinx.serialization.Serializable

/*
 * What the DJ picks from: songs chosen for one listener ahead of time, with
 * what is known about how each one sounds and how well it fits them.
 *
 * Every feature that reads somebody's taste - the DJ, Slower and Faster,
 * Something new, a radio offline - used to work it out when it was tapped, by
 * asking an AI and then searching for each song it named. That took half a
 * minute, and nothing at all happened when the AI was down. Now the reading is
 * done beforehand and kept, and a tap only picks from it.
 *
 * These are the stored shapes. A field may be added with a default; the enum
 * constants are stored by name and never renamed.
 */

/** How a song came to be in the crate. */
@Serializable
enum class CrateSource {
    /** Played, liked or owned already. */
    KNOWN,
    /** YouTube Music lists it beside a song the listener plays. */
    NEAR,
    /** The AI named it for this listener. */
    AI,
    /** It answered something the listener asked the DJ for. */
    ASKED,
}

@Serializable
data class CrateSong(
    val song: Song,
    val source: CrateSource,
    val addedAt: Long = 0L,
    /** How much the listener plays and likes it, 0 to 1 against their most played. */
    val love: Float = 0f,
    val lastPlayedAt: Long = 0L,
    val liked: Boolean = false,
    /** Heard to the end, and left early, since the crate began counting. */
    val finished: Int = 0,
    val skipped: Int = 0,
    val measured: SongPace? = null,
    val toldBpm: Float? = null,
    val toldEnergy: Float? = null,
    val mood: String? = null,
    val genre: String? = null,
    val year: Int? = null,
    /** The listener's songs it was found beside, and how near to each: 1 is the nearest. */
    val near: Map<String, Int> = emptyMap(),
    /** How well the AI said it fits, 0 to 1. */
    val toldFit: Float? = null,
    /** What the DJ says before it, when the AI wrote something. */
    val line: String? = null,
    val offeredAt: Long = 0L,
    val offers: Int = 0,
) {
    val id: String get() = song.id

    /** Never played, liked or owned, as far as the app knows. */
    val isNew: Boolean get() = source != CrateSource.KNOWN && !liked && lastPlayedAt == 0L && finished == 0
}

/** The parts of a day music changes with. */
@Serializable
enum class DayPart {
    MORNING, DAY, EVENING, NIGHT;

    companion object {
        fun at(hour: Int): DayPart = when (hour) {
            in 5..10 -> MORNING
            in 11..16 -> DAY
            in 17..21 -> EVENING
            else -> NIGHT
        }
    }
}

/**
 * The idea for a set: its name, what the DJ opens with, and the shape of it.
 * The songs are picked when it is wanted. [from], [peak] and [to] run from 0,
 * the calmest this listener's music gets, to 1, the liveliest.
 */
@Serializable
data class SetPlan(
    val title: String,
    val opening: String? = null,
    val from: Float = 0.4f,
    val peak: Float = 0.6f,
    val to: Float = 0.45f,
    val genres: List<String> = emptyList(),
    val moods: List<String> = emptyList(),
    val artists: List<String> = emptyList(),
    val part: DayPart? = null,
    val usedAt: Long = 0L,
)

/** A whole set waiting to be asked for, and the part of the day it was made for. */
@Serializable
data class ReadySet(val set: DjPastSet, val part: DayPart? = null)

/** The AI's reading of the listener, in its own words. */
@Serializable
data class TastePortrait(
    val summary: String = "",
    val core: List<String> = emptyList(),
    val edges: List<String> = emptyList(),
    val avoid: List<String> = emptyList(),
)

@Serializable
data class TasteCrate(
    val songs: List<CrateSong> = emptyList(),
    /** How much the listener plays each artist, 0 to 1, by [artistKey]. */
    val artists: Map<String, Float> = emptyMap(),
    /** Songs offered and turned down, so they are not found again. */
    val passed: List<String> = emptyList(),
    /** When each song's neighbours were last fetched. */
    val explored: Map<String, Long> = emptyMap(),
    val portrait: TastePortrait? = null,
    val plans: List<SetPlan> = emptyList(),
    /** What the DJ says at a turn, by the turn's name. */
    val turns: Map<String, List<String>> = emptyMap(),
    /** Whole sets waiting to be asked for, already ordered and written. */
    val ready: List<ReadySet> = emptyList(),
    /** What a typed request came to, by [askKey]. */
    val asks: Map<String, List<String>> = emptyMap(),
    /** When the listener's own songs were last read, when the phone last went looking for more, and when the AI last added to it. */
    val knownAt: Long = 0L,
    val filledAt: Long = 0L,
    val curatedAt: Long = 0L,
) {
    val isEmpty: Boolean get() = songs.isEmpty()
}

/** One spelling per artist: the first of several, without case or spacing. */
internal fun artistKey(artist: String): String =
    artist.split(',', '&', ';').first()
        .replace(Regex("""\s+(feat|ft|featuring|x)\.?\s+.*$""", RegexOption.IGNORE_CASE), "")
        .removeSuffix(" - Topic")
        .trim().lowercase()

private val ACCENTS = Regex("""\p{Mn}+""")

/** "Beyoncé" as somebody types it. */
internal fun withoutAccents(text: String): String =
    java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD).replace(ACCENTS, "")

/** One spelling per request, so asking again in other capitals finds the same answer. */
internal fun askKey(request: String): String = request.trim().lowercase().replace(Regex("""\s+"""), " ")
