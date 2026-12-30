package com.l0gic0l.kowalski.sound

import java.io.File
import java.io.IOException
import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Line
import com.l0gic0l.kowalski.data.Original
import com.l0gic0l.kowalski.data.Span
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What was recorded for one line. [at] is the place in the clip, in samples, where [data] begins. Around it there is silence. */
class Take(val at: Int, val data: ShortArray) { operator fun get(i: Int): Short = data.getOrElse(i - at) { 0 } }

/** Puts dubs together. Knows nothing of Android, so that it can be tested on its own. */
object Mixer {
    /** How long before a line somebody is told to speak. The microphone listens earlier and longer, for a breath, a laugh or a word more. */
    const val BEFORE = 150L
    private const val EARLY = 1_000L
    private const val LATE = 1_000L
    /** This close to an end of the clip, everything up to it belongs to the line. */
    private const val EDGE = 3_000L
    /** Speech in the original goes with this much around it, which is longer than the fade to the sound without voices. */
    private const val ROUND = 300L
    /** The width of what is drawn from close by, in ms. */
    const val FINE = 10L
    /** What every voice is brought to. */
    private const val LOUDNESS = 0.17f
    /** No effect sounds on for longer than this after a line. */
    private const val LONGEST_ECHO = 3_000L

    /**
     * When the microphone counts for [line], so that it does not run into the next of the [own] lines. Those that are
     * said at the same time do not matter, as each line has a recording of its own.
     */
    fun window(line: Line, own: List<Line>, length: Long): LongRange {
        val next = own.filter { it.from >= line.to }.minOfOrNull { it.from }
        val last = own.filter { it.to <= line.from }.maxOfOrNull { it.to }
        // The pause between two lines is shared, more of it going to the end of the first.
        fun share(from: Long, to: Long) = from + (to - from).coerceAtLeast(0) * 3 / 5
        val from = if (last == null) (if (line.from <= EDGE) 0 else line.from - EARLY) else maxOf(line.from - EARLY, share(last, line.from))
        val to = if (next == null) (if (length - line.to <= EDGE) length else line.to + LATE) else minOf(line.to + LATE, share(line.to, next))
        return minOf(line.from, from).coerceAtLeast(0)..maxOf(line.to, to).coerceAtMost(length)
    }

    /** The [own] lines that one person can say in one go: none of them at the same time as another. */
    fun apart(own: List<Line>): List<Line> = own.sortedBy { it.from }.fold(emptyList()) { all, l -> if (all.any { it.meets(l) }) all else all + l }

    /** All that was recorded for the [own] lines as one sound, to look at. Where two are said at once the louder one counts. */
    fun flat(own: List<Line>, takes: Map<Int, Take>, length: Long): ShortArray = ShortArray(samples(length)).also { out ->
        for (l in own) { val t = takes[l.id] ?: continue; val w = window(l, own, length); for (i in samples(w.first) until samples(w.last).coerceAtMost(out.size)) if (abs(t[i].toInt()) > abs(out[i].toInt())) out[i] = t[i] }
    }

    /**
     * What one player hands in: the [takes] of their lines with their effects, evened out, and with the noises they dropped. One channel as
     * long as the clip, given to [out] in pieces: a line with an effect is only in memory for as long as it is heard.
     */
    fun voice(clip: Clip, own: List<Line>, takes: Map<Int, Take>, effects: Map<Int, Effect>, drops: List<Drop>, shift: Long = 0, part: LongRange? = null, /** Semitones up or down, by line. */ pitches: Map<Int, Int> = emptyMap(), /** Decibels louder or quieter, by line. */ louds: Map<Int, Int> = emptyMap(), /** How much of a steady noise is taken out, from 0 to 100. */ clean: Int = 0, out: (ShortArray, Int, Int) -> Unit) {
        class Sound(val at: Int, val loud: Float, val make: () -> FloatArray) { val x by lazy(make) }
        val lines = own.mapNotNull { l ->
            val take = takes[l.id] ?: return@mapNotNull null
            val w = window(l, own, clip.length)
            if (part != null && (w.first > part.last || w.last + LONGEST_ECHO < part.first)) return@mapNotNull null
            Sound(samples(w.first), 10f.pow((louds[l.id] ?: 0) / 20f)) {
                val from = samples(w.first - shift)
                // The noise goes first, or it would be made louder together with a quiet voice.
                val part = Clean.on(FloatArray(samples(w.last - w.first)) { i -> take[from + i] / 32768f }, clean)
                even(part)
                level(part)
                edges(part)
                val effect = effects[l.id] ?: Effect.NONE
                // Some effects take loudness away and some add it, and nobody should be louder for their effect.
                effect.on(tuned(part, pitches[l.id] ?: 0)).also { if (effect != Effect.NONE) level(it) }
            }
        }
        val all = (lines + drops.map { d -> Sound(samples(d.at), 0.8f) { d.pad.sound } }).toMutableList()
        val size = samples(clip.length)
        val sum = FloatArray(BLOCK)
        val piece = ShortArray(BLOCK)
        for (at in blocks(part, size)) {
            val n = minOf(BLOCK, size - at)
            sum.fill(0f)
            all.removeAll { s ->
                if (s.at >= at + n) return@removeAll false
                val x = s.x
                for (i in maxOf(at, s.at) until minOf(at + n, s.at + x.size)) sum[i - at] += x[i - s.at] * s.loud
                s.at + x.size <= at + n
            }
            for (i in 0 until n) piece[i] = short(sum[i])
            out(piece, n, at)
        }
    }

    /** The same as a file. */
    fun voice(clip: Clip, own: List<Line>, takes: Map<Int, Take>, effects: Map<Int, Effect>, drops: List<Drop>, shift: Long, to: File, part: LongRange? = null, pitches: Map<Int, Int> = emptyMap(), louds: Map<Int, Int> = emptyMap(), clean: Int = 0) = Wav.Writer(to, 1, samples(clip.length)).use { w -> voice(clip, own, takes, effects, drops, shift, part, pitches, louds, clean, w::write) }

    /** Where the pieces begin that make up [part], in ms, of a sound of [size] frames. */
    private fun blocks(part: LongRange?, size: Int): IntProgression = if (part == null) 0 until size step BLOCK else samples(part.first.coerceAtLeast(0)) / BLOCK * BLOCK until samples(part.last).coerceAtMost(size) step BLOCK

    /** How loud each 20 ms of [x] are, without the rumble below any voice. */
    private fun frames(x: FloatArray): FloatArray {
        val frame = RATE / 50
        var low = 0f
        return FloatArray(x.size / frame) { k -> var s = 0f; for (i in k * frame until (k + 1) * frame) { low += (x[i] - low) * 0.014f; val y = x[i] - low; s += y * y }; sqrt(s / frame) }
    }

    /** How loud the voice in [loud] is, whatever pauses there are: the middle of what is not much quieter than its loudest parts. Null when there is none. */
    private fun voiceIn(loud: FloatArray): Float? {
        val top = loud.sorted().let { it.getOrElse(it.size * 95 / 100) { 0f } }
        if (top < 0.0015f) return null
        return sqrt(loud.filter { it > top * 0.25f }.map { it * it }.average()).toFloat()
    }

    /** Brings the quiet words of a line and its loud ones nearer to each other, slowly enough that it is not heard. */
    internal fun even(x: FloatArray) {
        val frame = RATE / 50
        val loud = frames(x)
        val voice = voiceIn(loud) ?: return
        // Pauses are left as they are, or their noise would come up.
        var g = 1f
        val gains = FloatArray(loud.size + 1)
        for (k in loud.indices) {
            val aim = if (loud[k] < voice * 0.12f) 1f else sqrt(voice / loud[k]).coerceIn(0.4f, 2f)
            g += (aim - g) * if (aim < g) 0.5f else 0.12f
            gains[k] = g
        }
        gains[loud.size] = g
        for (i in x.indices) { val k = (i / frame).coerceAtMost(loud.size - 1); x[i] *= gains[k] + (gains[k + 1] - gains[k]) * ((i - k * frame) / frame.toFloat()).coerceAtMost(1f) }
    }

    /** Brings speech to the same loudness for everyone, from a whisper far from the phone to a shout into it. Silence stays silence. */
    internal fun level(x: FloatArray) {
        val voice = voiceIn(frames(x)) ?: return
        val most = x.maxOf { abs(it) }
        val g = (LOUDNESS / voice).coerceIn(0.1f, 40f)
        for (i in x.indices) { val y = x[i] * g; x[i] = if (most * g <= 0.95f) y else soft(y) }
    }

    /** A noise that somebody made, from where it begins to where it ends, about as loud as the noises of the app. Null when there is nothing. */
    fun noise(x: ShortArray): ShortArray? {
        val frame = RATE / 50
        val loud = FloatArray(x.size / frame) { k -> var most = 0; for (i in k * frame until (k + 1) * frame) most = maxOf(most, abs(x[i].toInt())); most / 32768f }
        val most = loud.maxOrNull() ?: return null
        if (most < 0.01f) return null
        val first = loud.indexOfFirst { it > most * 0.12f }
        val last = loud.indexOfLast { it > most * 0.06f }
        val part = FloatArray((last + 1 - first) * frame) { x[first * frame + it] / 32768f * 0.7f / most }
        edges(part)
        return ShortArray(part.size) { short(part[it]) }
    }

    private fun edges(x: FloatArray) { val n = minOf(RATE / 100, x.size / 2); for (i in 0 until n) { val g = i / n.toFloat(); x[i] *= g; x[x.size - 1 - i] *= g } }

    /** Bends what is too loud instead of cutting it off. */
    private fun soft(v: Float): Float { val a = abs(v); return if (a < 0.7f) v else (if (v < 0) -1 else 1) * (0.7f + 0.3f * (1 - 1 / (1 + (a - 0.7f) / 0.3f))) }
    private fun short(v: Float): Short = (soft(v) * 32767).roundToInt().coerceIn(-32768, 32767).toShort()

    /** How much of the original sound is heard at each millisecond, from 0 to 1, with short fades. */
    internal fun originalGain(clip: Clip, hasBed: Boolean): FloatArray {
        val size = clip.length.toInt() + 2
        // Taking voices out dulls the music too. So the sound without voices is only heard while somebody speaks, if that is known.
        val g = FloatArray(size) { if (hasBed && clip.heard == null) 0f else 1f }
        fun fill(from: Long, to: Long, v: Float) { for (i in from.toInt().coerceIn(0, size) until to.toInt().coerceIn(0, size)) g[i] = v }
        val low = if (clip.original == Original.KEEP) 0.25f else 0f
        if (!hasBed) for (l in clip.parts) fill(l.from - 60, l.to + 120, low)
        else for (s in clip.heard.orEmpty() + clip.parts.map { Span(it.from, it.to) }) fill(s.from - ROUND, s.to + ROUND, 0f)
        for (l in clip.lines) if (!l.dubbed && !l.cover) fill(l.from - 60, l.to + 120, 1f)
        val step = 1f / if (hasBed) 200 else 40
        for (i in 1 until size) g[i] = g[i].coerceIn(g[i - 1] - step, g[i - 1] + step)
        for (i in size - 2 downTo 0) g[i] = maxOf(g[i], g[i + 1] - step)
        return g
    }

    /** How loud all of that is at each millisecond, from 0 to 1, as the lines say. Null when nothing is made quieter. */
    internal fun behind(clip: Clip): FloatArray? {
        if (clip.lines.all { it.behind >= 100 }) return null
        val size = clip.length.toInt() + 2
        val g = FloatArray(size) { 1f }
        for (l in clip.lines) if (l.behind < 100) {
            // What is left of a voice begins before the line and ends after it. The lines next to it keep their sound.
            val around = if (l.dubbed) ROUND else 0
            val from = maxOf(l.from - around, clip.lines.filter { it.to <= l.from }.maxOfOrNull { it.to } ?: 0)
            val to = minOf(l.to + around, clip.lines.filter { it.from >= l.to }.minOfOrNull { it.from } ?: clip.length)
            for (i in from.toInt().coerceIn(0, size) until to.toInt().coerceIn(0, size)) g[i] = minOf(g[i], l.behind / 100f)
        }
        // It is already quiet where such a part begins, and louder only after its end.
        for (i in 1 until size) g[i] = minOf(g[i], g[i - 1] + 0.01f)
        for (i in size - 2 downTo 0) g[i] = minOf(g[i], g[i + 1] + 0.01f)
        return g
    }

    /** Writes [first] up to [at], in ms, and from there on [then] to [to], both of two channels. Outside of [part] it stays silent. */
    fun splice(first: File, then: File, at: Long, to: File, part: LongRange) {
        val a = ShortArray(BLOCK * 2)
        val b = ShortArray(BLOCK * 2)
        val fade = samples(100)
        Wav.Reader(first).use { x -> Wav.Reader(then).use { y -> Wav.Writer(to, 2, y.frames).use { out ->
            val all = blocks(part, y.frames)
            x.skip(all.first); y.skip(all.first)
            for (from in all) {
                val n = minOf(BLOCK, y.frames - from)
                x.read(a, n); y.read(b, n)
                for (i in 0 until n) {
                    val k = ((from + i - samples(at) + fade) / fade.toFloat()).coerceIn(0f, 1f)
                    for (c in 2 * i..2 * i + 1) a[c] = (a[c] * (1 - k) + b[c] * k).roundToInt().toShort()
                }
                out.write(a, n, from)
            }
        } } }
    }

    /** Writes what is heard behind the dub to [to]: the files [original] and [bed], the same without voices, each of two channels. */
    fun ground(clip: Clip, original: File?, bed: File?, to: File) {
        val size = samples(clip.length)
        val g = originalGain(clip, bed != null)
        val a = ShortArray(BLOCK * 2)
        val b = ShortArray(BLOCK * 2)
        val first = original?.let { Wav.Reader(it) }
        first.use {
            val second = bed?.let { Wav.Reader(it) }
            second.use {
                Wav.Writer(to, 2, size).use { out ->
                    for (at in 0 until size step BLOCK) {
                        val n = minOf(BLOCK, size - at)
                        first?.read(a, n)
                        second?.read(b, n)
                        for (i in 0 until n) {
                            val ms = (at + i) * (1000.0 / RATE)
                            val m = ms.toInt()
                            val k = g[m] + (g[m + 1] - g[m]) * (ms - m).toFloat()
                            for (c in 2 * i..2 * i + 1) a[c] = (a[c] * k + b[c] * (1 - k)).roundToInt().toShort()
                        }
                        out.write(a, n)
                        // Without a file there is silence, and not what was mixed last.
                        if (first == null) a.fill(0)
                    }
                }
            }
        }
    }

    /** Writes everything together to [to]: the [ground], and the file of each player in [voices], with the ground as loud as [behind] says. Outside of [part], in ms, it stays silent. */
    fun mix(ground: File, voices: List<File>, to: File, part: LongRange? = null, behind: FloatArray? = null) {
        val open = ArrayList<Wav.Reader>()
        try {
            val under = Wav.Reader(ground).also(open::add)
            val people = voices.map { v -> Wav.Reader(v).also(open::add) }
            if (under.channels != 2 || people.any { it.channels != 1 }) throw IOException("A sound with the wrong channels")
            val x = ShortArray(BLOCK * 2)
            val voice = ShortArray(BLOCK)
            val sum = FloatArray(BLOCK)
            // The background steps back while someone speaks.
            var duck = 1f
            var loud = 0f
            Wav.Writer(to, 2, under.frames).use { out ->
                val all = blocks(part, under.frames)
                open.forEach { it.skip(all.first) }
                for (at in all) {
                    val n = minOf(BLOCK, under.frames - at)
                    under.read(x, n)
                    sum.fill(0f)
                    for (p in people) { p.read(voice, n); for (i in 0 until n) sum[i] += voice[i] / 32768f }
                    for (i in 0 until n) {
                        loud = maxOf(abs(sum[i]), loud * 0.99985f)
                        val aim = if (loud > 0.03f) 0.62f else 1f
                        duck += (aim - duck) * if (aim < duck) 0.002f else 0.0002f
                        val k = duck * (behind?.let { it[((at + i) * 1000L / RATE).toInt().coerceAtMost(it.size - 1)] } ?: 1f)
                        for (c in 2 * i..2 * i + 1) x[c] = short(x[c] / 32768f * k + sum[i])
                    }
                    out.write(x, n, at)
                }
            }
        } finally { open.forEach { it.close() } }
    }

    /**
     * How well a take sits on its lines, from 0 to 100: how much of the time of the lines someone speaks, and how much
     * of the speech falls into them.
     */
    fun timing(own: List<Line>, take: ShortArray, length: Long): Int {
        if (own.isEmpty()) return 0
        val step = 20L
        val loud = FloatArray((length / step).toInt()) { k ->
            val from = samples(k * step)
            var s = 0f
            for (i in from until from + samples(step)) { val v = take.getOrElse(i) { 0 } / 32768f; s += v * v }
            sqrt(s / samples(step))
        }
        val most = loud.sorted().let { it.getOrElse(it.size * 97 / 100) { 0f } }
        if (most < 0.004f) return 0
        val speaks = loud.map { it > maxOf(most * 0.12f, 0.003f) }
        fun inside(t: Long) = own.any { t in it.from - 120..it.to + 180 }
        val spoken = speaks.indices.filter { speaks[it] }
        val hit = spoken.count { inside(it * step) }.toFloat() / spoken.size.coerceAtLeast(1)
        // Nobody speaks without a breath, so three fifths of a line count as all of it.
        val filled = own.map { l -> val r = (l.from / step).toInt()..(l.to / step).toInt().coerceAtMost(speaks.lastIndex); (r.count { speaks[it] } / (r.count().coerceAtLeast(1) * 0.6f)).coerceAtMost(1f) }.average().toFloat()
        return (100 * hit * filled).roundToInt().coerceIn(0, 100)
    }

    /** The loudest of each [FINE] ms, for a closer look. */
    fun fine(x: ShortArray): FloatArray = peaks(x, (x.size / samples(FINE)).coerceAtLeast(1))
    /** The same of a file of any length. */
    fun fine(file: File): FloatArray = Wav.Reader(file).use { r ->
        val part = ShortArray(samples(FINE) * r.channels)
        FloatArray(r.frames / samples(FINE)) { r.read(part, samples(FINE)); var most = 0; for (v in part) most = maxOf(most, abs(v.toInt())); most / 32768f }
    }

    /** The loudest of each of [n] pieces, for drawing. */
    fun peaks(x: ShortArray, n: Int, channels: Int = 1): FloatArray = FloatArray(n) { k ->
        val from = (x.size.toLong() * k / n).toInt()
        val to = (x.size.toLong() * (k + 1) / n).toInt()
        var most = 0
        for (i in from until to step (7 * channels)) most = maxOf(most, abs(x[i].toInt()))
        most / 32768f
    }
}
