package com.l0gic0l.kowalski.data

import com.l0gic0l.kowalski.clip.Kit
import com.l0gic0l.kowalski.clip.YouTube
import com.l0gic0l.kowalski.clip.captionsOf
import com.l0gic0l.kowalski.clip.parse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptTest {
    private fun said(vararg words: Pair<String, Long>, turns: Set<Int> = emptySet()) = Said(words.map { it.first }, words.map { it.second }, turns)

    @Test fun sentencesBecomeLines() {
        val (lines, voices) = Script.of(said("Where" to 0, "is" to 300, "it?" to 500, "Over" to 1500, "there." to 1800, "Run!" to 5000), 8_000)
        assertEquals(listOf("Where is it?", "Over there.", "Run!"), lines.map { it.text })
        assertEquals(2, voices)
        assertEquals("an answered question is for the other voice", listOf(0, 1, 0), lines.map { it.role })
        assertTrue(lines.zipWithNext().all { (a, b) -> a.to <= b.from })
    }

    @Test fun marksOfCaptionsChangeTheSpeaker() {
        val said = captionsOf(parse("""{"events":[
            {"tStartMs":1000,"dDurationMs":2000,"segs":[{"utf8":">> Hello"},{"utf8":" there","tOffsetMs":400}]},
            {"tStartMs":3000,"dDurationMs":100,"aAppend":1,"segs":[{"utf8":"\n"}]},
            {"tStartMs":3200,"dDurationMs":1500,"segs":[{"utf8":"[Music]"}]},
            {"tStartMs":3400,"dDurationMs":1500,"segs":[{"utf8":">> Go away"}]}]}"""))!!
        assertEquals(listOf("Hello", "there", "Go", "away"), said.words)
        assertEquals(setOf(2), said.turns)
        val lines = Script.of(said, 6_000).first
        assertEquals(listOf("Hello there" to 0, "Go away" to 1), lines.map { it.text to it.role })
    }

    @Test fun whoWasHeardDecides() {
        val words = said("one" to 0, "two" to 400, "three" to 2000, "four" to 2400, "five" to 6000)
        val (lines, voices) = Script.of(words, 8_000, listOf(Turn(0, 1000, 7), Turn(1900, 3000, 2), Turn(5900, 7000, 7)))
        assertEquals(2, voices)
        assertEquals(listOf("one two" to 0, "three four" to 1, "five" to 0), lines.map { it.text to it.role })
    }

    @Test fun longSpeechIsCut() {
        val words = said(*Array(60) { "word$it" to it * 250L })
        val lines = Script.of(words, 16_000).first
        assertTrue(lines.all { it.to - it.from <= 6_000 && it.text.length <= 70 })
        assertEquals(60, lines.sumOf { it.text.split(' ').size })
    }

    @Test fun nothingHeardGivesEmptyLines() {
        val (lines, _) = Script.of(Said(emptyList(), emptyList()), 20_000)
        assertEquals(5, lines.size)
        assertTrue(lines.all { it.text.isEmpty() } && lines.map { it.role }.toSet() == setOf(0, 1))
    }

    @Test fun editing() {
        val clip = Clip("a", "A", end = 10_000, lines = listOf(Line(0, 1000, 5000, "I know what you did"), Line(1, 6000, 7000, "Me?", 1)))
        val cut = Script.split(clip, 0)
        assertEquals(listOf("I know what", "you did", "Me?"), cut.lines.map { it.text })
        assertEquals(cut.lines[0].to, cut.lines[1].from)
        assertEquals(3, cut.lines.map { it.id }.toSet().size)
        val whole = Script.merge(cut, 0)
        assertEquals("I know what you did", whole.lines[0].text)
        assertEquals(5000, whole.lines[0].to)
        assertEquals(5000L to 6000L, Script.add(clip, 5000)!!.lines[1].let { it.from to it.to })
        assertNull("the only voice speaks", Script.add(clip.copy(roles = listOf("x"), lines = listOf(Line(0, 0, 10_000))), 500))
        assertEquals(setOf(0), Script.voices(clip, 1).lines.map { it.role }.toSet())
    }

    @Test fun aStrangeClipIsTidied() {
        val c = Clip("a", "A", end = 5_000, roles = List(20) { "r$it" }, lines = listOf(Line(0, 4_900, 90_000, role = 99), Line(1, 100, 50), Line(2, -5, 900, role = -7))).tidy()
        assertEquals(Clip.MOST_ROLES, c.roles.size)
        assertEquals(listOf(Line(2, 0, 900, role = -1)), c.lines)
    }

    @Test fun addressesOfVideos() {
        val plain = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
        for (l in listOf("https://youtu.be/dQw4w9WgXcQ?si=abc", "https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=5s", "https://www.youtube.com/shorts/dQw4w9WgXcQ")) assertEquals(plain, YouTube.clean(l))
        assertEquals("https://youtu.be/dQw4w9WgXcQ", YouTube.linkIn("Look at this: https://youtu.be/dQw4w9WgXcQ."))
        assertNull(YouTube.linkIn("https://example.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test fun piecesOfWordsAreJoined() {
        val (w, t) = Kit.joined(arrayOf(" Hel", "lo", ",", " you", "<unk>"), floatArrayOf(0.1f, 0.2f, 0.3f, 1f, 1.2f), 1000)
        assertEquals(listOf("Hello,", "you"), w)
        assertEquals(listOf(1020L, 1920L), t)
    }

    @Test fun voicesCanSpeakAtOnce() {
        val clip = Clip("a", "A", end = 10_000, roles = listOf("x", "y"), lines = listOf(Line(0, 1_000, 3_000, "Hello there"), Line(1, 4_000, 5_000, "Next")))
        val two = Script.together(clip, 0)!!
        assertEquals(listOf(clip.lines[0], Line(2, 1_000, 3_000, "Hello there", 1), clip.lines[1]), two.lines)
        val three = Script.together(two, 0)!!
        assertEquals("a third voice is made for it", 3 to listOf(0, 1, 2), three.roles.size to three.lines.take(3).map { it.role })
        // A line is not joined with one that somebody else says at the same time.
        assertEquals(listOf(0 to "Hello there Next", 2 to "Hello there"), Script.merge(two, 0).lines.map { it.id to it.text })
        assertEquals(Line(2, 2_000, 4_500, "", 1), Script.add(clip, 2_000)!!.lines[1])
        assertNull("both speak", Script.add(two, 2_000))
    }
}
