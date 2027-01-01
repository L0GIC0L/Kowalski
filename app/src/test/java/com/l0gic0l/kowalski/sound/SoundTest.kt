package com.l0gic0l.kowalski.sound

import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Line
import com.l0gic0l.kowalski.data.spans
import com.l0gic0l.kowalski.data.Turn
import com.l0gic0l.kowalski.data.Span
import com.l0gic0l.kowalski.data.Original
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundTest {
    private fun tone(hz: Float, ms: Long, loud: Float = 0.3f) = FloatArray(samples(ms)) { loud * sin(2 * PI.toFloat() * hz * it / RATE) }
    private fun shorts(x: FloatArray) = ShortArray(x.size) { (x[it] * 32767).toInt().toShort() }
    private fun loud(x: ShortArray, from: Long, to: Long, channels: Int = 1): Float { var s = 0.0; val r = samples(from) * channels until samples(to) * channels; for (i in r) s += (x[i] / 32768.0).let { it * it }; return sqrt(s / r.count()).toFloat() }
    /** The pitch by counting how often the wave crosses zero upwards. */
    private fun hz(x: FloatArray): Float { val a = x.size / 4; val b = x.size * 3 / 4; return (a until b).count { x[it - 1] < 0 && x[it] >= 0 } * RATE.toFloat() / (b - a) }

    @Test fun wavKeepsEverySample() {
        val f = File.createTempFile("wav", ".wav")
        val x = Pcm(2, ShortArray(100_000) { (it * 31).toShort() })
        Wav.write(f, x)
        assertArrayEquals(x.data, Wav.read(f).data)
        assertEquals(44 + 200_000L, f.length())
        f.delete()
    }

    @Test fun effectsStayInBounds() {
        val x = tone(220f, 900, 0.8f)
        for (e in Effect.entries) {
            val y = e.on(x.copyOf())
            assertTrue("$e is finite and not too loud", y.all { it.isFinite() && abs(it) <= 0.99f })
            assertTrue("$e keeps the time", y.size >= x.size && y.size < x.size + RATE * 3)
            assertTrue("$e is heard", loud(shorts(y), 200, 700) > 0.03f)
        }
    }

    @Test fun pitchMovesAndTimeStays() {
        assertEquals(300f * 1.6f, hz(pitch(tone(300f, 1500), 1.6f)), 15f)
        assertEquals(300f * 0.68f, hz(pitch(tone(300f, 1500), 0.68f)), 12f)
    }

    @Test fun theSliderMovesByHalfTones() {
        for ((by, hz) in listOf(12 to 600f, 7 to 449.5f, 1 to 317.8f, -5 to 224.7f, -12 to 150f)) assertEquals("$by", hz, hz(tuned(tone(300f, 1500), by)), hz * 0.05f)
        val x = tone(300f, 900)
        assertTrue("in the middle nothing changes", tuned(x, 0) === x)
        // The slider and an effect go together.
        val take = ShortArray(samples(6000)).also { shorts(tone(300f, 800, 0.3f)).copyInto(it, samples(1100)) }
        val v = temp().let { Mixer.voice(clip, listOf(lines[0]), all(lines, take), emptyMap(), emptyList(), 0, it, pitches = mapOf(0 to 12)); Wav.read(it).data }
        assertEquals(600f, hz(FloatArray(samples(500)) { v[samples(1200) + it] / 32768f }), 30f)
    }

    @Test fun backwardsWordsStayInTheirPlace() {
        val x = FloatArray(RATE * 2).also { tone(300f, 300, 0.2f).copyInto(it, RATE / 2); tone(300f, 300, 0.8f).copyInto(it, RATE / 2 + samples(300)) }
        val y = Effect.BACKWARDS.on(x)
        assertTrue("the loud end comes first", loud(shorts(y), 550, 750) > 2 * loud(shorts(y), 850, 1050))
        assertTrue("silence before", loud(shorts(y), 0, 450) < 0.01f); assertTrue("and after", loud(shorts(y), 1200, 1900) < 0.01f)
    }

    @Test fun padsAreHeard() { for (p in Pad.entries) assertTrue("$p", p.sound.size in RATE / 20..RATE * 2 && p.sound.all { it.isFinite() } && p.sound.maxOf { abs(it) } in 0.6f..0.71f) }

    private fun temp() = File.createTempFile("sound", ".wav").apply { deleteOnExit() }
    private fun file(x: Pcm) = temp().also { Wav.write(it, x) }
    private fun all(own: List<Line>, take: ShortArray) = own.associate { it.id to Take(0, take) }
    private fun voice(clip: Clip, own: List<Line>, take: ShortArray, drops: List<Drop> = emptyList(), shift: Long = 0): ShortArray = temp().let { Mixer.voice(clip, own, all(own, take), emptyMap(), drops, shift, it); Wav.read(it).data }
    private fun ground(clip: Clip, original: Pcm?, bed: Pcm?): Pcm = temp().let { Mixer.ground(clip, original?.let(::file), bed?.let(::file), it); Wav.read(it) }

    private val lines = listOf(Line(0, 1000, 2000), Line(1, 3000, 4000, role = 1), Line(2, 4200, 4800, role = Line.ORIGINAL))
    private val clip = Clip("a", "A", end = 6000, lines = lines)

    @Test fun aVoiceLandsOnItsLine() {
        val take = ShortArray(samples(6000)).also { shorts(tone(440f, 800, 0.05f)).copyInto(it, samples(1100)); shorts(tone(440f, 500)).copyInto(it, samples(4500)) }
        val v = voice(clip, listOf(lines[0]), take, listOf(Drop(Pad.DING, 5000)))
        assertTrue("quiet voices get louder", loud(v, 1200, 1800) > 0.1f)
        assertEquals("what is said elsewhere is left out", 0f, loud(v, 4500, 4900), 0f)
        assertTrue(loud(v, 5000, 5300) > 0.05f)
        // 200 ms late recordings are moved back.
        val late = voice(clip, listOf(lines[0]), ShortArray(take.size) { take.getOrElse(it - samples(200)) { 0 } }, shift = -200)
        assertEquals(loud(v, 1100, 1300), loud(late, 1100, 1300), 0.03f)
    }

    @Test fun theOriginalVoiceIsGone() {
        val original = Pcm(2, ShortArray(samples(6000) * 2) { 10_000 })
        val bed = Pcm(2, ShortArray(samples(6000) * 2) { 2_000 })
        val cut = ground(clip, original, bed)
        fun at(p: Pcm, ms: Long) = p.data[samples(ms) * 2].toInt()
        assertEquals(listOf(2000, 2000, 2000, 10_000), listOf(500L, 1500L, 3500L, 4500L).map { at(cut, it) })
        val mute = ground(clip.copy(original = Original.MUTE), original, null)
        assertEquals(listOf(10_000, 0, 0, 10_000), listOf(500L, 1500L, 3500L, 4500L).map { at(mute, it) })
        val low = ground(clip.copy(original = Original.KEEP), original, null)
        assertEquals(2500, at(low, 1500))
    }

    /** Taking the voices out dulls music, so that sound is only for the times when somebody speaks. */
    @Test fun musicStaysWholeWhereNobodySpeaks() {
        val c = Clip("m", "M", end = 20_000, lines = listOf(Line(0, 4_000, 5_000)), heard = listOf(Span(10_000, 12_000)))
        val g = Mixer.originalGain(c, true)
        assertEquals("before all words", 1f, g[2_000], 0f)
        assertTrue("in a line", (3_900..5_100).all { g[it] == 0f })
        assertEquals("between", 1f, g[7_500], 0f)
        assertTrue("speech that is in no line", (9_900..12_100).all { g[it] == 0f })
        assertEquals("after", 1f, g[15_000], 0f)
        assertTrue("nobody has listened yet", Mixer.originalGain(c.copy(heard = null), true).all { it == 0f })
        assertEquals(listOf(Span(0, 3_000), Span(5_000, 6_000)), spans(listOf(Turn(1_500, 3_000, 1), Turn(0, 1_000, 0), Turn(5_000, 6_000, 0))))
    }

    @Test fun linesHaveRoomAroundThem() {
        val own = listOf(Line(0, 2_000, 4_000), Line(1, 5_000, 6_000), Line(2, 12_000, 14_000))
        val w = own.map { Mixer.window(it, own, 16_000) }
        assertEquals("from the very beginning", 0L..4_600L, w[0])
        assertEquals("the pause is shared", 4_600L..7_000L, w[1])
        assertEquals("up to the very end", 11_000L..16_000L, w[2])
    }

    @Test fun manyLoudVoicesDoNotBreak() {
        val out = temp()
        Mixer.mix(file(Pcm(2, ShortArray(samples(1000) * 2) { 20_000 })), List(8) { file(Pcm(1, ShortArray(samples(1000)) { 30_000 })) }, out)
        assertTrue(Wav.read(out).data.all { it > 0 })
    }

    @Test fun twoSpeakAtOnce() {
        val both = listOf(Line(0, 1000, 2000), Line(1, 1000, 2000, role = 1))
        val c = clip.copy(lines = both)
        fun say(hz: Float) = ShortArray(samples(6000)).also { shorts(tone(hz, 1000)).copyInto(it, samples(1000)) }
        val out = temp()
        Mixer.mix(file(Pcm(2, ShortArray(samples(6000) * 2))), listOf(file(Pcm(1, voice(c, listOf(both[0]), say(300f)))), file(Pcm(1, voice(c, listOf(both[1]), say(470f))))), out)
        val x = Wav.read(out).data
        fun part(hz: Float): Double { var a = 0.0; var b = 0.0; for (i in samples(1200) until samples(1800)) { val t = 2 * PI * hz * i / RATE; a += x[2 * i] * kotlin.math.sin(t); b += x[2 * i] * kotlin.math.cos(t) }; return kotlin.math.sqrt(a * a + b * b) / samples(600) / 32768 }
        assertTrue("${part(300f)} and ${part(470f)}", part(300f) > 0.05 && part(470f) > 0.05 && part(380f) < 0.01)
    }

    @Test fun oneSpeaksTwoVoicesAtOnce() {
        val both = listOf(Line(0, 1000, 2000), Line(1, 1000, 2000, role = 1))
        val c = clip.copy(lines = both)
        // Heard from 200 ms into the clip on, as a microphone never starts exactly at its beginning.
        fun heard(hz: Float) = com.l0gic0l.kowalski.play.Heard(ShortArray(samples(5000)).also { shorts(tone(hz, 1000)).copyInto(it, samples(800)) }, samples(5000), 200.0)
        val takes = mapOf(0 to heard(300f).cut(Mixer.window(both[0], both, c.length), 0), 1 to heard(470f).cut(Mixer.window(both[1], both, c.length), 0))
        fun said(shift: Long = 0) = temp().let { Mixer.voice(c, both, takes, emptyMap(), emptyList(), shift, it); Wav.read(it).data }
        val x = said()
        assertTrue("${strength(x, 300f)} and ${strength(x, 470f)}", strength(x, 300f) > 0.05 && strength(x, 470f) > 0.05)
        assertTrue("moved later", said(400).let { loud(it, 1050, 1350) < 0.02f && strength(it, 300f) > 0.02 })
        assertEquals("in one go only one of them", listOf(both[0]), Mixer.apart(both))
        assertEquals("one after the other all of them", 2, Mixer.apart(listOf(lines[0], lines[1])).size)
        assertTrue(Mixer.timing(both, Mixer.flat(both, takes, c.length), c.length) > 80)
    }

    @Test fun ownNoisesAreCutAndEvenedOut() {
        val x = ShortArray(RATE * 3).also { shorts(tone(700f, 800, 0.1f)).copyInto(it, RATE) }
        val n = Mixer.noise(x)!!
        assertEquals(800f, n.size * 1000f / RATE, 60f)
        assertEquals(0.7f, n.maxOf { abs(it.toInt()) } / 32768f, 0.05f)
        assertEquals(null, Mixer.noise(ShortArray(RATE)))
        val at = com.l0gic0l.kowalski.play.Noises(File.createTempFile("noises", "").apply { delete(); deleteOnExit() })
        val own = at.add(n)
        assertEquals("Mine 1", own.label); assertEquals(n.size, own.sound.size)
        assertTrue(loud(voice(clip, emptyList(), ShortArray(0), listOf(Drop(own, 2000))), 2100, 2700) > 0.1f)
        at.add(n); at.delete(own)
        assertEquals(listOf("Mine 2"), at.all.value.map { it.label })
        at.rename(at.all.value[0], "  Evil/laugh! "); at.rename(at.all.value[0], "/")
        val folder = at.all.value[0].file.parentFile!!
        assertEquals("the name is there the next time too", listOf(2 to "Evillaugh!"), com.l0gic0l.kowalski.play.Noises(folder).all.value.map { it.number to it.label })
        folder.deleteRecursively()
    }

    @Test fun noiseIsTakenOutAndTheVoiceStays() {
        val r = kotlin.random.Random(5)
        val size = samples(4000)
        fun voice(i: Int): Float { val t = i / RATE.toFloat(); return if (t in 1f..2.8f) 0.2f * sin(2 * PI.toFloat() * 220 * t) * (0.6f + 0.4f * sin(2 * PI.toFloat() * 3 * t)) else 0f }
        val x = FloatArray(size) { voice(it) + (r.nextFloat() - 0.5f) * 0.06f }
        fun rms(x: FloatArray, a: Long, b: Long) = kotlin.math.sqrt((samples(a) until samples(b)).map { x[it] * x[it] }.average()).toFloat()
        assertTrue("off means untouched", Clean.on(x, 0) === x)
        val half = Clean.on(x, 50); val all = Clean.on(x, 100)
        assertTrue("half ${rms(half, 200, 800)}", rms(half, 200, 800) < rms(x, 200, 800) / 5)
        assertTrue("all ${rms(all, 200, 800)}", rms(all, 200, 800) < rms(half, 200, 800) / 3)
        val clear = FloatArray(size, ::voice)
        for (y in listOf(half, all)) assertEquals(1f, rms(y, 1300, 2500) / rms(clear, 1300, 2500), 0.1f)
        // It is still the same voice at the same place, and not only as loud.
        assertTrue(rms(FloatArray(size) { half[it] - clear[it] }, 1300, 2500) < rms(FloatArray(size) { x[it] - clear[it] }, 1300, 2500))
        // A scream that fills the whole recording is not taken for noise.
        val scream = FloatArray(size) { 0.3f * sin(2 * PI.toFloat() * 900 * it / RATE) }
        assertEquals(1f, rms(Clean.on(scream, 100), 500, 3500) / rms(scream, 500, 3500), 0.05f)
    }

    @Test fun everybodyIsAboutAsLoud() {
        // From far away and quiet, up to right into the microphone, plain and with effects.
        val c = clip.copy(lines = listOf(Line(0, 1000, 3000)))
        val louds = listOf(0.004f, 0.03f, 0.3f, 0.9f).flatMap { v -> listOf(Effect.NONE, Effect.RADIO, Effect.GHOST, Effect.UNDERWATER, Effect.GIANT).map { e ->
            val take = ShortArray(samples(6000)).also { shorts(tone(300f, 2000, v)).copyInto(it, samples(1000)) }
            val to = temp(); Mixer.voice(c, c.lines, all(c.lines, take), mapOf(0 to e), emptyList(), 0, to); loud(Wav.read(to).data, 1300, 2600)
        } }
        assertTrue("$louds", louds.max() / louds.min() < 1.8f)
    }

    @Test fun recordingsAreKept() {
        val at = temp().also { it.delete() }
        val c = clip.copy(lines = lines)
        val take = com.l0gic0l.kowalski.sound.Take(1234, ShortArray(5000) { it.toShort() })
        val d = com.l0gic0l.kowalski.play.Draft("k", c, 5, 2, mapOf(0 to take.at, 1 to 0), effects = mapOf(0 to Effect.GIANT), drops = listOf("Boing" to 100L))
        com.l0gic0l.kowalski.play.Drafts(at).save(d, mapOf(0 to take, 1 to com.l0gic0l.kowalski.sound.Take(0, ShortArray(10))))
        val again = com.l0gic0l.kowalski.play.Drafts(at)
        assertEquals(d, again.find("k"))
        val moved = c.lines.map { if (it.id == 1) it.copy(to = it.to + 100) else it }
        val back = again.takes(d, moved)
        assertEquals("a line that was moved is recorded again", setOf(0), back.keys)
        assertEquals(1234, back.getValue(0).at); assertTrue(back.getValue(0).data.contentEquals(take.data))
        again.delete("k"); assertTrue(at.listFiles().orEmpty().isEmpty()); at.deleteRecursively()
    }

    @Test fun theClipCanBeQuieterBehindALine() {
        val under = file(Pcm(2, ShortArray(samples(6000) * 2) { 10_000 }))
        fun mixed(c: Clip) = temp().let { Mixer.mix(under, emptyList(), it, behind = Mixer.behind(c)); Wav.read(it).data }
        fun at(x: ShortArray, ms: Long) = x[samples(ms) * 2] / 10_000f
        assertEquals(null, Mixer.behind(clip))
        val half = mixed(clip.hushed(mapOf(0 to 50)))
        assertEquals(0.5f, at(half, 1500), 0.02f)
        // What is left of a voice begins a little before the line and ends a little after it.
        assertEquals(0.5f, at(half, 800), 0.02f); assertEquals(0.5f, at(half, 2200), 0.02f)
        assertEquals(1f, at(half, 500), 0.02f); assertEquals(1f, at(half, 2500), 0.02f)
        val cover = Line(9, 5000, 5500, role = Line.ORIGINAL, behind = 0)
        val c = clip.copy(lines = clip.lines + cover)
        assertTrue(cover.cover); assertEquals(0f, at(mixed(c), 5250), 0.001f); assertEquals(1f, at(mixed(c), 1500), 0.02f)
        // It says how loud the clip is, and does not bring the old voices back.
        assertEquals(0f, Mixer.originalGain(clip.copy(lines = listOf(Line(0, 1000, 3000), Line(1, 1500, 2500, role = Line.ORIGINAL, behind = 40))), true)[2000], 0.001f)
    }

    @Test fun theClipRunsIntoTheLine() {
        fun flat(v: Int) = file(Pcm(2, ShortArray(samples(6000) * 2) { v.toShort() }))
        val to = temp()
        Mixer.splice(flat(8_000), flat(2_000), 3_000, to, 1_000L..5_000L)
        val x = Wav.read(to).data
        assertEquals(8_000, x[samples(2_800) * 2].toInt()); assertEquals(2_000, x[samples(3_010) * 2].toInt()); assertEquals(0, x[samples(500) * 2].toInt())
    }

    @Test fun aLineCanBeLouder() {
        val take = ShortArray(samples(6000)).also { shorts(tone(440f, 800, 0.2f)).copyInto(it, samples(1100)) }
        fun at(by: Int) = temp().let { Mixer.voice(clip, listOf(lines[0]), all(lines, take), emptyMap(), emptyList(), 0, it, louds = mapOf(0 to by)); loud(Wav.read(it).data, 1200, 1800) }
        assertEquals(at(0) / 2, at(-6), 0.01f)
        assertTrue("${at(12)}", at(12) > at(0) * 1.8f)
    }

    /** How much of a tone of [hz] there is from 1.2 to 1.8 s. */
    private fun strength(x: ShortArray, hz: Float, channels: Int = 1): Double { var a = 0.0; var b = 0.0; for (i in samples(1200) until samples(1800)) { val t = 2 * PI * hz * i / RATE; a += x[channels * i] * kotlin.math.sin(t); b += x[channels * i] * kotlin.math.cos(t) }; return kotlin.math.sqrt(a * a + b * b) / samples(600) / 32768 }

    @Test fun aPieceOfTheMixIsLikeTheWhole() {
        val long = clip.copy(end = 20_000, lines = List(9) { Line(it, it * 2_000L + 500, it * 2_000L + 2_000) })
        val take = ShortArray(samples(20_000)) { (6_000 * kotlin.math.sin(it * 0.05)).toInt().toShort() }
        val g = file(Pcm(2, ShortArray(samples(20_000) * 2) { (it % 3_000).toShort() }))
        fun mixed(part: LongRange?): ShortArray { val v = temp(); val o = temp(); Mixer.voice(long, long.lines, all(long.lines, take), emptyMap(), emptyList(), 0, v, part); Mixer.mix(g, listOf(v), o, part); return Wav.read(o).data }
        val whole = mixed(null)
        val piece = mixed(8_000L..12_000L)
        assertEquals(whole.size, piece.size)
        assertEquals("silent elsewhere", 0, piece[samples(3_000) * 2].toInt())
        assertEquals(loud(whole, 9_000, 11_500, 2), loud(piece, 9_000, 11_500, 2), 0.01f)
    }

    /** What eight players of the longest clip hand in, mixed with less memory than a second of it would need for each. */
    @Test fun fiveMinutesOfEightPlayers() {
        val long = Clip("l", "L", end = Clip.LONGEST, lines = List(75) { Line(it, it * 4_000L + 100, it * 4_000L + 3_900) })
        val size = samples(long.length)
        val take = ShortArray(size) { (8_000 * kotlin.math.sin(it * 0.05)).toInt().toShort() }
        val behind = temp()
        Wav.Writer(behind, 2, size).use { w -> val part = ShortArray(BLOCK * 2) { 1_000 }; repeat(size / BLOCK + 1) { w.write(part) } }
        val first = temp()
        Mixer.voice(long, long.lines, all(long.lines, take), long.lines.associate { it.id to Effect.real[it.id % Effect.real.size] }, emptyList(), 0, first)
        assertEquals(44L + size * 2, first.length())
        assertTrue(first.length() <= Wav.MOST_BYTES)
        val ground = temp()
        val out = temp()
        Mixer.ground(long, behind, behind, ground)
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val before = bean.getThreadAllocatedBytes(Thread.currentThread().id)
        Mixer.mix(ground, List(8) { first }, out)
        val most = bean.getThreadAllocatedBytes(Thread.currentThread().id) - before
        assertTrue("mixing took $most bytes", most < 8_000_000)
        assertEquals(44L + size * 4L, out.length())
        Wav.Reader(out).use { r -> val part = ShortArray(BLOCK * 2); var last = 0; repeat(r.frames / BLOCK) { r.read(part); last = part.maxOf { abs(it.toInt()) } }; assertTrue("the end is heard", last > 3_000) }
        listOf(behind, first, ground, out).forEach { it.delete() }
    }

    @Test fun timingRewardsBeingThere() {
        val own = listOf(lines[0], lines[1])
        fun take(vararg at: Long) = ShortArray(samples(6000)).also { t -> at.forEach { shorts(tone(300f, 900)).copyInto(t, samples(it)) } }
        assertTrue(Mixer.timing(own, take(1050, 3050), 6000) > 90)
        assertTrue(Mixer.timing(own, take(1050), 6000) in 35..60)
        assertTrue(Mixer.timing(own, take(0, 5000), 6000) < 20)
        assertEquals(0, Mixer.timing(own, ShortArray(samples(6000)), 6000))
    }

    @Test fun outtakesFollowEachOther() {
        val clip = Clip("c", "", lines = emptyList(), start = 0, end = 20_000)
        val show = com.l0gic0l.kowalski.game.Show("s", "a", clip = clip.copy(lines = listOf(Line(0, 9_000, 10_000, "", 0), Line(1, 300, 1_000, "", 0), Line(2, 19_500, 20_000, "", 0), Line(3, 5_000, 6_000, "", 0))), cast = mapOf(0 to "a", 1 to "b", 2 to "a", 3 to "b"), outs = setOf(0, 1, 2))
        val pieces = com.l0gic0l.kowalski.play.Reel.pieces(show)
        assertEquals(listOf(Triple("b", 0L, 1_900L), Triple("a", 8_100L, 10_900L), Triple("a", 18_600L, 20_000L)), pieces.map { Triple(it.player, it.from, it.to) })
        val to = temp()
        // Each piece is as loud as its place in the clip, so that it can be told where a sound came from.
        com.l0gic0l.kowalski.play.Reel.sound(pieces, temp(), to) { p, f -> Wav.write(f, Pcm(2, ShortArray(samples(20_000) * 2) { i -> if (i / 2 in samples(p.from) until samples(p.to)) (i / 2 / 441 * 10).toShort() else 30_000 })) }
        val x = Wav.read(to)
        assertEquals(samples(1_900) + samples(10_900) - samples(8_100) + samples(20_000) - samples(18_600), x.frames)
        fun at(ms: Long) = x.data[samples(ms) * 2] / 10 * 10L
        assertEquals(1_000f, at(1_000).toFloat(), 20f); assertEquals(8_100f + 500, at(2_400).toFloat(), 20f); assertEquals(18_600f + 500, at(5_200).toFloat(), 20f)
        assertEquals("no click at a cut", 0f, x.data[samples(1_900) * 2].toFloat(), 250f)
    }
}
