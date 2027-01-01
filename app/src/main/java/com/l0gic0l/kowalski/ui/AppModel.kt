package com.l0gic0l.kowalski.ui

import kotlinx.coroutines.flow.first
import com.l0gic0l.kowalski.game.ScriptMode
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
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
import com.l0gic0l.kowalski.play.Draft
import com.l0gic0l.kowalski.play.Session
import com.l0gic0l.kowalski.data.Pack
import com.l0gic0l.kowalski.data.idOf
import com.l0gic0l.kowalski.net.Found
import com.l0gic0l.kowalski.post.Answer
import com.l0gic0l.kowalski.post.Desk
import com.l0gic0l.kowalski.post.Postbox
import com.l0gic0l.kowalski.post.Posts
import com.l0gic0l.kowalski.post.Request
import java.util.UUID
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.NonCancellable
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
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
data class Search(val words: String = "", val busy: Boolean = false, val videos: List<Video> = emptyList(), val trouble: String? = null, /** There may be more, and they are on their way when [busy]. */ val more: Boolean = false, val asked: Int = 0)

/** A video on its way to becoming a clip. */
data class Cutting(val video: Video? = null, val raw: Raw? = null, val part: Float? = null, val making: Making? = null, val trouble: String? = null)

class AppModel(application: Application) : AndroidViewModel(application) {
    val app = application as KowalskiApp
    val prefs = app.prefs.state
    val shelf = app.shelf
    val kit = app.kit
    val muse = app.muse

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

    /** The same for what takes long and must not stop when the person looks elsewhere. */
    private fun labor(what: String, label: String, onTrouble: (String) -> Unit = ::tell, f: suspend (tell: (String, Float?) -> Unit) -> Unit): Job = attempt(what, { t -> onTrouble(t); app.backstage.call("$what did not work", t) }) { app.backstage.during(label, f) }

    init {
        // The kit moves to Tritomite without waiting for it here.
        viewModelScope.launch {
            var id: Int? = null
            try {
                kit.moving.map { it != null }.distinctUntilChanged().collect { on -> if (on) id = app.backstage.begin("Moving the auto kit") else { id?.let(app.backstage::end); id = null } }
            } finally { id?.let(app.backstage::end) }
        }
    }

    // Finding videos

    private val searching = MutableStateFlow(Search())
    val search: StateFlow<Search> = searching.asStateFlow()
    private var seeking: Job? = null

    fun seek(words: String) {
        seeking?.cancel()
        searching.value = Search(words, busy = true)
        seeking = attempt("The search", { t -> searching.update { it.copy(busy = false, trouble = t) } }) { val found = app.youtube.search(words); searching.value = Search(words, videos = found, trouble = if (found.isEmpty()) "Nothing found. Try other words." else null, more = found.isNotEmpty(), asked = YouTube.PAGE) }
    }

    /** The next videos for the same words. */
    fun seekMore() {
        val s = searching.value
        if (s.busy || !s.more) return
        searching.value = s.copy(busy = true, trouble = null)
        seeking = attempt("The search", { t -> searching.update { it.copy(busy = false, trouble = t) } }) {
            val found = app.youtube.search(s.words, s.asked).filter { v -> s.videos.none { it.link == v.link } }
            searching.value = s.copy(videos = s.videos + found, more = found.isNotEmpty(), asked = s.asked + YouTube.PAGE)
        }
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
        work = labor("The download", "Asking for the video", ::failed) { say ->
            val known = if (video.seconds > 0) video else app.youtube.look(video.link).also { v -> cut.update { it.copy(video = v) } }
            val raw = app.youtube.download(known.link, prefs.value.sharp) { p -> say("Fetching the video", p); cut.update { if (it.raw == null) it.copy(part = p) else it } }
            // A shared address says nothing of the length, and YouTube is sometimes off by a second.
            val length = app.studio.length(raw.video)
            if (length <= 0) throw Trouble("This phone cannot play that video.")
            cut.update { it.copy(video = known.copy(seconds = length / 1000.0), raw = raw, part = null) }
            app.backstage.call("The video is here", "Choose the piece you want to dub")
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
        work = labor("Making the clip", "Making the clip", ::failed) { say ->
            cut.update { it.copy(making = Making(Step.CUT), trouble = null) }
            val clip = app.maker.make(video, raw, start, end) { m -> say(m.step.label, m.part); cut.update { it.copy(making = m) } }
            cut.value = Cutting()
            app.backstage.call("Your clip is ready", clip.title)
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
    fun rewrite(clip: Clip) = labor("Writing the script", "Writing the script") { say ->
        try { shelf.save(app.maker.script(clip) { m -> say(m.step.label, m.part); busyWith.value = clip.id to m }) } finally { busyWith.value = null }
    }

    /** Adds a line to [clip] for each sound without words that is heard in it. */
    fun findSounds(clip: Clip) = labor("Looking for sounds", "Listening to the clip") {
        busyWith.value = clip.id to Making(Step.SOUNDS)
        try {
            val new = app.maker.sounds(clip)
            val n = new.lines.count { l -> clip.lines.none { it.id == l.id } }
            if (n > 0) shelf.save(new)
            tell(if (n == 0) "No screams, laughs or the like were noticed" else if (n == 1) "One sound found" else "$n sounds found")
        } finally { busyWith.value = null }
    }

    /** Makes the sound without voices, for a clip that was made before the kit was there. */
    fun mute(clip: Clip) = labor("Taking the voices out", "Taking the voices out") {
        busyWith.value = clip.id to Making(Step.VOICES)
        try { if (!app.maker.bed(clip)) tell("The voices could not be taken out. Lines are muted instead.") else app.maker.hearOld() } finally { busyWith.value = null }
    }

    /** Fetches the pictures of a clip that came out of a backup. */
    fun bring(clip: Clip) {
        if (busyWith.value != null) return tell("One clip after the other")
        busyWith.value = clip.id to Making(Step.FETCH)
        labor("Fetching the clip", "Fetching the video") { say ->
            try { app.maker.bring(clip) { m -> say(m.step.label, m.part); busyWith.value = clip.id to m } } finally { busyWith.value = null }
            app.backstage.call("Your clip is ready", clip.title)
        }
    }

    private val hearing = kotlinx.coroutines.sync.Mutex()
    private var under: Clip? = null

    /** What will be heard behind the voices of a dub of [clip], as a file. It is the same file each time. */
    suspend fun behind(clip: Clip): File = hearing.withLock {
        // The long part is only done again when something about it has changed, and not for every step of a slider.
        val of = clip.copy(title = "", roles = emptyList(), lines = clip.lines.filter { !it.cover }.map { it.copy(id = 0, behind = 100, text = "", role = minOf(it.role, 0), sound = false) })
        val ground = File(app.cacheDir, "behind-ground.wav")
        val to = File(app.cacheDir, "behind.wav")
        kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
            if (under != of || !ground.exists()) { under = null; com.l0gic0l.kowalski.sound.Decoder.ground(clip, shelf.video(clip), shelf.bed(clip).takeIf { clip.original == Original.REMOVE && it.exists() }, ground); under = of }
            com.l0gic0l.kowalski.sound.Mixer.mix(ground, emptyList(), to, behind = com.l0gic0l.kowalski.sound.Mixer.behind(clip))
        }
        to
    }

    fun hasBed(clip: Clip): Boolean = shelf.bed(clip).exists()
    /** Opens Tritomite, or the page to get it from. */
    fun openTritomite() { runCatching { app.startActivity(kit.opening()) }.onFailure { tell("No app can open Tritomite's page") } }

    /** The same with the model that writes on offer. */
    fun openWriter() { runCatching { app.startActivity(muse.opening()) }.onFailure { tell("No app can open Tritomite's page") } }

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

    /** Sends plain words to another app. */
    fun shareWords(words: String) { runCatching { app.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, words), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { tell("No app can take this") } }

    /** Hands on a preset: the script and which piece of which video it is for, without the video. */
    fun sharePreset(clip: Clip) = attempt("Sharing") {
        if (clip.link == null) throw Trouble("Only clips from YouTube can be shared as presets.")
        send(shared("${clip.title.take(60)}.kowalski.json") { it.writeText(AppJson.encodeToString(Clip.serializer(), clip)) }, "application/json")
    }

    /**
     * Opens a file that this app has written: a preset, a request, the answer to one, or a backup. [onPreset] is
     * called before the clip of a preset is made, and [onClip] when it is there.
     */
    fun openPack(uri: Uri, onPreset: () -> Unit = {}, onClip: (Clip) -> Unit, onRequest: (Request) -> Unit) {
        attempt("Opening the file") {
            val file = File(app.cacheDir, "opened").apply { deleteRecursively(); mkdirs() }.let { File(it, "file") }
            withContext(Dispatchers.IO) { (app.contentResolver.openInputStream(uri) ?: throw Trouble("That file could not be opened.")).use { from -> file.outputStream().use(from::copyTo) } }
            if (withContext(Dispatchers.IO) { file.inputStream().use { it.read() } } == '{'.code) { openPreset(file, onPreset, onClip); return@attempt }
            unpacked(file) { kind, box ->
                when (kind) {
                    Pack.BACKUP -> { val n = withContext(Dispatchers.IO) { app.keeper.read(box) }; tell(if (n == 0) "Everything in that backup is here already" else "$n ${if (n == 1) "clip" else "clips"} brought back") }
                    Pack.REQUEST -> { val r = withContext(Dispatchers.IO) { app.posts.openRequest(box) }; onRequest(r); if (r.open.isEmpty() && r.dub == null) combine(r) }
                    Pack.ANSWER -> { val r = withContext(Dispatchers.IO) { app.posts.openAnswer(box) }; onRequest(r); arrived(r) }
                    else -> throw Trouble("That is no file of Kowalski.")
                }
            }
        }
    }

    private suspend fun unpacked(file: File, f: suspend (String?, File) -> Unit) {
        val box = File(app.cacheDir, "unpacked-${UUID.randomUUID()}")
        try { f(withContext(Dispatchers.IO) { file.inputStream().use { Pack.read(it, box) } }, box) } finally { withContext(NonCancellable + Dispatchers.IO) { box.deleteRecursively() } }
    }

    private suspend fun openPreset(file: File, onPreset: () -> Unit, onClip: (Clip) -> Unit) {
        val text = withContext(Dispatchers.IO) { if (file.length() > 1 shl 20) throw Trouble("That file is not a preset of Kowalski."); file.readText() }
        val preset = try { AppJson.decodeFromString(Clip.serializer(), text) } catch (e: IllegalArgumentException) { throw Trouble("That file is not a preset of Kowalski.", e) }
        if (preset.length !in Clip.SHORTEST..Clip.LONGEST) throw Trouble("That file is not a preset of Kowalski.")
        work?.cancel()
        cut.value = Cutting(Video(preset.link.orEmpty(), preset.title, preset.by, preset.picture, preset.length / 1000.0), making = Making(Step.FETCH))
        onPreset()
        work = labor("Making the clip", "Fetching the video", ::failed) { say ->
            val clip = app.maker.remake(preset) { m -> say(m.step.label, m.part); cut.update { it.copy(making = m) } }
            cut.value = Cutting()
            app.backstage.call("Your clip is ready", clip.title)
            onClip(clip)
        }
    }

    fun shareDub(dub: Dub) = attempt("Sharing") { val file = worded(dub); send(shared("${dub.title.take(60)} (dub).mp4") { file.copyTo(it, overwrite = true) }, "video/mp4") }

    /** The file of [dub] to give away. The person hears of it when that takes a while. */
    private suspend fun worded(dub: Dub): File {
        if (prefs.value.subtitles && dub.captions.isNotEmpty() && !shelf.worded(dub).exists()) tell("Putting the words on the video")
        return app.outgoing(dub)
    }

    fun saveDub(dub: Dub) = attempt("Saving") { worded(dub); tell("Saved to ${app.keeper.export(dub)}") }

    // Copies outside of the app

    fun chooseFolder(uri: Uri) = attempt("Using that folder") { val n = app.keeper.choose(uri); tell(if (n > 0) "$n ${if (n == 1) "clip" else "clips"} brought back from the backup there" else "Dubs and backups go there from now on") }
    fun backUpNow() = attempt("The backup") { app.keeper.backUp(); tell("The backup is up to date") }
    fun shareBackup() = attempt("Sharing") { send(shared("Kowalski backup.zip") { it.outputStream().use(app.keeper::write) }, "application/zip") }

    // Requests

    val posts get() = app.posts
    private var box: Postbox? = null
    private var boxWork: Int? = null
    private val offered = MutableStateFlow<String?>(null)
    /** The request that others in this Wi-Fi can fetch now. */
    val offering: StateFlow<String?> = offered.asStateFlow()
    private val joined = MutableStateFlow<Pair<String, Float>?>(null)
    /** The request that is being put together. */
    val joining: StateFlow<Pair<String, Float>?> = joined.asStateFlow()

    fun askOthers(clip: Clip, onDone: (Request) -> Unit) = attempt("The request") { onDone(posts.ask(clip, prefs.value.name.ifEmpty { "A friend" }, prefs.value.face)) }
    fun shareRequest(r: Request) = attempt("Sharing") { send(shared("${r.clip.title.take(50)} (request).kowalski") { posts.write(r, it) }, "application/octet-stream") }
    fun shareAnswer(r: Request, a: Answer) = attempt("Sharing") { send(shared("${r.clip.title.take(50)} (${a.name}).kowalski") { posts.write(r, a, it) }, "application/octet-stream"); posts.sent(r.id) }

    private fun Posts.write(r: Request, to: File) = to.outputStream().use { write(r, it) }
    private fun Posts.write(r: Request, a: Answer, to: File) = to.outputStream().use { write(r, a, it) }

    /** Lets others in this Wi-Fi fetch the request, and bring their recordings back. */
    fun offer(r: Request) = attempt("Offering the request") {
        withdraw()
        val file = File(app.cacheDir, "offered/request").apply { parentFile?.mkdirs() }
        val b = withContext(Dispatchers.IO) { posts.write(r, file); Postbox(file, File(app.cacheDir, "offered")) { got -> unpacked(got) { kind, at -> if (kind != Pack.ANSWER) throw Trouble("That is no recording."); val now = posts.openAnswer(at)
            // Whoever fetches the request from now on gets this recording with it.
            withContext(Dispatchers.IO) { val new = File(file.path + ".new"); posts.write(now, new); new.renameTo(file) }
            viewModelScope.launch { arrived(now) }
        } } }
        box = b
        app.nearby.tell("${r.clip.title.take(38)} #${r.mark}", b.port)
        boxWork = app.backstage.begin("Waiting for recordings over Wi-Fi")
        offered.value = r.id
    }

    fun withdraw() {
        box?.close(); box = null
        boxWork?.let(app.backstage::end); boxWork = null
        if (offered.value != null) app.nearby.hush()
        offered.value = null
    }

    /** Fetches a request that somebody in this Wi-Fi offers. */
    fun fetchRequest(from: Found, onDone: (Request) -> Unit) = attempt("Fetching the request") {
        val file = File(app.cacheDir, "fetched")
        try { Postbox.fetch(from.address, from.port, file, { app.nearby.socket(from.address) }); unpacked(file) { kind, at -> if (kind != Pack.REQUEST) throw Trouble("That is no request."); onDone(withContext(Dispatchers.IO) { posts.openRequest(at, from.address, from.port) }) } } finally { file.delete() }
    }

    /** Brings the answer over Wi-Fi to whoever asked. */
    fun handIn(r: Request, a: Answer) = attempt("Handing in") {
        val near = app.nearby.found.value.firstOrNull { it.name.contains("#${r.mark}") }
        val address = near?.address ?: r.address ?: throw Trouble("Nobody offers this request in this Wi-Fi now. Send it as a file.")
        val file = File(app.cacheDir, "answer")
        try {
            withContext(Dispatchers.IO) { posts.write(r, a, file) }
            try { Postbox.bring(address, near?.port ?: r.port, file, { app.nearby.socket(address) }) } catch (e: java.net.SocketException) { throw Trouble("The other phone does not answer in this Wi-Fi. Send it as a file.", e) } catch (e: java.net.SocketTimeoutException) { throw Trouble("The other phone does not answer in this Wi-Fi. Send it as a file.", e) }
            posts.sent(r.id)
            tell("Your recording is there")
        } finally { file.delete() }
    }

    /** Opens the booth for some voices of a request. */
    fun record(r: Request, roles: Set<Int>) {
        leave()
        val p = prefs.value
        val at = box()
        val going = Draft("request ${r.id} ${roles.sorted()}", r.clip, 0, 0, request = r.id, roles = roles)
        val desk = Desk(r, roles, p.name.ifEmpty { "Me" }, p.face, posts, at) { take, done ->
            attempt("Keeping the recording") {
                // Several people can record on one phone, each their own voices.
                val a = Answer(r.id, idOf(app.prefs.key + r.id + roles.sorted()), p.name.ifEmpty { "Somebody" }, p.face, roles, System.currentTimeMillis(), done.timing, done.behind)
                val now = withContext(Dispatchers.IO) { posts.answer(r.id, a, take) }
                app.drafts.delete(going.key)
                leave(done = true)
                // It is put together wherever the last voice comes in, whoever sent the request out.
                if (now.open.isEmpty()) combine(now) else tell("${now.open.size} ${if (now.open.size == 1) "voice is" else "voices are"} still open")
                if (!r.mine && r.address != null) now.answers.firstOrNull { it.who == a.who }?.let { handIn(now, it) }
            }
        }
        enter(Session(app, desk, shelf, app.maker, app.studio, app.prefs, at, app.drafts, going), "Recording for ${r.from}")
    }

    /** With the last recording there, the dub is put together by itself. */
    private fun arrived(r: Request) {
        val from = r.answers.lastOrNull()?.name.orEmpty()
        if (r.open.isEmpty()) combine(r) else { tell("$from has handed in"); app.backstage.call("$from has handed in", "${r.open.size} ${if (r.open.size == 1) "voice is" else "voices are"} still open") }
    }

    fun combine(r: Request) {
        if (joined.value != null) return
        joined.value = r.id to 0f
        labor("Putting the dub together", "Putting the dub together") { say ->
            try { val dub = posts.combine(r.id) { p -> say("Putting the dub together", p); joined.value = r.id to p }; tell("The dub is finished"); app.backstage.call("The dub is finished", dub.title) } finally { joined.value = null }
        }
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
    /** A VPN is on, which is the first thing to look at when phones do not find each other. Looked up while somebody watches. */
    val vpn: Flow<Boolean> = flow { while (true) { emit(app.finder.hidden()); delay(3_000) } }.distinctUntilChanged().flowOn(Dispatchers.IO)
    /** This phone hosts for others, but is in no network where they could reach it. */
    private val apart = MutableStateFlow(false)
    val unreachable: StateFlow<Boolean> = apart.asStateFlow()
    private var telling: Job? = null

    private var showWork: Int? = null
    /** Shows [session], and keeps its connections while another app is in front. */
    private fun enter(session: Session, label: String) { showWork = app.backstage.begin(label); playing.value = session }

    /** An empty folder for the files of one show. That of the show before goes later, as its dub may still be on the way to the shelf. */
    private fun box(): File {
        val now = System.currentTimeMillis()
        app.cacheDir.listFiles { f -> f.name.startsWith("show") && f.lastModified() < now - 10 * 60_000 }?.forEach { it.deleteRecursively() }
        return File(app.cacheDir, "show-$now-${System.nanoTime()}").apply { mkdirs() }
    }

    /** Opens a show of this phone's own. [alone], nobody else can come in. */
    fun host(alone: Boolean, clip: Clip? = null) {
        leave()
        val p = prefs.value
        val box = box()
        lateinit var host: Host
        host = Host(p.name.ifEmpty { "Skipper" }, p.face, app.prefs.key, box, files = { name ->
            val s = host.show.value
            val c = s?.clip
            when {
                c != null && name == Files.video(c.footage) -> shelf.video(c)
                c != null && name == Files.bed(c.id) -> shelf.bed(c)
                s != null && name == Files.dub(s.round) -> File(box, "$name.m4a")
                s != null && s.reel && name == Files.reel(s.round) -> File(box, "$name.mp4")
                // Those who take turns hear the ones before them.
                s != null && s.rules.turns && s.players.any { it.done && name == Files.take(s.round, it.id) } -> File(box, name)
                else -> null
            }
        })
        if (!alone) {
            host.open()
            telling = viewModelScope.launch {
                // The phone may get into a Wi-Fi, or open its hotspot, while the show is open already.
                launch { while (true) { roomCode.value = withContext(Dispatchers.IO) { Code.here() }?.let { Code.of(it, host.port) }; apart.value = roomCode.value == null; delay(3_000) } }
                // A locked room is not to be found.
                host.show.filterNotNull().map { it.locked to it.name }.distinctUntilChanged().collect { (locked, name) -> if (locked) app.finder.hush() else app.finder.tell(name, host.port) }
            }
        }
        if (clip != null) host.ask(pick(clip))
        enter(Session(app, host, shelf, app.maker, app.studio, app.prefs, box, app.drafts), "Your show is open")
    }

    /** What can be gone on with from the stage: requests, and dubs of one person alone. */
    val unfinished: Flow<List<Draft>> = kotlinx.coroutines.flow.combine(app.drafts.all, shelf.clips, app.posts.all) { all, clips, requests -> all.filter { d -> if (d.request != null) requests.any { it.id == d.request } else d.alone && clips.any { it.id == d.clip.id } } }

    /** Back into the booth, where the recordings of [d] are waiting. */
    fun goOn(d: Draft) {
        d.request?.let { id -> return posts.request(id)?.let { record(it, d.roles) } ?: tell("The request is gone.") }
        // The words are in the script already, and one who was interrupted has no clock running.
        host(alone = true, d.clip)
        val seat = playing.value?.seat ?: return
        seat.ask(Ask.Set(d.rules.copy(script = if (d.rules.script == ScriptMode.REWRITE) ScriptMode.CAPTIONS else d.rules.script, minutes = 0, turns = false)))
        viewModelScope.launch { seat.show.filterNotNull().first { com.l0gic0l.kowalski.game.Referee.canStart(it) || it.phase != Phase.LOBBY }; if (playing.value?.seat === seat && seat.show.value?.phase == Phase.LOBBY) seat.ask(Ask.Start(System.nanoTime(), seat.now())) }
    }
    fun drop(d: Draft) = app.drafts.delete(d.key)

    private fun pick(clip: Clip) = Ask.Pick(clip, clip.original == Original.REMOVE && hasBed(clip))
    /** The host plays [clip] next. A guest suggests it. */
    fun choose(clip: Clip) {
        val seat = playing.value?.seat ?: return
        if (seat.hosting) return seat.ask(pick(clip))
        if (clip.link == null) return tell("Only clips from YouTube can be suggested")
        seat.ask(Ask.Wish(clip))
        tell("The host sees your suggestion")
    }

    /** The host takes a clip that a guest has suggested. It is made here first, as the others may need it from this phone. */
    fun grant(wish: Clip) {
        val seat = playing.value?.seat?.takeIf { it.hosting } ?: return
        (shelf.clips.value.firstOrNull { it.footage == wish.footage && it.parts == wish.parts })?.let { return choose(it) }
        if (busyWith.value != null) return tell("One clip after the other")
        busyWith.value = wish.id to Making(Step.FETCH)
        labor("Fetching the clip", "Fetching the video") { say ->
            val clip = try { app.maker.remake(wish) { m -> say(m.step.label, m.part); busyWith.value = wish.id to m } } finally { busyWith.value = null }
            // The show may be over by now, or be in the middle of another clip.
            if (playing.value?.seat === seat && seat.show.value?.phase == Phase.LOBBY) choose(clip) else tell("The clip is on your shelf")
        }
    }

    fun join(address: String, port: Int) {
        leave()
        val p = prefs.value
        val guest = Guest(address, port, p.name.ifEmpty { "Private" }, p.face, app.prefs.key, { app.finder.socket(address) })
        guest.open()
        enter(Session(app, guest, shelf, app.maker, app.studio, app.prefs, box(), app.drafts), "You are in a show")
    }

    /** False when [text] is no code of a room. */
    fun join(text: String): Boolean { val (address, port) = Code.read(text) ?: return false; join(address, port); return true }

    /** Out of the show. Recordings stay for the next time, unless they are [done] with. */
    fun leave(done: Boolean = false) {
        telling?.cancel()
        roomCode.value = null
        apart.value = false
        playing.value?.let { it.close(done); app.finder.hush() }
        playing.value = null
        showWork?.let(app.backstage::end)
        showWork = null
    }

    /** True while leaving would cost somebody their work. */
    val inTheMiddle: Boolean get() = playing.value?.seat?.let { s -> s.show.value.let { it != null && (it.phase in Phase.WRITE..Phase.VOTE || s.hosting && it.players.size > 1) } && !s.over.value } == true

    override fun onCleared() { leave(); withdraw() }
}
