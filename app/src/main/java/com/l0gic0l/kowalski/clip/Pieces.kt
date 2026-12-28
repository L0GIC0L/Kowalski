package com.l0gic0l.kowalski.clip

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request

/** A file on the web, and the headers to ask for it with. */
data class Source(val url: String, val headers: Map<String, String> = emptyMap(), val size: Long? = null)

/** Fetches files in pieces, several at once. YouTube gives each connection only so much, and four of them get four times that. */
class Pieces(private val client: OkHttpClient, private val piece: Long = 2L shl 20, atOnce: Int = 5) {
    private val lines = Semaphore(atOnce)

    /** Fetches every one of [files] and tells how much of all of them is there. */
    suspend fun fetch(files: List<Pair<Source, File>>, onPart: (Float) -> Unit) = coroutineScope {
        val known = files.map { (from, to) -> Triple(from, to, from.size ?: runInterruptible(Dispatchers.IO) { sizeOf(from) }) }
        val whole = known.sumOf { it.third }.coerceAtLeast(1)
        val got = AtomicLong()
        known.flatMap { (from, to, size) ->
            to.parentFile?.mkdirs()
            RandomAccessFile(to, "rw").use { it.setLength(size) }
            (0 until size step piece).map { at -> async { lines.withPermit { patiently { runInterruptible(Dispatchers.IO) { get(from, to, at, minOf(at + piece, size)) { n -> onPart(got.addAndGet(n).toFloat() / whole) } } } } } }
        }.awaitAll()
        Unit
    }

    private suspend fun patiently(f: suspend () -> Unit) {
        for (wait in listOf(300L, 1_200L)) try { return f() } catch (e: IOException) { delay(wait) }
        f()
    }

    private fun ask(from: Source, range: String) = client.newCall(Request.Builder().url(from.url).apply { for ((k, v) in from.headers) header(k, v) }.header("Range", range).header("Accept-Encoding", "identity").build())

    private fun sizeOf(from: Source): Long = ask(from, "bytes=0-0").execute().use { r ->
        r.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()?.takeIf { r.code == 206 && it > 0 } ?: throw IOException("Answer ${r.code} without a size")
    }

    private fun get(from: Source, to: File, start: Long, end: Long, onBytes: (Long) -> Unit) = ask(from, "bytes=$start-${end - 1}").execute().use { r ->
        if (r.code != 206) throw IOException("Answer ${r.code} to a piece")
        var at = start
        try {
            RandomAccessFile(to, "rw").use { out ->
                out.seek(start)
                val source = r.body.byteStream()
                val part = ByteArray(1 shl 16)
                while (at < end) { val n = source.read(part, 0, minOf(part.size.toLong(), end - at).toInt()); if (n < 0) break; out.write(part, 0, n); at += n; onBytes(n.toLong()) }
            }
            if (at < end) throw IOException("A piece broke off")
        } catch (e: IOException) {
            // The piece is asked for again from its beginning.
            onBytes(start - at)
            throw e
        }
    }
}
