package com.l0gic0l.kowalski.clip

import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Journal
import com.l0gic0l.kowalski.data.Original
import com.l0gic0l.kowalski.data.Prefs
import com.l0gic0l.kowalski.data.Said
import com.l0gic0l.kowalski.data.Script
import com.l0gic0l.kowalski.data.Shelf
import com.l0gic0l.kowalski.data.Sounds
import com.l0gic0l.kowalski.data.Turn
import com.l0gic0l.kowalski.data.spans
import com.l0gic0l.kowalski.sound.Decoder
import com.l0gic0l.kowalski.sound.Pcm
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The steps of making a clip, as the person sees them. */
enum class Step(val label: String) { FETCH("Fetching the video"), CUT("Cutting the clip"), VOICES("Taking the voices out"), WORDS("Writing the script"), CAST("Finding out who speaks"), SOUNDS("Listening for screams and laughs") }

data class Making(val step: Step, val part: Float? = null)

/** Makes clips: pictures, script and a sound without voices. */
class Maker(private val shelf: Shelf, private val youtube: YouTube, private val kit: Kit, private val studio: Studio, private val prefs: Prefs, private val scratch: File) {
    /** One at a time, as each takes all the memory and encoders there are. */
    private val turns = Mutex()

    /** A new clip out of a video that is on the phone as [raw]. */
    suspend fun make(video: Video, raw: Raw, start: Long, end: Long, onStep: (Making) -> Unit): Clip = turns.withLock {
        val last = end.coerceAtMost(start + Clip.LONGEST)
        // Room for what the players add before the first word and after the last one, as far as the video and the limit have some.
        val room = minOf(Clip.ROOM, (Clip.LONGEST - (last - start)) / 2)
        val lead = minOf(room, start)
        val tail = minOf(room, ((video.seconds * 1000).toLong() - last).coerceAtLeast(0))
        val clip = Clip(UUID.randomUUID().toString(), video.title, video.by, video.link.takeIf(YouTube::knows)?.let(YouTube::clean), video.picture, start - lead, last + tail, made = System.currentTimeMillis(), lead = lead, tail = tail)
        try {
            finish(clip, raw, onStep)
        } catch (e: Throwable) {
            shelf.folder(clip).deleteRecursively()
            throw e
        }
    }

    /** The clip of a preset that somebody shared: its script is there already, and its pictures are not. */
    suspend fun remake(preset: Clip, onStep: (Making) -> Unit): Clip = turns.withLock {
        val clip = preset.copy(id = UUID.randomUUID().toString(), made = System.currentTimeMillis()).tidy()
        try {
            val link = clip.link?.takeIf(YouTube::knows) ?: throw Trouble("This preset does not say which video it is for.")
            onStep(Making(Step.FETCH))
            finish(clip, youtube.download(link, prefs.now.sharp) { onStep(Making(Step.FETCH, it)) }, onStep)
        } catch (e: Throwable) {
            shelf.folder(clip).deleteRecursively()
            throw e
        }
    }

    /** Fetches the pictures of a clip out of a backup. When that fails the clip stays as it was. */
    suspend fun bring(clip: Clip, onStep: (Making) -> Unit): Clip = turns.withLock {
        val link = clip.link?.takeIf(YouTube::knows) ?: throw Trouble("This clip does not say which video it is for.")
        onStep(Making(Step.FETCH))
        try { finish(clip, youtube.download(link, prefs.now.sharp) { onStep(Making(Step.FETCH, it)) }, onStep) } catch (e: Throwable) { if (shelf.clip(clip.id) == null) shelf.video(clip).delete(); throw e }
    }

    private suspend fun finish(clip: Clip, raw: Raw, onStep: (Making) -> Unit): Clip {
        onStep(Making(Step.CUT))
        val video = shelf.video(clip)
        studio.cut(raw, clip.start, clip.end, prefs.now.sharp, video) { onStep(Making(Step.CUT, it)) }
        runCatching { studio.poster(video, clip.length, shelf.poster(clip)) }
        onStep(Making(Step.VOICES))
        bed(clip)
        val done = if (clip.lines.isEmpty()) script(clip, onStep) else if (clip.heard == null) hear(clip) else clip
        shelf.save(done)
        return shelf.clip(done.id) ?: done
    }

    /** Makes the sound without voices if it is wanted and not there yet. False when it could not be made. */
    suspend fun bed(clip: Clip): Boolean {
        val to = shelf.bed(clip)
        if (to.exists()) return true
        if (clip.original != Original.REMOVE || Tool.VOICES !in kit.there.value) return false
        scratch.mkdirs()
        val wav = File(scratch, "bed-${clip.id}.wav")
        try {
            val made = runInterruptible(Dispatchers.IO) { Decoder.read(shelf.video(clip), clip.length)?.let { kit.withoutVoices(it, wav) } } ?: return false
            if (made) studio.pack(wav, to)
            return made
        } catch (e: Trouble) {
            Journal.note("Maker", "No sound without voices: $e")
            return false
        } finally { wav.delete() }
    }

    /** The clip with a new script: from YouTube's captions, or else from what the kit hears. */
    suspend fun script(clip: Clip, onStep: (Making) -> Unit): Clip {
        onStep(Making(Step.WORDS))
        var said: Said? = null
        if (clip.link != null && prefs.now.captions) said = try { youtube.captions(clip.link)?.within(clip.start, clip.end) } catch (e: CancellationException) { throw e } catch (e: Exception) { Journal.note("Maker", "No captions: $e"); null }
        val sound = runInterruptible(Dispatchers.IO) { Decoder.read(shelf.video(clip), clip.length) }
        if (sound != null && said?.words.isNullOrEmpty()) said = listen { kit.words(sound) }
        // The room around the clip is for the players, and half sentences in it are no lines.
        val inner = clip.length - clip.lead - clip.tail
        said = said?.within(clip.lead, clip.lead + inner)
        onStep(Making(Step.CAST))
        val heard = sound?.let { listen { kit.speakers(it) } }
        val (lines, voices) = Script.of(said ?: Said(emptyList(), emptyList()), inner, heard.orEmpty().map { Turn(it.from - clip.lead, it.to - clip.lead, it.who) }, clip.roles.size)
        val done = clip.copy(heard = heard?.let(::spans) ?: clip.heard, lines = lines.map { it.copy(from = it.from + clip.lead, to = it.to + clip.lead) }, roles = List(voices) { clip.roles.getOrNull(it) ?: "Voice ${it + 1}" }).tidy()
        if (sound == null || Tool.SOUNDS !in kit.there.value) return done
        onStep(Making(Step.SOUNDS))
        return sounds(done, sound)
    }

    /** The clip with a line for each scream, laugh or other sound that has none yet. */
    suspend fun sounds(clip: Clip): Clip = turns.withLock {
        val sound = runInterruptible(Dispatchers.IO) { Decoder.read(shelf.video(clip), clip.length) } ?: throw Trouble("This clip has no sound.")
        sounds(clip, sound)
    }

    private suspend fun sounds(clip: Clip, sound: Pcm): Clip = listen { val mono = Kit.small(sound); kit.sounds(mono)?.let { Sounds.place(clip, it, mono, Kit.SMALL) } } ?: clip

    /** The clip with the times at which somebody speaks, so that the music in between can stay as it was. */
    private suspend fun hear(clip: Clip): Clip {
        val sound = runInterruptible(Dispatchers.IO) { Decoder.read(shelf.video(clip), clip.length) } ?: return clip
        return clip.copy(heard = listen { kit.speakers(sound) }?.let(::spans) ?: return clip)
    }

    /** Does that for the clips that were made before the app did. */
    suspend fun hearOld() {
        for (c in shelf.clips.value) if (c.heard == null && shelf.bed(c).exists()) turns.withLock {
            try {
                val heard = hear(c).heard ?: return
                // It may have been edited in the meantime.
                shelf.clip(c.id)?.let { now -> shelf.save(now.copy(heard = heard)) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { Journal.note("Maker", "Could not listen to an older clip: $e") }
        }
    }

    private suspend fun <T> listen(f: () -> T?): T? = try { runInterruptible(Dispatchers.Default) { f() } } catch (e: CancellationException) { throw e } catch (e: Throwable) { Journal.note("Maker", "The kit failed: $e"); null }

    /** The pictures of a clip that a room plays, fetched by this phone itself. */
    suspend fun footage(clip: Clip, onPart: (Float) -> Unit): File {
        shelf.footage(clip)?.let { return it }
        val link = clip.link?.takeIf(YouTube::knows) ?: throw Trouble("This clip is not from YouTube.")
        val raw = youtube.download(link, prefs.now.sharp) { onPart(it * 0.8f) }
        val to = shelf.guest(clip)
        turns.withLock { studio.cut(raw, clip.start, clip.end, prefs.now.sharp, to) { onPart(0.8f + it * 0.2f) } }
        shelf.trimGuests()
        return to
    }
}
