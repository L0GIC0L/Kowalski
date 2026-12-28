package com.l0gic0l.kowalski.data

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable

/** Everything in a backup. Clips from YouTube are there without their pictures, which can be fetched again. */
@Serializable
data class Backup(val version: Int = 1, val made: Long = 0, val clips: List<Clip> = emptyList())

/** Files of the app for the outside: a ZIP with one description in JSON and what belongs to it. */
object Pack {
    const val BACKUP = "backup.json"
    const val REQUEST = "request.json"
    const val ANSWER = "answer.json"
    private const val MOST_TEXT = 16L shl 20
    /** For all files together. */
    private const val MOST_FILE = 2L shl 30
    private const val MOST_FILES = 500
    private val NAME = Regex("[\\w-]{1,80}\\.(json|m4a|mp4|wav)")

    /** Writes [text] as [name], and [files] by their names. */
    fun write(to: OutputStream, name: String, text: String, files: Map<String, File> = emptyMap()) = ZipOutputStream(to.buffered(1 shl 16)).use { zip ->
        zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry()
        for ((n, f) in files) { zip.putNextEntry(ZipEntry(n)); f.inputStream().use { it.copyTo(zip, 1 shl 16) }; zip.closeEntry() }
    }

    /**
     * Unpacks into the empty folder [into] and says what it is: [BACKUP], [REQUEST] or [ANSWER]; null when it is no
     * file of the app. It can come from anybody, so only names and sizes that the app itself would write are taken.
     */
    fun read(from: InputStream, into: File): String? {
        into.mkdirs()
        var kind: String? = null
        ZipInputStream(from.buffered(1 shl 16)).use { zip ->
            var n = 0
            var room = MOST_FILE
            while (true) {
                val e = zip.nextEntry ?: break
                if (++n > MOST_FILES) throw IOException("Too many files")
                if (!NAME.matches(e.name)) continue
                val most = if (e.name.endsWith(".json")) MOST_TEXT else room
                room -= File(into, e.name).outputStream().use { copy(zip, it, most) }
                if (e.name == BACKUP || e.name == REQUEST || e.name == ANSWER) kind = e.name
            }
        }
        return kind
    }

    private fun copy(from: InputStream, to: OutputStream, most: Long): Long {
        val part = ByteArray(1 shl 16)
        var got = 0L
        while (true) { val n = from.read(part); if (n < 0) return got; got += n; if (got > most) throw IOException("Too large"); to.write(part, 0, n) }
    }

    fun <T> text(kind: KSerializer<T>, folder: File, name: String): T = try { AppJson.decodeFromString(kind, File(folder, name).readText()) } catch (e: IllegalArgumentException) { throw IOException("Not readable: $name", e) }
}
