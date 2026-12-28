package com.l0gic0l.kowalski.clip

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PiecesTest {
    @get:Rule val folder = TemporaryFolder()
    private val picture = Random(1).nextBytes(1_000_003)
    private val sound = Random(2).nextBytes(70_001)
    private val now = AtomicInteger()
    private val most = AtomicInteger()
    private val broken = AtomicInteger(2)
    private var refuse = false
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        executor = Executors.newCachedThreadPool()
        createContext("/") { x ->
            val all = if (x.requestURI.path == "/picture") picture else sound
            val (a, b) = x.requestHeaders.getFirst("Range").removePrefix("bytes=").split('-').map { it.toInt() }
            most.accumulateAndGet(now.incrementAndGet(), ::maxOf)
            Thread.sleep(20)
            if (refuse) x.sendResponseHeaders(403, -1) else {
                x.responseHeaders.add("Content-Range", "bytes $a-$b/${all.size}")
                x.sendResponseHeaders(206, (b - a + 1).toLong())
                // Some connections break in the middle.
                val end = if (b - a > 1000 && broken.getAndDecrement() > 0) a + 500 else b + 1
                x.responseBody.write(all, a, end - a)
            }
            now.decrementAndGet()
            x.close()
        }
        start()
    }
    private fun at(path: String, size: Long? = null) = Source("http://127.0.0.1:${server.address.port}/$path", mapOf("X-Test" to "1"), size)
    @After fun end() = server.stop(0)

    @Test fun filesAreWholeAndComeInManyPieces() = runBlocking {
        val a = File(folder.root, "a"); val b = File(folder.root, "b")
        val parts = Collections.synchronizedList(ArrayList<Float>())
        Pieces(OkHttpClient(), piece = 50_000).fetch(listOf(at("picture") to a, at("sound", 70_001) to b)) { parts += it }
        assertArrayEquals(picture, a.readBytes())
        assertArrayEquals(sound, b.readBytes())
        assertTrue("${most.get()} at once", most.get() in 2..5)
        assertEquals(1f, parts.max(), 0.0001f)
    }

    @Test fun aRefusalIsNotAFile() {
        refuse = true
        assertThrows(IOException::class.java) { runBlocking { Pieces(OkHttpClient()).fetch(listOf(at("picture", 1_000_003) to File(folder.root, "a"))) { } } }
    }
}
