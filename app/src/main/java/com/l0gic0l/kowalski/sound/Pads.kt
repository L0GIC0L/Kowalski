package com.l0gic0l.kowalski.sound

import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/** What can be dropped into a dub. */
interface Noise { val label: String; val emoji: String; val sound: FloatArray }

/** A noise that the person made, in a [file] of its own. */
class OwnNoise(val file: File, val number: Int, override val label: String) : Noise {
    override val emoji get() = "\uD83C\uDF99\uFE0F"
    override val sound: FloatArray by lazy { runCatching { Wav.read(file).let { x -> FloatArray(x.frames) { x.data[it * x.channels] / 32768f } } }.getOrDefault(FloatArray(0)) }
}

/** Noises to drop into a dub. All of them are computed, so none belongs to anyone. */
enum class Pad(override val label: String, override val emoji: String) : Noise {
    BOING("Boing", "\uD83C\uDF00"), HORN("Air horn", "\uD83D\uDCEF"), DRUM("Ba dum tss", "\uD83E\uDD41"), DING("Ding", "\uD83D\uDECE\uFE0F"),
    WHOOSH("Whoosh", "\uD83D\uDCA8"), POP("Pop", "\uD83C\uDF7E"), SAD("Womp womp", "\uD83D\uDE1E"), LASER("Laser", "\uD83D\uDD2B"),
    THUD("Thud", "\uD83D\uDD28"), BEEP("Censor", "\uD83E\uDD2C"), SLIDE("Slide up", "\uD83C\uDFBA"), ZAP("Zap", "\u26A1");

    override val sound: FloatArray by lazy {
        when (this) {
            BOING -> tone(0.7f) { t -> 170 + 130 * exp(-3 * t) * sin(2 * PI.toFloat() * 11 * t) + 120 * t }.fade(5f)
            HORN -> over(1.1f, listOf(311f, 392f, 466f).map { hz -> make(1.1f) { t -> tanh(4 * sin(TWO * hz * t) + 2 * sin(TWO * hz * 2.01f * t)) * 0.28f * minOf(1f, t * 60) * minOf(1f, (1.1f - t) * 12) } to 0f })
            DRUM -> over(1.5f, listOf(kick(150f) to 0f, kick(105f) to 0.2f, tss() to 0.42f))
            DING -> make(1.4f) { t -> (sin(TWO * 1760 * t) + 0.5f * sin(TWO * 4740 * t) * exp(-6 * t) + 0.3f * sin(TWO * 3520 * t)) * exp(-3.5f * t) * 0.45f }
            WHOOSH -> noise(0.6f) { t -> 0.05f + 0.5f * bump(t / 0.6f) }.let { x -> FloatArray(x.size) { x[it] * bump(it / x.size.toFloat()) * 2.2f } }
            POP -> tone(0.12f) { t -> 300 + 5200 * t }.fade(22f)
            SAD -> over(1.9f, listOf(womp(233f, 0.4f) to 0f, womp(220f, 0.4f) to 0.42f, womp(207f, 0.95f) to 0.84f))
            LASER -> tone(0.35f) { t -> 2600 * exp(-7 * t) + 160 }.fade(6f)
            THUD -> over(0.5f, listOf(kick(80f) to 0f, noise(0.08f) { 0.12f }.fade(30f) to 0f))
            BEEP -> make(0.6f) { t -> sin(TWO * 1000 * t) * 0.5f * minOf(1f, t * 200, (0.6f - t) * 200) }
            SLIDE -> tone(0.75f) { t -> 420 + 1100 * (t / 0.75f) * (t / 0.75f) + 12 * sin(TWO * 7 * t) }.let { x -> FloatArray(x.size) { x[it] * bump(it / x.size.toFloat() * 0.9f + 0.05f) * 1.2f } }
            ZAP -> make(0.4f) { t -> tanh(5 * sin(TWO * (90 + 800 * ((t * 23) % 1f)) * t)) * exp(-6 * t) * 0.5f }
        }.let { x -> val most = x.maxOf { kotlin.math.abs(it) }.coerceAtLeast(0.01f); FloatArray(x.size) { x[it] / most * 0.7f } }
    }
}

/** A noise at a time of the clip, in ms. */
data class Drop(val pad: Noise, val at: Long)

private const val TWO = (2 * PI).toFloat()
private fun make(seconds: Float, f: (Float) -> Float) = FloatArray((seconds * RATE).toInt()) { f(it / RATE.toFloat()) }
private fun tone(seconds: Float, hz: (Float) -> Float): FloatArray { var turn = 0f; return make(seconds) { t -> turn = (turn + TWO * hz(t) / RATE) % TWO; sin(turn) } }
private fun FloatArray.fade(by: Float) = FloatArray(size) { this[it] * exp(-by * it / RATE) }
private fun bump(p: Float): Float = sin(PI.toFloat() * p.coerceIn(0f, 1f)).let { it * it }
/** Noise that is the duller the smaller [open] is. */
private fun noise(seconds: Float, open: (Float) -> Float): FloatArray { val r = Random(7); var y = 0f; return make(seconds) { t -> y += open(t) * (r.nextFloat() * 2 - 1 - y); y } }
private fun kick(hz: Float) = tone(0.3f) { t -> hz * (1 + 1.5f * exp(-30 * t)) }.fade(11f)
private fun tss(): FloatArray { val r = Random(3); var before = 0f; return make(0.9f) { t -> val n = r.nextFloat() * 2 - 1; val y = n - before; before = n; y * exp(-5 * t) * 0.35f } }
private fun womp(hz: Float, seconds: Float) = make(seconds) { t -> tanh(2.5f * sin(TWO * hz * t + 0.6f * sin(TWO * 6 * t))) * (0.5f + 0.5f * sin(TWO * 6 * t - 1.2f)) * minOf(1f, t * 25, (seconds - t) * 12) * 0.5f }
private fun over(seconds: Float, parts: List<Pair<FloatArray, Float>>): FloatArray {
    val out = FloatArray((seconds * RATE).toInt())
    for ((x, at) in parts) { val from = (at * RATE).toInt(); for (i in x.indices) if (from + i < out.size) out[from + i] += x[i] }
    return out
}
