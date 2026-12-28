package com.l0gic0l.kowalski.sound

import com.l0gic0l.kowalski.data.Clip
import java.io.Closeable
import java.io.RandomAccessFile
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The rate of all sound inside the app. */
const val RATE = 44_100

/** How many frames are worked on at once where all of them would be too many. */
const val BLOCK = 1 shl 14

fun samples(ms: Long): Int = (ms * RATE / 1000).toInt()
fun millis(samples: Int): Long = samples * 1000L / RATE

/** Sound of 16 bits at [RATE], with the [channels] one after the other in each frame. */
class Pcm(val channels: Int, val data: ShortArray) {
    val frames: Int get() = data.size / channels
}

/** Plain WAV files. They are large, but every part of Android reads them, and no time is lost at their beginning. */
object Wav {
    private fun head(channels: Int, bytes: Int) = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(36 + bytes); put("WAVEfmt ".toByteArray()); putInt(16)
        putShort(1); putShort(channels.toShort()); putInt(RATE); putInt(RATE * channels * 2); putShort((channels * 2).toShort()); putShort(16)
        put("data".toByteArray()); putInt(bytes)
    }.array()

    /** Writes a file of [frames] piece by piece, as long sounds do not fit into memory. What is never written is silence. */
    class Writer(file: File, private val channels: Int, private val frames: Int) : Closeable {
        private val out = RandomAccessFile(file, "rw").apply { setLength(0); write(head(channels, frames * channels * 2)); setLength(44L + frames.toLong() * channels * 2) }
        private var bytes = ByteBuffer.allocate(0)
        private var next = 0

        /** The first [n] frames of [part], at the frame [at], or right behind the last ones. */
        fun write(part: ShortArray, n: Int = part.size / channels, at: Int = next) {
            val count = n.coerceAtMost(frames - at)
            next = at + n
            if (count <= 0) return
            if (bytes.capacity() < count * channels * 2) bytes = ByteBuffer.allocate(count * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
            bytes.asShortBuffer().put(part, 0, count * channels)
            out.seek(44L + at.toLong() * channels * 2)
            out.write(bytes.array(), 0, count * channels * 2)
        }

        override fun close() = out.close()
    }

    /** Reads a file of this app from its beginning on, piece by piece. */
    class Reader(file: File) : Closeable {
        private val from = DataInputStream(BufferedInputStream(file.inputStream(), 1 shl 16))
        val channels: Int
        val frames: Int
        private var left: Int
        private var bytes = ByteBuffer.allocate(0)

        init {
            try {
                val h = ByteBuffer.wrap(ByteArray(44).also(from::readFully)).order(ByteOrder.LITTLE_ENDIAN)
                channels = h.getShort(22).toInt()
                if (String(h.array(), 0, 4) != "RIFF" || String(h.array(), 36, 4) != "data" || channels !in 1..2 || h.getInt(24) != RATE || h.getShort(34).toInt() != 16) throw IOException("Not a recording of this app")
                frames = (minOf(h.getInt(40).toLong(), file.length() - 44, samples(LONGEST).toLong() * channels * 2).coerceAtLeast(0) / (2 * channels)).toInt()
                left = frames
            } catch (e: IOException) { from.close(); throw e }
        }

        /** Fills the first [n] frames of [into]. Behind the end there is silence. */
        fun read(into: ShortArray, n: Int = into.size / channels) {
            val count = minOf(n, left)
            if (bytes.capacity() < count * channels * 2) bytes = ByteBuffer.allocate(count * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
            from.readFully(bytes.array(), 0, count * channels * 2)
            bytes.asShortBuffer().get(into, 0, count * channels)
            into.fill(0, count * channels, n * channels)
            left -= count
        }

        /** Passes over [n] frames. */
        fun skip(n: Int) { val count = minOf(n, left); var rest = count.toLong() * channels * 2; while (rest > 0) { val k = from.skip(rest); if (k <= 0) throw EOFException(); rest -= k }; left -= count }

        override fun close() = from.close()
    }

    /** The longest clip and a little more, in ms. */
    private const val LONGEST = Clip.LONGEST + 10_000
    /** The size of a take of the longest clip and a little more. */
    val MOST_BYTES = 44 + samples(LONGEST) * 2L

    fun write(file: File, pcm: Pcm) = Writer(file, pcm.channels, pcm.frames).use { out ->
        val part = ShortArray(BLOCK * pcm.channels)
        for (at in 0 until pcm.frames step BLOCK) { val n = minOf(BLOCK, pcm.frames - at); pcm.data.copyInto(part, 0, at * pcm.channels, (at + n) * pcm.channels); out.write(part, n) }
    }

    /** Reads what [write] wrote, and nothing else: such a file can come from another phone. */
    fun read(file: File): Pcm = Reader(file).use { from -> Pcm(from.channels, ShortArray(from.frames * from.channels).also { from.read(it) }) }
}
