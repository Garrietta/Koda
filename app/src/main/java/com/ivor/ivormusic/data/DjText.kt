package com.ivor.ivormusic.data

import org.json.JSONArray

/*
 * The DJ's words, kept free of Android so they can be tested on their own:
 * the listener's standing notes and how they reach the prompt, the clean-up
 * of a spoken line before it is voiced, and the text sent to the voice.
 */

/** The most notes kept; the oldest go first past this. */
internal const val DJ_NOTES_MAX = 30

/** The longest a note may be; anything longer is cut there. */
internal const val DJ_NOTE_MAX_CHARS = 400

/** Notes as stored: a JSON array of strings, blanks dropped. */
internal fun decodeDjNotes(stored: String?): List<String> {
    if (stored.isNullOrBlank()) return emptyList()
    return runCatching {
        val array = JSONArray(stored)
        (0 until array.length()).mapNotNull { i -> array.optString(i).trim().takeIf { it.isNotEmpty() } }
    }.getOrDefault(emptyList())
}

internal fun encodeDjNotes(notes: List<String>): String = JSONArray(notes).toString()

/** [notes] with [note] added at the end, cleaned up, without repeating one already there. */
internal fun withDjNote(notes: List<String>, note: String): List<String> {
    val clean = note.trim().replace(Regex("\\s+"), " ").take(DJ_NOTE_MAX_CHARS)
    if (clean.isEmpty() || notes.any { it.equals(clean, ignoreCase = true) }) return notes
    return (notes + clean).takeLast(DJ_NOTES_MAX)
}

/**
 * The listener's notes as a block of the generation prompt, or empty when
 * there are none. They come last and are marked as overriding the rest, so
 * a note like "don't open a section with a greeting" wins over a persona
 * that loves greetings.
 */
internal fun djNotesBlock(notes: List<String>): String {
    if (notes.isEmpty()) return ""
    return buildString {
        appendLine("NOTES FROM THE LISTENER - feedback on earlier sets. Follow every one of them; ")
        appendLine("where a note conflicts with anything else in these instructions, the note wins:")
        notes.forEach { appendLine("- $it") }
    }
}

/**
 * Stage directions a model sometimes puts at the start of a spoken line -
 * "(warmly)", "[upbeat]", "In a friendly DJ voice:", "Say this warmly:" -
 * which a voice engine would read out word for word.
 */
private val LEADING_BRACKETED = Regex("^\\s*[(\\[][^)\\]]{0,80}[)\\]]\\s*")
private val LEADING_DIRECTION = Regex(
    "^\\s*(?:(?:please\\s+)?(?:say|speak|read|use|announce|deliver)\\b|in\\s+an?\\b|with\\s+an?\\b)" +
        "[^:\\n]{0,80}\\b(?:voice|tone|style|manner|delivery|energy)\\b[^:\\n]{0,40}:\\s*",
    RegexOption.IGNORE_CASE,
)
private val LEADING_SAY = Regex("^\\s*(?:say|speak|read)(?:\\s+\\w+){0,3}\\s*:\\s*", RegexOption.IGNORE_CASE)

/** [line] without any stage direction at its start; the line itself when it has none. */
internal fun stripStageDirection(line: String): String {
    var text = line
    repeat(3) {
        val next = text
            .replaceFirst(LEADING_BRACKETED, "")
            .replaceFirst(LEADING_DIRECTION, "")
            .replaceFirst(LEADING_SAY, "")
        if (next == text) return text.trim()
        text = next
    }
    return text.trim()
}

/**
 * The text sent to a voice model for [line]. Gemini 3.8's voices take the
 * text as a verbatim transcript, so anything else in it is spoken: they get
 * the line alone (the chosen voice carries the tone). Older voice models
 * need direction to sound like a DJ, given in the form that keeps them
 * from reading it out: the direction marked as not to be spoken, and the
 * line on its own under TRANSCRIPT.
 */
internal fun djSpeechPrompt(model: String, line: String): String {
    if (takesVerbatimTranscript(model)) return line
    return buildString {
        appendLine("Synthesize speech for the performance below. The notes are direction only: do NOT speak them.")
        appendLine("Speak ONLY the words under TRANSCRIPT.")
        appendLine()
        appendLine("DIRECTOR'S NOTES: A warm, engaging late-night radio DJ, introducing the next song between tracks.")
        appendLine()
        appendLine("TRANSCRIPT:")
        append(line)
    }
}

/** Voice models that read their whole text as the transcript: Gemini 3.8 and later. */
internal fun takesVerbatimTranscript(model: String): Boolean {
    val version = Regex("gemini-(\\d+)\\.(\\d+)").find(model) ?: return true
    val major = version.groupValues[1].toInt()
    val minor = version.groupValues[2].toInt()
    return major > 3 || (major == 3 && minor >= 8)
}
