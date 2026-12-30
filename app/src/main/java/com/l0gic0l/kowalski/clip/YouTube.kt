package com.l0gic0l.kowalski.clip

import android.content.Context
import com.l0gic0l.kowalski.data.Journal
import com.l0gic0l.kowalski.data.Said
import com.l0gic0l.kowalski.data.idOf
import com.l0gic0l.kowalski.data.replaceText
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol

/** A video that can be cut into clips. */
data class Video(val link: String, val title: String, val by: String, val picture: String?, val seconds: Double)

/** A video on the phone. YouTube keeps pictures and sound of its better ones apart, so [sound] can be a file of its own. */
data class Raw(val video: File, val sound: File? = null)

/** Videos from YouTube, through yt-dlp. It is unpacked the first time it is needed and brings itself up to date. */
class YouTube(private val context: Context, client: () -> OkHttpClient) {
    /** HTTP/2 would send all pieces over one connection. */
    private val pieces by lazy { Pieces(client().newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build()) }
    private val gate = Mutex()
    private var ready = false
    private val prefs by lazy { context.getSharedPreferences("ytdlp", Context.MODE_PRIVATE) }
    private val folder get() = File(context.cacheDir, "raw")

    private suspend fun prepare() = gate.withLock {
        if (ready) return@withLock
        runInterruptible(Dispatchers.IO) {
            try {
                YoutubeDL.getInstance().init(context)
            } catch (e: Exception) {
                throw Trouble("The YouTube part of the app could not start on this phone.", e)
            }
        }
        ready = true
    }

    /** Unpacks yt-dlp and brings it up to date before anyone waits for it. */
    suspend fun warm() {
        try { prepare() } catch (e: Trouble) { return }
        // YouTube changes often, and an old yt-dlp soon stops working.
        if (System.currentTimeMillis() - prefs.getLong(CHECKED, 0) > WEEK) try { update() } catch (e: IOException) { Journal.note("YouTube", "No newer yt-dlp: $e") }
    }

    /** Fetches the newest yt-dlp and says which one that is. */
    suspend fun update(): String {
        prepare()
        return gate.withLock { updateNow() }
    }

    private suspend fun updateNow(): String = runInterruptible(Dispatchers.IO) {
        try {
            YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE)
        } catch (e: Exception) {
            throw Trouble("yt-dlp could not be updated. Try again later.", e)
        }
        prefs.edit().putLong(CHECKED, System.currentTimeMillis()).apply()
        YoutubeDL.getInstance().versionName(context) ?: "newest version"
    }

    /** YouTube's player is a puzzle that takes a phone many seconds, so its solution is kept. */
    private fun ask(url: String) = YoutubeDLRequest(url).addOption("--cache-dir", File(context.cacheDir, "yt-dlp").path).addOption("--no-warnings").addOption("--no-playlist").addOption("--socket-timeout", "20").addOption("--extractor-retries", "1")

    /** Videos that fit [words], without the first [after] of them. */
    suspend fun search(words: String, after: Int = 0): List<Video> {
        prepare()
        val url = "https://www.youtube.com/results".toHttpUrl().newBuilder().addQueryParameter("search_query", words).addQueryParameter("sp", "EgIQAQ==").build()
        return videosOf(answer(ask(url.toString()).addOption("-J").addOption("--flat-playlist").addOption("--playlist-items", "${after + 1}-${after + PAGE}")))
    }

    /** What is known of the video behind [link]. */
    suspend fun look(link: String): Video = videoOf(about(link, false), link)

    private fun told(link: String, sharp: Boolean) = File(context.cacheDir, "told/${idOf(clean(link) + sharp)}.json")

    /**
     * All that YouTube says of a video, with the addresses of its files. Asking takes a phone many seconds, so the
     * answer is kept for as long as the addresses surely work.
     */
    private suspend fun about(link: String, sharp: Boolean): JsonObject {
        prepare()
        val file = told(link, sharp)
        if (System.currentTimeMillis() - file.lastModified() < FRESH) runCatching { return withContext(Dispatchers.IO) { parse(file.readText()) } }
        file.parentFile?.run { listFiles().orEmpty().filter { System.currentTimeMillis() - it.lastModified() > FRESH }.forEach { it.delete() } }
        fun question() = ask(link).addOption("-J").addOption("-f", wanted(sharp)).addOption("--write-subs").addOption("--write-auto-subs")
        val said = try {
            // Most videos can be had without solving the puzzle in YouTube's player, which takes a phone longer than all the rest.
            answer(question().addOption("--extractor-args", "youtube:player_skip=js"))
        } catch (e: Trouble) {
            Journal.note("YouTube", "Asking again, with the player")
            try { answer(question()) } catch (e: Trouble) {
                // Without a format there may still be a reason: the video is live, or held back.
                if (e.cause?.message.orEmpty().contains("format is not available")) answer(ask(link).addOption("-J").addOption("--ignore-no-formats-error")) else throw e
            }
        }
        if (sourcesOf(said) != null) withContext(Dispatchers.IO) { file.replaceText(said.toString()) }
        return said
    }

    private fun wanted(sharp: Boolean): String {
        val most = "[height<=${if (sharp) 720 else 480}]"
        val sizes = (if (sharp) listOf(720, 480, 360, 240) else listOf(480, 360, 240)).joinToString("/", transform = ::sized)
        return "($sizes/bv[vcodec^=avc1]$most/bv$most)+(ba[ext=m4a]/ba)/b$most/b"
    }
    /** The best pictures that are not too large to fetch, as those of a film are. */
    private fun sized(height: Int) = "bv[vcodec^=avc1][height<=$height][filesize<450M]"

    private suspend fun answer(request: YoutubeDLRequest): JsonObject {
        val said = withTimeoutOrNull(LIMIT) { run(request, UUID.randomUUID().toString()) { } } ?: throw Trouble("YouTube did not answer in time. Try again.")
        return withContext(Dispatchers.Default) { parse(said.substring(said.indexOf('{').coerceAtLeast(0))) }
    }

    /** What is said in a video by its own captions, or by those YouTube made; null when there are none. */
    suspend fun captions(link: String): Said? {
        prepare()
        val to = File(context.cacheDir, "captions-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            // Those of the language that is spoken end in "orig"; others may be translations.
            // What was asked about the picture already says where the captions are.
            val known = listOf(false, true).map { told(link, it) }.firstOrNull { f -> System.currentTimeMillis() - f.lastModified() < FRESH && runCatching { parse(f.readText()).let { hasOriginal(it) } }.getOrDefault(false) }
            val request = if (known != null) YoutubeDLRequest(emptyList<String>()).addOption("--load-info-json", known.path).addOption("--no-warnings").addOption("--socket-timeout", "20") else ask(link)
            run(request.addOption("--skip-download").addOption("--ignore-no-formats-error").addOption("--write-subs").addOption("--write-auto-subs").addOption("--sub-langs", ".*-orig,en").addOption("--sub-format", "json3").addOption("-o", "${to.path}/c.%(ext)s"), UUID.randomUUID().toString()) { }
            val file = to.listFiles().orEmpty().filter { it.extension == "json3" }.maxByOrNull { if ("-orig" in it.name) 1 else 0 } ?: return null
            return withContext(Dispatchers.Default) { captionsOf(parse(file.readText())) }
        } finally {
            to.deleteRecursively()
        }
    }

    private val turns = Mutex()

    /** Fetches the video at [link], or takes the copy that is still there from last time. */
    suspend fun download(link: String, sharp: Boolean, onPart: (Float) -> Unit): Raw = turns.withLock {
        prepare()
        folder.mkdirs()
        val name = idOf(clean(link) + sharp)
        there(name)?.let { return it }
        // Those of other videos made room for this one long ago.
        folder.listFiles().orEmpty().filter { !it.name.startsWith(name) }.sortedByDescending { it.lastModified() }.let { all -> var room = KEPT; all.filterIndexed { i, f -> room -= f.length(); i >= 4 || room < 0 } }.forEach { it.delete() }
        if (quickly(link, sharp, name, onPart)) return there(name)!!
        val height = if (sharp) 720 else 480
        var last = 0f
        var second = false
        val request = ask(link).addOption("-f", "${sized(height)}/${sized(360)}/${sized(240)}/bv[vcodec^=avc1][height<=$height]/bv[height<=$height]/b[height<=$height]/b,ba[ext=m4a]/ba/b")
            .addOption("--no-mtime").addOption("--fixup", "never").addOption("--max-filesize", "1500M").addOption("-o", "${folder.path}/$name.%(vcodec.:4)s.%(ext)s")
        try {
            run(request, UUID.randomUUID().toString()) { p ->
                if (p in 0f..100f) { if (p < last - 50) second = true; last = p; onPart(if (second) 0.88f + p / 100 * 0.12f else p / 100 * 0.88f) }
            }
        } catch (e: Trouble) {
            if (there(name) == null) throw e
        }
        File(folder, "$name.done").createNewFile()
        there(name) ?: throw Trouble("YouTube did not give out that video. It may be too large.")
    }

    /** Fetches the files of a video without yt-dlp, which knows only one connection. False when that does not work, and yt-dlp has to do it. */
    private suspend fun quickly(link: String, sharp: Boolean, name: String, onPart: (Float) -> Unit): Boolean {
        val from = sourcesOf(about(link, sharp)) ?: return false
        val large = from.files.sumOf { it.second.size ?: 0 }
        if (large > folder.usableSpace - (200L shl 20)) throw Trouble("There is not enough room on this phone for that video. It needs ${large shr 20} MB.")
        try {
            // YouTube refuses who comes before the time for ads is over.
            delay((from.from - System.currentTimeMillis()).coerceIn(0, 60_000))
            val began = System.currentTimeMillis()
            pieces.fetch(from.files.map { (end, source) -> source to File(folder, "$name.$end") }, onPart)
            Journal.note("YouTube", "Fetched ${from.files.sumOf { (end, _) -> File(folder, "$name.$end").length() } / 1024} KB in ${System.currentTimeMillis() - began} ms")
        } catch (e: IOException) {
            Journal.note("YouTube", "yt-dlp has to fetch it: $e")
            told(link, sharp).delete()
            folder.listFiles().orEmpty().filter { it.name.startsWith("$name.") }.forEach { it.delete() }
            return false
        }
        File(folder, "$name.done").createNewFile()
        return there(name) != null
    }

    private fun there(name: String): Raw? {
        if (!File(folder, "$name.done").exists()) return null
        val files = folder.listFiles().orEmpty().filter { it.name.startsWith("$name.") && it.extension !in setOf("part", "ytdl", "done") }
        val sound = files.firstOrNull { it.name.startsWith("$name.none.") }
        val video = files.firstOrNull { it != sound } ?: return null
        return Raw(video, sound)
    }

    private suspend fun run(request: YoutubeDLRequest, id: String, onPart: (Float) -> Unit): String = try {
        runInterruptible(Dispatchers.IO) { YoutubeDL.getInstance().execute(request, id) { part, _, _ -> onPart(part) }.out }
    } catch (e: Exception) {
        if (e is CancellationException) { YoutubeDL.getInstance().destroyProcessById(id); throw e }
        Journal.note("YouTube", "yt-dlp failed: ${e.message.orEmpty().take(600)}")
        throw Trouble(reason(e.message.orEmpty()), e)
    }

    companion object {
        /** In seconds. A whole video is fetched to cut a piece out of it. */
        const val LONGEST = 4 * 3600
        /** So many videos come with one search. */
        const val PAGE = 30
        /** Fetching a video of more seconds than this takes a while. */
        const val LONG = 40 * 60
        /** So much of fetched videos is kept for the next clip. */
        private const val KEPT = 1L shl 30
        /** One request of a slow phone, with the puzzle and all. */
        private const val LIMIT = 90_000L
        /** YouTube's addresses work for about six hours. */
        private const val FRESH = 4L * 3600 * 1000
        private const val LARGEST = 1500L shl 20
        private const val CHECKED = "checked"
        private const val WEEK = 7L * 24 * 3600 * 1000

        fun knows(url: String): Boolean = url.toHttpUrlOrNull()?.host?.removePrefix("www.")?.removePrefix("m.")?.removePrefix("music.") in setOf("youtube.com", "youtu.be", "youtube-nocookie.com")

        /** The first address of a video in [text], as apps share it with other words around. */
        fun linkIn(text: String): String? = Regex("https?://\\S+").findAll(text).map { it.value.trimEnd('.', ',', ')') }.firstOrNull(::knows)

        /** The same address for the same video, however it was shared. */
        internal fun clean(link: String): String {
            val url = link.toHttpUrlOrNull() ?: return link
            val id = url.queryParameter("v") ?: if (url.host == "youtu.be") url.pathSegments.firstOrNull() else url.pathSegments.takeIf { it.size > 1 && it[0] in setOf("shorts", "embed", "live") }?.get(1)
            return if (knows(link) && id != null && id.matches(Regex("[\\w-]{11}"))) "https://www.youtube.com/watch?v=$id" else link
        }

        /** What yt-dlp says is meant for people who run it by hand. */
        internal fun reason(error: String): String = when {
            "not a bot" in error || "Sign in" in error -> "YouTube wants proof that you are a person, and does not give out this video right now. Try another connection or try later."
            // The apostrophe is not always the same one.
            Regex("This content isn.t available") in error -> "YouTube does not give out this video right now. It may be gone."
            "Private video" in error -> "That video is private."
            "unavailable" in error -> "That video is not available."
            "Unable to download" in error || "resolve" in error -> "Can't reach YouTube. Check your connection."
            "Failed to extract" in error || "report this issue" in error -> "YouTube gave no video. Try again, or update yt-dlp in Settings."
            else -> error.lines().lastOrNull { "ERROR" in it }?.substringAfter("ERROR:")?.trim()?.take(200)?.ifEmpty { null } ?: "YouTube gave no video. Updating yt-dlp in Settings may help."
        }

        /** The files of one video by the ends of their names, and the time in ms from which YouTube gives them out. */
        internal class Sources(val files: List<Pair<String, Source>>, val from: Long)

        /** Null when the files are not plain ones, or too large. */
        internal fun sourcesOf(j: JsonObject): Sources? {
            val chosen = j.arr("requested_formats").mapNotNull { it as? JsonObject }.ifEmpty { listOf(j) }
            val files = chosen.map { f ->
                val url = f.words("url")?.takeIf { f.words("protocol") in setOf("https", "http") } ?: return null
                val end = "${f.words("vcodec")?.take(4) ?: return null}.${f.words("ext")?.filter { it.isLetterOrDigit() } ?: return null}"
                end to Source(url, (f["http_headers"] as? JsonObject).orEmpty().mapNotNull { (k, _) -> (f["http_headers"] as JsonObject).words(k)?.let { k to it } }.toMap(), f.words("filesize")?.toLongOrNull())
            }
            if (files.size > 2 || files.map { it.first }.toSet().size != files.size || files.sumOf { it.second.size ?: 0 } > LARGEST) return null
            return Sources(files, chosen.maxOf { it.words("available_at")?.toDoubleOrNull() ?: 0.0 }.toLong() * 1000)
        }

        /** Whether captions in the spoken language, or in English, are among what is known of a video. */
        internal fun hasOriginal(j: JsonObject): Boolean = listOf("subtitles", "automatic_captions").any { k -> (j[k] as? JsonObject).orEmpty().keys.any { it == "en" || it.endsWith("-orig") } }

        internal fun videoOf(j: JsonObject, link: String): Video {
            if (j.words("live_status") in setOf("is_live", "is_upcoming")) throw Trouble("Live videos cannot be dubbed.")
            // When YouTube holds a video back, yt-dlp still answers, with little more than the address.
            val seconds = j.words("duration")?.toDoubleOrNull() ?: throw Trouble("YouTube does not give out this video right now. Try another connection or try later.")
            if (seconds > LONGEST) throw Trouble("That video is longer than ${LONGEST / 3600} hours. Choose a shorter one.")
            return Video(clean(link), j.words("title") ?: "Video", j.words("channel") ?: j.words("uploader").orEmpty(), j.words("thumbnail"), seconds)
        }

        internal fun videosOf(j: JsonObject): List<Video> = j.arr("entries").mapNotNull { it as? JsonObject }.mapNotNull { e ->
            val id = e.words("id") ?: return@mapNotNull null
            // What is on the air has no end.
            if (e.words("live_status") in setOf("is_live", "is_upcoming") || e.words("concurrent_view_count") != null) return@mapNotNull null
            // YouTube does not always say how long a video is. That is found out when it is opened.
            val seconds = e.words("duration")?.toDoubleOrNull() ?: 0.0
            val picture = e.arr("thumbnails").mapNotNull { it as? JsonObject }.maxByOrNull { it.words("width")?.toIntOrNull() ?: 0 }?.words("url")
            Video("https://www.youtube.com/watch?v=$id", e.words("title") ?: "Video", e.words("channel") ?: e.words("uploader").orEmpty(), picture, seconds)
        }
    }
}
