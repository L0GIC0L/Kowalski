package com.l0gic0l.kowalski

import com.l0gic0l.kowalski.data.*
import com.l0gic0l.kowalski.game.*
import com.l0gic0l.kowalski.sound.*
import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lets chance play. Each case has a number, so that what it finds can be repeated. */
class ChanceTest {
    private fun clip(r: Random, length: Long = r.nextLong(1_000, 30_000), id: String = "c${r.nextInt(3)}") = Clip(id, "Clip $id", link = "https://www.youtube.com/watch?v=$id".takeIf { r.nextInt(4) > 0 }, end = length, roles = List(r.nextInt(1, 9)) { "V$it" }, lines = List(r.nextInt(0, 14)) { i ->
        val from = r.nextLong(-500, length); Line(i, from, from + r.nextLong(0, 5_000), listOf("", "Hello there", "Why? Because.")[r.nextInt(3)], r.nextInt(-1, 8), r.nextInt(5) == 0)
    }, lead = 0, tail = 0).tidy()

    private fun check(s: Show, what: String) {
        assertTrue("$what: the host stays", s.player(s.host)?.here == true)
        assertTrue("$what: seats", s.players.size <= Show.MOST_PLAYERS && s.players.map { it.seat }.toSet().size == s.players.size)
        assertTrue("$what: wishes", s.wishes.size <= Show.MOST_WISHES && s.wishes.keys.all { s.player(it) != null })
        if (s.phase in Phase.WRITE..Phase.RECORD) assertTrue("$what: somebody is waited for in ${s.phase}", s.waiting.isNotEmpty())
        if (s.phase > Phase.LOBBY) assertEquals("$what: every line is cast", s.clip!!.parts.map { it.id }.toSet(), s.cast.keys)
        assertTrue("$what: a turn belongs to who is there", s.turn == null || s.turn!!.here)
        assertEquals("$what: it survives the way", s, AppJson.decodeFromString(Show.serializer(), AppJson.encodeToString(Show.serializer(), s)))
    }

    @Test fun anyShowGoesOn() {
        var begun = 0
        for (seed in 0 until 3_000) {
            val r = Random(seed)
            var s = Referee.join(Show("s", "p0"), "p0", "P0", "x")
            var now = 0L
            fun who() = "p${r.nextInt(10)}"
            fun ask(): Ask = when (r.nextInt(24)) {
                0, 1 -> Ask.Pick(clip(r).takeIf { r.nextInt(8) > 0 }, r.nextBoolean())
                2, 3, 4 -> Ask.Part(s.clip?.footage ?: "x", 1f)
                5, 6, 7 -> Ask.Start(r.nextLong(), now, r.nextInt(3) > 0)
                8 -> Ask.Set(Rules(script = ScriptMode.entries.random(r), casting = Casting.entries.random(r), effects = EffectMode.entries.random(r), minutes = r.nextInt(3), turns = r.nextBoolean()))
                9, 10, 11 -> Ask.Done(r.nextInt(5) > 0, r.nextInt(-5, 200))
                12 -> Ask.Next(now); 13 -> Ask.Mixed("no".takeIf { r.nextInt(3) == 0 }); 14 -> Ask.Seated(s.round); 15 -> Ask.Vote(who())
                16 -> Ask.Kick(who()); 17 -> Ask.Lobby; 18 -> Ask.Again(r.nextLong(), now); 19 -> Ask.Claim(r.nextInt(9), r.nextBoolean())
                20 -> Ask.Wish(clip(r).takeIf { r.nextBoolean() }); 21 -> Ask.State(Busy.entries.random(r), r.nextInt(9)); 22 -> Ask.Write(r.nextInt(14), "words"); else -> Ask.Cheer("x", who())
            }
            // Left to chance alone few shows would ever begin, so most cases start in one.
            if (r.nextInt(4) > 0) {
                for (p in 1..r.nextInt(5)) s = Referee.join(s, "p$p", "P$p", "x")
                s = Referee.after(s, "p0", Ask.Set(Rules(script = ScriptMode.entries.random(r), casting = Casting.entries.random(r), minutes = r.nextInt(3), turns = r.nextBoolean())), now)
                s = Referee.after(s, "p0", Ask.Pick(clip(r), true), now)
                for (p in s.players) s = Referee.after(s, p.id, Ask.Part(s.clip!!.footage, 1f), now)
                s = Referee.after(s, "p0", Ask.Start(seed.toLong(), now), now)
                if (s.phase > Phase.LOBBY) begun++
            }
            repeat(60) { step ->
                now += r.nextLong(5_000)
                val what: String
                s = when (r.nextInt(12)) {
                    0, 1 -> who().let { what = "join $it"; Referee.join(s, it, it, "x") }
                    2 -> "p${r.nextInt(1, 10)}".let { what = "leave $it"; Referee.leave(s, it, now) }
                    3 -> "p${r.nextInt(1, 10)}".let { what = "lose $it"; Referee.lose(s, it) }
                    else -> { val a = ask(); val p = if (a is Ask.Lead && r.nextInt(5) > 0) "p0" else who(); what = "$p $a"; Referee.after(s, p, a, now) }
                }
                check(s, "case $seed, step $step, $what".take(400))
            }
            // Whatever has happened, the host can always bring it to an end.
            var n = 0
            while (s.phase != Phase.LOBBY && s.phase != Phase.RESULTS) {
                assertTrue("case $seed ends, and is not stuck in ${s.phase}", n++ < 30)
                if (s.phase == Phase.MIX) s = Referee.after(s, "p0", Ask.Mixed(), now)
                // When nobody has handed anything in, there is nothing to go on with, until somebody does.
                if (s.phase == Phase.RECORD && s.working.none { it.done }) s = Referee.after(s, (s.turn ?: s.waiting.first()).id, Ask.Done(true), now)
                s = Referee.after(s, "p0", Ask.Next(now), now)
            }
        }
        assertTrue("$begun shows began", begun > 1_500)
    }

    @Test fun anyClipCanBeEdited() {
        for (seed in 0 until 3_000) {
            val r = Random(seed)
            var c = clip(r)
            repeat(25) { step ->
                val id = c.lines.randomOrNull(r)?.id ?: 0
                val what = r.nextInt(7)
                val before = c
                c = when (what) {
                    0 -> Script.split(c, id); 1 -> Script.merge(c, id); 2 -> Script.add(c, r.nextLong(c.length + 1), r.nextBoolean()) ?: c; 3 -> Script.together(c, id) ?: c; 4 -> Script.voices(c, r.nextInt(-1, 11))
                    5 -> { val x = FloatArray((c.length * 16).toInt()) { if (r.nextInt(50) == 0) 0.5f else 0f }; Sounds.place(c, List(r.nextInt(4)) { val f = r.nextLong(c.length); Noted(SoundKind.entries.random(r), f, f + r.nextLong(6_000), r.nextFloat()) }, x, 16_000) }
                    else -> c.copy(lines = c.lines.filter { it.id != id })
                }
                val at = "case $seed, step $step, change $what of $before"
                assertEquals(at, c.lines.size, c.lines.map { it.id }.toSet().size)
                assertTrue(at, c.lines.all { it.from >= 0 && it.to <= c.length && it.to - it.from >= Clip.SHORTEST && it.role in Line.ORIGINAL until c.roles.size })
                assertEquals("in order: $at", c.lines.sortedBy { it.from }.map { it.from }, c.lines.map { it.from })
                assertEquals("nothing is left to tidy: $at", c, c.tidy())
            }
        }
    }

    @Test fun anyDubCanBeMixed() {
        val at = File.createTempFile("chance", "").apply { delete(); mkdirs() }
        try {
            for (seed in 0 until 120) {
                val r = Random(seed)
                val c = clip(r, r.nextLong(1_000, 9_000)).copy(original = Original.entries.random(r), heard = listOf(Span(500, 900)).takeIf { r.nextBoolean() })
                val own = c.parts.filter { r.nextInt(3) > 0 }
                for (l in own) { val w = Mixer.window(l, own, c.length); assertTrue("case $seed: $w holds $l", w.first in 0..l.from && w.last in l.to..c.length) }
                for (l in Mixer.apart(own)) for (m in Mixer.apart(own)) if (l.id < m.id) assertTrue("case $seed", Mixer.window(l, own, c.length).let { a -> Mixer.window(m, own, c.length).let { b -> a.last <= b.first || b.last <= a.first } })
                val takes = own.filter { r.nextInt(6) > 0 }.associate { l -> val w = Mixer.window(l, own, c.length); l.id to Take(samples(w.first) - 5_000, ShortArray(samples(w.last - w.first) + 10_000) { r.nextInt(-20_000, 20_000).toShort() }) }
                val v = File(at, "v"); val g = File(at, "g"); val o = File(at, "o")
                val part = if (r.nextBoolean()) null else r.nextLong(-500, c.length).let { it..it + r.nextLong(5_000) }
                Mixer.voice(c, own, takes, own.associate { it.id to Effect.entries.random(r) }, List(r.nextInt(3)) { Drop(Pad.entries.random(r), r.nextLong(c.length + 1)) }, r.nextLong(-500, 501), v, part, own.associate { it.id to r.nextInt(-12, 13) }, own.associate { it.id to r.nextInt(-12, 13) })
                Mixer.ground(c, null, null, g)
                Mixer.mix(g, listOf(v, v), o, part)
                assertEquals("case $seed", samples(c.length), Wav.read(o).frames)
                assertTrue("case $seed", Mixer.timing(own, Mixer.flat(own, takes, c.length), c.length) in 0..100)
                assertEquals(240, Mixer.peaks(Mixer.flat(own, takes, c.length), 240).size)
            }
        } finally { at.deleteRecursively() }
    }
}
