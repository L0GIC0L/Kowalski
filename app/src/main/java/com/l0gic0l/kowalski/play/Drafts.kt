package com.l0gic0l.kowalski.play

import com.l0gic0l.kowalski.data.AppJson
import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Journal
import com.l0gic0l.kowalski.data.Line
import com.l0gic0l.kowalski.data.idOf
import com.l0gic0l.kowalski.data.replaceText
import com.l0gic0l.kowalski.game.Rules
import com.l0gic0l.kowalski.sound.Effect
import com.l0gic0l.kowalski.sound.Pcm
import com.l0gic0l.kowalski.sound.Take
import com.l0gic0l.kowalski.sound.Wav
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable

/** What somebody has recorded and not handed in yet, so that it is still there when they left or the app was closed. */
@Serializable
data class Draft(
    val key: String, val clip: Clip, val at: Long, /** How many lines they have to record. */ val of: Int,
    /** Where each recording begins, in samples, by line. */ val takes: Map<Int, Int> = emptyMap(),
    val effects: Map<Int, Effect> = emptyMap(), val pitches: Map<Int, Int> = emptyMap(), val louds: Map<Int, Int> = emptyMap(), val behind: Map<Int, Int> = emptyMap(),
    /** Names of the noises, and when. */ val drops: List<Pair<String, Long>> = emptyList(), val shift: Int = 0, val timing: Int = 0,
    /** All voices are of one person, who can go on alone. */ val alone: Boolean = false, val rules: Rules = Rules(),
    /** The request it answers, and the voices. */ val request: String? = null, val roles: Set<Int> = emptySet(),
)

/** Keeps drafts, each in a folder of its own below [at]. */
class Drafts(private val at: File) {
    private val list = MutableStateFlow(at.listFiles().orEmpty().mapNotNull { f -> runCatching { AppJson.decodeFromString(Draft.serializer(), File(f, OWN).readText()) }.getOrNull() }.sortedByDescending { it.at })
    val all: StateFlow<List<Draft>> = list.asStateFlow()

    private fun folder(key: String) = File(at, idOf(key))
    private fun file(key: String, line: Int) = File(folder(key), "line-$line.wav")

    fun find(key: String): Draft? = all.value.firstOrNull { it.key == key }

    /** Keeps [draft], and the recordings [new] that came in since the last time. */
    @Synchronized fun save(draft: Draft, new: Map<Int, Take>) {
        folder(draft.key).mkdirs()
        for ((line, take) in new) {
            val next = File(folder(draft.key), "next.wav")
            Wav.write(next, Pcm(1, take.data))
            if (!next.renameTo(file(draft.key, line))) throw IOException("No room for a recording")
        }
        File(folder(draft.key), OWN).replaceText(AppJson.encodeToString(Draft.serializer(), draft))
        val kept = (listOf(draft) + all.value.filter { it.key != draft.key }).sortedByDescending { it.at }
        list.value = kept.take(MOST)
        kept.drop(MOST).forEach { folder(it.key).deleteRecursively() }
    }

    /** The recordings of [draft] for those [lines] that are still where they were. */
    fun takes(draft: Draft, lines: List<Line>): Map<Int, Take> = lines.mapNotNull { l ->
        val from = draft.takes[l.id] ?: return@mapNotNull null
        if (draft.clip.lines.none { it.id == l.id && it.from == l.from && it.to == l.to }) return@mapNotNull null
        try { l.id to Take(from, Wav.read(file(draft.key, l.id)).data) } catch (e: IOException) { Journal.note("Drafts", "A recording is gone: $e"); null }
    }.toMap()

    @Synchronized fun delete(key: String) { list.update { a -> a.filter { it.key != key } }; folder(key).deleteRecursively() }

    private companion object { const val OWN = "draft.json"; const val MOST = 8 }
}
