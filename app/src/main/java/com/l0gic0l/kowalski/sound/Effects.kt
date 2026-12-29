package com.l0gic0l.kowalski.sound

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** What can be done to a voice. */
enum class Effect(val label: String, val emoji: String) {
    NONE("Plain", "\uD83C\uDF99\uFE0F"),
    CHIPMUNK("Chipmunk", "\uD83D\uDC3F\uFE0F"),
    GIANT("Giant", "\uD83E\uDD8D"),
    DEMON("Demon", "\uD83D\uDE08"),
    ROBOT("Robot", "\uD83E\uDD16"),
    ALIEN("Alien", "\uD83D\uDC7D"),
    RADIO("Radio", "\uD83D\uDCFB"),
    MEGAPHONE("Megaphone", "\uD83D\uDCE2"),
    CAVE("Cave", "\uD83E\uDD87"),
    HALL("Concert hall", "\uD83C\uDFDB\uFE0F"),
    UNDERWATER("Underwater", "\uD83C\uDF0A"),
    CROWD("Crowd", "\uD83D\uDC65"),
    GHOST("Ghost", "\uD83D\uDC7B"),
    NERVOUS("Nervous", "\uD83D\uDE30"),
    STUTTER("Stutter", "\uD83D\uDD01"),
    BACKWARDS("Backwards", "\u23EA"),
    GRAMOPHONE("Old record", "\uD83C\uDFB6");

    /** The sound with this effect. It can be longer than [x], by the echo that is left. */
    fun on(x: FloatArray): FloatArray = when (this) {
        NONE -> x
        CHIPMUNK -> pitch(x, 1.6f)
        GIANT -> pitch(x, 0.68f)
        DEMON -> mix(pitch(x, 0.55f) to 0.8f, pitch(x, 0.8f) to 0.5f).let { drive(it, 2.2f) }.let { room(it, 0.45f, 0.18f) }
        ROBOT -> comb(ring(x, 55f, 0.75f), 0.009f, 0.6f)
        ALIEN -> chorus(ring(pitch(x, 1.25f), 170f, 0.45f))
        RADIO -> hiss(drive(band(x, 450f, 2800f), 3f), 0.006f)
        MEGAPHONE -> comb(drive(band(x, 500f, 4200f), 6f), 0.021f, 0.3f)
        CAVE -> echo(x, 0.28f, 0.5f, 5).let { room(it, 0.8f, 0.3f) }
        HALL -> room(x, 0.86f, 0.4f)
        UNDERWATER -> wobble(low(low(x, 620f), 900f), 0.004f, 1.7f).also { gain(it, 1.7f) }
        CROWD -> mix(x to 0.6f, late(pitch(x, 1.06f), 0.023f) to 0.4f, late(pitch(x, 0.93f), 0.041f) to 0.4f, late(pitch(x, 1.16f), 0.057f) to 0.3f, late(pitch(x, 0.84f), 0.034f) to 0.35f)
        GHOST -> room(wobble(pitch(x, 1.12f), 0.003f, 4.5f), 0.9f, 0.65f)
        NERVOUS -> tremble(wobble(x, 0.0012f, 7f), 7.5f, 0.55f)
        STUTTER -> stutter(x)
        BACKWARDS -> backwards(x)
        GRAMOPHONE -> crackle(drive(band(wobble(x, 0.004f, 0.6f), 380f, 3200f), 2f))
    }.let(::safe)

    companion object {
        /** All that change something. */
        val real: List<Effect> = entries - NONE

        /** How far a voice can be moved up or down, in semitones. An octave each way. */
        const val MOST_PITCH = 12
    }
}

/** Higher or lower by [semitones], twelve of which are twice as high. */
internal fun tuned(x: FloatArray, semitones: Int): FloatArray = if (semitones == 0) x else pitch(x, 2f.pow(semitones.coerceIn(-Effect.MOST_PITCH, Effect.MOST_PITCH) / 12f))

private const val TAU = (2 * PI).toFloat()

/** Keeps an effect from getting louder than the loudest sound there can be. */
private fun safe(x: FloatArray): FloatArray {
    val most = x.maxOfOrNull { abs(it) } ?: 0f
    if (most > 0.98f) gain(x, 0.98f / most)
    return x
}

private fun gain(x: FloatArray, by: Float) { for (i in x.indices) x[i] *= by }

private fun mix(vararg parts: Pair<FloatArray, Float>): FloatArray {
    val out = FloatArray(parts.maxOf { it.first.size })
    for ((x, g) in parts) for (i in x.indices) out[i] += x[i] * g
    return out
}

private fun late(x: FloatArray, seconds: Float): FloatArray = FloatArray(x.size + (seconds * RATE).toInt()).also { x.copyInto(it, (seconds * RATE).toInt()) }

private fun read(x: FloatArray, at: Float): Float {
    val i = floor(at).toInt()
    if (i < 0 || i + 1 >= x.size) return 0f
    return x[i] + (x[i + 1] - x[i]) * (at - i)
}

/**
 * Higher or lower by [ratio] in the same time. Short grains are read faster or slower and laid over each other; each
 * begins where it fits best to the one before, which keeps the voice from fluttering.
 */
internal fun pitch(x: FloatArray, ratio: Float): FloatArray {
    val grain = (0.046f * RATE).toInt()
    val hop = grain / 2
    val seek = (0.012f * RATE).toInt()
    val out = FloatArray(x.size)
    if (x.size < grain * 2) return x.copyOf()
    val window = FloatArray(grain) { 0.5f - 0.5f * cos(TAU * it / grain) }
    var at = 0
    while (at < x.size) {
        var best = 0
        if (at > 0) {
            // How well the first half of the new grain follows what is there already.
            var most = -Float.MAX_VALUE
            for (shift in -seek..seek step 12) {
                var fit = 0f
                var power = 1e-6f
                for (k in 0 until hop step 12) {
                    val n = read(x, at + shift + k * ratio)
                    if (at + k < out.size) { fit += n * out[at + k]; power += n * n }
                }
                val score = fit / sqrt(power)
                if (score > most) { most = score; best = shift }
            }
        }
        for (k in 0 until grain) if (at + k < out.size) out[at + k] += read(x, at + best + k * ratio) * window[k]
        at += hop
    }
    return out
}

private fun ring(x: FloatArray, hz: Float, wet: Float) = FloatArray(x.size) { x[it] * (1 - wet) + x[it] * sin(TAU * hz * it / RATE) * wet * 1.5f }

private fun tremble(x: FloatArray, hz: Float, depth: Float) = FloatArray(x.size) { x[it] * (1 - depth * (0.5f + 0.5f * sin(TAU * hz * it / RATE))) * 1.3f }

private fun wobble(x: FloatArray, depth: Float, hz: Float) = FloatArray(x.size) { read(x, it - depth * RATE * (1 + sin(TAU * hz * it / RATE))) }

private fun chorus(x: FloatArray): FloatArray = mix(x to 0.65f, wobble(x, 0.006f, 0.9f) to 0.45f, wobble(x, 0.009f, 0.6f) to 0.4f)

private fun drive(x: FloatArray, by: Float) = FloatArray(x.size) { tanh(x[it] * by) / tanh(by) * 0.8f }

private fun comb(x: FloatArray, seconds: Float, back: Float): FloatArray {
    val d = (seconds * RATE).toInt()
    val out = FloatArray(x.size + d * 6)
    for (i in out.indices) out[i] = (x.getOrElse(i) { 0f }) + (if (i >= d) out[i - d] * back else 0f)
    gain(out, 1 - back * 0.6f)
    return out
}

private fun echo(x: FloatArray, seconds: Float, less: Float, times: Int): FloatArray =
    mix(*Array(times) { n -> late(x, seconds * n) to less.pow(n) })

/** Some hiss, the same each time. */
private fun hiss(x: FloatArray, level: Float): FloatArray {
    var seed = 12345
    return FloatArray(x.size) { seed = seed * 1103515245 + 12345; x[it] + ((seed ushr 16 and 0x7fff) / 16384f - 1) * level }
}

/** Where in [x] the first and the last sound are that are not just the room. */
private fun spoken(x: FloatArray): IntRange {
    val least = (x.maxOfOrNull { abs(it) } ?: 0f) * 0.08f
    val first = x.indexOfFirst { abs(it) > least }
    return if (least == 0f || first < 0) IntRange.EMPTY else first..x.indexOfLast { abs(it) > least }
}

/** The words the wrong way round, in the place where they were said. */
private fun backwards(x: FloatArray): FloatArray {
    val at = spoken(x)
    if (at.isEmpty()) return x
    return x.copyOf().also { out -> for (i in at) out[i] = x[at.first + at.last - i] }
}

/** Every so often a syllable is said three times. What it takes the place of is lost, so that the rest stays in time. */
private fun stutter(x: FloatArray): FloatArray {
    val at = spoken(x)
    if (at.isEmpty()) return x
    val piece = (0.11f * RATE).toInt()
    val soft = RATE / 200
    val out = x.copyOf()
    for (from in at.first..at.last - piece * 3 step (0.8f * RATE).toInt()) for (n in 1..2) for (i in 0 until piece) {
        val edge = minOf(1f, i / soft.toFloat(), (piece - i) / soft.toFloat())
        out[from + n * piece + i] = x[from + i] * edge
    }
    return out
}

/** The dust on an old record, the same each time. */
private fun crackle(x: FloatArray): FloatArray {
    val out = hiss(x, 0.008f)
    var seed = 777
    var i = 0
    while (i < out.size) {
        seed = seed * 1103515245 + 12345
        val chance = (seed ushr 16 and 0x7fff) / 32768f
        for (k in 0 until minOf(40, out.size - i)) out[i + k] += (if (k % 8 < 4) 1 else -1) * 0.16f * chance * exp(-k / 9f)
        i += (RATE * (0.03f + 0.16f * chance)).toInt()
    }
    return out
}

private fun low(x: FloatArray, hz: Float): FloatArray {
    val a = 1 - exp(-TAU * hz / RATE)
    var y = 0f
    return FloatArray(x.size) { y += a * (x[it] - y); y }
}

private fun band(x: FloatArray, from: Float, to: Float): FloatArray {
    fun high(v: FloatArray): FloatArray { val l = low(v, from); return FloatArray(v.size) { v[it] - l[it] } }
    return low(low(high(high(x)), to), to)
}

/** A room after Schroeder: four echoes that run in circles, and two filters that blur them. [size] says how long it rings. */
private fun room(x: FloatArray, size: Float, wet: Float): FloatArray {
    val tail = (RATE * (0.4f + 1.4f * size)).toInt()
    val sum = FloatArray(x.size + tail)
    for (d in intArrayOf(1557, 1617, 1491, 1422)) {
        val ring = FloatArray(d)
        var dull = 0f
        var at = 0
        for (i in sum.indices) {
            val y = ring[at]
            dull += 0.6f * (y - dull)
            ring[at] = x.getOrElse(i) { 0f } * 0.25f + dull * (0.6f + 0.36f * size)
            sum[i] += y
            at = (at + 1) % d
        }
    }
    for (d in intArrayOf(556, 441)) {
        val ring = FloatArray(d)
        var at = 0
        for (i in sum.indices) {
            val y = ring[at] - 0.5f * sum[i]
            ring[at] = sum[i] + 0.5f * y
            sum[i] = y
            at = (at + 1) % d
        }
    }
    // The end fades, so that nothing breaks off.
    for (i in 0 until tail / 4) sum[sum.size - 1 - i] *= i / (tail / 4f)
    return FloatArray(sum.size) { x.getOrElse(it) { 0f } * (1 - wet * 0.5f) + sum[it] * wet * 1.6f }
}
