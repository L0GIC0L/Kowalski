package com.l0gic0l.kowalski.net

import com.l0gic0l.kowalski.game.Ask
import com.l0gic0l.kowalski.game.Show
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What phones say to each other. */
@Serializable
sealed interface Msg {
    /** The first word of a guest. [key] is a secret of the phone, by which the host knows it again. */
    @Serializable @SerialName("join") data class Join(val version: Int, val key: String, val name: String, val face: String) : Msg
    @Serializable @SerialName("welcome") data class Welcome(val id: String, val token: String) : Msg
    @Serializable @SerialName("no") data class No(val why: String) : Msg
    @Serializable @SerialName("show") data class State(val show: Show) : Msg
    @Serializable @SerialName("ask") data class Asked(val ask: Ask) : Msg
    /** Somebody's cheer, to fly over all screens. */
    @Serializable @SerialName("cheer") data class Cheered(val emoji: String, val from: String) : Msg
    @Serializable @SerialName("ping") data class Ping(val sent: Long) : Msg
    @Serializable @SerialName("pong") data class Pong(val sent: Long, val host: Long) : Msg
    @Serializable @SerialName("bye") data object Bye : Msg

    /** Files travel on connections of their own, so that they hold up nothing else. */
    @Serializable @SerialName("get") data class Get(val token: String, val name: String) : Msg
    @Serializable @SerialName("put") data class Put(val token: String, val name: String, val size: Long) : Msg
    @Serializable @SerialName("file") data class Sent(val size: Long) : Msg
}

/** Messages on a connection: four bytes of length, and then JSON. */
class Wire(val socket: Socket) {
    private val from = DataInputStream(socket.getInputStream().buffered(1 shl 16))
    private val to = DataOutputStream(socket.getOutputStream().buffered(1 shl 16))

    init { socket.tcpNoDelay = true; socket.keepAlive = true }

    fun send(m: Msg) {
        val bytes = json.encodeToString(Msg.serializer(), m).toByteArray()
        synchronized(to) { to.writeInt(bytes.size); to.write(bytes); to.flush() }
    }

    /** The next message, or null at the end. */
    fun read(): Msg? {
        val size = try { from.readInt() } catch (e: EOFException) { return null }
        if (size !in 2..MOST) throw IOException("A message of $size bytes")
        val bytes = ByteArray(size).also(from::readFully)
        return try { json.decodeFromString(Msg.serializer(), String(bytes)) } catch (e: IllegalArgumentException) { throw IOException("A message that nobody understands", e) }
    }

    fun sendFile(file: File, onPart: (Float) -> Unit = {}) = synchronized(to) {
        file.inputStream().use { copy(it, file.length(), { b, n -> to.write(b, 0, n) }, onPart) }
        to.flush()
    }

    /** Takes [size] bytes into [file], which appears only when all of them are there. */
    fun readFile(file: File, size: Long, onPart: (Float) -> Unit = {}) {
        file.parentFile?.mkdirs()
        val draft = File.createTempFile("part", ".part", file.parentFile)
        try {
            draft.outputStream().use { out -> copy(from, size, { b, n -> out.write(b, 0, n) }, onPart) }
            file.delete()
            if (!draft.renameTo(file)) throw IOException("No room for ${file.name}")
        } finally { draft.delete() }
    }

    private fun copy(source: InputStream, size: Long, write: (ByteArray, Int) -> Unit, onPart: (Float) -> Unit) {
        val part = ByteArray(1 shl 16)
        var left = size
        var told = 0f
        while (left > 0) {
            val n = source.read(part, 0, minOf(part.size.toLong(), left).toInt())
            if (n < 0) throw EOFException("The file broke off")
            write(part, n)
            left -= n
            val now = 1 - left.toFloat() / size
            if (now - told > 0.02f) { told = now; onPart(now) }
        }
    }

    fun close() { runCatching { socket.close() } }

    companion object {
        /** 2: clips of up to five minutes. 3: guests suggest clips, and there are more effects. */
        const val VERSION = 3
        private const val MOST = 1 shl 20
        private val json = Json { ignoreUnknownKeys = true; classDiscriminator = "t"; coerceInputValues = true }
    }
}

/** The names that files have on their way. */
object Files {
    fun video(footage: String) = "video-$footage"
    fun bed(clip: String) = "bed-$clip"
    fun take(round: Int, player: String) = "take-$round-$player"
    /** The takes that a player gives to the outtakes, each at its place in the clip. */
    fun outs(round: Int, player: String) = "outs-$round-$player"
    /** The video of the outtakes. */
    fun reel(round: Int) = "reel-$round"
    /** The sound of the finished dub. The pictures are on every phone already. */
    fun dub(round: Int) = "dub-$round"
}
