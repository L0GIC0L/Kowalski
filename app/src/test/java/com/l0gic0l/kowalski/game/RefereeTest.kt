package com.l0gic0l.kowalski.game

import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Line
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RefereeTest {
    private val clip = Clip("c", "Clip", end = 24_000, roles = listOf("A", "B", "C"), lines = List(12) { Line(it, it * 2000L, it * 2000L + 1500, "line $it", it % 3) })
    private fun room(n: Int) = (0 until n).fold(Show("s", "p0")) { s, i -> Referee.join(s, "p$i", "P$i", "x") }
    private fun Show.ask(who: String, a: Ask) = Referee.after(this, who, a, 1_000)
    private fun Show.allReady() = players.fold(ask("p0", Ask.Pick(this@RefereeTest.clip, true))) { s, p -> s.ask(p.id, Ask.Part(this@RefereeTest.clip.footage, 1f)) }

    @Test fun eightAndNoMore() {
        val s = room(12)
        assertEquals(8, s.players.size)
        assertEquals((0..7).toList(), s.players.map { it.seat })
        assertFalse(Referee.room(s, "p9"))
        assertTrue("who is in may come back", Referee.room(s, "p3"))
    }

    @Test fun everyLineIsCastAndEveryoneHasSome() {
        for (how in Casting.entries) for (n in 1..8) for (seed in 0..20) {
            val cast = Referee.cast(clip, List(n) { "p$it" }, emptyMap(), how, Random(seed))
            assertEquals("$how $n", clip.lines.map { it.id }.toSet(), cast.keys)
            assertEquals("$how with $n", n, cast.values.toSet().size)
        }
    }

    @Test fun nobodyHasToSayTwoThingsAtOnce() {
        val c = Clip("t", "T", end = 60_000, roles = listOf("a", "b", "c"), lines = List(12) { Line(it, it / 2 * 5_000L + it % 2 * 500, it / 2 * 5_000L + 4_000, role = if (it % 2 == 0) 0 else 1 + it / 2 % 2) })
        for (how in Casting.entries) for (n in 2..8) for (seed in 0..20) {
            val cast = Referee.cast(c, List(n) { "p$it" }, emptyMap(), how, Random(seed))
            assertTrue("$how with $n", c.lines.all { l -> c.lines.none { it.id != l.id && it.meets(l) && cast[it.id] == cast[l.id] } })
        }
    }

    @Test fun claimsAreKept() {
        val cast = Referee.cast(clip, listOf("a", "b"), mapOf(1 to "b", 2 to "b"), Casting.ROLES, Random(1))
        assertTrue(clip.lines.all { cast[it.id] == if (it.role == 0) "a" else "b" })
    }

    @Test fun linesWithTheirOwnVoiceAreNotCast() {
        val c = clip.copy(lines = clip.lines.map { if (it.id == 4) it.copy(role = Line.ORIGINAL) else it })
        assertNull(Referee.cast(c, listOf("a"), emptyMap(), Casting.ROLES, Random(1))[4])
    }

    @Test fun aWholeRound() {
        var s = room(3).ask("p0", Ask.Pick(clip, true)).ask("p0", Ask.Set(Rules(script = ScriptMode.REWRITE, effects = EffectMode.SURPRISE, minutes = 2)))
        assertSame("nobody has the clip yet", s, s.ask("p0", Ask.Start(1, 0)))
        s = s.allReady()
        assertSame("only the host starts", s, s.ask("p1", Ask.Start(1, 0)))
        s = s.ask("p0", Ask.Start(5, 0))
        assertEquals(Phase.WRITE, s.phase)
        assertEquals(121_000L, s.until)
        val line = s.linesOf("p1").first()
        assertSame("not their line", s, s.ask("p2", Ask.Write(line.id, "no")))
        s = s.ask("p1", Ask.Write(line.id, "new words"))
        assertEquals("new words", s.textOf(line))
        for (p in 0..2) s = s.ask("p$p", Ask.Done(true))
        assertEquals(Phase.RECORD, s.phase)
        assertTrue(s.players.none { it.done })
        s = s.ask("p0", Ask.Done(true, 80)).ask("p1", Ask.Done(true, 50))
        assertEquals(listOf("p2"), s.waiting.map { it.id })
        s = s.ask("p2", Ask.Done(true, 10))
        assertEquals(Phase.MIX, s.phase)
        s = s.ask("p0", Ask.Mixed()).ask("p1", Ask.Cheer("!", "p2")).ask("p2", Ask.Cheer("!", "p2"))
        assertEquals("nobody cheers for themselves", mapOf("p2" to 1), s.cheers)
        s = s.ask("p0", Ask.Next(0))
        assertEquals(Phase.VOTE, s.phase)
        s = s.ask("p0", Ask.Vote("p2")).ask("p1", Ask.Vote("p2"))
        assertSame(s, s.ask("p2", Ask.Vote("p2")))
        s = s.ask("p2", Ask.Vote("p0"))
        assertEquals(Phase.RESULTS, s.phase)
        assertEquals(listOf(180, 50, 215), s.players.map { it.points })
        assertTrue(Referee.awards(s).any { it.second == "p2" })
        s = s.ask("p0", Ask.Lobby)
        assertEquals(listOf(180, 50, 215), s.players.map { it.points })
        assertTrue(s.cast.isEmpty() && s.clip == clip.tidy())
    }

    @Test fun nobodyWaitsForWhoLeft() {
        var s = room(3).allReady().ask("p0", Ask.Start(1, 0)).ask("p0", Ask.Done(true)).ask("p1", Ask.Done(true))
        s = Referee.leave(s, "p2", 0)
        assertEquals(Phase.MIX, s.phase)
        assertEquals("their place is kept", 3, s.players.size)
        assertTrue(Referee.join(s, "p2", "P2", "x").player("p2")!!.here)
        assertEquals(2, Referee.leave(room(3), "p2", 0).players.size)
    }

    @Test fun twoPlayersDoNotVote() {
        var s = room(2).allReady().ask("p0", Ask.Start(1, 0)).ask("p0", Ask.Done(true)).ask("p1", Ask.Done(true)).ask("p0", Ask.Mixed())
        s = s.ask("p0", Ask.Next(0))
        assertEquals(Phase.RESULTS, s.phase)
    }
}
