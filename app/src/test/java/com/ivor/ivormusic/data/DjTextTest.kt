package com.ivor.ivormusic.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DjTextTest {

    @Test
    fun notesRoundTripAndDropBlanks() {
        val notes = listOf("Don't open with a greeting", "Fewer lines about the weather")
        assertEquals(notes, decodeDjNotes(encodeDjNotes(notes)))
        assertEquals(listOf("a"), decodeDjNotes("""["a", "  ", ""]"""))
        assertTrue(decodeDjNotes(null).isEmpty())
        assertTrue(decodeDjNotes("not json").isEmpty())
    }

    @Test
    fun aNoteIsCleanedAndNotRepeated() {
        val one = withDjNote(emptyList(), "  hey   don't start\nwith the prompt  ")
        assertEquals(listOf("hey don't start with the prompt"), one)
        assertEquals(one, withDjNote(one, "HEY DON'T START WITH THE PROMPT"))
        assertEquals(one, withDjNote(one, "   "))
        assertEquals(DJ_NOTE_MAX_CHARS, withDjNote(emptyList(), "x".repeat(900)).single().length)
    }

    @Test
    fun theOldestNotesGoPastTheLimit() {
        var notes = emptyList<String>()
        for (i in 1..(DJ_NOTES_MAX + 5)) notes = withDjNote(notes, "note $i")
        assertEquals(DJ_NOTES_MAX, notes.size)
        assertEquals("note 6", notes.first())
    }

    @Test
    fun theNotesBlockListsEveryNoteAndIsEmptyWithout() {
        assertEquals("", djNotesBlock(emptyList()))
        val block = djNotesBlock(listOf("one", "two"))
        assertTrue(block.contains("- one"))
        assertTrue(block.contains("- two"))
        assertTrue(block.contains("note wins"))
    }

    @Test
    fun stageDirectionsAtTheStartOfALineGo() {
        assertEquals("Here's one for the night owls.", stripStageDirection("Use a friendly DJ voice: Here's one for the night owls."))
        assertEquals("Here's one.", stripStageDirection("In a warm, upbeat radio voice: Here's one."))
        assertEquals("Here's one.", stripStageDirection("Say in a warm, engaging radio DJ voice: Here's one."))
        assertEquals("Here's one.", stripStageDirection("(warmly) Here's one."))
        assertEquals("Here's one.", stripStageDirection("[upbeat] Say: Here's one."))
        assertEquals("Here's one.", stripStageDirection("Say this: Here's one."))
    }

    @Test
    fun ordinaryLinesAreLeftAlone() {
        val lines = listOf(
            "Use your imagination: this one is pure summer.",
            "In a different era, this would have been a hit: here it is.",
            "Say hello to the newest name in Detroit soul.",
            "Coming up, the voice of a generation.",
        )
        for (line in lines) assertEquals(line, stripStageDirection(line))
    }

    @Test
    fun newerVoicesGetTheLineAloneAndOlderOnesAMarkedTranscript() {
        assertEquals("Hello there.", djSpeechPrompt("gemini-3.8-flash-tts", "Hello there."))
        assertEquals("Hello there.", djSpeechPrompt("gemini-3.8-flash-lite-tts", "Hello there."))
        assertEquals("Hello there.", djSpeechPrompt("gemini-4.0-flash-tts", "Hello there."))
        val older = djSpeechPrompt("gemini-2.5-flash-preview-tts", "Hello there.")
        assertTrue(older.endsWith("TRANSCRIPT:\nHello there."))
        assertTrue(older.contains("do NOT speak them"))
        assertFalse(takesVerbatimTranscript("gemini-3.1-flash-tts-preview"))
        assertTrue(takesVerbatimTranscript("gemini-3.8-flash-tts"))
    }
}
