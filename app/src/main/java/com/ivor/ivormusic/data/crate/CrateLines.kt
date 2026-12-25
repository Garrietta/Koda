package com.ivor.ivormusic.data.crate

import com.ivor.ivormusic.data.AiDjTrack
import com.ivor.ivormusic.data.DjSteer
import com.ivor.ivormusic.data.DjTalk
import kotlin.random.Random

/*
 * What the DJ calls a set and says between its songs when nothing was written
 * for it. The DJ speaks English whatever the phone's language is, as its voice
 * does, so these are lines rather than string resources, like the ones the AI
 * writes. Every one of them says only what is known to be true of the song.
 */
internal object CrateLines {

    /** Names and openings for sets put together on the phone. A mood word in the name gives the DJ's page its color. */
    private val PLANS: List<SetPlan> = listOf(
        SetPlan("Soft Morning", "Good morning. Nothing loud yet, just a few easy ones to start.", 0.12f, 0.42f, 0.35f, part = DayPart.MORNING),
        SetPlan("Sunrise and Coffee", "Morning. Let's ease into it.", 0.18f, 0.5f, 0.45f, part = DayPart.MORNING),
        SetPlan("Bright Start", "Good morning. Let's get this day moving.", 0.45f, 0.82f, 0.65f, part = DayPart.MORNING),
        SetPlan("Fresh Air", "Here's something for the middle of the day.", 0.4f, 0.68f, 0.5f, part = DayPart.DAY),
        SetPlan("Golden Afternoon", "Afternoon. I've got a good run of songs for you.", 0.45f, 0.72f, 0.55f, part = DayPart.DAY),
        SetPlan("Open Road", "Windows down for this one. Let's go.", 0.5f, 0.88f, 0.7f, part = DayPart.DAY),
        SetPlan("Sunset Drive", "The day's winding down. Here's how it sounds.", 0.5f, 0.66f, 0.35f, part = DayPart.EVENING),
        SetPlan("Amber Evening", "Good evening. Stay a while.", 0.35f, 0.58f, 0.3f, part = DayPart.EVENING),
        SetPlan("Neon Evening", "Evening. Let's turn it up a little.", 0.55f, 0.92f, 0.75f, part = DayPart.EVENING),
        SetPlan("Midnight Low", "It's late. I'll keep it down.", 0.3f, 0.34f, 0.08f, part = DayPart.NIGHT),
        SetPlan("Moonlight Radio", "Still up? Same here.", 0.25f, 0.46f, 0.18f, part = DayPart.NIGHT),
        SetPlan("Electric Midnight", "It's late, and we're not done yet.", 0.55f, 0.88f, 0.6f, part = DayPart.NIGHT),
    )

    private val SLOWER = listOf(
        "Alright, bringing it down a little.",
        "Let's slow this down.",
        "Easing off for a while.",
        "Taking the pace down from here.",
    )
    private val FASTER = listOf(
        "Alright, picking it up.",
        "Let's get moving.",
        "Turning it up from here.",
        "More energy, coming up.",
    )
    private val NEW = listOf(
        "Here's something you haven't played before.",
        "Let's go somewhere new.",
        "None of these are in your history. See what you think.",
        "New to you, starting now.",
    )
    private val MORE = listOf(
        "You like this one. Let's stay close to it.",
        "Staying right around here for a while.",
        "More where that came from.",
    )

    fun of(steer: DjSteer): List<String> = when (steer) {
        DjSteer.SLOWER -> SLOWER
        DjSteer.FASTER -> FASTER
        DjSteer.SURPRISE -> NEW
        DjSteer.MORE_LIKE_THIS -> MORE
    }

    /** A line for turning the music, the AI's own where it wrote some. */
    fun turn(steer: DjSteer, written: Map<String, List<String>>, random: Random = Random.Default): String =
        (written[steer.name].orEmpty().ifEmpty { of(steer) }).random(random)

    /** What a set that came from [steer] is called among the past ones. */
    fun title(steer: DjSteer, from: String?): String = when (steer) {
        DjSteer.SLOWER -> "Slowing Down"
        DjSteer.FASTER -> "Picking Up Energy"
        DjSteer.SURPRISE -> "New to You"
        DjSteer.MORE_LIKE_THIS -> from?.takeIf { it.isNotBlank() }?.let { "More Like $it" } ?: "More Like This"
    }

    /**
     * The next set to make: one of [written] for this part of the day that has
     * not been used, or one of the plans above, the longest unused first.
     */
    fun plan(written: List<SetPlan>, part: DayPart, lastTitles: List<String>, random: Random = Random.Default): SetPlan {
        written.filter { it.usedAt == 0L && (it.part == null || it.part == part) && it.title !in lastTitles }
            .firstOrNull()?.let { return it }
        val mine = PLANS.filter { it.part == part }
        return mine.filter { it.title !in lastTitles }.ifEmpty { mine }.random(random)
    }

    /**
     * Puts the DJ's lines to [songs]. [opening] goes before the first. After
     * that a song the AI wrote a line for has it, and otherwise a line marks
     * something worth saying: a song they have never played, a change of pace,
     * the way back to one they know. Never two songs running, and as often as
     * [talk] allows.
     */
    fun speak(
        songs: List<CrateReading.Read>,
        opening: String?,
        talk: DjTalk,
        seedArtist: (CrateSong) -> String?,
        random: Random = Random.Default,
    ): List<AiDjTrack> {
        if (talk == DjTalk.NEVER) return songs.map { AiDjTrack(it.entry.song, null) }
        val every = when (talk) {
            DjTalk.NEVER -> Int.MAX_VALUE
            DjTalk.LESS -> 8
            DjTalk.NORMAL -> 5
            DjTalk.MORE -> 3
        }
        var last = if (opening != null) 0 else -every
        val used = HashSet<String>()
        return songs.mapIndexed { index, read ->
            if (index == 0) return@mapIndexed AiDjTrack(read.entry.song, opening)
            val due = index - last
            val before = songs[index - 1]
            val written = read.entry.line?.takeIf { it.isNotBlank() }
            // A line somebody wrote is worth a shorter gap than one of these.
            val line = when {
                due < 2 -> null
                written != null && due >= (every + 1) / 2 -> written
                due < every -> null
                else -> remark(before, read, seedArtist(read.entry), used, random)
            }
            if (line != null) last = index
            AiDjTrack(read.entry.song, line)
        }
    }

    private fun remark(
        before: CrateReading.Read,
        read: CrateReading.Read,
        seed: String?,
        used: MutableSet<String>,
        random: Random,
    ): String? {
        val artist = spoken(read.entry.song.artist)
        val title = spokenTitle(read.entry.song.title)
        if (artist.isEmpty() || title.isEmpty()) return null
        val step = read.place?.let { now -> before.place?.let { now - it } } ?: 0f
        val lines = when {
            read.entry.isNew && seed != null && !seed.equals(artist, ignoreCase = true) -> listOf(
                "You haven't played this one. If you like ${spoken(seed)}, give it a minute. $artist, with $title.",
                "Something new, not far from ${spoken(seed)}. This is $artist.",
                "New one for you. $artist, $title.",
            )
            read.entry.isNew -> listOf(
                "You haven't played this one yet. $artist, $title.",
                "New to you. This is $artist.",
                "Here's $artist, with one that isn't in your history.",
            )
            step > 0.22f -> listOf("Let's lift it a little. $artist, $title.", "Picking up now, with $artist.")
            step < -0.22f -> listOf("Bringing it down with $artist.", "A softer one next. $title, by $artist.")
            !before.entry.isNew -> return null
            read.entry.liked || read.entry.love > 0.4f -> listOf(
                "Back to one you know. $artist.",
                "And here's an old friend. $title, by $artist.",
                "You know this one. $artist.",
            )
            else -> return null
        }
        return lines.filter { it.take(12) !in used }.ifEmpty { lines }.random(random).also { used += it.take(12) }
    }

    /** An artist's name as it is said: the first one, without what a label adds to it. */
    private fun spoken(artist: String): String =
        artist.split(',', ';').first().removeSuffix(" - Topic").trim()

    /** A title without the parts nobody says: versions, features, years. */
    private fun spokenTitle(title: String): String =
        title.replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), "").replace(Regex("""\s+-\s+.*$"""), "").trim().ifEmpty { title.trim() }
}
