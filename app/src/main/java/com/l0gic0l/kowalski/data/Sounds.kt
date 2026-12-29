package com.l0gic0l.kowalski.data

import kotlin.math.abs

/** Sounds that people and animals make without words. [marks] are what the model calls them, by its own numbers. */
enum class SoundKind(val label: String, val marks: Set<Int>) {
    SCREAM("Scream", (8..14).toSet()), LAUGH("Laugh", (16..21).toSet()), CRY("Crying", (22..25).toSet()), GROAN("Groan", setOf(38, 39)), WHISTLE("Whistle", setOf(40)),
    SNORE("Snoring", setOf(43)), GASP("Gasp", setOf(44)), COUGH("Cough", setOf(47, 48)), SNEEZE("Sneeze", setOf(49)), BURP("Burp", setOf(58)), FART("Fart", setOf(60)),
    CHEER("Cheering", setOf(66, 67)), DOG("Dog", (74..80).toSet()), CAT("Cat", (81..85).toSet()), COW("Moo", setOf(90, 91)), PIG("Oink", setOf(93, 94)), SHEEP("Bleat", (95..97).toSet()),
    CHICKEN("Chicken", (99..101).toSet()), DUCK("Quack", setOf(104, 105)),
}

/** A sound that was heard from about [from] to about [to], in ms, and how [sure] that is, from 0 to 1. */
data class Noted(val kind: SoundKind, val from: Long, val to: Long, val sure: Float)

/** Finds the places of sounds that were noticed in a clip, and makes them something to dub. */
object Sounds {
    /** The model listens to this much at once, in ms, and begins again after each [STEP]. */
    const val WINDOW = 2_000L
    const val STEP = 500L
    private const val SURE = 0.3f
    private const val MOST = 12
    private const val SHORTEST = 300L
    private const val LONGEST = 6_000L

    /** Where sounds are, out of what was noticed in each window: [seen] has the numbers of the model and how sure it is. */
    fun of(seen: List<Map<Int, Float>>): List<Noted> {
        val wide = (WINDOW / STEP).toInt()
        val out = ArrayList<Noted>()
        for (kind in SoundKind.entries) {
            val sure = seen.map { s -> kind.marks.maxOf { s[it] ?: 0f } }
            // Each piece of time is in several windows. What is in most of them is there.
            val cells = List(seen.size + wide - 1) { i -> sure.subList(maxOf(0, i - wide + 1), minOf(sure.size, i + 1)).average() }
            var i = 0
            while (i < cells.size) {
                if (cells[i] < SURE * 0.6f) { i++; continue }
                val first = i
                while (i < cells.size && cells[i] >= SURE * 0.6f) i++
                val most = sure.subList(maxOf(0, first - wide + 1), minOf(sure.size, i)).max()
                if (most >= SURE) out += Noted(kind, first * STEP, i * STEP, most)
            }
        }
        return out.sortedBy { it.from }
    }

    /**
     * The [clip] with a line for each of the [noted] sounds, as long as it is loud in [x], one channel at [rate]. Where words
     * are said already, the script knows better. Lines that wait for words of the players make room.
     */
    fun place(clip: Clip, noted: List<Noted>, x: FloatArray, rate: Int): Clip {
        val said = clip.lines.filter { it.sound || it.text.isNotBlank() }
        val new = ArrayList<Line>()
        var id = (clip.lines.maxOfOrNull { it.id } ?: -1) + 1
        for (n in noted.sortedByDescending { it.sure }) {
            if (new.size >= MOST) break
            var free = listOf(Span(maxOf(n.from, clip.lead), minOf(n.to, clip.length - clip.tail)))
            for (l in said + new) free = free.flatMap { s -> listOf(Span(s.from, minOf(s.to, l.from)), Span(maxOf(s.from, l.to), s.to)) }.filter { it.to - it.from >= SHORTEST }.distinct()
            val at = free.mapNotNull { loud(it, x, rate) }.maxByOrNull { it.to - it.from } ?: continue
            val near = said.filter { it.dubbed }.minByOrNull { minOf(abs(it.to - at.from), abs(it.from - at.to)) }
            new += Line(id++, at.from, minOf(at.to, at.from + LONGEST), n.kind.label, near?.role ?: 0, sound = true)
        }
        return clip.copy(lines = (clip.lines.filter { l -> l in said || new.none { it.meets(l) } } + new).sortedBy { it.from }.take(Clip.MOST_LINES))
    }

    /** The part of [s] from the first to the last loud moment. */
    private fun loud(s: Span, x: FloatArray, rate: Int): Span? {
        val step = 50L
        val each = (rate * step / 1000).toInt()
        val from = (s.from * rate / 1000).toInt()
        val high = List(((s.to - s.from) / step).toInt()) { k -> var most = 0f; for (i in from + k * each until (from + (k + 1) * each).coerceAtMost(x.size)) most = maxOf(most, abs(x[i])); most }
        val most = high.maxOrNull()?.takeIf { it > 0.005f } ?: return null
        return Span(s.from + high.indexOfFirst { it > most * 0.15f } * step, s.from + (high.indexOfLast { it > most * 0.15f } + 1) * step).takeIf { it.to - it.from >= SHORTEST }
    }
}
