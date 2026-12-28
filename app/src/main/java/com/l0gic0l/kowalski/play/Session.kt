package com.l0gic0l.kowalski.play

import android.content.Context
import com.l0gic0l.kowalski.clip.Maker
import com.l0gic0l.kowalski.clip.Studio
import com.l0gic0l.kowalski.clip.Trouble
import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Dub
import com.l0gic0l.kowalski.data.Guide
import com.l0gic0l.kowalski.data.Journal
import com.l0gic0l.kowalski.data.Line
import com.l0gic0l.kowalski.data.Prefs
import com.l0gic0l.kowalski.data.Shelf
import com.l0gic0l.kowalski.game.Ask
import com.l0gic0l.kowalski.game.Cue
import com.l0gic0l.kowalski.game.EffectMode
import com.l0gic0l.kowalski.game.Phase
import com.l0gic0l.kowalski.game.Show
import com.l0gic0l.kowalski.net.Files
import com.l0gic0l.kowalski.net.Seat
import com.l0gic0l.kowalski.sound.Decoder
import com.l0gic0l.kowalski.sound.Drop
import com.l0gic0l.kowalski.sound.Effect
import com.l0gic0l.kowalski.sound.Mixer
import com.l0gic0l.kowalski.sound.Pad
import com.l0gic0l.kowalski.sound.samples
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

enum class Doing { NOTHING, COUNTING, RECORDING, PLAYING, WORKING, SENDING }

/** What one player has made in this round, and what their phone is doing just now. */
data class Booth(
    val doing: Doing = Doing.NOTHING,
    /** The line that is being recorded or played; null for all of them. */
    val line: Int? = null,
    /** Milliseconds until the first word, while [Doing.COUNTING]. */
    val count: Long = 0,
    val recorded: Set<Int> = emptySet(),
    val effects: Map<Int, Effect> = emptyMap(),
    val drops: List<Drop> = emptyList(),
    /** Moves everything that was recorded, in ms. */
    val shift: Int = 0,
    val timing: Int = 0,
    val trouble: String? = null,
) { val idle: Boolean get() = doing == Doing.NOTHING || doing == Doing.PLAYING }

/** One player's part in a show, from the first download to the screening: everything between the [seat] and the screen. */
class Session(
    private val context: Context, val seat: Seat, private val shelf: Shelf, private val maker: Maker, private val studio: Studio, private val prefs: Prefs,
    /** Where files of this show go. Emptied when it begins. */ private val box: File,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val projector by lazy { Projector(context).also { made = true } }
    private var made = false

    private val state = MutableStateFlow(Booth())
    val booth: StateFlow<Booth> = state.asStateFlow()
    private var take = ShortArray(0)
    /** The loudest of short pieces of the take, to draw. */
    private val drawn = MutableStateFlow(FloatArray(0))
    val wave: StateFlow<FloatArray> = drawn.asStateFlow()
    private var mic: Mic? = null
    val level: Float get() = mic?.level ?: 0f

    /** The pictures of the clip, once they are on this phone. */
    private val pictures = MutableStateFlow<File?>(null)
    val video: StateFlow<File?> = pictures.asStateFlow()
    private val bedFile = MutableStateFlow<File?>(null)
    private var ground: Pair<Clip, File>? = null

    /** The finished dub of this round. */
    private val finished = MutableStateFlow<File?>(null)
    val dub: StateFlow<File?> = finished.asStateFlow()

    private var job: Job? = null
    private var fetching: Job? = null

    init {
        scope.launch { seat.show.filterNotNull().map { it.clip }.distinctUntilChanged { a, b -> a?.footage == b?.footage && a?.id == b?.id }.collect { clip -> fetching?.cancel(); pictures.value = null; bedFile.value = null; ground = null; if (clip != null) fetch(clip) } }
        scope.launch { seat.show.filterNotNull().map { it.round to it.phase }.distinctUntilChanged().collect { (_, phase) -> entered(phase) } }
        scope.launch {
            seat.show.filterNotNull().map { it.cue to (it.phase >= Phase.SCREEN) }.distinctUntilChanged().collectLatest { (cue, on) ->
                if (!on) return@collectLatest
                val file = finished.filterNotNull().first()
                projector.load(file)
                projector.volume = if (seat.hosting || prefs.now.everyPhone) 1f else 0f
                if (cue != null) projector.follow(cue, seat::now)
            }
        }
    }

    /** Gets the clip onto this phone: from here if it is there, or else from YouTube, or else from the host. */
    fun fetch(clip: Clip) {
        fetching?.cancel()
        fetching = scope.launch {
            var told = -1f
            fun tell(p: Float) { if (p - told >= 0.02f) { told = p; seat.ask(Ask.Part(clip.footage, p.coerceAtMost(0.99f))) } }
            var wait = 2_000L
            while (true) {
                told = -1f
                try {
                    tell(0f)
                    val video = if (seat.hosting) shelf.video(clip).takeIf { it.exists() } ?: throw Trouble("The clip is gone.") else try {
                        maker.footage(clip) { p -> scope.launch { tell(p) } }
                    } catch (e: IOException) {
                        // What YouTube does not give to this phone, the host has.
                        Journal.note("Session", "From the host instead: $e")
                        shelf.guest(clip).also { to -> seat.get(Files.video(clip.footage), to) { p -> scope.launch { tell(p) } }; shelf.trimGuests() }
                    }
                    if (seat.show.value?.bed == true) bedFile.value = if (seat.hosting) shelf.bed(clip).takeIf { it.exists() } else File(box, "bed-${clip.footage}.m4a").also { if (!it.exists()) seat.get(Files.bed(clip.id), it) }
                    pictures.value = video
                    seat.ask(Ask.Part(clip.footage, 1f))
                    return@launch
                } catch (e: IOException) {
                    Journal.note("Session", "The clip did not come: $e")
                    seat.ask(Ask.Part(clip.footage, 0f, if (e is Trouble) e.message else "The clip did not arrive. Trying again."))
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(30_000)
                }
            }
        }
    }

    private fun entered(phase: Phase) {
        val show = seat.show.value ?: return
        Journal.note("Session", "Round ${show.round}, $phase, ${if (seat.hosting) "host" else "guest"}")
        when (phase) {
            Phase.LOBBY -> { stop(); clear(); finished.value = null }
            Phase.WRITE -> { clear(); finished.value = null; show() }
            Phase.RECORD -> { stop(); clear(); finished.value = null; show() }
            Phase.MIX -> { stop(); if (seat.hosting) mix(show) }
            Phase.SCREEN -> { if (!seat.hosting) collect(show) }
            Phase.VOTE, Phase.RESULTS -> if (finished.value == null) collect(show)
        }
    }

    private fun clear() {
        val length = seat.show.value?.clip?.length ?: 0
        take = ShortArray(samples(length))
        drawn.value = FloatArray(0)
        state.value = Booth()
    }

    /** Puts the clip on the screen, with its own sound. */
    private fun show() { pictures.value?.let { projector.load(it) } }

    private fun run(doing: Doing, line: Int? = null, f: suspend () -> Unit) {
        val before = job
        job = scope.launch {
            before?.cancelAndJoin()
            state.update { it.copy(doing = doing, line = line, trouble = null) }
            try {
                f()
            } catch (e: CancellationException) {
                Journal.note("Session", "$doing was stopped: ${e.message}")
                throw e
            } catch (e: IOException) {
                Journal.note("Session", "$doing failed: $e")
                state.update { it.copy(trouble = if (e is Trouble) e.message else "The connection broke off. Try again.") }
            } finally {
                state.update { it.copy(doing = Doing.NOTHING, line = null) }
            }
        }
    }

    fun stop() { job?.cancel(); if (made) projector.pause() }

    /** Plays the clip with the voices it came with, all of it or one [line]. */
    fun watch(line: Line? = null, from: Long = 0) {
        val video = pictures.value ?: return
        run(Doing.PLAYING, line?.id) {
            projector.load(video)
            projector.volume = 1f
            until(line?.from ?: from, line?.to ?: Long.MAX_VALUE)
        }
    }

    /** Moves the clip to [at], whether it plays or not. */
    fun seek(at: Long) { if (state.value.idle && pictures.value != null) projector.seek(at) }

    private suspend fun until(from: Long, to: Long) {
        try {
            projector.seek(from)
            projector.ready()
            projector.play()
            while (!projector.ended && projector.position < to) delay(30)
        } finally { projector.pause() }
    }

    private fun mine(): List<Line> = seat.show.value?.linesOf(seat.me).orEmpty()

    private val asked = MutableStateFlow(false)
    /** Ends a recording early and keeps what is there. */
    fun enough() { asked.value = true }

    /** Records [line], or all of the player's lines in one go. What was there before is replaced once it is over. */
    fun record(line: Line? = null) {
        val clip = seat.show.value?.clip ?: return
        val video = pictures.value ?: return
        val own = mine()
        val lines = if (line != null) listOf(line) else own
        if (lines.isEmpty()) return
        run(Doing.COUNTING, line?.id) {
            asked.value = false
            val guide = when (prefs.now.guide) { Guide.ALWAYS -> true; Guide.NEVER -> false; Guide.HEADPHONES -> Mic.headphones(context) }
            projector.load(video, bedFile.value)
            projector.volume = if (guide) 1f else 0f
            val from = lines.minOf { Mixer.window(it, own, clip.length).first }
            val to = lines.maxOf { Mixer.window(it, own, clip.length).last }
            val lead = (from - LEAD).coerceAtLeast(0)
            projector.seek(lead)
            if (!projector.ready()) throw Trouble("The clip does not play on this phone.")
            // A clip that begins with a word gives no time to breathe in, so its first picture waits.
            var still = LEAD - (from - lead)
            while (still > 0) { state.update { it.copy(count = still + from - lead) }; val step = minOf(50L, still); delay(step); still -= step }
            val m = Mic(to - lead + 4_000)
            mic = m
            val seen = ArrayList<Pair<Long, Long>>()
            var heard: Heard? = null
            try {
                m.start()
                projector.play()
                val began = System.nanoTime()
                // The place in the clip is measured by the sound that is played, and just after the start that can be far off
                // for a moment. No clip runs faster than the clock, so before this time a place at the end is not believed.
                val soonest = began + (to - lead - 300) * 1_000_000
                var jumped = false
                fun over() = projector.position >= to && (System.nanoTime() >= soonest).also { if (!it && !jumped) { jumped = true; Journal.note("Session", "The place jumped to ${projector.position}") } }
                while (!over() && !projector.ended && !asked.value) {
                    delay(20)
                    val now = System.nanoTime()
                    val at = projector.position
                    if (projector.player.isPlaying && now - began > 300_000_000) seen += now to at
                    if (at < from) state.update { it.copy(count = from - at) } else if (state.value.doing == Doing.COUNTING) state.update { it.copy(doing = Doing.RECORDING, count = 0) }
                    if (now - began > (to - lead + 15_000) * 1_000_000) break
                }
                val end = projector.position
                Journal.note("Session", "Recorded $from to $to and ended at $end after ${(System.nanoTime() - began) / 1_000_000} ms from $lead, over ${projector.ended}, asked ${asked.value}")
                heard = withContext(Dispatchers.IO) { m.stop(seen) }
                projector.pause()
                val got = lines.filter { it.from < end }
                withContext(Dispatchers.Default) { for (l in got) heard.into(take, Mixer.window(l, own, clip.length), prefs.now.nudge) }
                val timing = withContext(Dispatchers.Default) { Mixer.timing(own, take, clip.length) }
                draw()
                state.update { it.copy(recorded = it.recorded + got.map { l -> l.id }, timing = timing) }
            } finally {
                mic = null
                projector.pause()
                if (heard == null) m.cancel()
            }
        }
    }

    private suspend fun draw() { drawn.value = withContext(Dispatchers.Default) { Mixer.peaks(take, 240) } }

    fun effect(effect: Effect, line: Int?) = state.update { b -> b.copy(effects = if (line != null) b.effects + (line to effect) else mine().associate { it.id to effect }) }
    fun shift(ms: Int) = state.update { it.copy(shift = ms.coerceIn(-500, 500)) }

    /** Drops a noise in where the clip is just now. */
    fun drop(pad: Pad) {
        val length = seat.show.value?.clip?.length ?: return
        val b = state.value
        // Heard aloud it would get into the microphone.
        if (b.doing != Doing.RECORDING && b.doing != Doing.COUNTING) scope.launch(Dispatchers.Default) { Projector.hear(pad) }
        if (b.drops.size < MOST_DROPS) state.update { it.copy(drops = it.drops + Drop(pad, projector.position.coerceIn(0, length))) }
    }

    fun undrop() = state.update { it.copy(drops = it.drops.dropLast(1)) }

    /** What the player hands in, with every effect. */
    private fun voice(show: Show, surprise: Boolean, to: File) {
        val b = state.value
        val own = show.linesOf(seat.me).filter { it.id in b.recorded }
        val effects = when (show.rules.effects) { EffectMode.OWN -> b.effects; EffectMode.OFF -> emptyMap(); EffectMode.SURPRISE -> if (surprise) show.surprise else emptyMap() }
        box.mkdirs()
        Mixer.voice(show.clip!!, own, take, effects, b.drops, b.shift.toLong(), to)
    }

    /** What is behind the voices, as a file. Made once for each clip. */
    private suspend fun ground(clip: Clip): File {
        ground?.let { (of, file) -> if (of == clip && file.exists()) return file }
        val video = pictures.value ?: throw Trouble("The clip is not on this phone yet.")
        val file = File(box, "ground.wav")
        runInterruptible(Dispatchers.IO) { box.mkdirs(); Decoder.ground(clip, video, bedFile.value, file) }
        ground = clip to file
        return file
    }

    /** Plays the player's own part as it will sound, all of it or one [line]. */
    fun listen(line: Line? = null, from: Long = 0) {
        val show = seat.show.value ?: return
        val clip = show.clip ?: return
        val video = pictures.value ?: return
        run(Doing.WORKING, line?.id) {
            val wav = File(box, "listen.wav")
            val g = ground(clip)
            withContext(Dispatchers.Default) { val v = File(box, "listen-voice.wav"); voice(show, surprise = false, v); Mixer.mix(g, listOf(v), wav); v.delete() }
            projector.load(video, wav, again = true)
            projector.volume = 1f
            state.update { it.copy(doing = Doing.PLAYING) }
            until((line?.from?.minus(300) ?: from).coerceAtLeast(0), line?.let { it.to + Mixer.AFTER } ?: Long.MAX_VALUE)
        }
    }

    /** Hands the take to the host, and says so. */
    fun submit() {
        val show = seat.show.value ?: return
        run(Doing.SENDING) {
            val wav = File(box, "mine.wav")
            withContext(Dispatchers.Default) { voice(show, surprise = true, wav) }
            seat.put(Files.take(show.round, seat.me), wav)
            seat.ask(Ask.Done(true, state.value.timing))
        }
    }

    /** The host puts all takes together. */
    private fun mix(show: Show) {
        val clip = show.clip ?: return
        run(Doing.WORKING) {
            try {
                val takes = show.players.map { File(box, Files.take(show.round, it.id)) }.filter { it.exists() }
                val video = pictures.value ?: throw Trouble("The clip is gone.")
                val wav = File(box, "mix.wav")
                val to = File(box, "${Files.dub(show.round)}.mp4")
                val g = ground(clip)
                withContext(Dispatchers.Default) { Mixer.mix(g, takes, wav) }
                studio.join(video, wav, to)
                wav.delete()
                keep(show, to)
                seat.ask(Ask.Mixed())
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Journal.note("Session", "The mix failed: $e")
                seat.ask(Ask.Mixed(if (e is Trouble) e.message else "The dub could not be put together."))
            }
        }
    }

    /** Once more, after something went wrong. */
    fun mixAgain() { seat.show.value?.takeIf { it.phase == Phase.MIX && seat.hosting }?.let(::mix) }

    /** A guest fetches the finished dub. */
    private fun collect(show: Show) = run(Doing.WORKING) {
        if (seat.hosting) return@run
        val to = File(box, "${Files.dub(show.round)}.mp4")
        var tries = 0
        while (true) try { seat.get(Files.dub(show.round), to); break } catch (e: IOException) { if (++tries > 4) throw e; delay(1_000L * tries) }
        keep(show, to)
    }

    private suspend fun keep(show: Show, file: File) {
        val clip = show.clip ?: return
        val dub = Dub("${clip.footage}-${System.currentTimeMillis()}", clip.title, show.players.filter { it.id in show.cast.values }.map { "${it.face} ${it.name}" }, System.currentTimeMillis(), clip.length)
        val poster = File(box, "poster.jpg").apply { delete() }
        runCatching { studio.poster(file, clip.length, poster) }
        withContext(Dispatchers.IO) { shelf.add(dub, file, poster) }
        finished.value = file
    }

    /** The host starts or stops the screening on all phones. */
    fun screen(on: Boolean, from: Long = projector.position) {
        val start = if (on && (projector.ended || from >= projector.length - 200)) 0 else from
        // A moment ahead, so that every phone is ready in time.
        seat.ask(Ask.Play(Cue(seat.now() + if (on) 1_200 else 0, start, on)))
    }

    fun close() {
        job?.cancel()
        scope.cancel()
        if (made) projector.close()
        seat.close()
    }

    companion object {
        /** How much of the clip runs before the first word. */
        const val LEAD = 2_500L
        const val MOST_DROPS = 40
    }
}
