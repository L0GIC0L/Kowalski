package com.l0gic0l.kowalski.sound

import com.l0gic0l.kowalski.data.Clip
import java.io.IOException
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.l0gic0l.kowalski.clip.Trouble
import java.io.File
import java.nio.ByteOrder

/** Reads the sound of a file on the phone. */
object Decoder {
    /** All of it up to [most] ms, as two channels at [RATE]. Null when the file has no sound. Blocks. */
    fun read(file: File, most: Long): Pcm? {
        val out = ShortArray(samples(most) * 2)
        return if (run(file, out.size / 2) { part, n, at -> part.copyInto(out, at * 2, 0, n * 2) }) Pcm(2, out) else null
    }

    /** The same into the file [to], for sounds that are too long for memory. False when there is no sound. */
    fun write(file: File, most: Long, to: File): Boolean = Wav.Writer(to, 2, samples(most)).use { w -> run(file, samples(most)) { part, n, at -> w.write(part, n, at) } }

    /** What is heard behind the dub of [clip], out of the sound of [video] and the [bed] without voices. The sound of the video itself goes to [keep]. */
    fun ground(clip: Clip, video: File, bed: File?, to: File, keep: File? = null) {
        val a = File(to.path + ".a")
        val b = File(to.path + ".b")
        val draft = File(to.path + ".draft")
        try {
            val original = a.takeIf { write(video, clip.length, it) }
            Mixer.ground(clip, original, bed?.let { f -> b.takeIf { write(f, clip.length, it) } }, draft)
            if (keep != null) { keep.delete(); original?.renameTo(keep) }
            to.delete()
            if (!draft.renameTo(to)) throw IOException("The sound kept its first name")
        } finally { a.delete(); b.delete(); draft.delete() }
    }

    /** Hands the sound of [file] on in pieces, each with its number of frames and the frame at which it begins, up to [size] frames. */
    private fun run(file: File, size: Int, out: (ShortArray, Int, Int) -> Unit): Boolean {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.path)
            val n = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") } ?: return false
            val format = extractor.getTrackFormat(n)
            extractor.selectTrack(n)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            c.configure(format, null, null, 0)
            c.start()
            var piece = ShortArray(0)
            val info = MediaCodec.BufferInfo()
            var given = false
            var shape = c.outputFormat
            var until = 0
            while (true) {
                if (Thread.interrupted()) throw InterruptedException()
                if (!given) {
                    val i = c.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val size = extractor.readSampleData(c.getInputBuffer(i)!!, 0)
                        if (size < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); given = true }
                        else { c.queueInputBuffer(i, 0, size, extractor.sampleTime, 0); extractor.advance() }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) shape = c.outputFormat
                if (o < 0) continue
                val rate = shape.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                val channels = shape.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val floats = shape.containsKey(MediaFormat.KEY_PCM_ENCODING) && shape.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                val from = c.getOutputBuffer(o)!!.apply { position(info.offset); limit(info.offset + info.size) }.order(ByteOrder.nativeOrder())
                val frames = info.size / channels / if (floats) 4 else 2
                if (frames > 0) {
                    fun at(frame: Int, channel: Int): Float {
                        val k = frame.coerceIn(0, frames - 1) * channels + channel.coerceAtMost(channels - 1)
                        return if (floats) from.getFloat(info.offset + k * 4) * 32767 else from.getShort(info.offset + k * 2).toFloat()
                    }
                    // Placed by its own time, so that gaps stay gaps.
                    val start = (info.presentationTimeUs * RATE / 1_000_000).toInt()
                    val count = (frames.toLong() * RATE / rate).toInt()
                    // Neither what lies before the beginning nor what comes after the end.
                    val first = (-start).coerceAtLeast(0)
                    val last = minOf(count, size - start)
                    if (piece.size < (last - first) * 2) piece = ShortArray((last - first) * 2)
                    for (i in first until last) {
                        val x = i.toDouble() * rate / RATE
                        val k = x.toInt()
                        val part = (x - k).toFloat()
                        for (ch in 0..1) piece[(i - first) * 2 + ch] = (at(k, ch) + (at(k + 1, ch) - at(k, ch)) * part).toInt().coerceIn(-32768, 32767).toShort()
                    }
                    if (last > first) { out(piece, last - first, start + first); until = start + last }
                }
                c.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || until >= size) break
            }
            return true
        } catch (e: IllegalStateException) {
            throw Trouble("The sound of this clip could not be read.", e)
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            extractor.release()
        }
    }
}
