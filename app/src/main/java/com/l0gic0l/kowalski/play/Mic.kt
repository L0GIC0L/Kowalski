package com.l0gic0l.kowalski.play

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import com.l0gic0l.kowalski.clip.Trouble
import com.l0gic0l.kowalski.sound.RATE
import com.l0gic0l.kowalski.sound.Take
import com.l0gic0l.kowalski.sound.samples
import kotlin.concurrent.thread
import kotlin.math.abs

/** What the microphone heard. [at] is the time of the clip, in ms, at which it begins. */
class Heard(val data: ShortArray, private val count: Int, val at: Double) {
    /** The part of it that belongs into [window], and a little around that for when it is moved later. [nudge] moves it now, in ms. */
    fun cut(window: LongRange, nudge: Int): Take {
        val shift = ((at + nudge) * RATE / 1000).toInt()
        val from = samples(window.first - AROUND)
        return Take(from, ShortArray(samples(window.last + AROUND) - from) { i -> if (from + i - shift in 0 until count) data[from + i - shift] else 0 })
    }

    /** All of it. */
    fun all(): ShortArray = data.copyOf(count)

    /** As far as a player can move their voice, in ms. */
    companion object { const val AROUND = 500L }
}

/** Records, and knows to the millisecond when each sample was heard. */
@SuppressLint("MissingPermission")
class Mic(most: Long) {
    private val size = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096) * 2
    // Meant for speech, so without the tricks that calls play on the sound.
    private val record = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
    private val data = ShortArray(samples(most))
    @Volatile private var count = 0
    @Volatile private var going = true
    /** When the first sample was heard, on the clock of System.nanoTime. */
    @Volatile private var first = 0L
    /** How loud it is just now, from 0 to 1. */
    @Volatile var level = 0f
        private set
    private var reader: Thread? = null

    fun start() {
        if (record.state != AudioRecord.STATE_INITIALIZED) { record.release(); throw Trouble("The microphone could not be opened. Another app may be using it.") }
        record.startRecording()
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) { record.release(); throw Trouble("The microphone could not be opened. Another app may be using it.") }
        reader = thread(name = "mic", priority = Thread.MAX_PRIORITY) {
            val part = ShortArray(1024)
            val stamp = AudioTimestamp()
            while (going && count < data.size) {
                val n = record.read(part, 0, minOf(part.size, data.size - count))
                if (n <= 0) break
                part.copyInto(data, count, 0, n)
                count += n
                var most = 0
                for (i in 0 until n) most = maxOf(most, abs(part[i].toInt()))
                level = maxOf(most / 32768f, level * 0.8f)
                if (record.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS && stamp.framePosition > 0) first = stamp.nanoTime - stamp.framePosition * 1_000_000_000L / RATE
                else if (first == 0L) first = System.nanoTime() - count * 1_000_000_000L / RATE
            }
        }
    }

    /** Ends it. [seen] are pairs of the clock and the place where the clip was then, in ms. */
    fun stop(seen: List<Pair<Long, Long>>): Heard {
        cancel()
        // The middle one of all, as single ones can be late.
        val at = seen.map { (nano, place) -> place - (nano - first) / 1e6 }.sorted().let { it.getOrElse(it.size / 2) { 0.0 } }
        return Heard(data, count, at)
    }

    fun cancel() {
        going = false
        reader?.join(500)
        runCatching { record.stop() }
        record.release()
    }

    companion object {
        /** Whether what is played stays out of the microphone. */
        fun headphones(context: Context): Boolean = context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type in setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
    }
}
