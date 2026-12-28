package com.l0gic0l.kowalski.post

import com.l0gic0l.kowalski.game.Ask
import com.l0gic0l.kowalski.game.Phase
import com.l0gic0l.kowalski.game.Player
import com.l0gic0l.kowalski.game.Show
import com.l0gic0l.kowalski.net.Files
import com.l0gic0l.kowalski.net.Seat
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** A recording booth without a room around it: one person records the voices [roles] of [request], whenever they like. */
class Desk(val request: Request, val roles: Set<Int>, name: String, face: String, private val posts: Posts, private val box: File, private val onDone: (File, Int) -> Unit) : Seat {
    override val me = "me"
    override val hosting = false
    private val state = MutableStateFlow<Show?>(Show("Dub request", "nobody", listOf(Player(me, name, face, 0)), request.clip, posts.bed(request).exists(), round = 1, cast = request.clip.parts.filter { it.role in roles }.associate { it.id to me }))
    override val show: StateFlow<Show?> = state
    override val trouble: StateFlow<String?> = MutableStateFlow(null)
    override val over: StateFlow<Boolean> = MutableStateFlow(false)
    override val cheers: SharedFlow<String> = MutableSharedFlow()
    override fun now() = System.nanoTime() / 1_000_000

    override fun ask(ask: Ask) {
        when (ask) {
            // Recording begins once the clip is here.
            is Ask.Part -> state.update { s -> s!!.copy(phase = if (ask.part >= 1f) Phase.RECORD else s.phase, players = s.players.map { it.copy(part = ask.part, trouble = ask.trouble) }) }
            is Ask.Done -> if (ask.on) onDone(File(box, TAKEN), ask.timing)
            else -> Unit
        }
    }

    override suspend fun get(name: String, to: File, onPart: (Float) -> Unit) {
        val file = when (name) { Files.video(request.clip.footage) -> posts.video(request); Files.bed(request.clip.id) -> posts.bed(request); else -> null }?.takeIf { it.exists() } ?: throw IOException("The clip did not come from YouTube")
        withContext(Dispatchers.IO) { to.parentFile?.mkdirs(); file.copyTo(to, overwrite = true) }
    }

    override suspend fun put(name: String, file: File, onPart: (Float) -> Unit) { withContext(Dispatchers.IO) { file.copyTo(File(box, TAKEN), overwrite = true) } }
    override fun close() = Unit

    private companion object { const val TAKEN = "taken.wav" }
}
