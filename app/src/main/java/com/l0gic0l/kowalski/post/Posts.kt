package com.l0gic0l.kowalski.post

import com.l0gic0l.kowalski.clip.Maker
import com.l0gic0l.kowalski.clip.Studio
import com.l0gic0l.kowalski.clip.Trouble
import com.l0gic0l.kowalski.data.AppJson
import com.l0gic0l.kowalski.data.Caption
import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Dub
import com.l0gic0l.kowalski.data.Journal
import com.l0gic0l.kowalski.data.Line
import com.l0gic0l.kowalski.data.Pack
import com.l0gic0l.kowalski.data.Shelf
import com.l0gic0l.kowalski.data.idOf
import com.l0gic0l.kowalski.data.replaceText
import com.l0gic0l.kowalski.sound.Decoder
import com.l0gic0l.kowalski.sound.Mixer
import com.l0gic0l.kowalski.sound.millis
import com.l0gic0l.kowalski.sound.samples
import com.l0gic0l.kowalski.sound.Wav
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** What one person recorded for a request: all of the voices [roles], in one file. */
@Serializable
data class Answer(val request: String, val who: String, val name: String, val face: String, val roles: Set<Int>, val at: Long = 0, val timing: Int = 0, /** How loud the clip is behind some of the lines, in percent. */ val behind: Map<Int, Int> = emptyMap())

/** A clip that goes round until every voice has been recorded. */
@Serializable
data class Request(
    val id: String, val clip: Clip, /** Who asks. */ val from: String, val face: String = "", val made: Long = 0,
    val answers: List<Answer> = emptyList(),
    /** Whether this phone sent it out and puts it together. */ val mine: Boolean = false,
    /** Where it came from over Wi-Fi, and where the answer can go. */ val address: String? = null, val port: Int = 0,
    /** The finished dub. */ val dub: String? = null, /** An answer that was handed in. */ val sent: Boolean = false,
) {
    /** Voices with something to say. */
    val roles: List<Int> get() = clip.parts.map { it.role }.distinct().sorted()
    val open: List<Int> get() = roles.filter { r -> answers.none { r in it.roles } }
    /** The last letters of its name in the local network. */
    val mark: String get() = idOf(id).take(6)
}

/**
 * Requests to dub a clip, each in a folder of its own. They travel as files, by any messenger or over Wi-Fi, and so do
 * the answers. Nobody has to be there at the same time.
 */
class Posts(private val at: File, private val shelf: Shelf, private val maker: Maker, private val studio: Studio, private val scratch: File) {
    private val list = MutableStateFlow(at.listFiles().orEmpty().mapNotNull { runCatching { AppJson.decodeFromString(Request.serializer(), File(it, OWN).readText()) }.getOrNull() }.sortedByDescending { it.made })
    val all: StateFlow<List<Request>> = list.asStateFlow()
    private val mixing = Mutex()

    fun request(id: String): Request? = all.value.firstOrNull { it.id == id }
    fun folder(r: Request) = File(at, idOf(r.id))
    fun bed(r: Request) = File(folder(r), BED)
    /** The pictures, for a clip that YouTube does not have. */
    fun video(r: Request) = File(folder(r), VIDEO)
    fun take(r: Request, a: Answer) = File(folder(r), "take-${idOf(a.who)}.wav")

    @Synchronized private fun save(r: Request) {
        File(folder(r), OWN).replaceText(AppJson.encodeToString(Request.serializer(), r))
        list.update { a -> (a.filter { it.id != r.id } + r).sortedByDescending { it.made } }
    }
    @Synchronized private fun change(id: String, f: Request.() -> Request): Request? = request(id)?.f()?.also(::save)

    fun delete(r: Request) { list.update { a -> a.filter { it.id != r.id } }; folder(r).deleteRecursively() }

    /** A new request for [clip] as it is now. Later changes of the clip do not reach it. */
    suspend fun ask(clip: Clip, from: String, face: String): Request = withContext(Dispatchers.IO) {
        if (clip.parts.isEmpty()) throw Trouble("This clip has no lines to dub.")
        val r = Request(UUID.randomUUID().toString(), clip.tidy(), from, face, System.currentTimeMillis(), mine = true)
        folder(r).mkdirs()
        shelf.bed(clip).takeIf { it.exists() }?.copyTo(bed(r), overwrite = true)
        if (clip.link == null) shelf.video(clip).copyTo(video(r), overwrite = true)
        r.also(::save)
    }

    /** Writes the request with all recordings that are there, so that anybody can go on with it. */
    fun write(r: Request, to: OutputStream) = Pack.write(to, Pack.REQUEST, AppJson.encodeToString(Request.serializer(), r.copy(mine = false, address = null, port = 0, dub = null, sent = false)), (listOf(BED to bed(r), VIDEO to video(r)) + r.answers.map { a -> take(r, a).let { it.name to it } }).filter { it.second.exists() }.toMap())

    /** Writes the answer [a] alone, for somebody who has the request. */
    fun write(r: Request, a: Answer, to: OutputStream) = Pack.write(to, Pack.ANSWER, AppJson.encodeToString(Answer.serializer(), a), mapOf(TAKE to take(r, a)))

    /** Takes in the request that was unpacked into [box], or what is new in it if it is here already. */
    fun openRequest(box: File, address: String? = null, port: Int = 0): Request {
        val r = Pack.text(Request.serializer(), box, Pack.REQUEST)
        val old = request(r.id)
        if (old != null) {
            if (!old.mine && address != null) change(old.id) { copy(address = address, port = port) }
        } else {
            if (r.clip.length !in Clip.SHORTEST..Clip.LONGEST || r.clip.tidy().parts.isEmpty()) throw Trouble("There is nothing to dub in that request.")
            val new = r.copy(clip = r.clip.tidy(), from = r.from.take(20), face = r.face.take(16), made = System.currentTimeMillis(), answers = emptyList(), mine = false, address = address, port = port, dub = null, sent = false)
            folder(new).mkdirs()
            for (n in listOf(BED, VIDEO)) File(box, n).takeIf { it.exists() }?.copyTo(File(folder(new), n), overwrite = true)
            if (new.clip.link == null && !video(new).exists()) { folder(new).deleteRecursively(); throw Trouble("The video is missing in that request.") }
            save(new)
        }
        for (a in r.answers.sortedBy { it.at }.take(MOST_ANSWERS)) {
            val wav = File(box, "take-${idOf(a.who)}.wav").takeIf { it.exists() } ?: continue
            // Of two recordings of one voice the newer one counts, whichever way it came.
            val here = request(r.id)!!.answers.filter { it.at >= a.at }
            val news = a.roles - here.flatMap { it.roles }.toSet()
            if (news.isEmpty() || here.any { it.who == a.who }) continue
            try { check(wav); silence(r.clip, wav, a.roles, news); answer(r.id, a.copy(roles = news), wav, a.at) } catch (e: IOException) { Journal.note("Posts", "A recording in the request was left out: $e") }
        }
        return request(r.id)!!
    }

    /** Takes in the answer that was unpacked into [box]. Whoever has the request can do that. */
    fun openAnswer(box: File): Request {
        val a = Pack.text(Answer.serializer(), box, Pack.ANSWER)
        val r = request(a.request) ?: throw Trouble("Open the request first that this recording belongs to. It is not on this phone.")
        val wav = File(box, TAKE)
        check(wav)
        return answer(r.id, a, wav)
    }

    private fun check(wav: File) = try { Wav.Reader(wav).use { if (it.channels != 1) throw IOException("Two channels") } } catch (e: IOException) { throw Trouble("The recording in that file is damaged.", e) }

    /** Adds [a] with its recording. Whatever others recorded for the same voices goes, and their other voices stay. */
    fun answer(id: String, a: Answer, wav: File, at: Long = System.currentTimeMillis()): Request {
        val r = request(id) ?: throw Trouble("The request is gone.")
        val tidy = a.copy(request = id, name = a.name.take(20).ifBlank { "Somebody" }, face = a.face.take(16), roles = a.roles.intersect(r.roles.toSet()), at = at.coerceAtMost(System.currentTimeMillis()), timing = a.timing.coerceIn(0, 100))
        if (tidy.roles.isEmpty()) throw Trouble("There is no voice of this clip in that recording.")
        folder(r).mkdirs()
        val others = r.answers.filter { it.who != tidy.who }
        for (o in others) { val left = o.roles - tidy.roles; if (left.isNotEmpty() && left != o.roles) silence(r.clip, take(r, o), o.roles, left) }
        wav.copyTo(take(r, tidy), overwrite = true)
        val kept = others.map { it.copy(roles = it.roles - tidy.roles) }.filter { it.roles.isNotEmpty() }
        val new = change(id) { copy(answers = kept + tidy, dub = null, sent = false) } ?: throw Trouble("The request is gone.")
        others.filter { o -> kept.none { it.who == o.who } }.forEach { take(r, it).delete() }
        return new
    }

    /** Leaves only the voices [left] in the recording [wav] of the voices [all]. */
    private fun silence(clip: Clip, wav: File, all: Set<Int>, left: Set<Int>) {
        if (all == left) return
        val own = clip.parts.filter { it.role in all }
        val stay = own.filter { it.role in left }.map { Mixer.window(it, own, clip.length) }
        val x = Wav.read(wav)
        for (l in own) if (l.role !in left) { val w = Mixer.window(l, own, clip.length); for (i in samples(w.first) until samples(w.last).coerceAtMost(x.data.size)) if (stay.none { millis(i) in it }) x.data[i] = 0 }
        val draft = File(wav.path + ".new")
        Wav.write(draft, x)
        if (!draft.renameTo(wav)) throw IOException("No room for a recording")
    }

    fun remove(r: Request, a: Answer) { change(r.id) { copy(answers = answers - a, dub = null) }; take(r, a).delete() }
    fun sent(id: String) { change(id) { copy(sent = true) } }

    /** Puts all recordings together. Voices that nobody dubbed keep their own sound. */
    suspend fun combine(id: String, tell: (Float) -> Unit = {}): Dub = mixing.withLock {
        val r = request(id) ?: throw Trouble("The request is gone.")
        if (r.answers.isEmpty()) throw Trouble("Nobody has recorded anything yet.")
        val heard = r.clip.hushed(r.answers.flatMap { a -> a.behind.entries.filter { (l, _) -> r.clip.lines.any { it.id == l && it.role in a.roles } } }.associate { it.toPair() })
        val clip = heard.copy(lines = heard.lines.map { if (it.role in r.open) it.copy(role = Line.ORIGINAL, behind = 100) else it })
        val video = video(r).takeIf { it.exists() } ?: maker.footage(r.clip) { tell(it * 0.5f) }
        scratch.mkdirs()
        val wav = File(scratch, "post-${idOf(id)}.wav")
        val ground = File(scratch, "post-${idOf(id)}-ground.wav")
        val to = File(scratch, "post-${idOf(id)}.mp4")
        val poster = File(scratch, "post-${idOf(id)}.jpg")
        try {
            runInterruptible(Dispatchers.IO) {
                Decoder.ground(clip, video, bed(r).takeIf { it.exists() }, ground)
                Mixer.mix(ground, r.answers.map { take(r, it) }, wav, behind = Mixer.behind(clip))
            }
            studio.join(video, wav, to) { tell(0.6f + it * 0.4f) }
            runCatching { studio.poster(to, clip.length, poster) }
            val dub = Dub("post-${idOf(id)}-${System.currentTimeMillis()}", clip.title, r.answers.map { "${it.face} ${it.name}" }, System.currentTimeMillis(), clip.length, clip.lines.filter { it.text.isNotBlank() }.map { l -> Caption(l.from, l.to, l.read().trim(), l.role.takeIf { l.dubbed }) })
            withContext(Dispatchers.IO) { shelf.add(dub, to, poster) }
            change(id) { copy(dub = dub.id) }
            dub
        } finally { wav.delete(); ground.delete(); to.delete(); poster.delete() }
    }

    companion object {
        /** More than there can be voices. */
        private const val MOST_ANSWERS = 16
        private const val OWN = "own.json"
        const val BED = "bed.m4a"
        const val VIDEO = "video.mp4"
        const val TAKE = "take.wav"
    }
}
