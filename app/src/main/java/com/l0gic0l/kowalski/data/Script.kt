package com.l0gic0l.kowalski.data

/** Turns what was heard in a clip into lines that a person can speak, and hands them out to voices. */
object Script {
    private const val PAUSE = 900L
    private const val LONG = 4_500L
    private const val WIDE = 64

    /**
     * Lines out of [said]. A line ends with its sentence, at a pause, when somebody else begins, or when it gets too
     * long to be read at a glance. [heard] says who speaks when; without it the voices take turns.
     */
    fun of(said: Said, length: Long, heard: List<Turn> = emptyList(), voices: Int = 2): Pair<List<Line>, Int> {
        if (said.words.isEmpty()) return blank(length, voices) to voices.coerceAtLeast(1)
        val who = said.words.indices.map { speaker(heard, said.at[it]) }
        class Draft(val first: Int) { var last = first; val change get() = first in said.turns }
        val drafts = ArrayList<Draft>()
        for (i in said.words.indices) {
            val d = drafts.lastOrNull()
            val done = d == null || i in said.turns || who[i] != null && who[i - 1] != null && who[i] != who[i - 1] || said.at[i] - said.at[i - 1] > PAUSE + spoken(said.words[i - 1]) ||
                said.words[i - 1].last() in ".?!\u2026" && said.at[i] - said.at[d.first] > 900 ||
                said.at[i] - said.at[d.first] > LONG || (d.first until i).sumOf { said.words[it].length + 1 } + said.words[i].length > WIDE
            if (done) drafts += Draft(i) else d!!.last = i
        }
        val turns = ArrayList<Boolean>()
        val lines = drafts.mapIndexed { n, d ->
            val from = said.at[d.first]
            val next = said.at.getOrNull(d.last + 1) ?: length
            val to = (said.at[d.last] + spoken(said.words[d.last]) + 200).coerceAtMost(next).coerceAtLeast(from + Clip.SHORTEST)
            val before = drafts.getOrNull(n - 1)
            // Without anyone to tell who speaks, a pause or an answered question is the best guess.
            turns += before != null && (d.change || said.turns.isEmpty() && (from - (said.at[before.last] + spoken(said.words[before.last])) > PAUSE || said.words[before.last].endsWith('?')))
            Line(n, from.coerceAtMost(length), to.coerceAtMost(length), (d.first..d.last).joinToString(" ") { said.words[it] })
        }
        val named = drafts.map { d -> (d.first..d.last).mapNotNull { who[it] }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key }
        if (named.any { it != null }) {
            // Voices are counted in the order in which they are first heard.
            val order = named.filterNotNull().distinct().take(Clip.MOST_ROLES)
            var now = 0
            return lines.mapIndexed { i, l -> named[i]?.let { now = order.indexOf(it).coerceAtLeast(0) }; l.copy(role = now) } to order.size
        }
        return deal(lines, turns, voices) to voices.coerceAtLeast(1)
    }

    /** Lets [voices] take turns, one after the other, at each of the [turns]. */
    private fun deal(lines: List<Line>, turns: List<Boolean>, voices: Int): List<Line> {
        var now = 0
        return lines.mapIndexed { i, l -> if (turns[i]) now = (now + 1) % voices.coerceAtLeast(1); l.copy(role = now) }
    }

    /** Lines without words, for a clip nobody could understand. Players make something up. */
    fun blank(length: Long, voices: Int): List<Line> {
        val n = (length / 4_000).toInt().coerceIn(1, Clip.MOST_LINES)
        return List(n) { i -> Line(i, length * i / n + 100, length * (i + 1) / n - 100, "", i % voices.coerceAtLeast(1)) }
    }

    private fun speaker(heard: List<Turn>, at: Long): Int? {
        val here = at + 120
        return heard.firstOrNull { here in it.from..it.to }?.who ?: heard.minByOrNull { minOf(kotlin.math.abs(it.from - here), kotlin.math.abs(it.to - here)) }?.takeIf { minOf(kotlin.math.abs(it.from - here), kotlin.math.abs(it.to - here)) < 1_000 }?.who
    }

    /** About how long a word takes to say. */
    private fun spoken(word: String): Long = 180L + 55 * word.length

    /** The line cut in two, at the word nearest to its middle. */
    fun split(clip: Clip, id: Int): Clip {
        val i = clip.lines.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return clip
        val l = clip.lines[i]
        if (l.to - l.from < 2 * Clip.SHORTEST) return clip
        val words = l.text.split(' ').filter { it.isNotEmpty() }
        val whole = words.sumOf { it.length + 1 }.coerceAtLeast(1)
        var before = 0
        val cut = words.indices.minByOrNull { k -> kotlin.math.abs(words.take(k).sumOf { it.length + 1 } * 2 - whole) } ?: 0
        for (w in words.take(cut)) before += w.length + 1
        val part = if (cut == 0) 0.5 else before.toDouble() / whole
        val at = (l.from + ((l.to - l.from) * part).toLong()).coerceIn(l.from + Clip.SHORTEST, l.to - Clip.SHORTEST)
        val next = (clip.lines.maxOf { it.id }) + 1
        return clip.copy(lines = clip.lines.take(i) + l.copy(to = at, text = words.take(cut).joinToString(" ")) + l.copy(id = next, from = at, text = words.drop(cut).joinToString(" ")) + clip.lines.drop(i + 1))
    }

    /** The line together with the one after it. */
    fun merge(clip: Clip, id: Int): Clip {
        val i = clip.lines.indexOfFirst { it.id == id }.takeIf { it in 0 until clip.lines.lastIndex } ?: return clip
        val (a, b) = clip.lines[i] to clip.lines[i + 1]
        return clip.copy(lines = clip.lines.take(i) + a.copy(to = maxOf(a.to, b.to), text = "${a.text} ${b.text}".trim()) + clip.lines.drop(i + 2))
    }

    /** A new line in the first room there is at [at], or null without any. */
    fun add(clip: Clip, at: Long): Clip? {
        val end = clip.lines.filter { it.from > at }.minOfOrNull { it.from } ?: clip.length
        val start = maxOf(at, clip.lines.filter { it.from <= at }.maxOfOrNull { it.to } ?: 0)
        if (end - start < Clip.SHORTEST) return null
        val line = Line((clip.lines.maxOfOrNull { it.id } ?: -1) + 1, start, minOf(end, start + 2_500))
        return clip.copy(lines = (clip.lines + line).sortedBy { it.from })
    }

    /** With [n] voices. Those that are too many hand their lines on to the first ones. */
    fun voices(clip: Clip, n: Int): Clip {
        val count = n.coerceIn(1, Clip.MOST_ROLES)
        return clip.copy(roles = List(count) { clip.roles.getOrNull(it) ?: "Voice ${it + 1}" }, lines = clip.lines.map { if (it.role >= count) it.copy(role = it.role % count) else it })
    }
}
