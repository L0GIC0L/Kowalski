package com.l0gic0l.kowalski.clip

import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.l0gic0l.kowalski.data.Journal
import com.l0gic0l.kowalski.data.Noted
import com.l0gic0l.kowalski.data.Said
import com.l0gic0l.kowalski.data.Sounds
import com.l0gic0l.kowalski.data.Turn
import com.l0gic0l.kowalski.sound.BLOCK
import com.l0gic0l.kowalski.sound.Pcm
import com.l0gic0l.kowalski.sound.RATE
import com.l0gic0l.kowalski.sound.Wav
import com.l0gic0l.tritomite.client.Jobs
import com.l0gic0l.tritomite.client.Tritomite
import com.l0gic0l.tritomite.client.TritomiteTrouble
import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** The parts of the auto kit: models that Tritomite has under the name [id]. [files] are what Kowalski itself had of a part up to 3.2. */
enum class Tool(val label: String, val about: String, val bytes: Long, val id: String, val files: List<String>) {
    VOICES("Voice remover", "Cuts the dialogue out and leaves music and noises", 48_623_481, Jobs.PART_VOICES, listOf("vocals.int8.onnx", "accompaniment.int8.onnx")),
    SPEECH("Caption writer", "Writes the script of English clips that have no captions", 104_337_827, Jobs.PART_SPEECH, listOf("model.int8.onnx", "tokens.txt")),
    PAUSES("Speaker finder", "Notices when someone else begins to speak", 6_958_444, Jobs.PART_PAUSES, listOf("model.int8.onnx")),
    WHO("Speaker matcher", "Tells one voice from another, for the casting", 29_596_979, Jobs.PART_WHO, listOf("model.onnx")),
    SOUNDS("Sound finder", "Notices screams, laughs, animals and other sounds without words", 28_531_989, Jobs.PART_SOUNDS, listOf("model.int8.onnx", "class_labels_indices.csv")),
}

/**
 * The auto kit: hears words, tells speakers apart and takes voices out. Its models and their engine are in Tritomite, an app of
 * its own that other apps use too. Nothing it hears leaves the phone.
 */
class Kit(context: Context, private val scope: CoroutineScope, private val line: Tritomite = Tritomite(context)) {
    /** Where Kowalski kept its models up to 3.2. */
    private val folder = File(context.noBackupFilesDir, "kit")

    private fun found() = Tool.entries.filter { it.id in line.state.value.parts }.toSet()
    private val have = MutableStateFlow(found())
    /** What of the kit is there, as of the last look. */
    val there: StateFlow<Set<Tool>> = have.asStateFlow()
    private val going = MutableStateFlow<Float?>(null)
    /** How far the models of an older Kowalski are on their way to Tritomite, or null when none are. */
    val moving: StateFlow<Float?> = going.asStateFlow()

    /** Whether Tritomite is on the phone. */
    val home: Boolean get() = line.installed

    /** Opens Tritomite with what is missing on offer, or the page to get Tritomite from. */
    fun opening(): Intent = (line.opening(*Tool.entries.filter { it !in have.value }.map { it.id }.toTypedArray()) ?: line.getting()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Asks Tritomite what is there. */
    suspend fun look() {
        if (line.refresh().here) move()
        have.value = found()
    }

    /** Looks again and again, for as long as it is not cancelled: for pages that offer the kit. */
    suspend fun watch() = line.watch().collect { if (it.here) move(); have.value = found() }

    private val turn = Mutex()

    /** Hands over what an older Kowalski has fetched, so that nobody downloads it twice. */
    private suspend fun move() {
        if (!folder.exists() || !turn.tryLock()) return
        try {
            val old = Tool.entries.map { t -> t to t.files.map { File(File(folder, t.name.lowercase()), it) } }.filter { (_, f) -> f.all { it.isFile } && File(f[0].parentFile, "done").exists() }
            val whole = old.sumOf { (_, f) -> f.sumOf { it.length() } }.coerceAtLeast(1).toFloat()
            var before = 0L
            for ((t, files) in old) {
                going.value = before / whole
                val size = files.sumOf { it.length() }
                line.move(t.id, files) { n, _ -> going.value = (before + n) / whole }
                before += size
                Journal.note("Kit", "Tritomite has ${t.name} now")
            }
            withContext(Dispatchers.IO) { folder.deleteRecursively() }
        } catch (e: TritomiteTrouble) {
            // The next look makes another try.
            Journal.note("Kit", "Moving to Tritomite: ${e.message}")
        } finally {
            going.value = null
            turn.unlock()
        }
    }

    /** Has Tritomite do [job] while this thread waits. Interrupting it ends the job. */
    private fun ask(job: String, settings: Bundle = Bundle(), output: ((java.io.InputStream) -> Unit)? = null, input: (OutputStream) -> Unit): Bundle = try {
        runBlocking { line.work(job, settings, input, output) }
    } catch (e: TritomiteTrouble) {
        // The model may have been deleted over there.
        scope.launch { look() }
        throw Trouble(e.message ?: "Tritomite could not do that")
    }

    /** Writes [from], without its voices, into [to]. False when that part of the kit is missing or fails. */
    fun withoutVoices(from: Pcm, to: File): Boolean {
        if (Tool.VOICES !in have.value) return false
        return try {
            val settings = Bundle().apply { putInt(Jobs.RATE, RATE); putInt(Jobs.FRAMES, from.frames) }
            ask(Jobs.NO_VOICES, settings, output = { back ->
                val data = DataInputStream(back)
                val bytes = ByteArray(BLOCK * 4)
                val part = ShortArray(BLOCK * 2)
                Wav.Writer(to, 2, from.frames).use { w ->
                    var left = from.frames
                    while (left > 0) {
                        val n = minOf(BLOCK, left)
                        data.readFully(bytes, 0, n * 4)
                        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(part, 0, n * 2)
                        w.write(part, n)
                        left -= n
                    }
                }
            }) { out ->
                val bytes = ByteBuffer.allocate(BLOCK * 4).order(ByteOrder.LITTLE_ENDIAN)
                var at = 0
                while (at < from.frames) {
                    val n = minOf(BLOCK, from.frames - at)
                    bytes.clear()
                    // One channel goes to both sides.
                    for (i in at until at + n) { bytes.putShort(from.data[i * from.channels]); bytes.putShort(from.data[i * from.channels + from.channels.coerceAtMost(2) - 1]) }
                    out.write(bytes.array(), 0, n * 4)
                    at += n
                }
            }
            true
        } catch (e: java.io.IOException) {
            Journal.note("Kit", "Voices could not be removed: $e")
            false
        }
    }

    /** What is said in [from], or null without the part for it. */
    fun words(from: Pcm): Said? {
        if (Tool.SPEECH !in have.value) return null
        val mono = small(from)
        val words = ArrayList<String>()
        val at = ArrayList<Long>()
        val settings = Bundle().apply { putString(Jobs.PART, Jobs.PART_SPEECH); putInt(Jobs.RATE, SMALL) }
        for ((from1, to) in cuts(mono)) {
            if (Thread.interrupted()) throw InterruptedException()
            val part = mono.copyOfRange(from1, to)
            // Silence has no words, and models make some up.
            if (sqrt(part.sumOf { (it * it).toDouble() } / part.size.coerceAtLeast(1)) < 0.0008) continue
            val heard = ask(Jobs.WORDS, settings) { it.write(bytes(part)) }
            val (w, t) = joined(heard.getStringArray(Jobs.TOKENS) ?: emptyArray(), heard.getFloatArray(Jobs.TIMES) ?: FloatArray(0), from1 * 1000L / SMALL)
            words += w; at += t
        }
        return Said(words, at)
    }

    /** Who speaks when in [from], or null without the parts for it. */
    fun speakers(from: Pcm): List<Turn>? {
        if (!have.value.containsAll(setOf(Tool.PAUSES, Tool.WHO))) return null
        val mono = small(from)
        val heard = ask(Jobs.SPEAKERS) { it.write(bytes(mono)) }
        val to = heard.getFloatArray(Jobs.TO) ?: return emptyList()
        val who = heard.getIntArray(Jobs.WHO) ?: return emptyList()
        return heard.getFloatArray(Jobs.FROM).let { it ?: FloatArray(0) }.mapIndexed { i, f -> Turn((f * 1000).toLong(), (to[i] * 1000).toLong(), who[i]) }
    }

    /** Sounds without words in [mono], which is at [SMALL], or null without the part for it. */
    fun sounds(mono: FloatArray): List<Noted>? {
        if (Tool.SOUNDS !in have.value) return null
        val wide = (Sounds.WINDOW * SMALL / 1000).toInt()
        val step = (Sounds.STEP * SMALL / 1000).toInt()
        val settings = Bundle().apply { putInt(Jobs.WIDE, wide); putInt(Jobs.STEP, step) }
        val looks = (mono.size - wide).coerceAtLeast(0) / step + 1
        // An answer has to fit into one message between the apps, so a long sound goes over in parts.
        return Sounds.of((0 until looks step LOOKS).flatMap { first ->
            if (Thread.interrupted()) throw InterruptedException()
            val last = minOf(first + LOOKS, looks) - 1
            marks(ask(Jobs.SOUNDS, settings) { it.write(bytes(mono.copyOfRange(first * step, minOf(last * step + wide, mono.size)))) })
        })
    }

    internal companion object {
        /** The rate at which speech models listen. */
        const val SMALL = 16_000
        /** How many times Tritomite listens for sounds in one go. */
        const val LOOKS = 200

        private fun bytes(x: FloatArray): ByteArray = ByteBuffer.allocate(x.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { it.asFloatBuffer().put(x) }.array()

        /** What was heard in each look: how sure the model is of each mark. */
        fun marks(heard: Bundle): List<Map<Int, Float>> {
            val marks = heard.getIntArray(Jobs.MARKS) ?: IntArray(0)
            val sure = heard.getFloatArray(Jobs.SURE) ?: FloatArray(0)
            var at = 0
            return (heard.getIntArray(Jobs.COUNT) ?: IntArray(0)).map { n -> (at until at + n).associate { marks[it] to sure[it] }.also { at += n } }
        }

        /** One channel at [SMALL]. Each new sample is the mean of the old ones it stands for. */
        fun small(x: Pcm): FloatArray = FloatArray((x.frames.toLong() * SMALL / RATE).toInt()) { i ->
            val from = (i.toLong() * RATE / SMALL).toInt()
            val to = ((i + 1L) * RATE / SMALL).toInt().coerceAtMost(x.frames)
            var s = 0f
            for (k in from until to) for (c in 0 until x.channels) s += x.data[k * x.channels + c]
            s / 32768f / ((to - from).coerceAtLeast(1) * x.channels)
        }

        /** Pieces of 12 to 24 seconds, each cut where it is quietest, so that no word is torn. */
        fun cuts(x: FloatArray): List<Pair<Int, Int>> {
            val step = SMALL / 20
            val out = ArrayList<Pair<Int, Int>>()
            var from = 0
            while (x.size - from > SMALL * 24) {
                val best = (from + SMALL * 12..from + SMALL * 23 step step).minBy { at -> var s = 0f; for (i in at until (at + step * 4).coerceAtMost(x.size)) s += x[i] * x[i]; s }
                out += from to best + step * 2
                from = best + step * 2
            }
            if (from < x.size) out += from to x.size
            return out
        }

        /** Puts the pieces of words that a model gives together. A piece that begins a word has a space in front. */
        fun joined(tokens: Array<String>, times: FloatArray, from: Long): Pair<List<String>, List<Long>> {
            val words = ArrayList<StringBuilder>()
            val at = ArrayList<Long>()
            for ((i, t) in tokens.withIndex()) {
                val piece = t.replace('\u2581', ' ')
                val text = piece.trim()
                if (text.isEmpty() || text.startsWith("<") && text.endsWith(">")) continue
                if (words.isEmpty() || piece.startsWith(" ") && (text.any { it.isLetterOrDigit() } || text[0] in "\"\u201C\u2018(")) {
                    words += StringBuilder(text)
                    // Models notice a word a little after it begins.
                    at += from + ((times.getOrElse(i) { 0f } * 1000).toLong() - 80).coerceAtLeast(0)
                } else words.last().append(text)
            }
            return words.map { it.toString() } to at
        }
    }
}
