package com.l0gic0l.kowalski.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.documentfile.provider.DocumentFile
import com.l0gic0l.kowalski.clip.Trouble
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Keeps copies outside of the app: finished dubs, and a backup of all clips after each change. */
class Keeper(private val context: Context, private val shelf: Shelf, private val prefs: Prefs, private val scope: CoroutineScope, /** The file of a dub as it leaves the app. */ private val outgoing: suspend (Dub) -> File) {
    private val turns = Mutex()
    /** This one is in the backup that Android makes of the phone. */
    private val inner = File(context.filesDir, BACKUP_FILE)

    @OptIn(FlowPreview::class)
    fun start() {
        shelf.onDub = { dub -> if (prefs.now.export) scope.launch { try { export(dub) } catch (e: Exception) { Journal.note("Keeper", "The dub was not exported: $e") } } }
        scope.launch {
            // On a new phone Android has brought back the backup, but not the clips.
            withContext(Dispatchers.IO) { runCatching { AppJson.decodeFromString(Backup.serializer(), inner.readText()) }.getOrNull()?.let { shelf.recall(it.clips) } }
            combine(shelf.clips, shelf.away) { a, b -> a + b }.debounce(4_000).collect { all ->
                try { if (withContext(Dispatchers.IO) { changed(all) }) { inside(all); if (prefs.now.folder != null) backUp() } } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; Journal.note("Keeper", "No backup: $e") }
            }
        }
    }

    private fun textOf(all: List<Clip>, made: Long = System.currentTimeMillis()) = AppJson.encodeToString(Backup.serializer(), Backup(made = made, clips = all.sortedBy { it.id }))
    private fun changed(all: List<Clip>): Boolean { val had = runCatching { AppJson.decodeFromString(Backup.serializer(), inner.readText()).clips }.getOrNull(); return all.sortedBy { it.id } != had && (all.isNotEmpty() || had != null) }
    private suspend fun inside(all: List<Clip>) = withContext(Dispatchers.IO) { inner.replaceText(textOf(all)) }

    /** Writes a backup of everything. Videos that are not from YouTube are in it, as nothing else could bring them back. */
    fun write(to: OutputStream) {
        val all = shelf.clips.value + shelf.away.value
        Pack.write(to, Pack.BACKUP, textOf(all), all.filter { it.link == null }.associate { "${it.id}.mp4" to shelf.video(it) }.filterValues { it.exists() })
    }

    /** Takes in the backup that was unpacked into [folder]. Says how many clips are new. */
    fun read(folder: File): Int {
        val backup = Pack.text(Backup.serializer(), folder, Pack.BACKUP)
        val had = (shelf.clips.value + shelf.away.value).map { it.id }.toSet()
        var n = shelf.recall(backup.clips.filter { it.length in Clip.SHORTEST..Clip.LONGEST })
        for (c in backup.clips.filter { it.link == null && it.id !in had && Regex("[\\w-]{1,64}").matches(it.id) }) {
            val video = File(folder, "${c.id}.mp4").takeIf { it.exists() } ?: continue
            shelf.folder(c).mkdirs()
            video.copyTo(shelf.video(c), overwrite = true)
            shelf.save(c)
            n++
        }
        return n
    }

    private fun home(): DocumentFile? = prefs.now.folder?.let { DocumentFile.fromTreeUri(context, Uri.parse(it)) }?.takeIf { it.canWrite() }
    /** What the chosen folder is called, or null when there is none any more. */
    fun folderName(): String? = home()?.name

    /** Uses [uri] for dubs and backups from now on. A backup that lies there already is taken in first. Says how many clips it brought. */
    suspend fun choose(uri: Uri): Int = withContext(Dispatchers.IO) {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        prefs.change { copy(folder = uri.toString()) }
        val old = home()?.findFile(NAME)
        val n = if (old == null) 0 else {
            val box = File(context.cacheDir, "unpacked").apply { deleteRecursively() }
            try { context.contentResolver.openInputStream(old.uri)?.use { if (Pack.read(it, box) == Pack.BACKUP) read(box) else 0 } ?: 0 } finally { box.deleteRecursively() }
        }
        backUp()
        n
    }

    fun forget() {
        prefs.now.folder?.let { runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(it), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } }
        prefs.change { copy(folder = null) }
    }

    /** Writes the backup into the chosen folder. The one before goes only when the new one is whole. */
    suspend fun backUp() = turns.withLock {
        withContext(Dispatchers.IO) {
            val home = home() ?: throw Trouble("The folder for backups is gone. Choose it again in Settings.")
            home.findFile(DRAFT)?.delete()
            val draft = home.createFile("application/zip", DRAFT) ?: throw Trouble("That folder does not take files.")
            try { (context.contentResolver.openOutputStream(draft.uri) ?: throw IOException("No stream")).use(::write) } catch (e: IOException) { draft.delete(); throw e }
            home.findFile(NAME)?.delete()
            if (!draft.renameTo(NAME)) throw IOException("The backup kept its first name")
        }
    }

    /** Copies [dub] to the chosen folder, or else to the gallery. Says where it went. */
    suspend fun export(dub: Dub): String = withContext(Dispatchers.IO) {
        val file = outgoing(dub)
        val name = "${dub.title.take(60)} (dub).mp4".replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "")
        val home = home()
        if (home != null) {
            val to = home.createFile("video/mp4", name) ?: throw Trouble("The chosen folder does not take the dub.")
            try { (context.contentResolver.openOutputStream(to.uri) ?: throw IOException("No stream")).use { out -> file.inputStream().use { it.copyTo(out) } } } catch (e: IOException) { to.delete(); throw e }
            home.name ?: "your folder"
        } else if (Build.VERSION.SDK_INT >= 29) { gallery(file, name); "Movies/Kowalski" } else throw Trouble("Choose a folder in Settings first.")
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun gallery(file: File, name: String) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name); put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Kowalski"); put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: throw Trouble("The gallery does not take the dub.")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("No stream")).use { to -> file.inputStream().use { it.copyTo(to) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        } catch (e: IOException) { resolver.delete(uri, null, null); throw e }
    }

    companion object {
        const val BACKUP_FILE = "backup.json"
        const val NAME = "Kowalski backup.zip"
        private const val DRAFT = "Kowalski backup, new.zip"
    }
}
