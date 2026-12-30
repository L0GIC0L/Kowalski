package com.l0gic0l.kowalski.data

import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val AppJson = Json { ignoreUnknownKeys = true; encodeDefaults = false; coerceInputValues = true }

/** What becomes of the voices that a clip came with. */
enum class Original(val label: String, val about: String) {
    REMOVE("Cut voices", "Takes the voices out and leaves music and noises. Needs the auto kit."),
    MUTE("Mute lines", "Everything is silent while someone dubs."),
    KEEP("Keep low", "The original stays, quietly, under the dub."),
}

/** Something that is said between two times of the clip, in ms. */
@Serializable
data class Line(val id: Int, val from: Long, val to: Long, val text: String = "", /** A place in [Clip.roles], or [ORIGINAL]. */ val role: Int = 0,
    /** Not said but made: a scream, a laugh. Then [text] says which sound it is. */ val sound: Boolean = false,
    /** How much of what the clip still sounds like here is heard behind the dub, in percent. Taking the voices out leaves something of them. */ val behind: Int = 100,
) {
    val dubbed: Boolean get() = role != ORIGINAL

    /** A part that is only made quieter: nobody dubs it, and it does not bring the voices of the clip back. */
    val cover: Boolean get() = !dubbed && text.isBlank() && behind < 100

    /** [text] as it is read: a sound stands in brackets, like in subtitles. */
    fun read(text: String = this.text): String = if (sound) "(${text.trim().ifEmpty { "a sound" }})" else text

    /** Whether both are said at the same time, at least for a moment. */
    fun meets(other: Line): Boolean = from < other.to && other.from < to

    /** The role of a line that nobody dubs, which keeps its own voice. */
    companion object { const val ORIGINAL = -1 }
}

/** A time in a clip, in ms. */
@Serializable
data class Span(val from: Long, val to: Long)

/** A piece of a video with its script: all that another phone needs to make the same clip for itself. */
@Serializable
data class Clip(
    val id: String,
    val title: String,
    val by: String = "",
    /** The page of the video. Null for one that came from the phone. */
    val link: String? = null,
    val picture: String? = null,
    /** Where the clip lies in the video, in ms. */
    val start: Long = 0,
    val end: Long,
    val roles: List<String> = listOf("Voice 1", "Voice 2"),
    val lines: List<Line> = emptyList(),
    val original: Original = Original.REMOVE,
    val made: Long = 0,
    /** Room before and after the piece that was chosen, for sounds and words of the players. In ms, and within the clip. */
    val lead: Long = 0,
    val tail: Long = 0,
    /** When anybody speaks in the original, whether it is in a line or not. Null if nobody has listened yet. */
    val heard: List<Span>? = null,
) {
    val length: Long get() = end - start

    /** The same for every clip that has the same pictures, whatever its script. */
    val footage: String get() = idOf(if (link != null) "$link|$start|$end" else id)

    /** The lines that someone has to dub. */
    val parts: List<Line> get() = lines.filter { it.dubbed }

    /** With the clip as loud behind some lines as [behind] says, by line. */
    fun hushed(behind: Map<Int, Int>): Clip = if (behind.isEmpty()) this else copy(lines = lines.map { l -> behind[l.id]?.let { l.copy(behind = it.coerceIn(0, 100)) } ?: l })

    fun roleName(role: Int): String = if (role == Line.ORIGINAL) "Original voice" else roles.getOrNull(role) ?: "Voice ${role + 1}"

    /** In order, inside the clip and without a line that has no length. */
    fun tidy(): Clip = copy(
        roles = roles.take(MOST_ROLES).ifEmpty { listOf("Voice 1") },
        lines = lines.map { it.copy(from = it.from.coerceIn(0, length), to = it.to.coerceIn(0, length), role = it.role.coerceIn(Line.ORIGINAL, roles.size.coerceIn(1, MOST_ROLES) - 1), behind = it.behind.coerceIn(0, 100)) }
            .filter { it.to - it.from >= SHORTEST }.sortedBy { it.from }.take(MOST_LINES),
    )

    companion object {
        /** Five minutes. The recording of one player is in memory, and everything else is mixed from files. */
        const val LONGEST = 300_000L
        const val SHORTEST = 200L
        /** The most that is added on either side of what was chosen. */
        const val ROOM = 2_000L
        const val MOST_ROLES = 8
        const val MOST_LINES = 400
    }
}

fun idOf(key: String): String = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(10).joinToString("") { "%02x".format(it) }

/** Words with the time in ms at which each begins, and the places among them where someone else begins to speak. */
data class Said(val words: List<String>, val at: List<Long>, val turns: Set<Int> = emptySet()) {
    /** What is said in a piece of the video, by the times of the piece. */
    fun within(start: Long, end: Long): Said {
        val kept = words.indices.filter { at[it] in start until end }
        return Said(kept.map { words[it] }, kept.map { at[it] - start }, kept.indices.filter { kept[it] in turns }.toSet())
    }
}

/** Someone who was heard speaking from one time to another, in ms. */
data class Turn(val from: Long, val to: Long, val who: Int)

/** The times of all [turns] together, whoever speaks. Short pauses count as speech. */
fun spans(turns: List<Turn>): List<Span> {
    val out = ArrayList<Span>()
    for (t in turns.sortedBy { it.from }) {
        val last = out.lastOrNull()
        if (last != null && t.from - last.to < 800) out[out.lastIndex] = Span(last.from, maxOf(last.to, t.to)) else out += Span(t.from, t.to)
    }
    return out
}
