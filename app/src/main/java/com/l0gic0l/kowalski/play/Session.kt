package com.l0gic0l.kowalski.play

import android.content.Context
import com.l0gic0l.kowalski.clip.Maker
import com.l0gic0l.kowalski.clip.Studio
import com.l0gic0l.kowalski.clip.Trouble
import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Caption
import com.l0gic0l.kowalski.data.Dub
import com.l0gic0l.kowalski.data.Guide
import com.l0gic0l.kowalski.data.Journal
import com.l0gic0l.kowalski.data.Line
import com.l0gic0l.kowalski.data.Prefs
import com.l0gic0l.kowalski.data.Shelf
import com.l0gic0l.kowalski.game.Ask
import com.l0gic0l.kowalski.game.Busy
import com.l0gic0l.kowalski.game.Cue
import com.l0gic0l.kowalski.game.EffectMode
import com.l0gic0l.kowalski.game.Phase
import com.l0gic0l.kowalski.game.ScriptMode
import com.l0gic0l.kowalski.game.Show
import com.l0gic0l.kowalski.net.Files
import com.l0gic0l.kowalski.post.Desk
import com.l0gic0l.kowalski.net.Seat
import com.l0gic0l.kowalski.sound.Decoder
import com.l0gic0l.kowalski.sound.Clean
import com.l0gic0l.kowalski.sound.Drop
import com.l0gic0l.kowalski.sound.Effect
import com.l0gic0l.kowalski.sound.Mixer
import com.l0gic0l.kowalski.sound.Noise
import com.l0gic0l.kowalski.sound.OwnNoise
import com.l0gic0l.kowalski.sound.Pad
import com.l0gic0l.kowalski.sound.Take
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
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

enum class Doing { NOTHING, COUNTING, RECORDING, /** A noise, and no line. */ NOISE, PLAYING, WORKING, SENDING }

/** What one player has made in this round, and what their phone is doing just now. */
data class Booth(
    val doing: Doing = Doing.NOTHING,
    /** The line that is being recorded or played; null for all of them. */
    val line: Int? = null,
    /** How near the first word is while [Doing.COUNTING], from 0 to 1. */
    val near: Float = 0f,
    /** What plays is the clip as it came, and not the dub. */
    val original: Boolean = false,
    val recorded: Set<Int> = emptySet(),
    val effects: Map<Int, Effect> = emptyMap(),
    /** How much higher or lower the voice is in a line, in semitones. */
    val pitches: Map<Int, Int> = emptyMap(),
    /** How much louder or quieter a line is, in decibels. */
    val louds: Map<Int, Int> = emptyMap(),
    /** How loud the clip is behind a line, in percent, where the player changed it. */
    val behind: Map<Int, Int> = emptyMap(),
    /** Lines with a recording from before the one that counts. */
    val older: Set<Int> = emptySet(),
    /** Lines of which an earlier recording goes to the outtakes. */
    val outs: Set<Int> = emptySet(),
    /** Counts every change of a recording, as nothing else here may tell one from the next. */
    val change: Int = 0,
    /** Recordings of an earlier time are back. */
    val back: Boolean = false,
    /** A noise that was made just now and has no name yet. */
    val fresh: OwnNoise? = null,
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
    /** Where recordings are kept until they are handed in, and what this phone would go on with; null keeps nothing. */ private val drafts: Drafts? = null, private val going: Draft? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val projector by lazy { Projector(context).also { made = true } }
    private var made = false

    private val state = MutableStateFlow(Booth())
    val booth: StateFlow<Booth> = state.asStateFlow()
    /** What was recorded, by line, so that one player can be two voices at the same time. */
    @Volatile private var takes = emptyMap<Int, Take>()
    /** What the last recording of each line took the place of. */
    private var olds = emptyMap<Int, Take>()
    /** Recordings that are not in the dub and that the player gives away. */
    private var outs = emptyMap<Int, Take>()
    /** Alone at a request nobody is there to show outtakes to. */
    val outtakes: Boolean get() = seat !is Desk
    /** The loudest of short pieces of all takes, to draw. */
    private val drawn = MutableStateFlow(FloatArray(0))
    val wave: StateFlow<FloatArray> = drawn.asStateFlow()
    /** How loud the clip is at each [Mixer.FINE] ms, and what is recorded, to lay one over the other. The second grows while somebody speaks. */
    private val drawnClip = MutableStateFlow(FloatArray(0))
    val clipWave: StateFlow<FloatArray> = drawnClip.asStateFlow()
    @Volatile var tape = FloatArray(0)
        private set
    val clean: Flow<Int> = prefs.state.map { it.clean }.distinctUntilChanged()
    private var mic: Mic? = null
    /** Whether a line is played as it was before anything is recorded for it. */
    val playsFirst: Boolean get() = prefs.now.playFirst
    val level: Float get() = mic?.level ?: 0f

    /** The pictures of the clip, once they are on this phone. */
    private val pictures = MutableStateFlow<File?>(null)
    val video: StateFlow<File?> = pictures.asStateFlow()
    private val bedFile = MutableStateFlow<File?>(null)
    private var ground: Pair<Clip, File>? = null
    private val grounding = Mutex()
    /** The round and phase that this phone is ready for. */
    private var entered: Pair<Int, Phase>? = null

    /** The sound of this round's dub. It plays with the pictures that are on this phone already. */
    private val finished = MutableStateFlow<File?>(null)
    val dub: StateFlow<File?> = finished.asStateFlow()
    /** The dub on the shelf, once it is one file that can be shared. */
    /** The video of the outtakes. */
    private val reeled = MutableStateFlow<File?>(null)
    val reel: StateFlow<File?> = reeled.asStateFlow()
    private val shelved = MutableStateFlow<Dub?>(null)
    val saved: StateFlow<Dub?> = shelved.asStateFlow()

    val noises by lazy { Noises(File(context.filesDir, "noises")) }

    private var job: Job? = null
    private var fetching: Job? = null

    init {
        scope.launch { seat.show.filterNotNull().map { it.clip }.distinctUntilChanged { a, b -> a?.footage == b?.footage && a?.id == b?.id }.collect { clip -> fetching?.cancel(); pictures.value = null; bedFile.value = null; ground = null; if (clip != null) fetch(clip) } }
        scope.launch { seat.show.filterNotNull().map { it.round to it.phase }.distinctUntilChanged().collect { enter() } }
        scope.launch {
            seat.show.filterNotNull().map { Triple(it.cue, it.phase >= Phase.SCREEN, it.outtakes) }.distinctUntilChanged().collectLatest { (cue, on, outtakes) ->
                if (!on) return@collectLatest
                if (outtakes != null) {
                    projector.load(reeled.filterNotNull().first())
                    projector.volume = if (seat.hosting || prefs.now.everyPhone) 1f else 0f
                    return@collectLatest projector.follow(outtakes, seat::now)
                }
                val file = finished.filterNotNull().first()
                projector.load(pictures.filterNotNull().first(), file)
                seat.ask(Ask.Seated(seat.show.value?.round ?: 0))
                projector.volume = if (seat.hosting || prefs.now.everyPhone) 1f else 0f
                if (cue != null) projector.follow(cue, seat::now)
            }
        }
        // What is recorded and chosen is on the disk a moment later, whatever happens to the app.
        scope.launch { state.map { it.copy(doing = Doing.NOTHING, line = null, near = 0f, original = false, trouble = null) }.distinctUntilChanged().collectLatest { b -> delay(300); keep(b) } }
        // The others see who records and how far everyone is.
        scope.launch { state.map { b -> (when (b.doing) { Doing.COUNTING, Doing.RECORDING -> Busy.RECORDING; Doing.PLAYING -> Busy.LISTENING; else -> Busy.NOTHING }) to b.recorded.size }.distinctUntilChanged().collect { (busy, got) -> if (seat.show.value?.phase == Phase.RECORD) seat.ask(Ask.State(busy, got)) } }
        scope.launch { seat.show.filterNotNull().map { s -> s.until?.takeIf { s.phase == Phase.RECORD && s.waiting.any { it.id == seat.me } && (s.turn == null || s.turn?.id == seat.me) } }.distinctUntilChanged().collectLatest { if (it != null) handInAt(it) } }
        scope.launch { seat.show.filterNotNull().map { it.round to it.reel }.distinctUntilChanged().collectLatest { (round, made) -> if (made && !seat.hosting) collectReel(round) } }
        if (seat.hosting) {
            scope.launch { seat.show.filterNotNull().map { it.outtakes }.distinctUntilChanged().collectLatest { if (it != null) { atTheEnd(); seat.ask(Ask.Outtakes(null)) } } }
            scope.launch { seat.show.filterNotNull().map { it.round to it.phase }.distinctUntilChanged().collectLatest { (_, phase) -> if (phase == Phase.SCREEN) premiere() } }
            scope.launch { seat.show.filterNotNull().map { it.until }.distinctUntilChanged().collectLatest { if (it != null) goOnAt(it) } }
        }
    }

    /** Hands in what there is when the time is over at [until]. */
    private suspend fun handInAt(until: Long) {
        delay((until - seat.now()).coerceAtLeast(0))
        if (state.value.doing == Doing.SENDING) return
        enough()
        withTimeoutOrNull(4_000) { state.first { it.doing != Doing.RECORDING && it.doing != Doing.COUNTING } }
        submit()
    }

    /** The host waits for nobody for long after the time is over at [until]. */
    private suspend fun goOnAt(until: Long) {
        // What is recorded needs a moment to be handed in, and what is written to arrive.
        delay((until - seat.now()).coerceAtLeast(0) + if (seat.show.value?.phase == Phase.RECORD) 15_000 else 1_000)
        while (seat.show.value?.until == until) { seat.ask(Ask.Next(seat.now())); delay(3_000) }
    }

    /** The host's phone begins once everybody has the dub, and goes on to the votes a moment after its end. */
    private suspend fun premiere() {
        finished.filterNotNull().first()
        withTimeoutOrNull(12_000) { seat.show.first { s -> s!!.present.all { it.seated } } }
        if (seat.show.value?.cue == null) screen(true, 0)
        atTheEnd { seat.show.value?.cue?.on == true }
        seat.ask(Ask.Next(seat.now()))
    }

    /** Returns a moment after what plays has come to its end, [on] purpose. */
    private suspend fun atTheEnd(on: () -> Boolean = { true }) {
        var over = 0
        while (over < 10) { delay(250); over = if (on() && projector.ended) over + 1 else 0 }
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
                    val video = if (seat.hosting) shelf.video(clip).takeIf { it.exists() } ?: throw Trouble("The clip is gone.") else race(clip) { p -> scope.launch { tell(p) } }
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

    /** The clip from YouTube, or from the host if YouTube refuses or takes long. */
    private suspend fun race(clip: Clip, onPart: (Float) -> Unit): File {
        shelf.footage(clip)?.let { return it }
        return coroutineScope {
            val best = MutableStateFlow(0f)
            fun part(p: Float) { if (p > best.value) { best.value = p; onPart(p) } }
            suspend fun fetched(f: suspend () -> File): Result<File> = try { Result.success(f()) } catch (e: IOException) { Result.failure(e) }
            val tube = async { fetched { maker.footage(clip, ::part) } }
            val host = async {
                val early = withTimeoutOrNull(PATIENCE) { tube.await() }
                if (early?.isSuccess == true) return@async early
                Journal.note("Session", "From the host too: ${early?.exceptionOrNull() ?: "YouTube takes long"}")
                val draft = File(box, "from-host.mp4")
                fetched { seat.get(Files.video(clip.footage), draft, ::part); draft }
            }
            // The first that has it wins. If one fails, the other is waited for.
            val first = select { tube.onAwait { it to true }; host.onAwait { it to false } }
            val got = if (first.first.isSuccess) first else if (first.second) host.await() to false else tube.await().let { t -> if (t.isSuccess) t to true else first }
            tube.cancelAndJoin(); host.cancel()
            val file = got.first.getOrThrow()
            if (got.second || file != File(box, "from-host.mp4")) file
            else withContext(Dispatchers.IO) { shelf.guest(clip).also { to -> to.parentFile?.mkdirs(); if (!file.renameTo(to)) file.copyTo(to, overwrite = true); shelf.trimGuests() } }
        }
    }

    /** Gets ready for the phase that the show is in, once. */
    private fun enter() {
        val show = seat.show.value ?: return
        val now = show.round to show.phase
        if (entered == now) return
        entered = now
        val phase = show.phase
        Journal.note("Session", "Round ${show.round}, $phase, ${if (seat.hosting) "host" else "guest"}")
        when (phase) {
            Phase.LOBBY -> { stop(); clear() }
            Phase.WRITE -> { clear(); show() }
            Phase.RECORD -> {
                stop(); clear(); show(); bringBack(show)
                // Needed for every dub that is listened to and for the last one, so better made now than waited for.
                show.clip?.let { clip -> scope.launch { pictures.filterNotNull().first(); try { ground(clip); drawnClip.value = withContext(Dispatchers.IO) { if (plain.exists()) Mixer.fine(plain) else FloatArray(0) } } catch (e: IOException) { Journal.note("Session", "No background yet: $e") } } }
            }
            Phase.MIX -> { stop(); if (seat.hosting) mix(show) }
            Phase.SCREEN -> if (!seat.hosting) collect(show)
            Phase.VOTE, Phase.RESULTS -> if (finished.value == null) collect(show)
        }
    }

    private fun clear() {
        takes = emptyMap()
        kept = emptyMap()
        tape = FloatArray(0)
        olds = emptyMap()
        outs = emptyMap()
        reeled.value = null
        drawn.value = FloatArray(0)
        state.value = Booth()
        finished.value = null
        shelved.value = null
    }

    /** The recordings that are on the disk as they are here. */
    private var kept = emptyMap<Int, Take>()
    private val keeping = Mutex()
    private fun keyOf(clip: Clip) = going?.key ?: "show ${clip.id}"

    /** Writes down what has changed since the last time. */
    private suspend fun keep(b: Booth) {
        val show = seat.show.value ?: return
        val clip = show.clip ?: return
        val now = takes
        if (drafts == null || show.phase != Phase.RECORD || now.isEmpty() || b.recorded.isEmpty()) return
        val new = now.filter { (l, t) -> kept[l] !== t }
        val words = clip.copy(lines = clip.lines.map { it.copy(text = show.textOf(it)) })
        val draft = (going ?: Draft(keyOf(clip), clip, 0, 0)).copy(
            clip = words, at = System.currentTimeMillis(), of = mine().size, takes = now.mapValues { it.value.at }, effects = b.effects, pitches = b.pitches, louds = b.louds, behind = b.behind,
            drops = b.drops.map { it.pad.label to it.at }, shift = b.shift, timing = b.timing, alone = seat.hosting && show.players.size == 1, rules = show.rules,
        )
        keeping.withLock { try { withContext(Dispatchers.IO + NonCancellable) { drafts.save(draft, new) }; kept = now } catch (e: IOException) { Journal.note("Session", "Not kept: $e") } }
    }

    private fun forget(clip: Clip) { drafts?.delete(keyOf(clip)) }

    /** Takes in what was recorded for the same lines before, and not handed in. */
    private fun bringBack(show: Show) {
        val clip = show.clip ?: return
        val d = drafts?.find(keyOf(clip)) ?: return
        val own = mine()
        scope.launch {
            val old = withContext(Dispatchers.IO) { drafts.takes(d, own) }
            // Whoever has begun already does not want it any more.
            if (old.isEmpty() || takes.isNotEmpty() || seat.show.value?.let { it.phase == Phase.RECORD && it.round == show.round } != true) return@launch
            takes = old
            kept = old
            val timing = look(clip, own)
            fun <T> Map<Int, T>.own() = filterKeys { k -> own.any { it.id == k } }
            val pads = Pad.entries + noises.all.value
            state.update { b -> b.copy(recorded = old.keys, effects = d.effects.own(), pitches = d.pitches.own(), louds = d.louds.own(), behind = d.behind.own(), shift = d.shift, timing = timing, drops = d.drops.mapNotNull { (n, at) -> pads.firstOrNull { it.label == n }?.let { Drop(it, at) } }, back = true) }
        }
    }

    /** Throws all recordings of this round away. */
    fun afresh() { stop(); seat.show.value?.clip?.let(::forget); clear(); show() }

    /** Puts the clip on the screen, with its own sound. */
    private fun show() { pictures.value?.let { projector.load(it) } }

    private fun run(doing: Doing, line: Int? = null, f: suspend () -> Unit) {
        val before = job
        job = scope.launch {
            before?.cancelAndJoin()
            state.update { it.copy(doing = doing, line = line, trouble = null, original = false, near = 0f) }
            try {
                f()
            } catch (e: CancellationException) {
                Journal.note("Session", "$doing was stopped: ${e.message}")
                throw e
            } catch (e: IOException) {
                Journal.note("Session", "$doing failed: $e")
                state.update { it.copy(trouble = if (e is Trouble) e.message else "The connection broke off. Try again.") }
            } finally {
                state.update { it.copy(doing = Doing.NOTHING, line = null, original = false) }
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
            state.update { it.copy(original = true) }
            until(line?.let { (it.from - AROUND).coerceAtLeast(0) } ?: from, line?.let { it.to + AROUND / 3 } ?: Long.MAX_VALUE)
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

    /**
     * Records [line], or all of the player's lines in one go, without those that would be said at the same time as another. What was there before is replaced once it is over. With
     * [again] it is played at once, as it will sound. The clip runs into the line with its own sound, so nobody has to count.
     */
    fun record(line: Line? = null, again: Boolean = false) {
        // Whoever is quicker than the news of the new phase would lose what they record to it.
        enter()
        val clip = seat.show.value?.clip ?: return
        val video = pictures.value ?: return
        val own = mine()
        val lines = if (line != null) listOf(line) else Mixer.apart(own)
        if (lines.isEmpty()) return
        run(Doing.COUNTING, line?.id) {
            asked.value = false
            val guide = when (prefs.now.guide) { Guide.ALWAYS -> true; Guide.NEVER -> false; Guide.HEADPHONES -> Mic.headphones(context) }
            val from = lines.minOf { Mixer.window(it, own, clip.length).first }
            val to = lines.maxOf { Mixer.window(it, own, clip.length).last }
            // The microphone is open a little before that, for whoever is early.
            val speak = (lines.minOf { it.from } - Mixer.BEFORE).coerceAtLeast(from)
            val lead = (speak - LEAD).coerceIn(0, from)
            val before = seat.show.value?.let { sofar(it) }
            // Always written anew under the same name, so the player must not take it for what it has already.
            val guided = if (before == null && guide) seat.show.value?.let { runIn(it, lines, lead, speak, to) } else null
            projector.load(video, before ?: guided, again = guided != null)
            // Without headphones it is silent as soon as the microphone counts.
            fun mute() { val v = if (guide || projector.position < from - HUSH) 1f else 0f; if (projector.volume != v) projector.volume = v }
            projector.seek(lead)
            projector.volume = if (guide || lead < from - HUSH) 1f else 0f
            if (!projector.ready()) throw Trouble("The clip does not play on this phone.")
            // A clip that begins with a word gives no time to breathe in, so its first picture waits.
            val wait = (BREATH - (speak - lead)).coerceAtLeast(0)
            val whole = (wait + speak - lead).toFloat()
            var still = wait
            while (still > 0) { state.update { it.copy(near = (wait - still) / whole) }; val step = minOf(50L, still); delay(step); still -= step }
            val m = Mic(to - lead + 4_000)
            mic = m
            val seen = ArrayList<Pair<Long, Long>>()
            var heard: Heard? = null
            // Drawn as it comes in, over what was there before.
            val live = tape.copyOf((clip.length / Mixer.FINE).toInt() + 1).also { it.fill(0f, (from / Mixer.FINE).toInt(), ((to / Mixer.FINE).toInt() + 1).coerceAtMost(it.size)) }
            tape = live
            var drawnTo = (from / Mixer.FINE).toInt()
            try {
                m.start()
                projector.play()
                val began = System.nanoTime()
                while (projector.position < to && !projector.ended && !asked.value) {
                    delay(20)
                    val now = System.nanoTime()
                    val at = projector.position
                    if (projector.player.isPlaying && now - began > 300_000_000) seen += now to at
                    mute()
                    val here = (at / Mixer.FINE).toInt().coerceAtMost(live.lastIndex)
                    if (here - drawnTo > 60) drawnTo = here
                    while (drawnTo <= here) live[drawnTo++] = m.level
                    if (at < speak) state.update { it.copy(near = (1 - (speak - at) / whole).coerceIn(0f, 1f)) } else if (state.value.doing == Doing.COUNTING) state.update { it.copy(doing = Doing.RECORDING, near = 0f) }
                    if (now - began > (to - lead + 15_000) * 1_000_000) break
                }
                val end = projector.position
                Journal.note("Session", "Recorded $from to $to and ended at $end after ${(System.nanoTime() - began) / 1_000_000} ms from $lead, over ${projector.ended}, asked ${asked.value}")
                heard = withContext(Dispatchers.IO) { m.stop(seen) }
                projector.pause()
                val got = lines.filter { it.from < end }
                val new = withContext(Dispatchers.Default) { got.associate { it.id to heard.cut(Mixer.window(it, own, clip.length), prefs.now.nudge) } }
                olds = olds + takes.filterKeys { it in new }
                takes = takes + new
                val timing = look(clip, own)
                state.update { it.copy(recorded = it.recorded + new.keys, older = olds.keys, timing = timing, change = it.change + 1) }
            } finally {
                mic = null
                projector.pause()
                if (heard == null) { m.cancel(); tape = Mixer.fine(Mixer.flat(own, takes, clip.length)) }
            }
            if (again && line != null && line.id in state.value.recorded) hear(line, 0)
        }
    }

    /** Draws what is recorded, and says how well it sits. */
    private suspend fun look(clip: Clip, own: List<Line>): Int = withContext(Dispatchers.Default) { val all = Mixer.flat(own, takes, clip.length); tape = Mixer.fine(all); drawn.value = Mixer.peaks(all, 240); Mixer.timing(own, all, clip.length) }

    /** Changes the recording of [line] for the one before it, and with a second call back again. */
    fun swap(line: Line) {
        val clip = seat.show.value?.clip ?: return
        if (!state.value.idle || line.id !in olds) return
        run(Doing.WORKING, line.id) {
            val now = takes[line.id]
            takes = takes + (line.id to olds.getValue(line.id))
            olds = if (now != null) olds + (line.id to now) else olds - line.id
            val timing = look(clip, mine())
            state.update { it.copy(older = olds.keys, timing = timing, change = it.change + 1) }
            hear(line, 0)
        }
    }

    /** Gives the recording from before the one that counts for [line] to the outtakes, or takes it back. */
    fun giveAway(line: Line) {
        val old = olds[line.id]
        if (line.id in outs) outs = outs - line.id else if (old != null && outs.size < Show.MOST_OUTS) outs = outs + (line.id to old)
        state.update { it.copy(outs = outs.keys) }
    }

    /**
     * What is heard while [lines] are recorded: the clip as it came up to [speak], and then what will be behind the voice, with what
     * the player has said already at the same time. They speak to that like to somebody else.
     */
    private suspend fun runIn(show: Show, lines: List<Line>, lead: Long, speak: Long, to: Long): File? {
        val clip = clip(show) ?: return null
        val other = show.linesOf(seat.me).filter { l -> l.id in state.value.recorded && lines.none { it.id == l.id } && lines.any { it.meets(l) } }.map { it.id }.toSet()
        val part = lead..to + 1_000
        val out = File(box, "run-in.wav")
        val g = ground(clip)
        withContext(Dispatchers.Default) {
            val v = File(box, "run-in-voice.wav")
            val under = File(box, "run-in-ground.wav")
            if (other.isNotEmpty()) voice(show, surprise = false, v, part, only = other)
            Mixer.mix(g, if (other.isEmpty()) emptyList() else listOf(v), under, part, Mixer.behind(clip))
            // A clip without any sound of its own has nothing to run in with.
            if (plain.exists()) Mixer.splice(plain, under, speak, out, part) else under.copyTo(out, overwrite = true)
            v.delete(); under.delete()
        }
        return out
    }

    /** Records a noise that the player makes, until [enough] or for [MOST_NOISE] ms, and keeps it. */
    fun noise() = run(Doing.NOISE) {
        asked.value = false
        val m = Mic(MOST_NOISE)
        mic = m
        var heard: Heard? = null
        try {
            m.start()
            withTimeoutOrNull(MOST_NOISE) { asked.first { it } }
            heard = withContext(Dispatchers.IO) { m.stop(emptyList()) }
        } finally {
            mic = null
            if (heard == null) m.cancel()
        }
        val sound = withContext(Dispatchers.Default) { heard.all().let { x -> val y = Clean.on(FloatArray(x.size) { x[it] / 32768f }, prefs.now.clean); Mixer.noise(ShortArray(x.size) { (y[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() }) } } ?: throw Trouble("The microphone heard nothing. Try again, a bit louder.")
        val made = withContext(Dispatchers.IO) { noises.add(sound) }
        state.update { it.copy(fresh = made) }
        scope.launch(Dispatchers.Default) { Projector.hear(made) }
    }

    fun effect(effect: Effect, line: Int) = state.update { b -> b.copy(effects = b.effects + (line to effect)) }
    fun pitch(semitones: Int, line: Int) = state.update { b -> b.copy(pitches = b.pitches + (line to semitones.coerceIn(-Effect.MOST_PITCH, Effect.MOST_PITCH))) }
    fun loud(decibels: Int, line: Int) = state.update { b -> b.copy(louds = b.louds + (line to decibels.coerceIn(-MOST_LOUD, MOST_LOUD))) }
    /** How much of a steady noise is taken out of all recordings of this phone. */
    fun clean(much: Int) = prefs.change { copy(clean = much.coerceIn(0, 100)) }
    /** How loud the clip is behind [line], in [percent]. */
    fun behind(percent: Int, line: Int) = state.update { b -> b.copy(behind = b.behind + (line to percent.coerceIn(0, 100))) }
    /** Gives all lines of this player the effect and the pitch of [line]. */
    fun spread(line: Int) = state.update { b -> b.copy(effects = mine().associate { it.id to (b.effects[line] ?: Effect.NONE) }, pitches = mine().associate { it.id to (b.pitches[line] ?: 0) }) }
    /** Lets the player hear what they have just changed about [line], if they want that. */
    fun taste(line: Line) { val b = state.value; if (prefs.now.tryEffects && line.id in b.recorded && (b.idle || b.doing == Doing.WORKING)) listen(line) }
    fun shift(ms: Int) = state.update { it.copy(shift = ms.coerceIn(-500, 500)) }

    /** The noise that was made just now gets a [name], or goes again without one. */
    fun name(name: String?) { val made = state.value.fresh ?: return; if (name == null) noises.delete(made) else noises.rename(made, name); state.update { it.copy(fresh = null) } }

    /** Drops a noise in where the clip is just now. */
    fun drop(pad: Noise) {
        val length = seat.show.value?.clip?.length ?: return
        val b = state.value
        // Heard aloud it would get into the microphone.
        if (b.doing != Doing.RECORDING && b.doing != Doing.NOISE && b.doing != Doing.COUNTING) scope.launch(Dispatchers.Default) { Projector.hear(pad) }
        if (b.drops.size < MOST_DROPS) state.update { it.copy(drops = it.drops + Drop(pad, projector.position.coerceIn(0, length))) }
    }

    fun undrop() = state.update { it.copy(drops = it.drops.dropLast(1)) }

    /** What the player hands in, with every effect. */
    private fun voice(show: Show, surprise: Boolean, to: File, part: LongRange? = null, /** Without the noises, these lines alone. */ only: Set<Int>? = null) {
        val b = state.value
        val own = show.linesOf(seat.me).filter { it.id in b.recorded }
        val now = if (only == null) takes else takes.filterKeys { it in only }
        val effects = when (show.rules.effects) { EffectMode.OWN -> b.effects; EffectMode.OFF -> emptyMap(); EffectMode.SURPRISE -> if (surprise) show.surprise else emptyMap() }
        box.mkdirs()
        Mixer.voice(show.clip!!, own, now, effects, if (only == null) b.drops else emptyList(), b.shift.toLong(), to, part, if (show.rules.effects == EffectMode.OWN) b.pitches else emptyMap(), b.louds, prefs.now.clean)
    }

    /** The clip of [show] with what the player has changed about its sound and not handed in yet. */
    private fun clip(show: Show): Clip? = show.clip?.hushed(state.value.behind)
    /** The sound the clip came with. */
    private val plain get() = File(box, "plain.wav")

    /** What is behind the voices, as a file. Made once for each clip. How loud it is anywhere comes in only when it is mixed, as that changes often. */
    private suspend fun ground(of: Clip): File = grounding.withLock {
        val clip = of.copy(lines = of.lines.filter { !it.cover }.map { it.copy(behind = 100) })
        ground?.let { (of, file) -> if (of == clip && file.exists()) return@withLock file }
        val video = pictures.value ?: throw Trouble("The clip is not on this phone yet.")
        val file = File(box, "ground.wav")
        runInterruptible(Dispatchers.IO) { box.mkdirs(); Decoder.ground(clip, video, bedFile.value, file, plain) }
        ground = clip to file
        file
    }

    /** When they take turns: the dub with all voices before this player's, as a file. */
    private suspend fun sofar(show: Show): File? {
        val clip = show.clip ?: return null
        val takes = before(show).ifEmpty { return null }
        val to = File(box, "sofar-${show.round}-${takes.size}.wav")
        if (!to.exists()) { val g = ground(clip); val draft = File(box, "sofar.wav"); withContext(Dispatchers.Default) { Mixer.mix(g, takes, draft, behind = Mixer.behind(clip)) }; draft.renameTo(to) }
        return to
    }

    /** What the players before this one have recorded, fetched if it is not here yet. */
    private suspend fun before(show: Show): List<File> = if (!show.rules.turns) emptyList() else show.players.filter { it.done && it.id != seat.me && it.id in show.cast.values }.mapNotNull { p ->
        val name = Files.take(show.round, p.id)
        val file = File(box, name)
        // Whoever was passed over has handed nothing in.
        if (file.exists()) file else if (seat.hosting) null else try { val draft = File(box, "$name.draft"); seat.get(name, draft); draft.renameTo(file); file } catch (e: IOException) { Journal.note("Session", "Without the voice of ${p.id}: $e"); null }
    }

    /** Plays the player's own part as it will sound, all of it or one [line]. */
    fun listen(line: Line? = null, from: Long = 0) = run(Doing.WORKING, line?.id) { hear(line, from) }

    private suspend fun hear(line: Line?, from: Long) {
        val show = seat.show.value ?: return
        val clip = clip(show) ?: return
        val video = pictures.value ?: return
        state.update { it.copy(doing = Doing.WORKING) }
        // Of a long clip only what will be heard is mixed.
        val part = line?.let { Mixer.window(it, mine(), clip.length) }
        val wav = File(box, "listen.wav")
        val g = ground(clip)
        val others = before(show)
        withContext(Dispatchers.Default) { val v = File(box, "listen-voice.wav"); voice(show, surprise = false, v, part?.let { it.first..it.last + 1_000 }); Mixer.mix(g, others + v, wav, part?.let { it.first..it.last + 1_000 }, Mixer.behind(clip)); v.delete() }
        projector.load(video, wav, again = true)
        projector.volume = 1f
        state.update { it.copy(doing = Doing.PLAYING) }
        until(part?.first ?: from, part?.last ?: Long.MAX_VALUE)
    }

    /** Hands the take to the host, and says so. */
    fun submit() {
        val show = seat.show.value ?: return
        run(Doing.SENDING) {
            val wav = File(box, "mine.wav")
            withContext(Dispatchers.Default) { voice(show, surprise = true, wav) }
            patiently { seat.put(Files.take(show.round, seat.me), wav) }
            val given = handOuts(show)
            // Said again if it was lost on the way, as the others wait for it.
            repeat(5) {
                seat.ask(Ask.Done(true, state.value.timing, state.value.behind, given))
                if (withTimeoutOrNull(4_000) { seat.show.first { s -> s?.phase != Phase.RECORD || s.round != show.round || s.player(seat.me)?.done == true } } != null) return@run
            }
            throw Trouble("The host does not answer. Hand it in once more.")
        }
    }

    /** Hands in what goes to the outtakes, and says which lines that are. The show goes on without them if that fails. */
    private suspend fun handOuts(show: Show): Set<Int> {
        val some = outs
        val clip = show.clip ?: return emptySet()
        if (some.isEmpty()) return emptySet()
        val wav = File(box, "outs.wav")
        return try {
            withContext(Dispatchers.Default) { Mixer.voice(clip, show.linesOf(seat.me).filter { it.id in some }, some, emptyMap(), emptyList(), 0, wav, clean = prefs.now.clean) }
            seat.put(Files.outs(show.round, seat.me), wav)
            some.keys
        } catch (e: IOException) { Journal.note("Session", "Without outtakes: $e"); emptySet() } finally { wav.delete() }
    }

    /** Tries [f] again a few times, as the Wi-Fi of a phone can be gone for a moment. */
    private suspend fun patiently(f: suspend () -> Unit) {
        var tries = 0
        while (true) try { return f() } catch (e: IOException) { if (++tries > 5) throw e; Journal.note("Session", "Once more after: $e"); delay(1_000L * tries) }
    }

    /** The host puts all takes together. */
    private fun mix(show: Show) {
        val clip = show.clip ?: return
        run(Doing.WORKING) {
            try {
                val takes = show.players.map { File(box, Files.take(show.round, it.id)) }.filter { it.exists() }
                val video = pictures.value ?: throw Trouble("The clip is gone.")
                val wav = File(box, "mix.wav")
                val to = File(box, "${Files.dub(show.round)}.m4a")
                val g = ground(clip)
                withContext(Dispatchers.Default) { Mixer.mix(g, takes, wav, behind = Mixer.behind(clip)) }
                studio.pack(wav, to)
                wav.delete()
                seat.ask(Ask.Mixed())
                finished.value = to
                keep(show, video, to) { makeReel(show, clip, video, g) }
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
        val to = File(box, "${Files.dub(show.round)}.m4a")
        patiently { seat.get(Files.dub(show.round), to) }
        val video = pictures.filterNotNull().first()
        finished.value = to
        keep(show, video, to)
    }

    /** Makes one file of the pictures and the [sound] for the shelf, while the premiere begins. It is finished even if the player leaves. */
    private fun keep(show: Show, video: File, sound: File, then: suspend () -> Unit = {}) {
        val clip = show.clip ?: return
        val used = drafts?.find(keyOf(clip))?.at
        scope.launch(NonCancellable) {
            val file = File(box, "shelf-${show.round}.mp4")
            val poster = File(box, "poster-${show.round}.jpg")
            try {
                studio.join(video, sound, file)
                val dub = Dub("${clip.footage}-${System.currentTimeMillis()}", clip.title, show.players.filter { it.id in show.cast.values }.map { "${it.face} ${it.name}" }, System.currentTimeMillis(), clip.length, captionsOf(show), eveningOf(show), show.name)
                runCatching { studio.poster(file, clip.length, poster) }
                withContext(Dispatchers.IO) { shelf.add(dub, file, poster) }
                // Only now is there nothing left to lose. The next round may have recorded something for the same clip already.
                if (drafts?.find(keyOf(clip))?.at == used) forget(clip)
                if (seat.show.value?.round == show.round) shelved.value = dub
            } catch (e: IOException) {
                Journal.note("Session", "The dub did not get onto the shelf: $e")
                state.update { it.copy(trouble = "The dub could not be saved on this phone.") }
            } finally { withContext(Dispatchers.IO) { file.delete(); poster.delete() } }
            // One after the other, as phones have few encoders.
            then()
        }
    }

    /** The host makes one video of the outtakes, while the others watch the dub. */
    private suspend fun makeReel(show: Show, clip: Clip, video: File, ground: File) {
        val pieces = Reel.pieces(show).filter { File(box, Files.outs(show.round, it.player)).exists() }
        if (show.outs.isEmpty()) return
        val wav = File(box, "reel-${show.round}.wav")
        val file = File(box, "${Files.reel(show.round)}.mp4")
        val made = try {
            if (pieces.isEmpty()) throw IOException("No takes")
            withContext(Dispatchers.Default) { Reel.sound(pieces, File(box, "piece.wav"), wav) { p, to -> Mixer.mix(ground, listOf(File(box, Files.outs(show.round, p.player))), to, p.from..p.to, Mixer.behind(clip)) } }
            studio.reel(video, pieces.map { it.from..it.to }, wav, file)
            if (seat.show.value?.round == show.round) reeled.value = file
            shelveReel(show, file)
            true
        } catch (e: IOException) { Journal.note("Session", "No outtakes: $e"); false } finally { withContext(Dispatchers.IO) { wav.delete() } }
        seat.ask(Ask.Reel(show.round, made))
    }

    /** A guest fetches the outtakes. */
    private suspend fun collectReel(round: Int) {
        val show = seat.show.value ?: return
        val to = File(box, "${Files.reel(round)}.mp4")
        try {
            patiently { seat.get(Files.reel(round), to) }
            reeled.value = to
            shelveReel(show, to)
        } catch (e: IOException) { Journal.note("Session", "The outtakes did not come: $e") }
    }

    /** Keeps the outtakes beside the dubs of the evening. */
    private suspend fun shelveReel(show: Show, file: File) {
        val clip = show.clip ?: return
        val length = studio.length(file).takeIf { it > 0 } ?: throw Trouble("The outtakes do not play on this phone.")
        val poster = File(box, "poster-reel-${show.round}.jpg")
        runCatching { studio.poster(file, length, poster) }
        val now = System.currentTimeMillis()
        withContext(Dispatchers.IO + NonCancellable) {
            shelf.add(Dub("${clip.footage}-$now", "Outtakes: ${clip.title}", Reel.pieces(show).mapNotNull { show.player(it.player) }.distinct().map { "${it.face} ${it.name}" }, now, length, emptyList(), eveningOf(show), show.name), file, poster)
            poster.delete()
        }
    }

    private fun eveningOf(show: Show) = show.evening?.filter { it.isLetterOrDigit() || it == '-' }?.take(40)?.ifEmpty { null }

    /** The host starts or stops the screening on all phones. */
    fun screen(on: Boolean, from: Long = projector.position) {
        val start = if (on && (projector.ended || from >= projector.length - 200)) 0 else from
        // A moment ahead, so that every phone is ready in time.
        seat.ask(Ask.Play(Cue(seat.now() + if (on) 1_200 else 0, start, on)))
    }

    /** The host shows the outtakes on all phones, or goes back to the results. */
    fun showOuttakes(on: Boolean) = seat.ask(Ask.Outtakes(if (on) Cue(seat.now() + 1_200, 0, true) else null))

    /** Ends this player's part. What was recorded last may not be on the disk yet, and is written unless [done], when it has been handed in. */
    fun close(done: Boolean = false) {
        job?.cancel()
        scope.cancel()
        val last = state.value
        if (!done) CoroutineScope(Dispatchers.IO).launch { keep(last) }
        if (made) projector.close()
        seat.close()
    }

    companion object {
        /** How much of the clip runs before the first word. */
        const val LEAD = 2_500L
        /** Of a clip that begins with a word the first picture waits, so that there is this much time to breathe in. */
        const val BREATH = 1_000L
        /** How much is heard before a line when its original plays. */
        private const val AROUND = 900L
        /** So long before the microphone counts the speaker is silent, as sound lingers. */
        private const val HUSH = 150L
        const val MOST_DROPS = 40
        /** As much as a line can be made louder or quieter, in decibels. */
        const val MOST_LOUD = 12
        /** The longest noise of one's own, in ms. */
        const val MOST_NOISE = 5_000L
        /** After this long the clip is fetched from the host as well, in ms. */
        const val PATIENCE = 10_000L
    }
}

/** The words of the dub. When everybody made something up, nobody knows them. */
internal fun captionsOf(show: Show): List<Caption> = show.clip?.lines.orEmpty().filter { it.sound || show.rules.script != ScriptMode.IMPROVISE }.map { Caption(it.from, it.to, show.said(it).trim(), show.player(show.cast[it.id])?.seat) }.filter { it.text.isNotEmpty() }
