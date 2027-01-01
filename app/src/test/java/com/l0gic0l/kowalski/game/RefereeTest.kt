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

    @Test fun guestsSuggestAndTheHostDecides() {
        val good = clip.copy(id = "w", link = "https://www.youtube.com/watch?v=abcdefghijk", start = 5, end = clip.end + 5, heard = emptyList())
        val s = room(7)
        val one = Referee.after(s, "p1", Ask.Wish(good), 0)
        assertEquals("From p1", setOf("p1"), one.wishes.keys)
        assertTrue("the host picks, and wishes for nothing", Referee.after(s, "p0", Ask.Wish(good), 0).wishes.isEmpty())
        assertTrue("others could not fetch it", Referee.after(s, "p1", Ask.Wish(good.copy(link = null)), 0).wishes.isEmpty())
        assertTrue("nothing to dub", Referee.after(s, "p1", Ask.Wish(good.copy(lines = emptyList())), 0).wishes.isEmpty())
        val many = (1..6).fold(s) { a, n -> Referee.after(a, "p$n", Ask.Wish(good.copy(start = n.toLong(), end = clip.end + n)), 0) }
        assertEquals("the newest few", listOf("p3", "p4", "p5", "p6"), many.wishes.keys.toList())
        assertTrue("taken back", "p4" !in Referee.after(many, "p4", Ask.Wish(null), 0).wishes)
        assertTrue("sent out", "p4" !in Referee.after(many, "p0", Ask.Kick("p4"), 0).wishes)
        assertEquals("what is played is no wish any more", setOf("p3", "p4", "p6"), Referee.after(many, "p0", Ask.Pick(many.wishes["p5"], false), 0).wishes.keys)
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

    @Test fun theHostSetsTheScene() {
        val s = room(2).allReady()
        assertNull("only the host", s.ask("p1", Ask.Scene("Two dentists")).scene)
        assertNull("not without a clip", room(1).ask("p0", Ask.Scene("Two dentists")).scene)
        val set = s.ask("p0", Ask.Scene(" Two dentists\nrob a bakery "))
        assertEquals("Two dentists rob a bakery", set.scene)
        assertNull(set.ask("p0", Ask.Scene(null)).scene); assertNull(set.ask("p0", Ask.Scene(" ")).scene)
        assertEquals("the same clip with other words", set.scene, set.ask("p0", Ask.Pick(clip.copy(title = "x"), true)).scene)
        assertNull("another clip", set.ask("p0", Ask.Pick(clip.copy(id = "d"), true)).scene)
        val on = set.ask("p0", Ask.Start(1, 0))
        assertEquals(set.scene, on.scene); assertEquals("too late", on.scene, on.ask("p0", Ask.Scene(null)).scene)
        assertEquals("the next round of the same clip", set.scene, on.ask("p0", Ask.Lobby).scene)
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
        val theirs = s.linesOf("p2").first().id
        s = s.ask("p2", Ask.Done(true, 10, behind = s.clip!!.parts.associate { it.id to 20 }))
        assertEquals("only behind their own lines", s.linesOf("p2").map { it.id }.toSet(), s.clip!!.lines.filter { it.behind == 20 }.map { it.id }.toSet()); assertTrue(s.clip!!.lines.any { it.id == theirs })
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
        assertTrue(s.cast.isEmpty() && s.clip!!.copy(lines = s.clip!!.lines.map { it.copy(behind = 100) }) == clip.tidy())
    }

    @Test fun theEveningHasAWinner() {
        fun Show.round(timing: Int) = (if (phase == Phase.LOBBY) allReady().ask("p0", Ask.Start(1, 0)) else ask("p0", Ask.Again(1, 0))).ask("p0", Ask.Done(true, 40)).ask("p1", Ask.Done(true, timing)).ask("p0", Ask.Mixed()).ask("p0", Ask.Next(0))
        val one = room(2).round(60)
        assertEquals(listOf(Act("Clip", mapOf("p0" to 40, "p1" to 60), one.bill[0].honors)), one.bill)
        assertEquals("p1", one.bill[0].honors["\u23F1\uFE0F Best timing"])
        assertSame("one round is no evening", one, one.ask("p0", Ask.Curtain(true)))
        val two = one.round(70)
        assertSame("only the host", two, two.ask("p1", Ask.Curtain(true)))
        assertTrue("one evening, one name", one.evening != null && one.evening == two.evening)
        val end = two.ask("p0", Ask.Curtain(true))
        assertTrue(end.curtain && end.phase == Phase.RESULTS)
        assertEquals(listOf(1 to "p1", 2 to "p0"), Referee.standings(end).map { it.first to it.second.id })
        assertTrue(Triple("\u23F1\uFE0F Best timing", "p1", 2) in Referee.honors(end))
        assertTrue(Referee.words(end).contains("1. x P1: 130"))
        assertEquals("they play on", two, end.ask("p0", Ask.Curtain(false)))
        assertFalse(end.ask("p0", Ask.Lobby).curtain)
        val fresh = end.ask("p0", Ask.Fresh)
        assertTrue(fresh.phase == Phase.LOBBY && fresh.evening == null && fresh.bill.isEmpty() && !fresh.curtain && fresh.players.all { it.points == 0 })
        val back = Referee.join(Referee.leave(two, "p1", 0), "p1", "P1", "x")
        assertEquals("whoever comes back has their points", 130, back.player("p1")!!.points)
        assertEquals("a shared place", listOf(1, 1), Referee.standings(room(2)).map { it.first })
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

    @Test fun inTurnsOneAfterTheOther() {
        var s = room(3).allReady().ask("p0", Ask.Set(Rules(turns = true, minutes = 1))).ask("p0", Ask.Start(3, 0))
        val order = s.clip!!.lines.map { s.cast.getValue(it.id) }.distinct()
        assertEquals(order[0], s.turn!!.id)
        assertSame("not their turn", s, s.ask(order[1], Ask.Done(true)))
        assertEquals(60_000L + 1_000, s.until)
        s = Referee.after(s, order[0], Ask.Done(true), 30_000)
        assertEquals(order[1], s.turn!!.id)
        assertEquals("their minute begins now", 90_000L, s.until)
        assertSame("what others have heard stays", s, s.ask(order[0], Ask.Done(false)))
        s = Referee.leave(s, order[1], 40_000)
        assertEquals("whoever left is passed over", order[2], s.turn!!.id)
        s = Referee.join(s, order[1], "Back", "x")
        assertEquals("and has their turn when they come back", order[1], s.turn!!.id)
        s = s.ask("p0", Ask.Next(50_000))
        assertEquals("the host can pass somebody over", order[2], s.turn!!.id)
        s = s.ask(order[2], Ask.Done(true))
        assertEquals(Phase.MIX, s.phase)
        assertNull(s.turn)
    }

    @Test fun theOthersSeeHowFarEveryoneIs() {
        var s = room(2).allReady().ask("p0", Ask.Start(1, 0)).ask("p1", Ask.State(Busy.RECORDING, 99))
        assertEquals(Busy.RECORDING to s.linesOf("p1").size, s.player("p1")!!.let { it.busy to it.got })
        s = s.ask("p0", Ask.Done(true)).ask("p1", Ask.Done(true))
        assertSame("too early", s, s.ask("p1", Ask.Seated(1)))
        s = s.ask("p0", Ask.Mixed())
        assertSame("the dub of another round", s, s.ask("p1", Ask.Seated(7)))
        s = s.ask("p0", Ask.Seated(1)).ask("p1", Ask.Seated(1))
        assertTrue(s.players.all { it.seated })
        s = s.ask("p0", Ask.Next(0)).ask("p0", Ask.Again(9, 0))
        assertEquals(Phase.RECORD to 2, s.phase to s.round)
        assertTrue(s.players.none { it.seated || it.done || it.got > 0 } && s.cast.isNotEmpty())
    }

    @Test fun onePhoneWithoutTheClipHoldsUpNobody() {
        val s = room(3).ask("p0", Ask.Pick(clip, true)).ask("p0", Ask.Part(clip.footage, 1f)).ask("p1", Ask.Part(clip.footage, 1f))
        assertSame(s, s.ask("p0", Ask.Start(1, 0)))
        val on = s.ask("p0", Ask.Start(1, 0, without = true))
        assertEquals(Phase.RECORD, on.phase)
        assertEquals(setOf("p0", "p1"), on.cast.values.toSet())
        assertEquals("the host needs it", Phase.LOBBY, room(2).ask("p0", Ask.Pick(clip, true)).ask("p1", Ask.Part(clip.footage, 1f)).ask("p0", Ask.Start(1, 0, without = true)).phase)
    }

    @Test fun outtakesAreGivenAndShown() {
        val s = room(3).allReady().ask("p0", Ask.Start(1, 0))
        val mine = s.linesOf("p1").map { it.id }.toSet()
        val others = s.cast.filterValues { it != "p1" }.keys
        val given = s.ask("p1", Ask.Done(true, outs = mine + others))
        assertEquals("only of one's own lines", mine.take(Show.MOST_OUTS).toSet(), given.outs)
        assertEquals("handed in again without any", emptySet<Int>(), given.ask("p1", Ask.Done(false)).ask("p1", Ask.Done(true)).outs)
        val all = given.ask("p0", Ask.Done(true)).ask("p2", Ask.Done(true))
        assertEquals(given.outs, all.outs)
        assertEquals("not before there is a dub", all, all.ask("p0", Ask.Reel(all.round, true)))
        val screen = all.ask("p0", Ask.Mixed())
        assertEquals("only the host's phone makes it", screen, screen.ask("p1", Ask.Reel(screen.round, true)))
        assertEquals(screen, screen.ask("p0", Ask.Reel(screen.round - 1, true)))
        assertEquals("without a reel there are none", emptySet<Int>(), screen.ask("p0", Ask.Reel(screen.round, false)).outs)
        val made = screen.ask("p0", Ask.Reel(screen.round, true))
        val cue = Cue(5, 0, true)
        assertEquals("not during the dub", null, made.ask("p0", Ask.Outtakes(cue)).outtakes)
        val results = made.ask("p0", Ask.Next(0)).ask("p0", Ask.Next(0))
        assertEquals(Phase.RESULTS, results.phase)
        assertEquals(cue, results.ask("p0", Ask.Outtakes(cue)).outtakes)
        for (next in listOf(Ask.Lobby, Ask.Again(2, 0))) results.ask("p0", Ask.Outtakes(cue)).ask("p0", next).let { assertEquals(Triple(emptySet<Int>(), false, null), Triple(it.outs, it.reel, it.outtakes)) }
    }
}
