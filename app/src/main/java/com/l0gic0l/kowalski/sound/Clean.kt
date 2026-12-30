package com.l0gic0l.kowalski.sound

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Takes a steady noise out of a recording: a fan, a street, the hiss of the microphone. What the recording sounds like while
 * nobody speaks is learned from its quietest moments, and every pitch that is no louder than that is turned down.
 */
object Clean {
    private const val SIZE = 1024
    private const val HOP = SIZE / 4
    private const val HALF = SIZE / 2
    private val window = FloatArray(SIZE) { sqrt(0.5f - 0.5f * cos(2 * PI * it / SIZE).toFloat()) }

    /** [x] with the noise taken out as far as [much] says, from 0 for not at all to 100. */
    fun on(x: FloatArray, much: Int): FloatArray {
        if (much <= 0 || x.size < SIZE * 4) return x
        val strength = much.coerceAtMost(100) / 100f
        // One frame of silence on either side, so that the ends are covered as often as the middle.
        val frames = (x.size + SIZE) / HOP + 1
        val re = FloatArray(SIZE)
        val im = FloatArray(SIZE)
        fun load(k: Int) { val from = k * HOP - SIZE + HOP; for (i in 0 until SIZE) { re[i] = (if (from + i in x.indices) x[from + i] else 0f) * window[i]; im[i] = 0f } }
        val loud = FloatArray(frames) { k -> val from = k * HOP - SIZE + HOP; var s = 0f; if (from >= 0 && from + SIZE <= x.size) for (i in from until from + SIZE) s += x[i] * x[i]; sqrt(s / SIZE) }
        // Where nothing was recorded at all there is nothing to learn.
        val heard = loud.indices.filter { loud[it] > 1e-5f }.sortedBy { loud[it] }
        if (heard.size < 12) return x
        val quiet = heard.take((heard.size / 8).coerceIn(4, 60))
        val floor = quiet.map { loud[it] }.average().toFloat()
        val voice = heard.takeLast((heard.size / 8).coerceAtLeast(2)).map { loud[it] }.average().toFloat()
        // Someone who never pauses leaves no moment that is only noise. The less the quiet moments stand apart, the less is taken for noise.
        val sure = ((voice / floor.coerceAtLeast(1e-6f) - 1.5f) / 2.5f).coerceIn(0f, 1f)
        if (sure == 0f) return x
        val noise = FloatArray(HALF + 1)
        for (k in quiet) { load(k); turn(re, im, false); for (b in 0..HALF) noise[b] += re[b] * re[b] + im[b] * im[b] }
        for (b in 0..HALF) noise[b] = noise[b] / quiet.size * sure
        val over = 1.5f + 5f * strength
        val least = 10f.pow(-(4f + 36f * strength) / 20)
        val out = FloatArray(x.size)
        val gain = FloatArray(HALF + 1) { least }
        val now = FloatArray(HALF + 1)
        for (k in 0 until frames) {
            load(k); turn(re, im, false)
            for (b in 0..HALF) { val p = re[b] * re[b] + im[b] * im[b]; now[b] = sqrt((1 - over * noise[b] / (p + 1e-12f)).coerceAtLeast(0f)).coerceAtLeast(least) }
            for (b in 0..HALF) {
                // Single pitches that flicker would ring like bells, so each listens to those next to it, and closes slowly.
                val wide = (now[maxOf(b - 2, 0)] + now[maxOf(b - 1, 0)] + now[b] + now[minOf(b + 1, HALF)] + now[minOf(b + 2, HALF)]) / 5
                gain[b] = maxOf(wide, gain[b] * 0.88f)
                re[b] *= gain[b]; im[b] *= gain[b]
                if (b in 1 until HALF) { re[SIZE - b] = re[b]; im[SIZE - b] = -im[b] }
            }
            turn(re, im, true)
            val from = k * HOP - SIZE + HOP
            // Four frames lie over each other, and their windows squared add up to two.
            for (i in 0 until SIZE) if (from + i in out.indices) out[from + i] += re[i] * window[i] / 2
        }
        return out
    }

    /** The Fourier transform in place, or the way [back]. */
    internal fun turn(re: FloatArray, im: FloatArray, back: Boolean) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val a = re[i]; re[i] = re[j]; re[j] = a; val b = im[i]; im[i] = im[j]; im[j] = b }
        }
        var size = 2
        while (size <= n) {
            val step = 2 * PI / size * if (back) 1 else -1
            for (k in 0 until size / 2) {
                val c = cos(step * k).toFloat(); val s = sin(step * k).toFloat()
                var i = k
                while (i < n) {
                    val m = i + size / 2
                    val a = re[m] * c - im[m] * s; val b = re[m] * s + im[m] * c
                    re[m] = re[i] - a; im[m] = im[i] - b; re[i] += a; im[i] += b
                    i += size
                }
            }
            size *= 2
        }
        if (back) for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }
}
