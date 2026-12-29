package com.l0gic0l.kowalski.clip

import android.content.Context
import com.k2fsa.sherpa.onnx.AudioTagging
import com.k2fsa.sherpa.onnx.AudioTaggingConfig
import com.k2fsa.sherpa.onnx.AudioTaggingModelConfig
import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.l0gic0l.kowalski.data.Journal
import com.l0gic0l.kowalski.data.Noted
import com.l0gic0l.kowalski.data.Said
import com.l0gic0l.kowalski.data.Sounds
import com.l0gic0l.kowalski.data.Turn
import com.l0gic0l.kowalski.sound.Pcm
import com.l0gic0l.kowalski.sound.RATE
import com.l0gic0l.kowalski.sound.Separator
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/** The parts of the auto kit: models that work on the phone alone. [files] are what a part has to have when it is there. */
enum class Tool(val label: String, val about: String, val bytes: Long, val url: String, val sha: String, val files: List<String>) {
    VOICES(
        "Voice remover", "Cuts the dialogue out and leaves music and noises", 48_623_481,
        "$MODELS/source-separation-models/sherpa-onnx-spleeter-2stems-int8.tar.bz2", "c5dc8edfa08cc9a6d82670fcca15cfe671e446385e1a28c9da8c1816d238ea17", listOf("vocals.int8.onnx", "accompaniment.int8.onnx"),
    ),
    SPEECH(
        "Caption writer", "Writes the script of English clips that have no captions", 104_337_827,
        "$MODELS/asr-models/sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8.tar.bz2", "17f945007b52ccd8b7200ffc7c5652e9e8e961dfdf479cefcabd06cf5703630b", listOf("model.int8.onnx", "tokens.txt"),
    ),
    PAUSES(
        "Speaker finder", "Notices when someone else begins to speak", 6_958_444,
        "$MODELS/speaker-segmentation-models/sherpa-onnx-pyannote-segmentation-3-0.tar.bz2", "24615ee884c897d9d2ba09bb4d30da6bb1b15e685065962db5b02e76e4996488", listOf("model.int8.onnx"),
    ),
    // The address is spelled like this.
    WHO(
        "Speaker matcher", "Tells one voice from another, for the casting", 29_596_979,
        "$MODELS/speaker-recongition-models/3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx", "98daf9bcf1c8abf3db374fec4c27a5eda7c58705bb3f180d057b085a72a88bb5", listOf("model.onnx"),
    ),
    SOUNDS(
        "Sound finder", "Notices screams, laughs, animals and other sounds without words", 28_531_989,
        "$MODELS/audio-tagging-models/sherpa-onnx-ced-tiny-audio-tagging-2024-04-19.tar.bz2", "84baf315b57d61aa69480c4fee878dab54cbc7be3e877db334e65d8b087e23c3", listOf("model.int8.onnx", "class_labels_indices.csv"),
    ),
}
private const val MODELS = "https://github.com/k2-fsa/sherpa-onnx/releases/download"

/** How the fetching of the kit is doing, over all of its parts. */
data class Getting(val part: Float = 0f, val trouble: String? = null)

/** The auto kit: hears words, tells speakers apart and takes voices out. Nothing it hears leaves the phone. */
class Kit(context: Context, private val client: () -> OkHttpClient, private val scope: CoroutineScope) {
    private val folder = File(context.noBackupFilesDir, "kit")
    private fun homeOf(t: Tool) = File(folder, t.name.lowercase())
    private fun path(t: Tool, name: String) = File(homeOf(t), name).path

    private val have = MutableStateFlow(Tool.entries.filter { File(homeOf(it), DONE).exists() }.toSet())
    val there: StateFlow<Set<Tool>> = have.asStateFlow()
    private val going = MutableStateFlow<Getting?>(null)
    val getting: StateFlow<Getting?> = going.asStateFlow()
    private var job: Job? = null

    private val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)

    /** Fetches what is missing of [tools]. A download that broke off goes on where it was. */
    fun fetch(tools: List<Tool> = Tool.entries) {
        if (going.value.let { it != null && it.trouble == null }) return
        val wanted = tools.filter { it !in have.value }
        val whole = wanted.sumOf { it.bytes }.coerceAtLeast(1).toFloat()
        going.value = Getting()
        job = scope.launch {
            var before = 0L
            try {
                for (t in wanted) {
                    runInterruptible(Dispatchers.IO) { get(t) { n -> going.value = Getting((before + n) / whole) } }
                    before += t.bytes
                    have.update { it + t }
                }
                going.value = null
            } catch (e: CancellationException) {
                going.value = null
                throw e
            } catch (e: Exception) {
                Journal.note("Kit", "Fetching failed: $e")
                going.value = Getting(before / whole, if (e is Trouble) e.message else "The download broke off. Try again.")
            }
        }
    }

    fun stop() { job?.cancel() }

    fun delete() {
        stop()
        have.value = emptySet()
        scope.launch(Dispatchers.IO) { folder.deleteRecursively() }
    }

    private fun get(t: Tool, onBytes: (Long) -> Unit) {
        folder.mkdirs()
        val draft = File(folder, "${t.name.lowercase()}.part")
        val had = draft.length()
        if (had < t.bytes) client().newCall(Request.Builder().url(t.url).apply { if (had > 0) header("Range", "bytes=$had-") }.build()).execute().use { r ->
            if (!r.isSuccessful) { if (r.code == 416) draft.delete(); throw IOException("Answer ${r.code}") }
            // A server that knows nothing of ranges sends everything again.
            val on = r.code == 206
            var got = if (on) had else 0L
            FileOutputStream(draft, on).use { to ->
                val from = r.body.byteStream()
                val part = ByteArray(1 shl 16)
                while (true) { if (Thread.interrupted()) throw InterruptedException(); val n = from.read(part); if (n < 0) break; to.write(part, 0, n); got += n; onBytes(got) }
            }
            if (got < t.bytes) throw IOException("The connection broke off")
        }
        val home = homeOf(t).apply { deleteRecursively(); mkdirs() }
        val good = draft.inputStream().buffered(1 shl 16).use { hash(it) } == t.sha
        if (!good) { draft.delete(); throw Trouble("The download was damaged. Try again.") }
        if (t.url.endsWith(".tar.bz2")) draft.inputStream().buffered(1 shl 16).use { unpack(it, home, t.files.toSet()) } else draft.copyTo(File(home, t.files.single()), overwrite = true)
        draft.delete()
        if (t.files.any { !File(home, it).exists() }) throw Trouble("The auto kit is not what was expected.")
        File(home, DONE).createNewFile()
    }

    /** [from] without its voices, or null when that part of the kit is missing or fails. */
    fun withoutVoices(from: Pcm, to: File): Boolean {
        if (Tool.VOICES !in have.value) return false
        return try {
            Separator.withoutVoices(from, path(Tool.VOICES, "vocals.int8.onnx"), path(Tool.VOICES, "accompaniment.int8.onnx"), threads, to)
        } catch (e: Throwable) {
            // A phone for which there is no such library plays on without.
            if (e is InterruptedException) throw e
            Journal.note("Kit", "Voices could not be removed: $e")
            false
        }
    }

    /** What is said in [from], or null without the part for it. */
    fun words(from: Pcm): Said? {
        if (Tool.SPEECH !in have.value) return null
        val mono = small(from)
        val engine = OfflineRecognizer(null, OfflineRecognizerConfig(modelConfig = OfflineModelConfig(nemo = OfflineNemoEncDecCtcModelConfig(model = path(Tool.SPEECH, "model.int8.onnx")), tokens = path(Tool.SPEECH, "tokens.txt"), numThreads = threads)))
        try {
            val words = ArrayList<String>()
            val at = ArrayList<Long>()
            for ((from1, to) in cuts(mono)) {
                if (Thread.interrupted()) throw InterruptedException()
                val part = mono.copyOfRange(from1, to)
                // Silence has no words, and models make some up.
                if (sqrt(part.sumOf { (it * it).toDouble() } / part.size.coerceAtLeast(1)) < 0.0008) continue
                val stream = engine.createStream()
                try {
                    stream.acceptWaveform(part, SMALL)
                    engine.decode(stream)
                    val (w, t) = engine.getResult(stream).let { joined(it.tokens, it.timestamps, from1 * 1000L / SMALL) }
                    words += w; at += t
                } finally { stream.release() }
            }
            return Said(words, at)
        } finally { engine.release() }
    }

    /** Who speaks when in [from], or null without the parts for it. */
    fun speakers(from: Pcm): List<Turn>? {
        if (!have.value.containsAll(setOf(Tool.PAUSES, Tool.WHO))) return null
        val engine = OfflineSpeakerDiarization(null, OfflineSpeakerDiarizationConfig(
            segmentation = OfflineSpeakerSegmentationModelConfig(pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(path(Tool.PAUSES, "model.int8.onnx")), numThreads = threads),
            embedding = SpeakerEmbeddingExtractorConfig(model = path(Tool.WHO, "model.onnx"), numThreads = threads),
            clustering = FastClusteringConfig(numClusters = -1, threshold = 0.6f), minDurationOn = 0.2f, minDurationOff = 0.4f,
        ))
        try {
            return engine.process(small(from)).map { Turn((it.start * 1000).toLong(), (it.end * 1000).toLong(), it.speaker) }
        } finally { engine.release() }
    }

    /** Sounds without words in [mono], which is at [SMALL], or null without the part for it. */
    fun sounds(mono: FloatArray): List<Noted>? {
        if (Tool.SOUNDS !in have.value) return null
        val engine = AudioTagging(null, AudioTaggingConfig(AudioTaggingModelConfig(ced = path(Tool.SOUNDS, "model.int8.onnx"), numThreads = threads), path(Tool.SOUNDS, "class_labels_indices.csv"), 40))
        try {
            val wide = (Sounds.WINDOW * SMALL / 1000).toInt()
            val step = (Sounds.STEP * SMALL / 1000).toInt()
            return Sounds.of((0..(mono.size - wide).coerceAtLeast(0) step step).map { from ->
                if (Thread.interrupted()) throw InterruptedException()
                val stream = engine.createStream()
                try { stream.acceptWaveform(mono.copyOfRange(from, minOf(from + wide, mono.size)), SMALL); engine.compute(stream).associate { it.index to it.prob } } finally { stream.release() }
            })
        } finally { engine.release() }
    }

    internal companion object {
        private const val DONE = "done"
        /** The rate at which speech models listen. */
        const val SMALL = 16_000

        private fun hash(from: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val part = ByteArray(1 shl 16)
            while (true) { val n = from.read(part); if (n < 0) break; digest.update(part, 0, n) }
            return digest.digest().joinToString("") { "%02x".format(it) }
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

        /** Unpacks the files called [names], wherever they are in the archive. */
        fun unpack(from: InputStream, into: File, names: Set<String>) {
            val tar = TarArchiveInputStream(BZip2CompressorInputStream(from))
            while (true) {
                if (Thread.interrupted()) throw InterruptedException()
                val e = tar.nextEntry ?: break
                val name = e.name.substringAfterLast('/')
                if (!e.isDirectory && name in names) File(into, name).outputStream().use { tar.copyTo(it) }
            }
        }
    }
}
