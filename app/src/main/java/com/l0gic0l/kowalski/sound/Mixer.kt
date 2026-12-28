package com.l0gic0l.kowalski.sound

import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Line
import com.l0gic0l.kowalski.data.Original
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Puts dubs together. Knows nothing of Android, so that it can be tested on its own. */
object Mixer {
    /** Room around a line: a word may begin a little early and end a little late. */
    const val BEFORE = 150L
    const val AFTER = 450L

    /** When the microphone counts for [line], so that it does not run into the next of the [own] lines. */
    fun window(line: Line, own: List<Line>, length: Long): LongRange {
        val next = own.filter { it.from > line.from }.minOfOrNull { it.from } ?: length
        val last = own.filter { it.from < line.from }.maxOfOrNull { it.to } ?: 0
        return maxOf(0, minOf(line.from, maxOf(line.from - BEFORE, last)))..minOf(length, maxOf(line.to, minOf(line.to + AFTER, next)))
    }

    /** What one player hands in: the [take] with its effects, evened out, and with the noises they dropped. One channel as long as the clip. */
    fun voice(clip: Clip, own: List<Line>, take: ShortArray, effects: Map<Int, Effect>, drops: List<Drop>, shift: Long = 0): ShortArray {
        val size = samples(clip.length)
        val out = FloatArray(size)
        for (l in own) {
            val w = window(l, own, clip.length)
            val from = samples(w.first - shift)
            val part = FloatArray(samples(w.last - w.first)) { i -> take.getOrElse(from + i) { 0 } / 32768f }
            level(part)
            edges(part)
            val at = samples(w.first)
            val wet = (effects[l.id] ?: Effect.NONE).on(part)
            for (i in wet.indices) if (at + i < size) out[at + i] += wet[i]
        }
        for (d in drops) { val at = samples(d.at); val s = d.pad.sound; for (i in s.indices) if (at + i in 0 until size) out[at + i] += s[i] * 0.8f }
        return ShortArray(size) { short(out[it]) }
    }

    /** Brings speech to about the same loudness for everyone. Silence stays silence. */
    internal fun level(x: FloatArray) {
        val frame = RATE / 50
        val loud = (0 until x.size / frame).map { k -> var s = 0f; for (i in k * frame until (k + 1) * frame) s += x[i] * x[i]; sqrt(s / frame) }.sorted()
        // The loud tenth is the voice, whatever pauses there are.
        val voice = loud.drop(loud.size * 85 / 100).ifEmpty { return }.average().toFloat()
        if (voice < 0.004f) return
        val most = x.maxOf { abs(it) }
        val g = (0.2f / voice).coerceIn(0.3f, 9f)
        for (i in x.indices) { val y = x[i] * g; x[i] = if (most * g <= 0.95f) y else soft(y) }
    }

    private fun edges(x: FloatArray) { val n = minOf(RATE / 100, x.size / 2); for (i in 0 until n) { val g = i / n.toFloat(); x[i] *= g; x[x.size - 1 - i] *= g } }

    /** Bends what is too loud instead of cutting it off. */
    private fun soft(v: Float): Float { val a = abs(v); return if (a < 0.7f) v else (if (v < 0) -1 else 1) * (0.7f + 0.3f * (1 - 1 / (1 + (a - 0.7f) / 0.3f))) }
    private fun short(v: Float): Short = (soft(v) * 32767).roundToInt().coerceIn(-32768, 32767).toShort()

    /** How much of the original sound is heard at each moment, from 0 to 1, with short fades. */
    internal fun originalGain(clip: Clip, hasBed: Boolean): FloatArray {
        val size = samples(clip.length)
        // With a sound that has no voices, that one is heard everywhere but where a line keeps its own voice.
        val g = FloatArray(size) { if (hasBed) 0f else 1f }
        fun fill(from: Long, to: Long, v: Float) { for (i in samples(from).coerceIn(0, size) until samples(to).coerceIn(0, size)) g[i] = v }
        val low = if (clip.original == Original.KEEP) 0.25f else 0f
        if (!hasBed) for (l in clip.parts) fill(l.from - 60, l.to + 120, low)
        for (l in clip.lines) if (!l.dubbed) fill(l.from - 60, l.to + 120, 1f)
        val step = 1000f / 40 / RATE
        for (i in 1 until size) g[i] = g[i].coerceIn(g[i - 1] - step, g[i - 1] + step)
        for (i in size - 2 downTo 0) g[i] = maxOf(g[i], g[i + 1] - step)
        return g
    }

    /** What is heard behind the dub: [original] and [bed], the same without voices, each of two channels. */
    fun ground(clip: Clip, original: Pcm?, bed: Pcm?): Pcm {
        val size = samples(clip.length)
        val g = originalGain(clip, bed != null)
        return Pcm(2, ShortArray(size * 2) { i ->
            val a = original?.data?.getOrElse(i) { 0 } ?: 0
            val b = bed?.data?.getOrElse(i) { 0 } ?: 0
            val k = g[i / 2]
            (a * k + b * (1 - k)).roundToInt().toShort()
        })
    }

    /** Everything together. [voices] gives one player's voice after the other, so that only one is in memory. */
    fun mix(ground: Pcm, voices: Sequence<ShortArray>): Pcm {
        val n = ground.frames
        val sum = FloatArray(n)
        for (v in voices) for (i in 0 until minOf(n, v.size)) sum[i] += v[i] / 32768f
        // The background steps back while someone speaks.
        var duck = 1f
        var loud = 0f
        val out = ShortArray(n * 2)
        for (i in 0 until n) {
            loud = maxOf(abs(sum[i]), loud * 0.99985f)
            val to = if (loud > 0.03f) 0.62f else 1f
            duck += (to - duck) * if (to < duck) 0.002f else 0.0002f
            for (c in 0..1) out[2 * i + c] = short(ground.data[2 * i + c] / 32768f * duck + sum[i])
        }
        return Pcm(2, out)
    }

    /**
     * How well a take sits on its lines, from 0 to 100: how much of the time of the lines someone speaks, and how much
     * of the speech falls into them.
     */
    fun timing(own: List<Line>, take: ShortArray, length: Long): Int {
        if (own.isEmpty()) return 0
        val step = 20L
        val loud = FloatArray((length / step).toInt()) { k ->
            val from = samples(k * step)
            var s = 0f
            for (i in from until from + samples(step)) { val v = take.getOrElse(i) { 0 } / 32768f; s += v * v }
            sqrt(s / samples(step))
        }
        val most = loud.sorted().let { it.getOrElse(it.size * 97 / 100) { 0f } }
        if (most < 0.004f) return 0
        val speaks = loud.map { it > maxOf(most * 0.12f, 0.003f) }
        fun inside(t: Long) = own.any { t in it.from - 120..it.to + 180 }
        val spoken = speaks.indices.filter { speaks[it] }
        val hit = spoken.count { inside(it * step) }.toFloat() / spoken.size.coerceAtLeast(1)
        // Nobody speaks without a breath, so three fifths of a line count as all of it.
        val filled = own.map { l -> val r = (l.from / step).toInt()..(l.to / step).toInt().coerceAtMost(speaks.lastIndex); (r.count { speaks[it] } / (r.count().coerceAtLeast(1) * 0.6f)).coerceAtMost(1f) }.average().toFloat()
        return (100 * hit * filled).roundToInt().coerceIn(0, 100)
    }

    /** The loudest of each of [n] pieces, for drawing. */
    fun peaks(x: ShortArray, n: Int, channels: Int = 1): FloatArray = FloatArray(n) { k ->
        val from = (x.size.toLong() * k / n).toInt()
        val to = (x.size.toLong() * (k + 1) / n).toInt()
        var most = 0
        for (i in from until to step (7 * channels)) most = maxOf(most, abs(x[i].toInt()))
        most / 32768f
    }
}
