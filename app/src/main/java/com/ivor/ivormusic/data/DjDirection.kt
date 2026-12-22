package com.ivor.ivormusic.data

/*
 * Where the listener points the DJ, and how that reaches the prompt. Free of
 * Android, so the wording and the numbers can be tested on their own.
 */

/** A nudge given to the DJ while it plays. */
enum class DjSteer { MORE_LIKE_THIS, SURPRISE, SLOWER, FASTER }

/**
 * How much of a set comes from what the listener already plays. [familiar]
 * is the share of tracks picked from their own lists; the rest are songs
 * they have not heard. The [id]s are stored and frozen.
 */
enum class DjBalance(val id: String, val familiar: Double) {
    FAMILIAR("familiar", 0.85),
    BALANCED("balanced", 0.6),
    NEW("new", 0.3);

    companion object {
        fun fromId(id: String?): DjBalance = entries.firstOrNull { it.id == id } ?: BALANCED
    }
}

/** How often the DJ speaks. The [id]s are stored and frozen. */
enum class DjTalk(val id: String) {
    NEVER("never"),
    LESS("less"),
    NORMAL("normal"),
    MORE("more");

    companion object {
        fun fromId(id: String?): DjTalk = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

/** The longest a typed request may be; anything longer is cut there. */
internal const val DJ_REQUEST_MAX_CHARS = 300

/** How many of [trackCount] tracks come from the listener's own lists. */
internal fun djFamiliarCount(trackCount: Int, balance: DjBalance): Int =
    (trackCount * balance.familiar).toInt().coerceIn(0, trackCount)

/**
 * What a [steer] asks for, said about the song that was playing when it was
 * given; [title] and [artist] are null when nothing was.
 */
internal fun djSteerDirection(steer: DjSteer, title: String?, artist: String?): String {
    val song = title?.takeIf { it.isNotBlank() }?.let { t ->
        "\"$t\"" + artist?.takeIf { it.isNotBlank() }?.let { " by $it" }.orEmpty()
    }
    val from = song ?: "what they have been playing lately"
    return when (steer) {
        DjSteer.MORE_LIKE_THIS ->
            "Stay close to $from: the same mood, tempo and sound for the whole set, from this artist's neighbours."
        DjSteer.SURPRISE ->
            "Take a real turn away from $from: a different genre, era or mood they would still love. Do not ease into it."
        DjSteer.SLOWER ->
            "Bring it down from $from: slower, calmer and softer songs, staying there for the whole set."
        DjSteer.FASTER ->
            "Pick it up from $from: faster, louder songs with more energy, staying there for the whole set."
    }
}

/** A typed request cleaned up for the prompt, or null when there is nothing in it. */
internal fun cleanDjRequest(request: String): String? =
    request.replace(Regex("\\s+"), " ").replace('"', '\'').trim().take(DJ_REQUEST_MAX_CHARS).takeIf { it.isNotEmpty() }

/** The part of the prompt that says where this set goes; empty for the day's ordinary set. */
internal fun djDirectionBlock(direction: String?, request: String?): String = buildString {
    if (!request.isNullOrBlank()) {
        append("THE LISTENER ASKED FOR: \"$request\". Every track must fit that request, and it outranks ")
        append("the discovery angle and everything they usually play. Take tracks from the lists only ")
        append("where they fit it; where they do not, use more discoveries instead. Name the set after it. ")
    }
    if (!direction.isNullOrBlank()) {
        append("THE LISTENER JUST STEERED THE SET: $direction This outranks the discovery angle. ")
    }
}

/** The rule for spoken lines at each [talk] level. */
internal fun djTalkRule(talk: DjTalk): String = when (talk) {
    DjTalk.NEVER -> "NO track gets a line: leave \"line\" out everywhere. "
    DjTalk.LESS -> "NO MORE than 1 in 8 tracks may have a line. When in doubt, leave it off. "
    DjTalk.NORMAL -> "NO MORE than 1 in 4 tracks may have a line. When in doubt, leave it off. "
    DjTalk.MORE -> "About 1 in 3 tracks should have a line, never two tracks in a row. "
}

/** A set the DJ made, kept so it can be played again. */
@kotlinx.serialization.Serializable
data class DjPastSet(
    val title: String,
    val madeAt: Long,
    val tracks: List<AiDjTrack>,
) {
    val mix: AiDjMix get() = AiDjMix(title, tracks)
}

/** The most past sets kept; the oldest go first past this. */
internal const val DJ_PAST_SETS_MAX = 10

/** [sets] with [set] at the front, newest first, the same set never twice. */
internal fun withPastSet(sets: List<DjPastSet>, set: DjPastSet): List<DjPastSet> {
    if (set.tracks.isEmpty()) return sets
    fun same(other: DjPastSet) = other.title == set.title &&
        other.tracks.map { it.song.id } == set.tracks.map { it.song.id }
    return (listOf(set) + sets.filterNot(::same)).take(DJ_PAST_SETS_MAX)
}
