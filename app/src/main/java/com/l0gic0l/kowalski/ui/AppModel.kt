package com.l0gic0l.kowalski.ui

import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.l0gic0l.kowalski.KowalskiApp
import com.l0gic0l.kowalski.clip.Making
import com.l0gic0l.kowalski.clip.Raw
import com.l0gic0l.kowalski.clip.Step
import com.l0gic0l.kowalski.clip.Tool
import com.l0gic0l.kowalski.clip.Trouble
import com.l0gic0l.kowalski.clip.Video
import com.l0gic0l.kowalski.clip.YouTube
import com.l0gic0l.kowalski.data.AppJson
import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Dub
import com.l0gic0l.kowalski.data.Journal
import com.l0gic0l.kowalski.data.Original
import com.l0gic0l.kowalski.game.Ask
import com.l0gic0l.kowalski.game.Phase
import com.l0gic0l.kowalski.net.Code
import com.l0gic0l.kowalski.net.Files
import com.l0gic0l.kowalski.net.Guest
import com.l0gic0l.kowalski.net.Host
import com.l0gic0l.kowalski.play.Session
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A search on YouTube: what was asked for, and what came. */
data class Search(val words: String = "", val busy: Boolean = false, val videos: List<Video> = emptyList(), val trouble: String? = null)

/** A video on its way to becoming a clip. */
data class Cutting(val video: Video? = null, val raw: Raw? = null, val part: Float? = null, val making: Making? = null, val trouble: String? = null)

class AppModel(application: Application) : AndroidViewModel(application) {
    val app = application as KowalskiApp
    val prefs = app.prefs.state
    val shelf = app.shelf
    val kit = app.kit

    private val messages = Channel<String>(Channel.BUFFERED)
    /** Short words for the bottom of the screen. */
    val told = messages.receiveAsFlow()
    fun tell(words: String) { messages.trySend(words) }

    private fun attempt(what: String, onTrouble: (String) -> Unit = ::tell, f: suspend () -> Unit): Job = viewModelScope.launch {
        try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) {
            Journal.note("App", "$what: $e")
            onTrouble(if (e is Trouble) e.message!! else "$what did not work. Try again.")
        }
    }

    // Finding videos

    private val searching = MutableStateFlow(Search())
    val search: StateFlow<Search> = searching.asStateFlow()
    private var seeking: Job? = null

    fun seek(words: String) {
        seeking?.cancel()
        searching.value = Search(words, busy = true)
        seeking = attempt("The search", { t -> searching.update { it.copy(busy = false, trouble = t) } }) { val found = app.youtube.search(words); searching.value = Search(words, videos = found, trouble = if (found.isEmpty()) "Nothing found. Try other words." else null) }
    }

    // Cutting clips

    private val cut = MutableStateFlow(Cutting())
    val cutting: StateFlow<Cutting> = cut.asStateFlow()
    private var work: Job? = null
    private fun failed(t: String) = cut.update { it.copy(part = null, making = null, trouble = t) }

    /** Fetches a video of YouTube to choose a piece of. */
    fun open(video: Video) {
        work?.cancel()
        cut.value = Cutting(video, part = 0f)
        work = attempt("The download", ::failed) {
            val known = if (video.seconds > 0) video else app.youtube.look(video.link).also { v -> cut.update { it.copy(video = v) } }
            val raw = app.youtube.download(known.link, prefs.value.sharp) { p -> cut.update { if (it.raw == null) it.copy(part = p) else it } }
            // A shared address says nothing of the length, and YouTube is sometimes off by a second.
            val length = app.studio.length(raw.video)
            if (length <= 0) throw Trouble("This phone cannot play that video.")
            cut.update { it.copy(video = known.copy(seconds = length / 1000.0), raw = raw, part = null) }
        }
    }

    fun openLink(link: String) = open(Video(YouTube.clean(link), "Video", "", null, 0.0))

    /** Takes a video of the phone. */
    fun openFile(uri: Uri) {
        work?.cancel()
        cut.value = Cutting(part = 0f)
        work = attempt("Opening the video", ::failed) {
            val resolver = app.contentResolver
            val name = withContext(Dispatchers.IO) { resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }
            val file = File(app.cacheDir, "picked/video")
            withContext(Dispatchers.IO) { file.parentFile?.mkdirs(); (resolver.openInputStream(uri) ?: throw Trouble("That video could not be opened.")).use { from -> file.outputStream().use(from::copyTo) } }
            val length = app.studio.length(file)
            if (length <= 0) throw Trouble("This phone cannot play that video.")
            cut.value = Cutting(Video("", name?.substringBeforeLast('.') ?: "My video", "", null, length / 1000.0), Raw(file))
        }
    }

    fun make(start: Long, end: Long, onDone: (Clip) -> Unit) {
        val c = cut.value
        val video = c.video ?: return
        val raw = c.raw ?: return
        work = attempt("Making the clip", ::failed) {
            cut.update { it.copy(making = Making(Step.CUT), trouble = null) }
            val clip = app.maker.make(video, raw, start, end) { m -> cut.update { it.copy(making = m) } }
            cut.value = Cutting()
            onDone(clip)
        }
    }

    fun leaveCutting() { work?.cancel(); cut.value = Cutting() }

    // Looking after clips

    private val busyWith = MutableStateFlow<Pair<String, Making>?>(null)
    /** The clip that is being worked on, and the step it is at. */
    val busy: StateFlow<Pair<String, Making>?> = busyWith.asStateFlow()

    fun save(clip: Clip) { shelf.save(clip) }

    /** Lets the kit write the script again. */
    fun rewrite(clip: Clip) = attempt("Writing the script") {
        try { shelf.save(app.maker.script(clip) { m -> busyWith.value = clip.id to m }) } finally { busyWith.value = null }
    }

    /** Makes the sound without voices, for a clip that was made before the kit was there. */
    fun mute(clip: Clip) = attempt("Taking the voices out") {
        busyWith.value = clip.id to Making(Step.VOICES)
        try { if (!app.maker.bed(clip)) tell("The voices could not be taken out. Lines are muted instead.") } finally { busyWith.value = null }
    }

    fun hasBed(clip: Clip): Boolean = shelf.bed(clip).exists()
    val canMute: Boolean get() = Tool.VOICES in kit.there.value

    /** A copy of [file] that other apps may read, under a name that says what it is. */
    private suspend fun shared(name: String, write: (File) -> Unit): Uri = withContext(Dispatchers.IO) {
        val to = File(app.cacheDir, "shared").apply { deleteRecursively(); mkdirs() }.let { File(it, name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().ifEmpty { "Kowalski" }) }
        write(to)
        FileProvider.getUriForFile(app, "${app.packageName}.files", to)
    }

    private fun send(uri: Uri, type: String) {
        val intent = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = android.content.ClipData.newRawUri(null, uri)
        app.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    /** Hands on a preset: the script and which piece of which video it is for, without the video. */
    fun sharePreset(clip: Clip) = attempt("Sharing") {
        if (clip.link == null) throw Trouble("Only clips from YouTube can be shared as presets.")
        send(shared("${clip.title.take(60)}.kowalski.json") { it.writeText(AppJson.encodeToString(Clip.serializer(), clip)) }, "application/json")
    }

    fun openPreset(uri: Uri, onDone: (Clip) -> Unit) {
        work?.cancel()
        cut.value = Cutting(part = 0f)
        work = attempt("Opening the preset", ::failed) {
            val text = withContext(Dispatchers.IO) { app.contentResolver.openInputStream(uri)?.use { from -> from.readNBytesUpTo(1 shl 20).decodeToString() } } ?: throw Trouble("That file could not be opened.")
            val preset = try { AppJson.decodeFromString(Clip.serializer(), text) } catch (e: IllegalArgumentException) { throw Trouble("That file is not a preset of Kowalski.", e) }
            if (preset.length !in Clip.SHORTEST..Clip.LONGEST) throw Trouble("That file is not a preset of Kowalski.")
            cut.value = Cutting(Video(preset.link.orEmpty(), preset.title, preset.by, preset.picture, preset.length / 1000.0), making = Making(Step.FETCH))
            val clip = app.maker.remake(preset) { m -> cut.update { it.copy(making = m) } }
            cut.value = Cutting()
            onDone(clip)
        }
    }

    fun shareDub(dub: Dub) = attempt("Sharing") { send(shared("${dub.title.take(60)} (dub).mp4") { shelf.video(dub).copyTo(it, overwrite = true) }, "video/mp4") }

    @RequiresApi(Build.VERSION_CODES.Q)
    fun saveDub(dub: Dub) = attempt("Saving") {
        withContext(Dispatchers.IO) {
            val resolver = app.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "${dub.title.take(60)} (dub).mp4"); put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Kowalski"); put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: throw Trouble("The gallery does not take the dub.")
            try {
                (resolver.openOutputStream(uri) ?: throw IOException("No stream")).use { to -> shelf.video(dub).inputStream().use { it.copyTo(to) } }
                resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            } catch (e: IOException) { resolver.delete(uri, null, null); throw e }
        }
        tell("Saved to Movies/Kowalski")
    }

    // Looking after the app

    fun updateYouTube() = attempt("The update") { tell("Fetching the newest yt-dlp"); tell("yt-dlp is now ${app.youtube.update()}") }
    fun shareLog() = attempt("Sharing") { send(shared("Kowalski log.txt") { it.writeText(Journal.text()) }, "text/plain") }

    // Shows

    private val playing = MutableStateFlow<Session?>(null)
    val session: StateFlow<Session?> = playing.asStateFlow()
    /** The code by which others get in, while this phone hosts. */
    private val roomCode = MutableStateFlow<String?>(null)
    val code: StateFlow<String?> = roomCode.asStateFlow()
    private var telling: Job? = null

    private fun box() = File(app.cacheDir, "show").apply { deleteRecursively(); mkdirs() }

    /** Opens a show of this phone's own. [alone], nobody else can come in. */
    fun host(alone: Boolean, clip: Clip? = null) {
        leave()
        val p = prefs.value
        val box = box()
        lateinit var host: Host
        host = Host(p.name.ifEmpty { "Skipper" }, p.face, p.key, box, files = { name ->
            val s = host.show.value
            val c = s?.clip
            when {
                c != null && name == Files.video(c.footage) -> shelf.video(c)
                c != null && name == Files.bed(c.id) -> shelf.bed(c)
                s != null && name == Files.dub(s.round) -> File(box, "$name.mp4")
                else -> null
            }
        })
        if (!alone) {
            host.open()
            telling = viewModelScope.launch {
                roomCode.value = withContext(Dispatchers.IO) { Code.here() }?.let { Code.of(it, host.port) }
                // A locked room is not to be found.
                host.show.filterNotNull().map { it.locked to it.name }.distinctUntilChanged().collect { (locked, name) -> if (locked) app.finder.hush() else app.finder.tell(name, host.port) }
            }
        }
        if (clip != null) host.ask(pick(clip))
        playing.value = Session(app, host, shelf, app.maker, app.studio, app.prefs, box)
    }

    private fun pick(clip: Clip) = Ask.Pick(clip, clip.original == Original.REMOVE && hasBed(clip))
    fun choose(clip: Clip) { playing.value?.seat?.ask(pick(clip)) }

    fun join(address: String, port: Int) {
        leave()
        val p = prefs.value
        val guest = Guest(address, port, p.name.ifEmpty { "Private" }, p.face, p.key, app.finder::socket)
        guest.open()
        playing.value = Session(app, guest, shelf, app.maker, app.studio, app.prefs, box())
    }

    /** False when [text] is no code of a room. */
    fun join(text: String): Boolean { val (address, port) = Code.read(text) ?: return false; join(address, port); return true }

    fun leave() {
        telling?.cancel()
        roomCode.value = null
        playing.value?.let { it.close(); app.finder.hush() }
        playing.value = null
    }

    /** True while leaving would cost somebody their work. */
    val inTheMiddle: Boolean get() = playing.value?.seat?.let { s -> s.show.value.let { it != null && (it.phase in Phase.WRITE..Phase.VOTE || s.hosting && it.players.size > 1) } && !s.over.value } == true

    override fun onCleared() = leave()
}

/** The first [most] bytes at the most. */
private fun java.io.InputStream.readNBytesUpTo(most: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val part = ByteArray(8192)
    while (out.size() < most) { val n = read(part, 0, minOf(part.size, most - out.size())); if (n < 0) break; out.write(part, 0, n) }
    return out.toByteArray()
}
