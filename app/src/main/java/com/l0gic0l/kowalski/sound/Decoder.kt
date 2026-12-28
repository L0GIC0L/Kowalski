package com.l0gic0l.kowalski.sound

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
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.path)
            val n = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") } ?: return null
            val format = extractor.getTrackFormat(n)
            extractor.selectTrack(n)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            c.configure(format, null, null, 0)
            c.start()
            val out = ShortArray(samples(most) * 2)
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
                    for (i in 0 until count) {
                        val to = start + i
                        if (to < 0) continue
                        if (to * 2 + 1 >= out.size) break
                        val x = i.toDouble() * rate / RATE
                        val k = x.toInt()
                        val part = (x - k).toFloat()
                        for (ch in 0..1) out[to * 2 + ch] = (at(k, ch) + (at(k + 1, ch) - at(k, ch)) * part).toInt().coerceIn(-32768, 32767).toShort()
                        until = to + 1
                    }
                }
                c.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || until * 2 >= out.size) break
            }
            return Pcm(2, out)
        } catch (e: IllegalStateException) {
            throw Trouble("The sound of this clip could not be read.", e)
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            extractor.release()
        }
    }
}
