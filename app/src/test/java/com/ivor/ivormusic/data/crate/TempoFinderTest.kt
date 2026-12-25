package com.ivor.ivormusic.data.crate

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bands of drums and strings played at a known tempo, a few milliseconds off the beat as people are. */
class TempoFinderTest {
    private val rate = 22_050

    private inner class Band(val bpm: Float, seed: Int = 7) {
        val random = Random(seed)
        val samples = FloatArray(rate * 18)
        val beat = 60f / bpm
        val beats = (18 / beat).toInt()

        fun play(at: Float, seconds: Float, sound: (Float) -> Float) {
            val from = ((at + (random.nextFloat() - 0.5f) * 0.010f) * rate).toInt()
            for (i in 0 until (seconds * rate).toInt()) {
                if (from + i in samples.indices) samples[from + i] += sound(i.toFloat() / rate)
            }
        }
        private fun noise() = random.nextFloat() * 2f - 1f
        private fun tone(hz: Float, t: Float) = sin(2.0 * PI * hz * t).toFloat()
        fun kick(at: Float, loud: Float = 1f) = play(at, 0.25f) { loud * tone(55f, it) * exp(-it * 14f) }
        fun snare(at: Float, loud: Float = 0.7f) = play(at, 0.2f) { loud * noise() * exp(-it * 22f) }
        fun hat(at: Float, loud: Float = 0.2f) = play(at, 0.06f) { loud * noise() * exp(-it * 90f) }
        fun string(at: Float, hz: Float, loud: Float = 0.2f) = play(at, 0.8f) { loud * (tone(hz, it) + 0.5f * tone(hz * 2, it) + 0.3f * tone(hz * 3, it)) * exp(-it * 4f) }

        fun heard(): TempoFinder.Heard? {
            val peak = samples.maxOf { abs(it) }
            return TempoFinder.hear(FloatArray(samples.size) { samples[it] / peak * 0.5f }, rate)
        }
    }

    /** Four on the floor with the hats off the beat, which used to be heard at two thirds of its tempo. */
    private fun house(bpm: Float) = Band(bpm).apply {
        for (n in 0 until beats) {
            kick(n * beat)
            hat((n + 0.5f) * beat, 0.4f)
            if (n % 2 == 1) snare(n * beat, 0.5f)
        }
    }

    private fun rock(bpm: Float) = Band(bpm).apply {
        for (n in 0 until beats) {
            if (n % 2 == 0) kick(n * beat) else snare(n * beat)
            hat(n * beat)
            hat((n + 0.5f) * beat, 0.15f)
        }
    }

    private fun strummed(bpm: Float) = Band(bpm).apply {
        for (bar in 0..beats / 4) for (at in floatArrayOf(0f, 1f, 1.5f, 2.5f, 3f, 3.5f)) {
            for (hz in floatArrayOf(110f, 165f, 220f, 277f)) string((bar * 4 + at) * beat, hz, if (at % 1f == 0f) 0.16f else 0.1f)
        }
    }

    private fun assertTempo(bpm: Float, band: Band) {
        val heard = band.heard()
        assertNotNull("$bpm was not heard at all", heard)
        assertEquals("$bpm", bpm, heard!!.bpm, bpm * 0.03f)
        assertTrue("$bpm, sure ${heard.sure}", heard.sure >= FAINT)
    }

    @Test fun `house is heard at its own tempo and not at two thirds of it`() {
        for (bpm in listOf(118f, 122f, 124f, 126f, 128f, 132f)) assertTempo(bpm, house(bpm))
    }

    @Test fun `a band and a guitar are heard at theirs`() {
        for (bpm in listOf(92f, 104f, 116f, 128f)) assertTempo(bpm, rock(bpm))
        for (bpm in listOf(84f, 96f, 108f, 120f)) assertTempo(bpm, strummed(bpm))
    }

    @Test fun `fast ones may be counted in halves, and never by anything else`() {
        for (bpm in listOf(144f, 160f, 174f)) {
            val heard = rock(bpm).heard()!!.bpm
            assertTrue("$bpm as $heard", abs(heard / bpm - 1f) < 0.03f || abs(heard * 2f / bpm - 1f) < 0.03f)
            // How hard it is driven settles that.
            assertEquals(bpm, paceOf(SongPace(heard, 0.6f, 0.95f), null, null)!!.bpm!!, bpm * 0.03f)
        }
    }

    @Test fun `what has no beat is not given one it can be held to`() {
        val random = Random(3)
        val hiss = TempoFinder.hear(FloatArray(rate * 18) { (random.nextFloat() - 0.5f) * 0.4f }, rate)
        assertTrue("${hiss?.bpm}, ${hiss?.sure}", hiss == null || hiss.sure < FAINT)
        val wandering = Band(100f).apply { repeat(45) { string(random.nextFloat() * 17f, 220f + 30f * random.nextInt(8)) } }.heard()
        assertTrue("${wandering?.bpm}, ${wandering?.sure}", wandering == null || wandering.sure < FAINT)
        // And a faint one is not stated as a fact.
        assertTrue(paceOf(SongPace(124f, 0.15f, 0.5f), null, null)!!.sure < SURE_TEMPO)
    }
}
