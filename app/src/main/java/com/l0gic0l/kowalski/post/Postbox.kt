package com.l0gic0l.kowalski.post

import com.l0gic0l.kowalski.data.Journal
import com.l0gic0l.kowalski.net.Msg
import com.l0gic0l.kowalski.net.Wire
import com.l0gic0l.kowalski.sound.Wav
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

/** Hands out one [request] in the local network and takes in the answers, for as long as it is open. */
class Postbox(private val request: File, private val box: File, private val onAnswer: suspend (File) -> Unit) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val server = ServerSocket(0)
    val port: Int get() = server.localPort

    init {
        scope.launch {
            while (true) {
                val socket = try { server.accept() } catch (e: IOException) { break }
                scope.launch { serve(socket) }
            }
        }
    }

    private suspend fun serve(socket: Socket) {
        val wire = try { socket.soTimeout = 20_000; Wire(socket) } catch (e: IOException) { return }
        try {
            when (val m = wire.read()) {
                is Msg.Get -> { wire.send(Msg.Sent(request.length())); wire.sendFile(request); wire.read() }
                is Msg.Put -> if (m.size !in 1..MOST) wire.send(Msg.No("That file is not wanted.")) else {
                    val file = File(box, "answer-${UUID.randomUUID()}")
                    try {
                        wire.readFile(file, m.size)
                        try { onAnswer(file); wire.send(Msg.Sent(m.size)) } catch (e: IOException) { wire.send(Msg.No(e.message ?: "That did not work.")) }
                    } finally { file.delete() }
                }
                else -> Unit
            }
        } catch (e: IOException) { Journal.note("Postbox", "$e") } finally { wire.close() }
    }

    fun close() { runCatching { server.close() }; scope.cancel() }

    companion object {
        /** A take of the longest clip and a little more. */
        private val MOST = Wav.MOST_BYTES + 1_000_000

        private suspend fun <T> visit(address: String, port: Int, socket: () -> Socket, f: (Wire) -> T): T = runInterruptible(Dispatchers.IO) {
            val s = socket()
            try { s.connect(InetSocketAddress(address, port), 4_000); s.soTimeout = 30_000; f(Wire(s)) } finally { runCatching { s.close() } }
        }

        /** Fetches the request that is offered there. */
        suspend fun fetch(address: String, port: Int, to: File, socket: () -> Socket = { Socket() }) = visit(address, port, socket) { w ->
            w.send(Msg.Get("", "request"))
            when (val m = w.read()) { is Msg.Sent -> w.readFile(to, m.size.also { if (it > 400L shl 20) throw IOException("Too large") }); is Msg.No -> throw IOException(m.why); else -> throw IOException("No answer") }
        }

        /** Brings an answer there. */
        suspend fun bring(address: String, port: Int, file: File, socket: () -> Socket = { Socket() }) = visit(address, port, socket) { w ->
            w.send(Msg.Put("", "answer", file.length()))
            w.sendFile(file)
            when (val m = w.read()) { is Msg.Sent -> Unit; is Msg.No -> throw IOException(m.why); else -> throw IOException("No answer") }
        }
    }
}
