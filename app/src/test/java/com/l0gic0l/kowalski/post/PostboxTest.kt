package com.l0gic0l.kowalski.post

import java.io.File
import java.io.IOException
import java.util.Collections
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Real connections on this computer. */
class PostboxTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun aRequestGoesOutAndAnswersComeIn() = runBlocking {
        val request = folder.newFile().apply { writeBytes(ByteArray(200_000) { it.toByte() }) }
        val came = Collections.synchronizedList(ArrayList<ByteArray>())
        val box = Postbox(request, folder.newFolder()) { f -> if (f.length() < 10) throw IOException("Too short"); came += f.readBytes() }
        try {
            val got = File(folder.root, "got")
            Postbox.fetch("127.0.0.1", box.port, got)
            assertArrayEquals(request.readBytes(), got.readBytes())
            Postbox.bring("127.0.0.1", box.port, got)
            assertEquals(1, came.size)
            assertArrayEquals(request.readBytes(), came[0])
            val short = folder.newFile().apply { writeText("x") }
            assertEquals("Too short", assertThrows(IOException::class.java) { runBlocking { Postbox.bring("127.0.0.1", box.port, short) } }.message)
        } finally { box.close() }
        assertThrows(IOException::class.java) { runBlocking { Postbox.fetch("127.0.0.1", box.port, File(folder.root, "no")) } }
        Unit
    }
}
