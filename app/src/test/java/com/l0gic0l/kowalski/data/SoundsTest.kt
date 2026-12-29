package com.l0gic0l.kowalski.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class SoundsTest {
    private val rate = 16_000
    /** 20 seconds with a noise in each of [at], in ms. */
    private fun loud(vararg at: LongRange) = FloatArray(rate * 20) { i -> if (at.any { i * 1000L / rate in it }) 0.5f * sin(i * 0.3f) else 0.001f }

    @Test fun aScreamInSeveralWindowsIsOne() {
        // Windows of two seconds, half a second apart. Those from 4 to 5.5 s hear a scream, and one hears a dog that is not sure.
        val seen = List(37) { w -> buildMap { if (w in 8..11) put(14, 0.8f); if (w == 20) put(75, 0.2f); put(0, 0.9f) } }
        val found = Sounds.of(seen).single()
        assertEquals(SoundKind.SCREAM, found.kind)
        assertTrue("$found", found.from in 3_500..5_000 && found.to in 6_000..7_500)
    }

    @Test fun soundsGetLinesWhereNothingIsSaid() {
        val clip = Clip("a", "A", end = 20_000, lead = 2_000, tail = 2_000, lines = listOf(Line(0, 3_000, 5_000, "Look out!", 1), Line(1, 9_000, 11_000, "Phew.", 0)))
        val noted = listOf(Noted(SoundKind.SCREAM, 4_000, 7_500, 0.8f), Noted(SoundKind.LAUGH, 9_200, 10_800, 0.9f), Noted(SoundKind.COUGH, 500, 1_900, 0.9f), Noted(SoundKind.CRY, 4_500, 7_000, 0.4f))
        val made = Sounds.place(clip, noted, loud(1_000L..1_500L, 3_000L..4_900L, 5_300L..6_600L, 9_000L..11_000L), rate)
        val new = made.lines.single { it.sound }
        assertEquals("behind the words, as long as it is loud, by who spoke last", Line(2, 5_300, 6_650, "Scream", 1, true), new)
        assertEquals("(Scream)", new.read())
        assertEquals("a second time nothing is added", made, Sounds.place(made, noted, loud(5_300L..6_600L), rate))
    }

    @Test fun linesWithoutWordsMakeRoom() {
        val clip = Clip("a", "A", end = 20_000, lines = Script.blank(20_000, 2))
        val made = Sounds.place(clip, listOf(Noted(SoundKind.LAUGH, 5_000, 7_000, 0.8f)), loud(5_200L..6_500L), rate)
        assertEquals(listOf(0L, 5_200L, 8_100L), made.lines.take(3).map { if (it.from == 100L) 0L else it.from })
    }
}
