package com.l0gic0l.kowalski.sound

import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Line
import com.l0gic0l.kowalski.data.Original
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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

    @Test fun padsAreHeard() { for (p in Pad.entries) assertTrue("$p", p.sound.size in RATE / 20..RATE * 2 && p.sound.all { it.isFinite() } && p.sound.maxOf { abs(it) } in 0.6f..0.71f) }

    private val lines = listOf(Line(0, 1000, 2000), Line(1, 3000, 4000, role = 1), Line(2, 4200, 4800, role = Line.ORIGINAL))
    private val clip = Clip("a", "A", end = 6000, lines = lines)

    @Test fun aVoiceLandsOnItsLine() {
        val take = ShortArray(samples(6000)).also { shorts(tone(440f, 800, 0.05f)).copyInto(it, samples(1100)); shorts(tone(440f, 500)).copyInto(it, samples(4500)) }
        val v = Mixer.voice(clip, listOf(lines[0]), take, emptyMap(), listOf(Drop(Pad.DING, 5000)))
        assertTrue("quiet voices get louder", loud(v, 1200, 1800) > 0.1f)
        assertEquals("what is said elsewhere is left out", 0f, loud(v, 4500, 4900), 0f)
        assertTrue(loud(v, 5000, 5300) > 0.05f)
        // 200 ms late recordings are moved back.
        val late = Mixer.voice(clip, listOf(lines[0]), ShortArray(take.size) { take.getOrElse(it - samples(200)) { 0 } }, emptyMap(), emptyList(), shift = -200)
        assertEquals(loud(v, 1100, 1300), loud(late, 1100, 1300), 0.03f)
    }

    @Test fun theOriginalVoiceIsGone() {
        val original = Pcm(2, ShortArray(samples(6000) * 2) { 10_000 })
        val bed = Pcm(2, ShortArray(samples(6000) * 2) { 2_000 })
        val cut = Mixer.ground(clip, original, bed)
        fun at(p: Pcm, ms: Long) = p.data[samples(ms) * 2].toInt()
        assertEquals(listOf(2000, 2000, 2000, 10_000), listOf(500L, 1500L, 3500L, 4500L).map { at(cut, it) })
        val mute = Mixer.ground(clip.copy(original = Original.MUTE), original, null)
        assertEquals(listOf(10_000, 0, 0, 10_000), listOf(500L, 1500L, 3500L, 4500L).map { at(mute, it) })
        val low = Mixer.ground(clip.copy(original = Original.KEEP), original, null)
        assertEquals(2500, at(low, 1500))
    }

    @Test fun manyLoudVoicesDoNotBreak() {
        val ground = Pcm(2, ShortArray(samples(1000) * 2) { 20_000 })
        val out = Mixer.mix(ground, generateSequence { ShortArray(samples(1000)) { 30_000 } }.take(8))
        assertTrue(out.data.all { it > 0 })
    }

    @Test fun timingRewardsBeingThere() {
        val own = listOf(lines[0], lines[1])
        fun take(vararg at: Long) = ShortArray(samples(6000)).also { t -> at.forEach { shorts(tone(300f, 900)).copyInto(t, samples(it)) } }
        assertTrue(Mixer.timing(own, take(1050, 3050), 6000) > 90)
        assertTrue(Mixer.timing(own, take(1050), 6000) in 35..60)
        assertTrue(Mixer.timing(own, take(0, 5000), 6000) < 20)
        assertEquals(0, Mixer.timing(own, ShortArray(samples(6000)), 6000))
    }

    /** Needs the Linux build of sherpa-onnx in SHERPA_LIB, the model in SPLEETER, and a mix.wav, speech.wav and bed.wav in SEPARATE. */
    @Test fun voicesAreTakenOut() {
        val lib = System.getenv("SHERPA_LIB")
        assumeTrue(lib != null)
        System.setProperty("jna.library.path", lib!!)
        fun wav(n: String) = File(System.getenv("SEPARATE"), n)
        val mix = Wav.read(wav("mix.wav"))
        val speech = Wav.read(wav("speech.wav")).data
        val m = System.getenv("SPLEETER")
        val out = Separator.withoutVoices(mix, "$m/vocals.int8.onnx", "$m/accompaniment.int8.onnx", 2)!!
        assertEquals(mix.data.size, out.data.size)
        fun speechIn(x: ShortArray): Double { var a = 0.0; var b = 0.0; for (i in x.indices) if (i < speech.size) { a += x[i].toDouble() * speech[i]; b += speech[i].toDouble() * speech[i] }; return a / b }
        assertTrue("was ${speechIn(mix.data)}, is ${speechIn(out.data)}", abs(speechIn(out.data)) < 0.12)
    }
}
