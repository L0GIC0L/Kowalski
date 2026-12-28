package com.l0gic0l.kowalski.sound

import java.io.File
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure

/** Takes the voices out of a sound with Spleeter. It is in the C library of sherpa-onnx, but not in its Kotlin classes. */
object Separator {
    @Suppress("FunctionName")
    internal interface C : Library {
        fun SherpaOnnxCreateOfflineSourceSeparation(config: Config): Pointer?
        fun SherpaOnnxDestroyOfflineSourceSeparation(engine: Pointer)
        fun SherpaOnnxOfflineSourceSeparationProcess(engine: Pointer, samples: Pointer, channels: Int, count: Int, rate: Int): Pointer?
        fun SherpaOnnxDestroySourceSeparationOutput(output: Pointer)
    }

    /** The settings, with its inner structures written out one after the other, as they lie in memory. */
    @Structure.FieldOrder("vocals", "accompaniment", "uvr", "threads", "debug", "provider")
    internal class Config : Structure() {
        @JvmField var vocals: String? = null
        @JvmField var accompaniment: String? = null
        @JvmField var uvr: String? = null
        @JvmField var threads: Int = 1
        @JvmField var debug: Int = 0
        @JvmField var provider: String? = "cpu"
    }

    private val c by lazy { Native.load("sherpa-onnx-c-api", C::class.java) }

    /**
     * Writes what is left of [from], of two channels, without its voices to [to]. False if the engine fails. Takes a while.
     * The engine needs hundreds of megabytes for each minute, so it gets [PIECE] at a time, and each piece fades into the next.
     */
    fun withoutVoices(from: Pcm, vocals: String, accompaniment: String, threads: Int, to: File): Boolean {
        val n = from.frames
        // The engine ends the whole app over a sound of less than a few frames.
        if (n < RATE / 4) return false
        val engine = c.SherpaOnnxCreateOfflineSourceSeparation(Config().also { it.vocals = vocals; it.accompaniment = accompaniment; it.uvr = ""; it.threads = threads }) ?: return false
        try {
            Wav.Writer(to, 2, n).use { out ->
                var start = 0
                var tail = ShortArray(0)
                while (true) {
                    if (Thread.interrupted()) throw InterruptedException()
                    val end = minOf(start + PIECE, n)
                    val x = piece(engine, from, start, end - start) ?: return false
                    for (i in tail.indices) { val k = (i / 2) / (tail.size / 2f); x[i] = (tail[i] * (1 - k) + x[i] * k).toInt().toShort() }
                    if (end == n) { out.write(x); break }
                    out.write(x, PIECE - FADE)
                    tail = x.copyOfRange((PIECE - FADE) * 2, PIECE * 2)
                    start = end - FADE
                }
            }
            return true
        } finally {
            c.SherpaOnnxDestroyOfflineSourceSeparation(engine)
        }
    }

    /** [n] frames of [whole] from [start] on, without voices. */
    private fun piece(engine: Pointer, whole: Pcm, start: Int, n: Int): ShortArray? {
        // Outside of the memory of Java, of which there is little.
        val sides = List(2) { ch -> Memory(n * 4L).also { m -> val part = FloatArray(8192); var i = 0; while (i < n) { val k = minOf(part.size, n - i); for (j in 0 until k) part[j] = whole.data[(start + i + j) * 2 + ch] / 32768f; m.write(i * 4L, part, 0, k); i += k } } }
        val both = Memory(2L * Native.POINTER_SIZE).also { it.setPointer(0, sides[0]); it.setPointer(Native.POINTER_SIZE.toLong(), sides[1]) }
        val output = c.SherpaOnnxOfflineSourceSeparationProcess(engine, both, 2, n, RATE) ?: return null
        try {
            // { stems*, num_stems, sample_rate }, and a stem is { samples**, num_channels, n }.
            val p = Native.POINTER_SIZE.toLong()
            val rate = output.getInt(p + 4)
            if (output.getInt(p) < 2 || rate !in 8_000..96_000) return null
            val stem = output.getPointer(0).share(p + 8)
            val channels = stem.getInt(p)
            val count = stem.getInt(p + 4)
            if (channels < 1 || count < 4) return null
            val out = ShortArray(n * 2)
            // Spleeter answers at a rate of its own.
            val step = rate.toDouble() / RATE
            val part = FloatArray(8192 + 4)
            for (ch in 0..1) {
                val side = stem.getPointer(0).getPointer(ch.coerceAtMost(channels - 1) * p)
                var from = Int.MIN_VALUE
                for (i in 0 until n) {
                    val x = i * step
                    val k = x.toInt().coerceIn(1, count - 3)
                    if (k + 2 >= from + part.size || from < 0) { from = k - 1; side.read(from * 4L, part, 0, minOf(part.size, count - from)) }
                    val j = k - from
                    out[i * 2 + ch] = (curve(part[j - 1], part[j], part[j + 1], part[j + 2], (x - k).toFloat().coerceIn(0f, 1f)) * 32767).toInt().coerceIn(-32768, 32767).toShort()
                }
            }
            return out
        } finally {
            c.SherpaOnnxDestroySourceSeparationOutput(output)
        }
    }

    private const val PIECE = 20 * RATE
    private const val FADE = RATE

    /** The value at [t] between [b] and [c], on a smooth curve through all four. */
    private fun curve(a: Float, b: Float, c: Float, d: Float, t: Float): Float = b + 0.5f * t * (c - a + t * (2 * a - 5 * b + 4 * c - d + t * (3 * (b - c) + d - a)))
}
