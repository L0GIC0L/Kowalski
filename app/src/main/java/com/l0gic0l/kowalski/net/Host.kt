package com.l0gic0l.kowalski.net

import com.l0gic0l.kowalski.data.idOf
import com.l0gic0l.kowalski.game.Ask
import com.l0gic0l.kowalski.game.Referee
import com.l0gic0l.kowalski.game.Show
import com.l0gic0l.kowalski.sound.Wav
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

/**
 * Runs a show. It keeps the true state, tells every phone about each change, and hands files round.
 * [files] finds what guests may fetch, by its name on the way; [box] is where their takes go.
 */
class Host(name: String, face: String, key: String, private val box: File, private val files: (String) -> File?, private val clock: () -> Long = { System.nanoTime() / 1_000_000 }, private val patience: Long = PATIENCE, private val io: CoroutineDispatcher = Dispatchers.IO) : Seat {
    private class Guest(val id: String, val wire: Wire) {
        /** Written by a thread of its own, so that one slow phone holds up nobody. */
        val out = LinkedBlockingQueue<Msg>()
    }

    override val me = idOf(key)
    override val hosting = true
    private val state = MutableStateFlow<Show?>(Referee.join(Show("${name.trim().take(20).ifEmpty { "Kowalski" }}'s show", me), me, name, face))
    override val show: StateFlow<Show?> = state.asStateFlow()
    override val trouble: StateFlow<String?> = MutableStateFlow(null)
    override val over: StateFlow<Boolean> = MutableStateFlow(false)
    private val flying = MutableSharedFlow<String>(extraBufferCapacity = 32)
    override val cheers: SharedFlow<String> = flying

    private val scope = CoroutineScope(SupervisorJob() + io)
    private val guests = ConcurrentHashMap<String, Guest>()
    /** Who may fetch and hand in files, by the token they were given. */
    private val tokens = ConcurrentHashMap<String, String>()
    private val banned = ConcurrentHashMap.newKeySet<String>()
    private var server: ServerSocket? = null
    val port: Int get() = server?.localPort ?: 0

    override fun now(): Long = clock()

    /** Lets guests in. Without this the show is one for a single player. */
    fun open() {
        if (server != null) return
        val s = Code.PORTS.firstNotNullOfOrNull { p -> runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(p), 16) } }.getOrNull() } ?: ServerSocket(0)
        server = s
        scope.launch {
            while (!s.isClosed) {
                val socket = try { s.accept() } catch (e: IOException) { break }
                scope.launch { serve(socket) }
            }
        }
    }

    private suspend fun serve(socket: Socket) {
        val wire = try { socket.soTimeout = QUIET; Wire(socket) } catch (e: IOException) { return }
        try {
            when (val first = wire.read()) {
                is Msg.Join -> talk(wire, first)
                is Msg.Get -> {
                    val file = if (tokens.containsKey(first.token)) files(first.name)?.takeIf { it.isFile } else null
                    if (file == null) wire.send(Msg.No("That file is not there.")) else { wire.send(Msg.Sent(file.length())); wire.sendFile(file); wire.read() }
                }
                is Msg.Put -> {
                    val id = tokens[first.token]
                    val round = state.value?.round ?: 0
                    // Each guest may only hand in their own takes, and only one of a sensible size.
                    if (id == null || first.name != Files.take(round, id) && first.name != Files.outs(round, id) || first.size !in 44..Wav.MOST_BYTES) wire.send(Msg.No("That file is not wanted."))
                    else { wire.readFile(File(box, first.name), first.size); wire.send(Msg.Sent(first.size)) }
                }
                else -> Unit
            }
        } catch (e: IOException) {
            // They come back if they still want to.
        } finally { wire.close() }
    }

    private fun talk(wire: Wire, join: Msg.Join) {
        val id = idOf(join.key)
        fun no(why: String) = wire.send(Msg.No(why))
        if (join.version != Wire.VERSION) return no("The host has another version of Kowalski. Update both phones.")
        if (id == me) return no("That is this very phone.")
        if (id in banned) return no("The host does not let you in.")
        val guest = Guest(id, wire)
        val allowed = synchronized(this) {
            val s = state.value!!
            Referee.room(s, id).also { if (it) { guests.put(id, guest)?.wire?.close(); state.value = Referee.join(s, id, join.name, join.face) } }
        }
        if (!allowed) return no(if (state.value!!.locked) "The host has locked the room." else "The room is full.")
        val token = tokens.entries.firstOrNull { it.value == id }?.key ?: UUID.randomUUID().toString().also { tokens[it] = id }
        val writer = scope.launch { try { runInterruptible { while (true) wire.send(guest.out.take()) } } catch (e: IOException) { wire.close() } }
        var bye = false
        try {
            guest.out += Msg.Welcome(id, token)
            tellAll()
            while (true) when (val m = wire.read() ?: break) {
                is Msg.Ping -> guest.out += Msg.Pong(m.sent, now())
                is Msg.Asked -> take(id, m.ask)
                Msg.Bye -> { bye = true; break }
                else -> Unit
            }
        } finally {
            writer.cancel()
            // They may have come back already on another connection.
            if (guests.remove(id, guest)) {
                if (bye) change { Referee.leave(it, id, now()) }
                else {
                    // The Wi-Fi of a phone is gone for a moment now and then. Going on at once would cost them their voice.
                    change { Referee.lose(it, id) }
                    scope.launch { delay(patience); change { s -> if (s.player(id)?.lost == true && !guests.containsKey(id)) Referee.leave(s, id, now()) else s } }
                }
            }
        }
    }

    private fun take(from: String, ask: Ask) {
        if (guests[from] == null && from != me) return
        if (ask is Ask.Cheer) {
            val emoji = ask.emoji.take(8)
            flying.tryEmit(emoji)
            for (g in guests.values) if (g.id != from) g.out += Msg.Cheered(emoji, from)
        }
        if (ask is Ask.Kick && from == me && ask.player != me) {
            banned += ask.player
            tokens.entries.removeAll { it.value == ask.player }
            guests.remove(ask.player)?.let { g -> scope.launch { runCatching { g.wire.send(Msg.No("The host has taken you out of the room.")) }; g.wire.close() } }
        }
        change { Referee.after(it, from, ask, now()) }
    }

    private fun change(f: (Show) -> Show) {
        synchronized(this) { val before = state.value!!; val after = f(before); if (after == before) return; state.value = after }
        tellAll()
    }

    /** Only the newest state counts, so older ones that are still waiting are dropped. */
    private fun tellAll() = synchronized(this) {
        val m = Msg.State(state.value!!)
        for (g in guests.values) { g.out.removeIf { it is Msg.State }; g.out += m }
    }

    override fun ask(ask: Ask) = take(me, ask)

    override suspend fun get(name: String, to: File, onPart: (Float) -> Unit) = runInterruptible(io) { (files(name) ?: throw IOException("No $name")).copyTo(to, overwrite = true); Unit }

    override suspend fun put(name: String, file: File, onPart: (Float) -> Unit) = runInterruptible(io) { box.mkdirs(); file.copyTo(File(box, name), overwrite = true); Unit }

    override fun close() {
        // Whoever is still there hears that it is over, without waiting for them long.
        val last = guests.values.map { g -> Thread { runCatching { g.wire.send(Msg.Bye) }; g.wire.close() }.apply { isDaemon = true; start() } }
        Thread { last.forEach { it.join(500) }; runCatching { server?.close() }; scope.cancel() }.apply { isDaemon = true; start() }
    }

    companion object {
        /** A guest says something every few seconds; after this long without a word they are gone. */
        const val QUIET = 12_000
        /** How long the place of somebody whose connection broke is kept, in ms. */
        const val PATIENCE = 20_000L
    }
}
