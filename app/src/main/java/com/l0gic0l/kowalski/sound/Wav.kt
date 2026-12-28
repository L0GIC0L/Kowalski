package com.l0gic0l.kowalski.sound

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The rate of all sound inside the app. */
const val RATE = 44_100

fun samples(ms: Long): Int = (ms * RATE / 1000).toInt()
fun millis(samples: Int): Long = samples * 1000L / RATE

/** Sound of 16 bits at [RATE], with the [channels] one after the other in each frame. */
class Pcm(val channels: Int, val data: ShortArray) {
    val frames: Int get() = data.size / channels
}

/** Plain WAV files. They are large, but every part of Android reads them, and no time is lost at their beginning. */
object Wav {
    fun write(file: File, pcm: Pcm) {
        val bytes = pcm.data.size * 2
        file.outputStream().buffered(1 shl 16).use { out ->
            out.write(ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt(36 + bytes); put("WAVEfmt ".toByteArray()); putInt(16)
                putShort(1); putShort(pcm.channels.toShort()); putInt(RATE); putInt(RATE * pcm.channels * 2); putShort((pcm.channels * 2).toShort()); putShort(16)
                put("data".toByteArray()); putInt(bytes)
            }.array())
            val part = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
            var i = 0
            while (i < pcm.data.size) {
                part.clear()
                val n = minOf(part.capacity() / 2, pcm.data.size - i)
                part.asShortBuffer().put(pcm.data, i, n)
                out.write(part.array(), 0, n * 2)
                i += n
            }
        }
    }

    /** Reads what [write] wrote, and nothing else: such a file can come from another phone. No more than [most] ms of it. */
    fun read(file: File, most: Long = 130_000): Pcm = DataInputStream(BufferedInputStream(file.inputStream(), 1 shl 16)).use { from ->
        val head = ByteArray(44).also(from::readFully)
        val h = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        val channels = h.getShort(22).toInt()
        if (String(head, 0, 4) != "RIFF" || String(head, 36, 4) != "data" || channels !in 1..2 || h.getInt(24) != RATE || h.getShort(34).toInt() != 16) throw IOException("Not a recording of this app")
        val size = minOf(h.getInt(40).toLong(), file.length() - 44, samples(most).toLong() * channels * 2).coerceAtLeast(0).toInt() / (2 * channels) * channels
        val data = ShortArray(size)
        val part = ByteArray(1 shl 16)
        var i = 0
        while (i < size) {
            val n = minOf(part.size / 2, size - i)
            from.readFully(part, 0, n * 2)
            ByteBuffer.wrap(part, 0, n * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(data, i, n)
            i += n
        }
        Pcm(channels, data)
    }
}
