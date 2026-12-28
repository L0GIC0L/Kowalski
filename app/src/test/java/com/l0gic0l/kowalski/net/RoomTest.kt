package com.l0gic0l.kowalski.net

import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Line
import com.l0gic0l.kowalski.game.Ask
import com.l0gic0l.kowalski.game.Phase
import com.l0gic0l.kowalski.game.Show
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Real connections between a host and guests on this computer. */
class RoomTest {
    @get:Rule val folder = TemporaryFolder()
    private val all = ArrayList<Seat>()
    private val clip = Clip("c1", "Clip", end = 20_000, lines = List(8) { Line(it, it * 2000L, it * 2000L + 1500, "words", it % 2) })

    private fun host(patience: Long = 20_000): Host = Host("Skipper", "x", "host-key", folder.newFolder(), { n -> File(folder.root, n) }, patience = patience).also { it.open(); all += it }
    private fun guest(h: Host, n: Int, clock: () -> Long = { System.nanoTime() / 1_000_000 }, sockets: () -> Socket = { Socket() }) = Guest("127.0.0.1", h.port, "G$n", "y", "key-$n", sockets, clock).also { it.open(); all += it }
    private fun Seat.until(what: (Show) -> Boolean): Show = runBlocking { withTimeout(10_000) { show.first { it != null && what(it) }!! } }

    @After fun closeAll() = all.forEach { it.close() }

    @Test fun eightPhonesPlayARound() {
        val h = host()
        val guests = (1..7).map { guest(h, it) }
        for (s in guests + h) s.until { it.players.size == 8 }
        val ninth = guest(h, 9)
        runBlocking { withTimeout(5_000) { ninth.over.first { it } } }
        assertEquals("The room is full.", ninth.trouble.value)

        h.ask(Ask.Pick(clip, false))
        for (s in guests + h) { s.until { it.clip != null }; s.ask(Ask.Part(clip.footage, 1f)) }
        h.until { s -> s.players.all { it.ready } }
        h.ask(Ask.Start(1, h.now()))
        for (s in guests + h) {
            s.until { it.phase == Phase.RECORD }
            val take = folder.newFile().apply { writeBytes(ByteArray(300_000) { (it % 251).toByte() }) }
            runBlocking { s.put(Files.take(1, s.me), take) }
            s.ask(Ask.Done(true, 50))
        }
        for (s in guests + h) s.until { it.phase == Phase.MIX }
        assertEquals("all phones agree", 1, (guests + h).map { it.show.value }.toSet().size)
    }

    @Test fun filesArriveWhole() = runBlocking {
        val h = host()
        val bytes = ByteArray(3_000_000) { (it * 7).toByte() }
        File(folder.root, "dub-0").writeBytes(bytes)
        val g = guest(h, 1)
        g.until { true }
        val to = File(folder.root, "copy")
        g.get("dub-0", to)
        assertArrayEquals(bytes, to.readBytes())
        try { g.get("nothing", to); fail() } catch (e: IOException) { assertEquals("That file is not there.", e.message) }
        try { g.put(Files.take(0, h.me), to); fail("a take of somebody else") } catch (e: IOException) { }
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", h.port))
            val w = Wire(s)
            w.send(Msg.Get("made up", "dub-0"))
            assertTrue("strangers get nothing", w.read() is Msg.No)
        }
    }

    @Test fun clocksAgree() {
        val h = host()
        // This phone was switched on a day later.
        val g = guest(h, 1, clock = { System.nanoTime() / 1_000_000 - 86_400_000 })
        g.until { true }
        Thread.sleep(1_200)
        assertTrue("off by ${g.now() - h.now()} ms", abs(g.now() - h.now()) < 25)
    }

    @Test fun aLostGuestComesBack() {
        val h = host()
        var last: Socket? = null
        val g = guest(h, 1, sockets = { Socket().also { last = it } })
        guest(h, 2).until { it.players.size == 3 }
        h.ask(Ask.Pick(clip, false))
        for (s in all) { s.until { it.clip != null }; s.ask(Ask.Part(clip.footage, 1f)) }
        h.until { s -> s.players.all { it.ready } }
        h.ask(Ask.Start(1, 0))
        val mine = g.until { it.phase == Phase.RECORD }.linesOf(g.me)
        last!!.close()
        h.until { it.player(g.me)!!.lost }
        h.until { !it.player(g.me)!!.lost }
        assertEquals("with the same lines", mine, g.until { it.player(g.me)!!.here }.linesOf(g.me))
        // The host knows a moment before the guest does.
        runBlocking { withTimeout(5_000) { g.trouble.first { it == null } } }
    }

    /** The voice of the last one is not dropped just because their Wi-Fi was gone for a second. */
    @Test fun aBrokenConnectionEndsNoRound() {
        val h = host(patience = 1_500)
        var last: Socket? = null
        var gone = false
        val g = guest(h, 1, sockets = { if (gone) throw IOException("no Wi-Fi"); Socket().also { last = it } })
        h.until { it.players.size == 2 }
        h.ask(Ask.Pick(clip, false))
        for (s in all) { s.until { it.clip != null }; s.ask(Ask.Part(clip.footage, 1f)) }
        h.until { s -> s.players.all { it.ready } }
        h.ask(Ask.Start(1, 0))
        h.ask(Ask.Done(true))
        gone = true; last!!.close()
        h.until { it.player(g.me)!!.lost }
        assertEquals("still waited for", Phase.RECORD, h.show.value!!.phase)
        gone = false
        h.until { !it.player(g.me)!!.lost }
        assertEquals(Phase.RECORD, h.show.value!!.phase)
        gone = true; last!!.close()
        assertFalse("but not for ever", h.until { it.phase == Phase.MIX }.player(g.me)!!.here)
    }

    @Test fun kickedMeansOut() {
        val h = host()
        val g = guest(h, 1)
        h.until { it.players.size == 2 }
        h.ask(Ask.Kick(g.me))
        runBlocking { withTimeout(5_000) { g.over.first { it } } }
        assertEquals(1, h.show.value!!.players.size)
        val again = guest(h, 1)
        runBlocking { withTimeout(5_000) { again.over.first { it } } }
        assertEquals("The host does not let you in.", again.trouble.value)
    }

    @Test fun theEndIsHeard() {
        val h = host()
        val g = guest(h, 1)
        g.until { true }
        h.close()
        runBlocking { withTimeout(5_000) { g.over.first { it } } }
        assertEquals("The host has ended the show.", g.trouble.value)
    }

    @Test fun codesOfRooms() {
        for (ip in listOf("192.168.1.23", "10.0.0.1", "172.31.255.254", "192.168.43.1")) for (p in Code.PORTS) {
            val code = Code.of(ip, p)!!
            assertEquals(7, code.length)
            assertEquals(ip to p, Code.read(" ${code.lowercase().take(3)}-${code.drop(3)}"))
        }
        assertNull(Code.read("ABC"))
        assertNull(Code.read("ABCDEF0"))
    }

    @Test fun networksAreToldApart() {
        fun ip(a: String) = java.net.InetAddress.getByName(a)
        assertTrue(Code.near(ip("192.168.43.1"), 24, ip("192.168.43.77")))
        assertFalse(Code.near(ip("192.168.1.5"), 24, ip("192.168.43.77")))
        assertTrue(Code.near(ip("10.0.7.1"), 20, ip("10.0.15.9")))
        assertFalse(Code.near(ip("10.0.7.1"), 20, ip("10.0.16.9")))
        assertFalse(Code.near(ip("10.0.7.1"), 24, ip("fe80::1")))
    }

    @Test fun whoeverKnocksInVainHearsWhy() {
        val port = java.net.ServerSocket(0).use { it.localPort }
        val g = Guest("127.0.0.1", port, "G", "y", "key").also { it.open(); all += it }
        runBlocking { withTimeout(3_000) { g.trouble.first { it != null } } }
        assertTrue(g.trouble.value!!, "no show is open" in g.trouble.value!!)
        runBlocking { withTimeout(10_000) { g.over.first { it } } }
        assertTrue(g.trouble.value!!, "same Wi-Fi" in g.trouble.value!!)
    }

    /** Android copies the settings of one phone to the next one of the same person. */
    @Test fun twoPhonesWithTheSameSettingsAreTwoPlayers() {
        fun phone(settings: String, at: String) = com.l0gic0l.kowalski.data.Prefs(folder.newFile().apply { writeText(settings) }, java.io.File(folder.root, at))
        val first = phone("{}", "a")
        first.change { copy(name = "Ada") }
        val copied = com.l0gic0l.kowalski.data.AppJson.encodeToString(com.l0gic0l.kowalski.data.UiPrefs.serializer(), first.now)
        val second = phone(copied, "b")
        assertEquals("Ada", second.now.name)
        assertNotEquals(first.key, second.key)
        assertEquals("the same after a restart", first.key, phone("{}", "a").key)
    }
}
