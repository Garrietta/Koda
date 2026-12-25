package com.ivor.ivormusic.data

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** What a stretch of sound is made of. Free of Android, so the arithmetic can be tested on its own. */
internal object Spectrum {

    private const val ATTACK_FFT = 1024

    /**
     * How much is struck at each moment of [samples], one value every [hopMs]:
     * how far the spectrum has risen since the last. A drum changes it even
     * when the total loudness barely moves, and a held chord does not.
     */
    fun attacks(samples: FloatArray, sampleRate: Int, outputSize: Int, hopMs: Int): FloatArray {
        if (sampleRate <= 0 || samples.size < ATTACK_FFT) return FloatArray(outputSize)
        val hop = (sampleRate * hopMs / 1000).coerceAtLeast(1)
        val real = DoubleArray(ATTACK_FFT)
        val imag = DoubleArray(ATTACK_FFT)
        val previous = DoubleArray(ATTACK_FFT / 2)
        val window = DoubleArray(ATTACK_FFT) { 0.5 - 0.5 * cos(2.0 * PI * it / (ATTACK_FFT - 1)) }
        val result = FloatArray(outputSize)
        val firstBin = (60.0 * ATTACK_FFT / sampleRate).roundToInt().coerceAtLeast(1)
        val lastBin = (8_000.0 * ATTACK_FFT / sampleRate).roundToInt().coerceAtMost(ATTACK_FFT / 2 - 1)
        var offset = 0
        var frame = 0
        while (offset + ATTACK_FFT <= samples.size && frame < outputSize) {
            for (i in 0 until ATTACK_FFT) {
                real[i] = samples[offset + i] * window[i]
                imag[i] = 0.0
            }
            fft(real, imag)
            var change = 0.0
            for (bin in firstBin..lastBin) {
                val magnitude = ln(1.0 + sqrt(real[bin] * real[bin] + imag[bin] * imag[bin]))
                change += (magnitude - previous[bin]).coerceAtLeast(0.0)
                previous[bin] = magnitude
            }
            // The first spectrum has no predecessor and is not an onset.
            if (frame > 0) result[frame] = (change / (lastBin - firstBin + 1)).toFloat()
            offset += hop
            frame++
        }
        return result
    }

    /** In place, for a power of two. */
    fun fft(real: DoubleArray, imag: DoubleArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len
            val wLenR = cos(angle)
            val wLenI = sin(angle)
            var i = 0
            while (i < n) {
                var wr = 1.0; var wi = 0.0
                for (k in 0 until len / 2) {
                    val even = i + k; val odd = even + len / 2
                    val vr = real[odd] * wr - imag[odd] * wi
                    val vi = real[odd] * wi + imag[odd] * wr
                    val ur = real[even]; val ui = imag[even]
                    real[even] = ur + vr; imag[even] = ui + vi
                    real[odd] = ur - vr; imag[odd] = ui - vi
                    val nextWr = wr * wLenR - wi * wLenI
                    wi = wr * wLenI + wi * wLenR; wr = nextWr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
