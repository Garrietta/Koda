package com.ivor.ivormusic.data.crate

import com.ivor.ivormusic.data.AiDjTrack
import com.ivor.ivormusic.data.DjSteer
import com.ivor.ivormusic.data.DjTalk
import com.ivor.ivormusic.data.Song
import com.ivor.ivormusic.data.djNotesBlock
import com.ivor.ivormusic.data.djTalkRule
import com.ivor.ivormusic.data.stripSessionNumberFromLine
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/*
 * What the AI is asked for ahead of time, and how its answers are read: new
 * songs for the crate with how each one feels, a reading of the listener,
 * ideas for sets, and the DJ's lines. Words only; asking and storing are
 * somebody else's. Everything here is written down on the phone when it
 * arrives, so none of it has to be asked for again when a button is pressed.
 */

/** A song by name, as the AI gives it: still to be found on YouTube Music. */
internal data class NamedSong(val title: String, val artist: String, val told: Told)

internal data class Curation(
    val portrait: TastePortrait? = null,
    val songs: List<NamedSong> = emptyList(),
    val plans: List<SetPlan> = emptyList(),
    val turns: Map<String, List<String>> = emptyMap(),
) {
    val isEmpty: Boolean get() = songs.isEmpty() && plans.isEmpty() && turns.isEmpty()
}

internal object CrateCurator {

    private fun named(song: Song) = "\"${song.title}\" by ${song.artist}"

    /** The day's one large question. [brief] keeps the lists short, for Safe Token Mode. */
    fun curatePrompt(
        reading: CrateReading,
        persona: String,
        notes: List<String>,
        likes: List<String>,
        brief: Boolean,
    ): String {
        val count = if (brief) 24 else 48
        val known = reading.songs.filter { !it.entry.isNew }.sortedByDescending { it.entry.love }
        val lately = known.sortedByDescending { it.entry.lastPlayedAt }
        val left = reading.songs.filter { it.entry.skipped > it.entry.finished }
        val found = reading.songs.filter { it.entry.isNew }.sortedByDescending { it.entry.addedAt }
        fun list(songs: List<CrateReading.Read>, most: Int) = songs.take(if (brief) most / 2 else most).joinToString("; ") { named(it.entry.song) }
        return buildString {
            appendLine(persona)
            append(djNotesBlock(notes))
            appendLine()
            appendLine("You are choosing songs ahead of time for one listener. What you write is kept on their phone and used later, when nobody can ask you.")
            appendLine()
            val artists = reading.crate.artists.entries.sortedByDescending { it.value }.take(if (brief) 18 else 36)
            appendLine("ARTISTS THEY PLAY, out of 100: " + artists.joinToString(", ") { "${it.key} ${(it.value * 100).toInt()}" })
            appendLine("SONGS THEY LOVE: " + list(known, 50))
            appendLine("PLAYED LATELY: " + list(lately, 24))
            if (likes.isNotEmpty()) appendLine("THEY SAY THEY LIKE: " + likes.joinToString(", "))
            if (left.isNotEmpty()) appendLine("THEY LEFT EARLY: " + list(left, 20))
            reading.crate.portrait?.summary?.takeIf { it.isNotBlank() }?.let { appendLine("YOUR LAST READING OF THEM: $it") }
            if (found.isNotEmpty()) appendLine("ALREADY FOUND FOR THEM, not to be named again: " + list(found, 80))
            appendLine()
            appendLine("Do four things.")
            appendLine(
                "1. \"taste\": \"summary\", one plain sentence that would help a DJ; \"core\", 3 to 6 specific genres at the heart of what they play " +
                    "(\"neo soul\", not \"R&B\"); \"edges\", 3 to 6 sounds close by that they may not know; \"avoid\", what would lose them."
            )
            appendLine(
                "2. \"songs\": $count real, released songs they have most likely never heard and would love. Give exact titles and main artists. " +
                    "None from the lists above, no more than 2 by one artist. Two thirds from the core, the rest from the edges. A quarter slow and quiet, " +
                    "a quarter fast and loud, the rest between. For each: \"t\" title, \"a\" artist, \"bpm\" the tempo a listener would tap to, " +
                    "\"e\" energy from 0, barely there, to 10, flat out, \"m\" one mood word, \"g\" its specific genre, \"y\" year of release, " +
                    "\"f\" from 0 to 10 how sure you are they will like it, \"l\" one short spoken sentence to introduce it, naming nobody but its own artist."
            )
            appendLine(
                "3. \"sets\": 6 ideas for sets, at least one for each part of the day: \"title\", 2 to 4 evocative words; \"open\", one spoken sentence " +
                    "that opens it; \"part\", one of morning, day, evening, night; \"from\", \"peak\" and \"to\", its energy from 0 to 10 at the start, " +
                    "the height and the end; \"g\", up to 3 of the genres you used above; \"m\", up to 2 mood words."
            )
            appendLine(
                "4. \"turns\": what you say when the listener turns the music, 3 short spoken sentences for each of SLOWER, FASTER, " +
                    "SURPRISE (songs they have never played) and MORE_LIKE_THIS. They are said before any song at all, so they name no song and no artist."
            )
            appendLine()
            appendLine("Spoken sentences are read out word for word: write only what you say on air, never a direction, a session number or a song's number.")
            append(
                "Reply with ONLY this JSON and nothing else: {\"taste\":{\"summary\":\"\",\"core\":[],\"edges\":[],\"avoid\":[]}," +
                    "\"songs\":[{\"t\":\"\",\"a\":\"\",\"bpm\":92,\"e\":4,\"m\":\"warm\",\"g\":\"neo soul\",\"y\":1998,\"f\":8,\"l\":\"\"}]," +
                    "\"sets\":[{\"title\":\"\",\"open\":\"\",\"part\":\"evening\",\"from\":3,\"peak\":6,\"to\":2,\"g\":[],\"m\":[]}]," +
                    "\"turns\":{\"SLOWER\":[],\"FASTER\":[],\"SURPRISE\":[],\"MORE_LIKE_THIS\":[]}}"
            )
        }
    }

    fun readCuration(written: String): Curation {
        val root = objectIn(written)
        val songs = root?.optJSONArray("songs")?.objects()
            // Cut off part way, the songs before the cut are still whole.
            ?: objectsIn(written).filter { it.has("t") && it.has("a") }
        val taste = root?.optJSONObject("taste")
        return Curation(
            portrait = taste?.let {
                TastePortrait(it.optString("summary").trim(), it.words("core"), it.words("edges"), it.words("avoid"))
            }?.takeIf { it.summary.isNotBlank() || it.core.isNotEmpty() },
            songs = songs.mapNotNull { song ->
                val title = song.optString("t").trim()
                val artist = song.optString("a").trim()
                if (title.isEmpty() || artist.isEmpty()) null else NamedSong(title, artist, told(song))
            }.distinctBy { songKey(it.title, it.artist) },
            plans = root?.optJSONArray("sets")?.objects().orEmpty().mapNotNull(::plan),
            turns = root?.optJSONObject("turns")?.let { turns ->
                DjSteer.entries.associate { it.name to turns.words(it.name).mapNotNull(::spoken) }.filterValues { it.isNotEmpty() }
            }.orEmpty(),
        )
    }

    private fun told(song: JSONObject) = Told(
        bpm = song.optDouble("bpm").toFloat().takeIf { it in 40f..220f },
        energy = song.optDouble("e").toFloat().takeIf { it in 0f..10f }?.div(10f),
        mood = song.optString("m").trim().lowercase().takeIf { it.isNotEmpty() },
        genre = song.optString("g").trim().lowercase().takeIf { it.isNotEmpty() },
        year = song.optInt("y").takeIf { it in 1900..2100 },
        fit = song.optDouble("f").toFloat().takeIf { it in 0f..10f }?.div(10f),
        line = spoken(song.optString("l")),
    )

    private fun plan(set: JSONObject): SetPlan? {
        val title = com.ivor.ivormusic.data.stripSessionNumberFromTitle(set.optString("title")).takeIf { set.optString("title").isNotBlank() } ?: return null
        fun height(name: String, usual: Float) = set.optDouble(name).toFloat().takeIf { it in 0f..10f }?.div(10f) ?: usual
        return SetPlan(
            title = title,
            opening = spoken(set.optString("open")),
            from = height("from", 0.4f), peak = height("peak", 0.6f), to = height("to", 0.45f),
            genres = set.words("g").take(3), moods = set.words("m").take(2),
            part = DayPart.entries.firstOrNull { it.name.equals(set.optString("part").trim(), ignoreCase = true) },
        )
    }

    private fun spoken(line: String): String? = stripSessionNumberFromLine(line)?.takeIf { it.length in 3..240 }

    /** How each of [songs] sounds, for ones the phone has not listened to. */
    fun tagPrompt(songs: List<Song>): String = buildString {
        appendLine(
            "For each song give the tempo a listener would tap to in beats a minute, its energy from 0, barely there, to 10, flat out, one mood word, " +
                "its specific genre (\"neo soul\", not \"R&B\") and its year of release. If you do not know a song, judge by its artist."
        )
        songs.forEachIndexed { index, song -> appendLine("${index + 1}. ${song.title} - ${song.artist}") }
        append("Reply with ONLY a JSON array holding one row for each song: [[1, 92, 4, \"warm\", \"neo soul\", 1998], [2, 128, 8, \"bright\", \"house\", 2014]]")
    }

    /** The rows of [tagPrompt]'s answer, by the id of the song each is about. */
    fun readTags(written: String, songs: List<Song>): Map<String, Told> {
        // Row by row: one bad row, or an answer cut short, costs only itself.
        return ROW.findAll(written).mapNotNull { match ->
            val row = try {
                JSONArray(match.value)
            } catch (e: JSONException) {
                return@mapNotNull null
            }
            val song = songs.getOrNull(row.optInt(0) - 1) ?: return@mapNotNull null
            song.id to Told(
                bpm = row.optDouble(1).toFloat().takeIf { it in 40f..220f },
                energy = row.optDouble(2).toFloat().takeIf { it in 0f..10f }?.div(10f),
                mood = row.optString(3).trim().lowercase().takeIf { it.isNotEmpty() },
                genre = row.optString(4).trim().lowercase().takeIf { it.isNotEmpty() },
                year = row.optInt(5).takeIf { it in 1900..2100 },
            )
        }.toMap()
    }

    /** What to say between the songs of sets already put in order. */
    fun linesPrompt(sets: List<Pair<String, List<CrateReading.Read>>>, persona: String, notes: List<String>, talk: DjTalk): String = buildString {
        appendLine(persona)
        append(djNotesBlock(notes))
        appendLine()
        appendLine("Here ${if (sets.size == 1) "is a DJ set" else "are ${sets.size} DJ sets"}, already in order. Write what you say between the songs.")
        sets.forEachIndexed { index, (title, songs) ->
            appendLine()
            appendLine("SET ${index + 1}, \"$title\"")
            songs.forEachIndexed { at, read ->
                append("${at + 1}. ${read.entry.song.title} - ${read.entry.song.artist}")
                val about = listOfNotNull(
                    read.pace?.bpm?.let { "${it.toInt()} bpm" },
                    read.entry.genre,
                    "they have never played it".takeIf { read.entry.isNew },
                )
                appendLine(if (about.isEmpty()) "" else " (${about.joinToString(", ")})")
            }
        }
        appendLine()
        append("A line is spoken just BEFORE the song whose number it has. Always open each set with a line for its song 1. After that a line marks ")
        append("something worth saying: a song they have never played, a turn in mood or pace, the way back to a favorite. ")
        append(djTalkRule(talk))
        append("A line names no artist but its own song's and the song's before it. One vivid sentence each, only the words you say on air: ")
        append("no directions, no numbers of songs or sessions. ")
        append("Reply with ONLY this JSON: {\"sets\":[{\"lines\":{\"1\":\"\",\"9\":\"\"}}]}")
    }

    /** The lines of each set by song number, from 1; a set the answer does not reach has none. */
    fun readLines(written: String): List<Map<Int, String>> {
        val sets = objectIn(written)?.optJSONArray("sets")?.objects() ?: return emptyList()
        return sets.map { set ->
            val lines = set.optJSONObject("lines") ?: return@map emptyMap()
            lines.keys().asSequence().mapNotNull { key ->
                val at = key.trim().toIntOrNull() ?: return@mapNotNull null
                spoken(lines.optString(key))?.let { at to it }
            }.toMap()
        }
    }

    /** [songs] with [lines] put to them, at most as many as [talk] allows and never on two songs running. */
    fun speak(songs: List<CrateReading.Read>, lines: Map<Int, String>, opening: String?, talk: DjTalk): List<AiDjTrack> {
        if (talk == DjTalk.NEVER) return songs.map { AiDjTrack(it.entry.song, null) }
        var last = -2
        val most = when (talk) {
            DjTalk.LESS -> songs.size / 8
            DjTalk.MORE -> songs.size / 3
            else -> songs.size / 4
        }.coerceAtLeast(1)
        var spoken = 0
        return songs.mapIndexed { index, read ->
            val line = (lines[index + 1] ?: opening.takeIf { index == 0 })?.takeIf { index - last > 1 && spoken < most }
            if (line != null) {
                last = index
                spoken++
            }
            AiDjTrack(read.entry.song, line)
        }
    }

    // --- Reading what comes back ---

    private val ROW = Regex("""\[\s*\d+\s*,[^\[\]]*]""")

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

    private fun JSONObject.words(name: String): List<String> {
        val array = optJSONArray(name) ?: return emptyList()
        return (0 until array.length()).map { array.optString(it).trim() }.filter { it.isNotEmpty() }
    }

    /** The answer as one object, whatever was written around it; null when it is not whole. */
    private fun objectIn(text: String): JSONObject? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            JSONObject(text.substring(start, end + 1))
        } catch (e: JSONException) {
            null
        }
    }

    /** Every whole object with no other inside it, for an answer that was cut short. */
    private fun objectsIn(text: String): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        var start = -1
        var inString = false
        var escaped = false
        text.forEachIndexed { index, char ->
            when {
                escaped -> escaped = false
                inString -> if (char == '\\') escaped = true else if (char == '"') inString = false
                char == '"' -> inString = true
                char == '{' -> start = index
                char == '}' -> {
                    if (start >= 0) {
                        try {
                            out += JSONObject(text.substring(start, index + 1))
                        } catch (e: JSONException) {
                            // Not one of ours.
                        }
                    }
                    start = -1
                }
            }
        }
        return out
    }
}

/**
 * The search result that is the song asked for, or null when none is: a
 * search always answers with something, and something else under the DJ's
 * introduction for a song is worse than a song fewer.
 */
internal fun matchFor(title: String, artist: String, results: List<Song>): Song? {
    val wantedTitle = songKey(title, "").substringBefore('|')
    val wantedArtist = artistKey(artist)
    fun sameArtist(song: Song) = artistKey(song.artist).let { it == wantedArtist || it.contains(wantedArtist) || wantedArtist.contains(it) } &&
        song.artist.isNotBlank()
    fun sameTitle(song: Song) = songKey(song.title, "").substringBefore('|').let { found ->
        found.isNotEmpty() && wantedTitle.isNotEmpty() && (found == wantedTitle || found.startsWith(wantedTitle) || wantedTitle.startsWith(found))
    }
    val playable = results.filter { it.canBePicked() }
    return playable.firstOrNull { sameTitle(it) && sameArtist(it) }
        // A title found exactly under a credit written another way.
        ?: playable.take(2).firstOrNull { songKey(it.title, "").substringBefore('|') == wantedTitle && wantedTitle.length >= 6 }
}
