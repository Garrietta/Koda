package com.ivor.ivormusic.data.crate

import com.ivor.ivormusic.data.Spectrum
import kotlin.math.exp
import kotlin.math.ln

/**
 * The tempo of a stretch of music, as somebody would tap it.
 *
 * A beat shows as the music repeating itself after one beat, two, three and
 * four, and it is all of these together that are looked for. A rhythm repeats
 * at other distances too: from the kick on one beat to the hi-hat after the
 * next is a beat and a half, and asking only which one distance repeats best
 * heard house at 124 as 83.
 *
 * Whether to count in halves or doubles comes second, and is a judgement: the
 * middle of the road wins here, and [feltBpm] overrules it for a song far
 * calmer or livelier than that.
 *
 * The numbers were settled over eleven kinds of rhythm at a dozen tempi each,
 * and over recordings, noise and speech: the beat was found in 98 of a
 * hundred, and what has none stays under [LEAST_SURE].
 */
internal object TempoFinder {

    /** A tempo, and how plainly the music repeats at it: about 0.05 for speech, 0.3 for a loose band, 0.8 for a drum machine. */
    class Heard(val bpm: Float, val sure: Float)

    private const val STEP_MS = 10
    private const val SLOWEST = 52f
    private const val FASTEST = 190f
    private const val LEAST_SURE = 0.12f

    /** How much the music being the same after one, two, three and four beats says. */
    private val BEATS = floatArrayOf(1f, 1f, 0.5f, 0.8f)

    /** An attack counts for what it rises above the third of a second around it. */
    private const val AROUND_STEPS = 15

    fun hear(samples: FloatArray, sampleRate: Int): Heard? {
        if (sampleRate <= 0) return null
        return hear(Spectrum.attacks(samples, sampleRate, samples.size / (sampleRate * STEP_MS / 1000).coerceAtLeast(1), STEP_MS))
    }

    private fun hear(attacks: FloatArray): Heard? {
        // Eight seconds, or there are not enough beats to go by.
        if (attacks.size < 800) return null
        val same = repeats(raised(attacks)) ?: return null

        val steps = (ln(FASTEST / SLOWEST) / GRID).toInt() + 1
        val tempi = FloatArray(steps) { SLOWEST * exp(it * GRID) }
        val scores = FloatArray(steps) { score(tempi[it], same) }
        fun scoreAt(bpm: Float): Float {
            val at = (ln(bpm / SLOWEST) / GRID).coerceIn(0f, (steps - 1).toFloat())
            val low = at.toInt().coerceAtMost(steps - 2)
            return scores[low] + (scores[low + 1] - scores[low]) * (at - low)
        }
        // First the beat, wherever it is counted from; then half, whole or double.
        val beat = tempi[(0 until steps).maxBy { scores[it] * likely(tempi[it], 110f, 1.4f) }]
        val bpm = listOf(beat / 2f, beat, beat * 2f).filter { it in SLOWEST..FASTEST }
            .maxBy { scoreAt(it) * likely(it, 112f, 0.65f) }
        val sure = scoreAt(bpm)
        return if (sure < LEAST_SURE) null else Heard(bpm, sure.coerceAtMost(1f))
    }

    /** [attacks] above their surroundings, a little blurred: no two bars are played to the hundredth of a second. */
    private fun raised(attacks: FloatArray): FloatArray {
        val n = attacks.size
        val sums = DoubleArray(n + 1)
        for (i in 0 until n) sums[i + 1] = sums[i] + attacks[i]
        val above = FloatArray(n) { i ->
            val from = (i - AROUND_STEPS).coerceAtLeast(0)
            val to = (i + AROUND_STEPS + 1).coerceAtMost(n)
            (attacks[i] - (sums[to] - sums[from]) / (to - from)).coerceAtLeast(0.0).toFloat()
        }
        val blurred = FloatArray(n) { i ->
            0.25f * above[(i - 1).coerceAtLeast(0)] + 0.5f * above[i] + 0.25f * above[(i + 1).coerceAtMost(n - 1)]
        }
        val mean = blurred.average().toFloat()
        for (i in 0 until n) blurred[i] -= mean
        return blurred
    }

    /** How alike the music is to itself so many steps later, 1 being the same; null for silence. */
    private fun repeats(raised: FloatArray): FloatArray? {
        val n = raised.size
        val whole = raised.sumOf { (it * it).toDouble() } / n
        if (whole <= 0.0) return null
        val furthest = minOf((BEATS.size * 60_000f / SLOWEST / STEP_MS).toInt() + 2, (n * 0.6f).toInt())
        return FloatArray(furthest) { lag ->
            var sum = 0.0
            for (i in 0 until n - lag) sum += raised[i] * raised[i + lag]
            (sum / (n - lag) / whole).toFloat()
        }
    }

    private fun score(bpm: Float, same: FloatArray): Float {
        val beat = 60_000f / bpm / STEP_MS
        var sum = 0f
        var weight = 0f
        BEATS.forEachIndexed { index, worth ->
            val at = beat * (index + 1)
            val low = at.toInt()
            if (low + 1 < same.size) {
                sum += worth * (same[low] + (same[low + 1] - same[low]) * (at - low))
                weight += worth
            }
        }
        return if (weight == 0f) 0f else (sum / weight).coerceAtLeast(0f)
    }

    /** A bell over tempo by ear, [wide] octaves across, about [middle]. */
    private fun likely(bpm: Float, middle: Float, wide: Float): Float {
        val away = ln(bpm / middle) / ln(2f) / wide
        return exp(-0.5f * away * away)
    }

    /** Between two tempi tried: less than half a percent. */
    private const val GRID = 0.004f
}
