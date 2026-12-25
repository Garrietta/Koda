package com.ivor.ivormusic.data

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class AudioRhythmTest {
    private fun analyse(envelope: FloatArray) = AudioProfiler.analyseRhythm(
        AudioProfiler.DecodedAudio(envelope, FloatArray(0), 44_100, 0L, complete = true)
    )

    @Test fun `regular 120 bpm pulses have tempo evidence without inventing a downbeat`() {
        val rhythm = analyse(FloatArray(750) { if (it % 25 == 0) 1f else 0f })
        assertEquals(120f, rhythm.bpm!!, 1f)
        assertTrue(rhythm.confidence > 0.35f)
        assertTrue(rhythm.barConfidence < 0.28f)
    }

    @Test fun `accented bars have separate downbeat evidence`() {
        val rhythm = analyse(FloatArray(750) {
            when { it % 100 == 0 -> 1f; it % 25 == 0 -> 0.5f; else -> 0f }
        })
        assertEquals(120f, rhythm.bpm!!, 1f)
        assertTrue(rhythm.barConfidence > 0.28f)
    }

    @Test fun `silence and constant energy do not produce a beat grid`() {
        assertNull(analyse(FloatArray(750)).bpm)
        assertNull(analyse(FloatArray(750) { 0.5f }).bpm)
    }

    /** Eighteen seconds of a drum struck [bpm] times a minute over a held chord, at [level] of full scale. */
    private fun beat(bpm: Float, level: Float, drums: Float = 1f): AudioProfiler.DecodedAudio {
        val rate = 22_050
        val random = Random(5)
        val every = (rate * 60f / bpm).toInt()
        val samples = FloatArray(rate * 18) { at ->
            val since = (at % every).toFloat() / rate
            val strike = if (since < 0.08f) (random.nextFloat() * 2f - 1f) * kotlin.math.exp(-since * 45f) * drums else 0f
            val chord = 0.25f * kotlin.math.sin(2.0 * Math.PI * 220.0 * at / rate).toFloat()
            (strike + chord) * level
        }
        val window = rate / 50
        val envelope = FloatArray(samples.size / window) { w ->
            var sum = 0.0
            for (i in 0 until window) sum += samples[w * window + i].toDouble().let { it * it }
            kotlin.math.sqrt(sum / window).toFloat()
        }
        return AudioProfiler.DecodedAudio(envelope, samples, rate, 0L, complete = true)
    }

    @Test fun `a song's tempo is heard in its middle`() {
        for (bpm in listOf(76f, 92f, 118f, 128f)) {
            val pace = AudioProfiler.paceOf(beat(bpm, 0.8f))
            assertEquals("$bpm", bpm, pace.bpm!!, bpm * 0.03f)
            assertTrue(pace.sure > 0.3f)
        }
        // Two beats of a fast song fit the clock better than one, so it can
        // come back at half: what it was told, or how hard it is driven, says which.
        val fast = AudioProfiler.paceOf(beat(172f, 0.9f))
        assertTrue("${fast.bpm}", listOf(86f, 172f).any { kotlin.math.abs(fast.bpm!! - it) < 4f })
        assertEquals(172f, com.ivor.ivormusic.data.crate.paceOf(fast, 170f, null)!!.bpm!!, 5f)
        assertEquals(172f, com.ivor.ivormusic.data.crate.paceOf(fast.copy(energy = 0.9f), null, null)!!.bpm!!, 5f)
    }

    @Test fun `loud and busy is more energy than quiet and still`() {
        val full = AudioProfiler.paceOf(beat(128f, 0.9f)).energy!!
        val soft = AudioProfiler.paceOf(beat(128f, 0.12f)).energy!!
        val held = AudioProfiler.paceOf(beat(128f, 0.9f, drums = 0f))
        assertTrue("$full, $soft", full > soft + 0.15f)
        assertTrue("$full, ${held.energy}", full > held.energy!! + 0.1f)
        assertNull("a held chord has no beat", held.bpm)
    }

    @Test fun `irregular noise is not confident enough for tempo correction`() {
        val random = Random(73)
        val rhythm = analyse(FloatArray(750) { random.nextFloat() })
        assertTrue(rhythm.confidence < 0.35f)
    }
}
