package com.ivor.ivormusic.data.crate

/**
 * What a typed request asks for, read without an AI: a pace, an era, names and
 * plain words. It is enough to answer "slow 90s soul" or "something new to run
 * to" at once from songs already known; what it cannot place is looked up.
 */
data class AskReading(
    /** Where on the listener's own scale the songs should sit, 0 the calmest; null when it does not say. */
    val place: Float?,
    /** How far from there still counts: "to run to" means it more than "summer" does. */
    val within: Float,
    val years: IntRange?,
    val newOnly: Boolean,
    val knownOnly: Boolean,
    /** The words left once those are taken out: artists, genres, moods. */
    val words: List<String>,
    val text: String,
)

private val CALM = setOf(
    "slow", "slower", "calm", "calming", "chill", "chilled", "mellow", "soft", "quiet", "gentle", "relax", "relaxing", "relaxed", "sleep",
    "sleepy", "ambient", "study", "studying", "focus", "unwind", "peaceful", "soothing", "lullaby", "ballads", "ballad", "acoustic",
)
private val LOW = setOf(
    "sad", "melancholy", "melancholic", "rainy", "rain", "moody", "lonely", "heartbreak", "blue", "nostalgic", "dreamy", "late", "midnight",
    "night", "evening", "cozy", "romantic", "love", "dinner", "jazz", "coffee",
)
private val LIVELY = setOf("happy", "sunny", "summer", "fun", "feel-good", "feelgood", "groovy", "funky", "driving", "drive", "road", "upbeat", "morning", "cooking", "cleaning")
private val FAST = setOf(
    "fast", "faster", "hype", "workout", "gym", "run", "running", "party", "dance", "dancing", "energetic", "energy", "pump", "pumped",
    "loud", "club", "rave", "banger", "bangers", "hard", "intense",
)
private val NEW = setOf("new", "undiscovered", "discover", "unheard", "unknown", "never")
private val MINE = setOf("favorite", "favorites", "favourite", "favourites", "familiar", "known", "my", "mine")
private val FILLER = setOf(
    "a", "an", "the", "some", "something", "anything", "to", "for", "of", "and", "or", "with", "like", "music", "songs", "song", "tracks", "track",
    "playlist", "play", "me", "please", "i", "want", "need", "vibes", "vibe", "mood", "in", "on", "at", "by", "from", "that", "is", "are", "it",
    "good", "best", "great", "really", "very", "more", "make", "give", "set", "heard", "have", "havent", "haven't", "while", "when", "day", "stuff", "real",
)
private val DECADE = Regex("""\b(?:(19|20)?(\d)0)'?s\b""")
private val YEAR = Regex("""\b(19[5-9]\d|20[0-3]\d)\b""")

internal fun readAsk(request: String): AskReading {
    val text = askKey(request)
    val decade = DECADE.find(text)?.let { match ->
        val tens = match.groupValues[2].toInt()
        val century = match.groupValues[1].ifEmpty { if (tens <= 3) "20" else "19" }
        (century.toInt() * 100 + tens * 10).let { it..it + 9 }
    }
    val years = decade ?: YEAR.find(text)?.value?.toInt()?.let { it..it }
    val all = text.replace(DECADE, " ").replace(YEAR, " ").split(Regex("""[^\p{L}\p{N}&'-]+""")).filter { it.isNotBlank() }
    fun has(words: Set<String>) = all.any { it in words }
    val place = when {
        has(CALM) -> 0.14f
        has(FAST) -> 0.88f
        has(LOW) -> 0.3f
        has(LIVELY) -> 0.68f
        else -> null
    }
    // Mood words stay among the words as well: a song may have been described by one.
    return AskReading(
        place = place,
        within = if (has(CALM) || has(FAST)) 0.2f else 0.28f,
        years = years,
        newOnly = has(NEW) && !has(MINE),
        knownOnly = has(MINE) && !has(NEW),
        words = all.filter { it !in FILLER && it !in NEW && it !in MINE && it.length > 1 },
        text = text,
    )
}

/** With this many songs that are all of what was asked for, those that are half of it are left out. */
private const val WHOLE_ENOUGH = 10

/**
 * The crate's answers to [ask], best first. A name or a kind of music it asks
 * for has to be there: "jazz" is not answered with whatever is merely calm.
 */
internal fun answersTo(reading: CrateReading, ask: AskReading): List<String> {
    val paceWords = CALM + LOW + LIVELY + FAST
    val names = ask.words.filter { it !in paceWords || it == "jazz" }.map(::withoutAccents)
    val phrase = names.joinToString(" ")
    val hits = if (names.isEmpty()) emptyMap() else reading.songs.associate { read ->
        val about = withoutAccents(listOfNotNull(read.genre, read.entry.mood, read.entry.song.artist).joinToString(" ").lowercase())
        read.id to if (about.contains(phrase)) 1.0 else names.count { about.contains(it) }.toDouble() / names.size
    }
    val least = if (hits.values.count { it >= 1.0 } >= WHOLE_ENOUGH) 1.0 else 0.5
    fun score(read: CrateReading.Read): Double {
        val entry = read.entry
        if (ask.newOnly && !entry.isNew) return 0.0
        if (ask.knownOnly && entry.isNew) return 0.0
        if (ask.years != null && (entry.year == null || entry.year !in ask.years)) return 0.0
        var score = 0.4
        if (names.isNotEmpty()) {
            val hit = hits.getValue(read.id)
            if (hit < least) return 0.0
            score += hit
        }
        if (ask.place != null) {
            val place = read.place ?: return 0.0
            val away = kotlin.math.abs(place - ask.place)
            if (away > ask.within) return 0.0
            score += 0.6 * (1.0 - away / ask.within)
        }
        return score * (0.4 + read.fit)
    }
    if (names.isEmpty() && ask.place == null && ask.years == null && !ask.newOnly && !ask.knownOnly) return emptyList()
    return reading.songs.map { it.id to score(it) }.filter { it.second > 0.0 }.sortedByDescending { it.second }.map { it.first }.take(80)
}
