package com.l0gic0l.kowalski.net

import com.l0gic0l.kowalski.data.Journal
import com.l0gic0l.kowalski.game.Ask
import com.l0gic0l.kowalski.game.Show
import com.l0gic0l.kowalski.data.idOf
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingDeque
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

/** A place at somebody else's show. When the connection breaks it comes back by itself. [sockets] makes connections, over Wi-Fi if there is one. */
class Guest(private val address: String, private val port: Int, private val name: String, private val face: String, private val key: String, private val sockets: () -> Socket = { Socket() }, private val clock: () -> Long = { System.nanoTime() / 1_000_000 }, private val io: CoroutineDispatcher = Dispatchers.IO) : Seat {
    override val me = idOf(key)
    override val hosting = false
    private val state = MutableStateFlow<Show?>(null)
    override val show: StateFlow<Show?> = state.asStateFlow()
    private val wrong = MutableStateFlow<String?>(null)
    override val trouble: StateFlow<String?> = wrong.asStateFlow()
    private val ended = MutableStateFlow(false)
    override val over: StateFlow<Boolean> = ended.asStateFlow()
    private val flying = MutableSharedFlow<String>(extraBufferCapacity = 32)
    override val cheers: SharedFlow<String> = flying

    private val scope = CoroutineScope(SupervisorJob() + io)
    private val out = LinkedBlockingDeque<Msg>()
    @Volatile private var wire: Wire? = null
    @Volatile private var token: String? = null
    @Volatile private var part: Ask.Part? = null
    @Volatile private var seated: Ask.Seated? = null

    /** How far the host's clock is ahead of this one, by the quickest answers so far. */
    @Volatile private var ahead = 0L
    private val pongs = ArrayDeque<Pair<Long, Long>>()

    override fun now(): Long = clock() + ahead

    fun open() {
        scope.launch {
            var tries = 0
            while (isActive && !ended.value) {
                try {
                    val before = state.value
                    talk()
                    if (state.value != before || token != null) tries = 0
                } catch (e: IOException) {
                    // Tried again below.
                    Journal.note("Guest", "Try ${tries + 1}: $e")
                    if (token == null) wrong.value = if (e is ConnectException && "refused" in "$e ${e.cause}".lowercase()) "The host's phone is there, but no show is open on it. Trying again\u2026" else "The host does not answer yet. Trying again\u2026"
                }
                if (ended.value) break
                if (++tries > if (token == null) KNOCKS else TRIES) { end(if (token == null) "The host does not answer. Put both phones on the same Wi-Fi, not one for guests, and turn off any VPN. If it still fails, open a hotspot on one phone and join it with the other." else "The connection to the host is lost."); break }
                if (token != null) wrong.value = "Connecting again\u2026"
                delay(700L * tries.coerceAtMost(4))
            }
        }
    }

    private fun end(why: String) { wrong.value = why; ended.value = true }

    private suspend fun talk() = runInterruptible {
        val w = connect()
        w.socket.soTimeout = Host.QUIET
        wire = w
        // What was asked for on a connection that broke may be out of date, but for what is only ever said once.
        val writer = Thread { try { while (true) { val m = out.take(); try { w.send(m) } catch (e: IOException) { out.addFirst(m); throw e } } } catch (e: InterruptedException) { } catch (e: IOException) { w.close() } }.apply { isDaemon = true }
        val beat = Thread { try { var n = 0; while (true) { out += Msg.Ping(clock()); Thread.sleep(if (n++ < 6) 150 else 3_000) } } catch (e: InterruptedException) { } }.apply { isDaemon = true }
        try {
            w.send(Msg.Join(Wire.VERSION, key, name, face))
            writer.start()
            beat.start()
            while (true) when (val m = w.read() ?: break) {
                is Msg.Welcome -> {
                    token = m.token; wrong.value = null
                    // The host waits for these, and they may have been lost with the last connection.
                    listOfNotNull(part, seated).forEach { out += Msg.Asked(it) }
                }
                is Msg.State -> { wrong.value = null; state.value = m.show }
                is Msg.Cheered -> flying.tryEmit(m.emoji)
                is Msg.Pong -> pong(m)
                is Msg.No -> { end(m.why); break }
                Msg.Bye -> { end("The host has ended the show."); break }
                else -> Unit
            }
        } finally {
            writer.interrupt(); beat.interrupt()
            out.removeIf { it is Msg.Ping }
            w.close()
            wire = null
        }
    }

    private fun connect(): Wire {
        val socket = sockets()
        try { socket.connect(InetSocketAddress(address, port), 4_000) } catch (e: IOException) { runCatching { socket.close() }; throw e }
        return Wire(socket)
    }

    private fun pong(m: Msg.Pong) {
        val back = clock()
        synchronized(pongs) {
            pongs += (back - m.sent) to (m.host - (m.sent + back) / 2)
            if (pongs.size > 12) pongs.removeFirst()
            ahead = pongs.minBy { it.first }.second
        }
    }

    override fun ask(ask: Ask) {
        // Of how far a download is, only the last word counts.
        if (ask is Ask.Part) part = ask
        if (ask is Ask.Seated) seated = ask
        if (ask is Ask.Part) out.removeIf { it is Msg.Asked && it.ask is Ask.Part }
        out += Msg.Asked(ask)
    }

    private fun pass() = token ?: throw IOException("Not in the show yet")

    override suspend fun get(name: String, to: File, onPart: (Float) -> Unit) = runInterruptible(io) {
        val w = connect()
        try {
            w.socket.soTimeout = 20_000
            w.send(Msg.Get(pass(), name))
            when (val m = w.read()) { is Msg.Sent -> w.readFile(to, m.size, onPart); is Msg.No -> throw IOException(m.why); else -> throw IOException("No answer") }
        } finally { w.close() }
    }

    override suspend fun put(name: String, file: File, onPart: (Float) -> Unit) = runInterruptible(io) {
        val w = connect()
        try {
            w.socket.soTimeout = 20_000
            w.send(Msg.Put(pass(), name, file.length()))
            w.sendFile(file, onPart)
            when (val m = w.read()) { is Msg.Sent -> Unit; is Msg.No -> throw IOException(m.why); else -> throw IOException("No answer") }
        } finally { w.close() }
    }

    override fun close() {
        ended.value = true
        val w = wire
        Thread { runCatching { w?.send(Msg.Bye) }; w?.close(); scope.cancel() }.apply { isDaemon = true; start() }
    }

    private companion object {
        const val TRIES = 8
        /** Whoever has never been let in learns sooner that it does not work. */
        const val KNOCKS = 4
    }
}
