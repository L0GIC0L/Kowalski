package com.l0gic0l.kowalski.play

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.FilteringMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.l0gic0l.kowalski.game.Cue
import com.l0gic0l.kowalski.sound.Noise
import com.l0gic0l.kowalski.sound.RATE
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Shows clips. All of it is for the main thread. */
class Projector(context: Context) {
    val player: ExoPlayer = ExoPlayer.Builder(context).setSeekParameters(SeekParameters.EXACT)
        .setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true).build()
    private val sources = ProgressiveMediaSource.Factory(DefaultDataSource.Factory(context))
    private var loaded: Any? = null

    val position: Long get() = player.currentPosition
    val length: Long get() = player.duration.takeIf { it != C.TIME_UNSET } ?: 0
    val ended: Boolean get() = player.playbackState == Player.STATE_ENDED

    /** Gets [video] ready, with [sound] in place of its own if there is one, and only between [start] and [end] if they are given. */
    fun load(video: File, sound: File? = null, start: Long = 0, end: Long? = null, again: Boolean = false) {
        val what = listOf(video, sound, start, end)
        if (what == loaded && !again) return
        loaded = what
        fun of(f: File): MediaSource = sources.createMediaSource(MediaItem.fromUri(f.toUri()))
        val whole = if (sound == null) of(video) else MergingMediaSource(true, FilteringMediaSource(of(video), C.TRACK_TYPE_VIDEO), FilteringMediaSource(of(sound), C.TRACK_TYPE_AUDIO))
        player.setPlaybackParameters(PlaybackParameters.DEFAULT)
        player.setMediaSource(if (start > 0 || end != null) ClippingMediaSource.Builder(whole).setStartPositionMs(start).setEndPositionMs(end ?: C.TIME_END_OF_SOURCE).build() else whole)
        player.playWhenReady = false
        player.prepare()
    }

    fun forget() { loaded = null; player.stop(); player.clearMediaItems() }
    fun play() { if (ended) player.seekTo(0); player.play() }
    fun pause() = player.pause()
    fun seek(at: Long) = player.seekTo(at.coerceAtLeast(0))
    var volume: Float by player::volume

    /** Waits until it could begin at once. False if that never happens. */
    suspend fun ready(): Boolean = withTimeoutOrNull(8_000) { while (player.playbackState != Player.STATE_READY && !ended) { if (player.playerError != null) return@withTimeoutOrNull false; delay(15) }; true } == true

    /** Plays as [cue] says until the coroutine ends, and keeps to the time of the host, which [now] tells. */
    suspend fun follow(cue: Cue, now: () -> Long) {
        if (!cue.on) { player.pause(); player.seekTo(cue.from); return }
        player.setPlaybackParameters(PlaybackParameters.DEFAULT)
        val wait = cue.at - now()
        if (wait > 0) {
            player.pause()
            player.seekTo(cue.from)
            ready()
            delay((cue.at - now()).coerceAtLeast(0))
        } else player.seekTo(cue.from - wait + 250)
        player.play()
        while (true) {
            delay(400)
            if (ended) break
            if (!player.isPlaying) continue
            val late = cue.from + (now() - cue.at) - position
            val speed = if (abs(late) < 40) 1f else if (late > 0) 1.05f else 0.95f
            if (abs(late) > 600) player.seekTo((position + late).coerceIn(0, length))
            else if (player.playbackParameters.speed != speed) player.setPlaybackParameters(PlaybackParameters(speed, 1f))
        }
        player.setPlaybackParameters(PlaybackParameters.DEFAULT)
    }

    fun close() = player.release()

    companion object {
        /** Plays the noise of [pad] once. */
        fun hear(pad: Noise) {
            val x = pad.sound
            if (x.isEmpty()) return
            runCatching {
                val t = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(x.size * 4).build()
                t.write(x, 0, x.size, AudioTrack.WRITE_BLOCKING)
                t.notificationMarkerPosition = x.size - 1
                t.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                    override fun onMarkerReached(track: AudioTrack) = track.release()
                    override fun onPeriodicNotification(track: AudioTrack) = Unit
                })
                t.play()
            }
        }
    }
}
