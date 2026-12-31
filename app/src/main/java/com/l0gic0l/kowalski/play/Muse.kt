package com.l0gic0l.kowalski.play

import android.content.Intent
import android.os.Bundle
import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Line
import com.l0gic0l.kowalski.game.Show
import com.l0gic0l.tritomite.client.Jobs
import com.l0gic0l.tritomite.client.Tritomite
import com.l0gic0l.tritomite.client.TritomiteTrouble
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Thinks of scenes and of silly lines, with the language model in Tritomite. Without Tritomite, or without that model in it,
 * nothing of this is offered and the game is as it always was. Nothing it reads or writes leaves the phone.
 */
class Muse(private val line: Tritomite) {
    /** Whether the model is there, as of the last look. */
    val ready: Flow<Boolean> = line.state.map { it.writes }.distinctUntilChanged()
    val readyNow: Boolean get() = line.state.value.writes

    suspend fun look() { line.refresh() }

    /** Opens Tritomite with the model on offer, or the page to get Tritomite from. */
    fun opening(): Intent = (line.opening(Jobs.PART_TEXT) ?: line.getting()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** What might be going on in [clip] instead, other than what there was [before]. Each time all ideas so far. */
    fun scenes(clip: Clip, before: List<String> = emptyList()): Flow<List<String>> = think(sceneWish(clip, before), Show.LONGEST_SCENE, before)

    /** What could be said instead of [l], other than the original and what there was [before]. Each time all ideas so far. */
    fun lines(s: Show, l: Line, before: List<String> = emptyList()): Flow<List<String>> = think(lineWish(s, l, before), room(l), before + l.text)

    private fun think(wish: String, longest: Int, not: List<String>): Flow<List<String>> = channelFlow {
        val settings = Bundle().apply { putString(Jobs.SYSTEM, SYSTEM); putString(Jobs.PROMPT, wish); putDouble(Jobs.TEMPERATURE, 1.0); putInt(Jobs.MOST, MOST_TOKENS) }
        val all = StringBuffer()
        val text = line.work(Jobs.WRITE, settings) { all.append(it); trySend(ideas(all.toString().substringBeforeLast('\n', ""), longest, not)) }.getString(Jobs.TEXT).orEmpty()
        // Rather a line that is too long than none at all: the page says so, and the player can cut it.
        val found = ideas(text, longest, not).ifEmpty { ideas(text, HARD, not) }
        if (found.isEmpty()) throw TritomiteTrouble("Nothing funny came to mind. Try again.")
        send(found)
    }.buffer(Channel.UNLIMITED).distinctUntilChanged()

    internal companion object {
        const val COUNT = 3
        private const val MOST_TOKENS = 220
        /** As much as fits into a line of the script. */
        private const val HARD = 200
        /** Lines of the script around the one in question that the model gets to read. More make it slow. */
        private const val AROUND = 6

        private const val SYSTEM = "You write for a party game in which friends dub short film clips with their own voices. You are silly, absurd and surprising. " +
            "Children play too, so you are never crude, cruel or political, and you do not name real people. You answer with a plain list, one idea on each line, and nothing else."

        /** How many letters can be said in the time of [l] when one hurries a little, see Fit in WritePage. */
        fun room(l: Line): Int = ((l.to - l.from) / 1000f * 15f * 1.4f).toInt().coerceIn(12, HARD)

        fun sceneWish(clip: Clip, before: List<String>): String = buildString {
            append("The clip is called \"${clip.title.take(100)}\". ")
            script(clip.parts.take(AROUND * 2 + 1), { clip.roleName(it.role) }, { it.read() }, null)
            append("Invent $COUNT different scenes that the players could pretend this clip shows, with the same speakers in a ridiculous situation. ")
            append("Each is one sentence of at most 18 words that says who they are and what they want.")
            avoid(before)
        }

        fun lineWish(s: Show, l: Line, before: List<String>): String = buildString {
            val clip = s.clip!!
            val at = clip.parts.indexOfFirst { it.id == l.id }
            append("The clip is called \"${clip.title.take(100)}\". ")
            s.scene?.let { append("The players pretend that this is going on: $it\n") }
            script(clip.parts.filterIndexed { i, _ -> i in at - AROUND..at + AROUND }, { clip.roleName(it.role) }, { s.said(it) }, l.id)
            val words = ((l.to - l.from) / 1000f * 2.6f).toInt().coerceIn(2, 30)
            append("Write $COUNT different funny things that ${clip.roleName(l.role)} says in place of the line marked with >>. They should answer what was said before. ")
            append("Each has at most $words words. Use the language of the script. Give only the spoken words, without names, numbers or quotation marks.")
            avoid(before)
        }

        private fun StringBuilder.script(lines: List<Line>, who: (Line) -> String, what: (Line) -> String, marked: Int?) {
            append("The script:\n")
            for (l in lines) append(if (l.id == marked) ">> " else "").append(who(l)).append(": ").append(what(l).replace('\n', ' ').ifBlank { "(no words)" }).append('\n')
        }

        private fun StringBuilder.avoid(before: List<String>) { if (before.isNotEmpty()) append("\nThey must be nothing like these:\n").append(before.takeLast(COUNT * 2).joinToString("\n")) }

        private val MARK = Regex("""^(?:[-*•–>]+|\(?\d{1,2}[.):]|#+)\s*""")
        private val QUOTES = charArrayOf('"', '\u201C', '\u201D', '\u201E', '\u00AB', '\u00BB')

        /** The ideas in what a model has written: no numbers, quotes or bold type, no word of greeting, and nothing of [not]. */
        fun ideas(text: String, longest: Int, not: List<String> = emptyList()): List<String> {
            fun same(a: String) = a.lowercase().filter { it.isLetterOrDigit() }
            val seen = not.mapTo(HashSet(), ::same)
            return text.replace(Regex("(?s)<think>.*?(</think>|$)"), "").lines().asSequence()
                .map { l -> l.replace("**", "").trim().replace(MARK, "").trim().trim(*QUOTES).trim() }
                // "Here are three ideas:"
                .filter { it.length in 2..longest && !it.endsWith(':') }
                .filter { same(it).let { k -> k.isNotEmpty() && seen.add(k) } }
                .take(COUNT).toList()
        }
    }
}
