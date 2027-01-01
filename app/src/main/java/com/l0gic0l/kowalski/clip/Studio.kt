package com.l0gic0l.kowalski.clip

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.l0gic0l.kowalski.data.Caption
import androidx.media3.effect.OverlayEffect
import com.l0gic0l.kowalski.data.Journal
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** Cuts and joins videos with the encoders of the phone. */
class Studio(private val context: Context) {
    /** The piece of [raw] from [start] to [end], in ms, as one new file that begins exactly there. */
    suspend fun cut(raw: Raw, start: Long, end: Long, sharp: Boolean, to: File, onPart: (Float) -> Unit) {
        val clipped = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start).setEndPositionMs(end).build()
        fun item(f: File) = MediaItem.Builder().setUri(f.toUri()).setClippingConfiguration(clipped).build()
        val hasSound = raw.sound != null || has(raw.video, MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
        // A new size means new pictures, and only new ones can begin between two key frames.
        val video = EditedMediaItem.Builder(item(raw.video)).setRemoveAudio(true).setEffects(Effects(emptyList(), listOf(Presentation.createForShortSide(if (sharp) 720 else 480)))).build()
        val parts = listOfNotNull(
            EditedMediaItemSequence.withVideoFrom(listOf(video)),
            if (hasSound) EditedMediaItemSequence.withAudioFrom(listOf(EditedMediaItem.Builder(item(raw.sound ?: raw.video)).setRemoveVideo(true).build())) else null,
        )
        export(Composition.Builder(parts).build(), to, "The video could not be cut on this phone.", onPart)
    }

    /** The pictures of [video] with [sound] in place of its own. The pictures are copied as they are. */
    suspend fun join(video: File, sound: File, to: File, onPart: (Float) -> Unit = {}) = export(
        Composition.Builder(
            EditedMediaItemSequence.withVideoFrom(listOf(EditedMediaItem.Builder(MediaItem.fromUri(video.toUri())).setRemoveAudio(true).build())),
            EditedMediaItemSequence.withAudioFrom(listOf(EditedMediaItem.Builder(MediaItem.fromUri(sound.toUri())).setRemoveVideo(true).build())),
        ).build(), to, "The dub could not be put together on this phone.", onPart,
    )

    /** The [pieces] of [video], in ms, one after the other, with [sound] for all of them. */
    suspend fun reel(video: File, pieces: List<LongRange>, sound: File, to: File) = export(
        Composition.Builder(
            EditedMediaItemSequence.withVideoFrom(pieces.map { p -> EditedMediaItem.Builder(MediaItem.Builder().setUri(video.toUri()).setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(p.first).setEndPositionMs(p.last).build()).build()).setRemoveAudio(true).build() }),
            EditedMediaItemSequence.withAudioFrom(listOf(EditedMediaItem.Builder(MediaItem.fromUri(sound.toUri())).setRemoveVideo(true).build())),
        ).build(), to, "The outtakes could not be put together on this phone.") { }

    /** The [video] with its words on the picture. */
    suspend fun word(video: File, captions: List<Caption>, to: File, onPart: (Float) -> Unit = {}) = export(
        Composition.Builder(EditedMediaItemSequence.withAudioAndVideoFrom(listOf(EditedMediaItem.Builder(MediaItem.fromUri(video.toUri())).setEffects(Effects(emptyList(), listOf(OverlayEffect(listOf(Titles(captions)))))).build()))).build(),
        to, "The words could not be put on the video on this phone.", onPart,
    )

    /** [sound] in the small form in which it travels. */
    suspend fun pack(sound: File, to: File) =
        export(Composition.Builder(EditedMediaItemSequence.withAudioFrom(listOf(EditedMediaItem.Builder(MediaItem.fromUri(sound.toUri())).build()))).build(), to, "The sound could not be packed on this phone.") { }

    private suspend fun export(what: Composition, to: File, trouble: String, onPart: (Float) -> Unit) = withContext(Dispatchers.Main) {
        to.parentFile?.mkdirs()
        val draft = File(to.parentFile, "${to.name}.draft")
        coroutineScope {
            val transformer = Transformer.Builder(context).setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC).build()
            val watch = launch { val p = ProgressHolder(); while (true) { if (transformer.getProgress(p) == Transformer.PROGRESS_STATE_AVAILABLE) onPart(p.progress / 100f); delay(200) } }
            try {
                suspendCancellableCoroutine { c ->
                    transformer.addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) { if (c.isActive) c.resume(Unit) }
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            Journal.note("Studio", "Export failed: ${exportException.errorCodeName} $exportException, ${exportException.cause}")
                            if (c.isActive) c.resumeWithException(Trouble(trouble, exportException))
                        }
                    })
                    c.invokeOnCancellation { ContextCompat.getMainExecutor(context).execute { transformer.cancel() } }
                    transformer.start(what, draft.path)
                }
                to.delete()
                if (!draft.renameTo(to)) throw Trouble("There is no room left on this phone.")
            } finally {
                watch.cancel()
                draft.delete()
            }
        }
    }

    private suspend fun has(file: File, key: Int): Boolean = read(file) { it.extractMetadata(key) } == "yes"

    /** The length of a video in ms; 0 when it is none. */
    suspend fun length(file: File): Long = read(file) { m -> m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes" } } ?: 0

    /** A picture out of the first third of [video]. */
    suspend fun poster(video: File, length: Long, to: File) {
        val picture = read(video) { it.getFrameAtTime(length * 1000 / 3, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) } ?: return
        withContext(Dispatchers.IO) { to.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 85, it) } }
    }

    private suspend fun <T> read(file: File, f: (MediaMetadataRetriever) -> T): T? = withContext(Dispatchers.IO) {
        val m = MediaMetadataRetriever()
        try { m.setDataSource(file.path); f(m) } catch (e: RuntimeException) { null } finally { m.release() }
    }

}
