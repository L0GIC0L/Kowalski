package com.l0gic0l.kowalski.play

import com.l0gic0l.kowalski.game.Show
import com.l0gic0l.kowalski.sound.Wav
import com.l0gic0l.kowalski.sound.samples
import java.io.File

/** A piece of the clip, in ms, with a take that [player] gave away for it. */
data class Piece(val player: String, val from: Long, val to: Long)

/** The outtakes of a round, one after the other. */
object Reel {
    /** How much is seen before a line and after it, as the best of an outtake is often what comes behind the words. */
    private const val BEFORE = 900L
    private const val AFTER = 900L

    fun pieces(show: Show): List<Piece> {
        val clip = show.clip ?: return emptyList()
        return clip.parts.filter { it.id in show.outs }.sortedBy { it.from }.mapNotNull { l -> show.cast[l.id]?.let { Piece(it, (l.from - BEFORE).coerceAtLeast(0), (l.to + AFTER).coerceAtMost(clip.length)) } }
    }

    /** Puts the sound of all [pieces] into one file. [mix] writes that of one of them to where it belongs in the clip. */
    fun sound(pieces: List<Piece>, draft: File, to: File, mix: (Piece, File) -> Unit) {
        val block = 8_192
        val x = ShortArray(block * 2)
        Wav.Writer(to, 2, pieces.sumOf { samples(it.to) - samples(it.from) }).use { out ->
            for (p in pieces) {
                mix(p, draft)
                Wav.Reader(draft).use { from ->
                    from.skip(samples(p.from))
                    val size = samples(p.to) - samples(p.from)
                    val fade = samples(40)
                    var at = 0
                    while (at < size) {
                        val n = minOf(block, size - at)
                        from.read(x, n)
                        // Without a fade every cut would click.
                        for (i in 0 until n) { val g = minOf(at + i, size - 1 - at - i).toFloat() / fade; if (g < 1) for (c in 0..1) x[2 * i + c] = (x[2 * i + c] * g).toInt().toShort() }
                        out.write(x, n)
                        at += n
                    }
                }
            }
        }
        draft.delete()
    }
}
