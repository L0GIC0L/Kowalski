package com.l0gic0l.kowalski.game

import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Line
import com.l0gic0l.kowalski.sound.Effect
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Where a show stands. */
enum class Phase { LOBBY, WRITE, RECORD, MIX, SCREEN, VOTE, RESULTS }

/** What somebody does in the booth just now, for the others to see. */
enum class Busy { NOTHING, LISTENING, RECORDING }

/** Who dubs what. */
enum class Casting(val label: String, val about: String) {
    ROLES("By role", "Everyone plays characters"),
    RELAY("Relay", "The clip is passed on from one to the next"),
    CHAOS("Chaos", "Every line goes to somebody by chance"),
}

enum class ScriptMode(val label: String, val about: String) {
    CAPTIONS("Read along", "Everyone reads the original words"),
    REWRITE("Rewrite", "Everyone writes new words for their own lines first"),
    IMPROVISE("Improvise", "No words at all, only when to speak"),
}

enum class EffectMode(val label: String, val about: String) {
    OWN("Your choice", "Everyone picks the effects of their voice"),
    SURPRISE("Surprise", "Some lines get an effect that nobody knows of before the screening"),
    OFF("Off", "Voices stay as they are"),
}

@Serializable
data class Rules(val casting: Casting = Casting.ROLES, val script: ScriptMode = ScriptMode.CAPTIONS, val effects: EffectMode = EffectMode.OWN, /** Minutes for writing and for recording; 0 for as long as it takes. */ val minutes: Int = 0,
    /** One records after the other, and hears those before. */ val turns: Boolean = false)

@Serializable
data class Player(
    val id: String, val name: String, val face: String, /** Its place in the room, which gives it a color. */ val seat: Int, val here: Boolean = true,
    /** How much of the clip is on their phone, from 0 to 1. */ val part: Float = 0f, val trouble: String? = null,
    /** Done with what this phase asks of them. */ val done: Boolean = false,
    /** What they do in the booth, and how many of their lines they have. */ val busy: Busy = Busy.NOTHING, val got: Int = 0,
    /** Has the finished dub and can watch it. */ val seated: Boolean = false,
    /** Their connection broke a moment ago, and they are expected back. */ val lost: Boolean = false,
    val points: Int = 0, val gained: Int = 0, val timing: Int = 0,
) { val ready: Boolean get() = part >= 1f }

/** A round that was played: what it was, who [gained] how much, and who got which of the [honors], all by player. */
@Serializable
data class Act(val title: String, val gained: Map<String, Int> = emptyMap(), val honors: Map<String, String> = emptyMap())

/** Playing the dub on all phones at once: at the host's time [at], in ms, it is at [from]. */
@Serializable
data class Cue(val at: Long, val from: Long, val on: Boolean)

/** Everything about a show that all phones have to agree on. The host has the only true one and sends it whole after each change. */
@Serializable
data class Show(
    val name: String,
    val host: String,
    val players: List<Player> = emptyList(),
    val clip: Clip? = null,
    /** Whether the host has the clip's sound without voices. */
    val bed: Boolean = false,
    val rules: Rules = Rules(),
    val phase: Phase = Phase.LOBBY,
    /** The roles that somebody has asked for. */
    val claims: Map<Int, String> = emptyMap(),
    /** Who dubs which line. */
    val cast: Map<Int, String> = emptyMap(),
    /** New words for lines. */
    val words: Map<Int, String> = emptyMap(),
    val surprise: Map<Int, Effect> = emptyMap(),
    val votes: Map<String, String> = emptyMap(),
    val cheers: Map<String, Int> = emptyMap(),
    /** Counts the clips played, and names the files of each. */
    val round: Int = 0,
    val cue: Cue? = null,
    /** The host's time by which the phase should be over. */
    val until: Long? = null,
    val locked: Boolean = false,
    /** Clips that guests would like to play, by guest. */
    val wishes: Map<String, Clip> = emptyMap(),
    /** What went wrong on the host's side. */
    val trouble: String? = null,
    /** What everybody pretends is going on in the clip. */
    val scene: String? = null,
    /** The rounds that were played so far, for the end of the evening. */
    val bill: List<Act> = emptyList(),
    /** The evening is over and everybody sees who won it. Phones with an older version stay at the results of the last round. */
    val curtain: Boolean = false,
    /** Names the evening from its first round on, so that its dubs are kept together. */
    val evening: String? = null,
    /** Lines with a take that did not make it into the dub and that its player gives away to laugh about. */
    val outs: Set<Int> = emptySet(),
    /** The reel of those is ready on the host's phone. */
    val reel: Boolean = false,
    /** While the reel is shown after the dub. Phones with an older version know nothing of it and stay at the results. */
    val outtakes: Cue? = null,
) {
    fun player(id: String?): Player? = players.firstOrNull { it.id == id }
    val present: List<Player> get() = players.filter { it.here }
    fun linesOf(id: String): List<Line> = clip?.parts.orEmpty().filter { cast[it.id] == id }
    fun textOf(line: Line): String = words[line.id] ?: line.text
    /** The same as it is read, with sounds in brackets. */
    fun said(line: Line): String = line.read(textOf(line))
    /** Players who have something to do in this round. */
    val working: List<Player> get() = present.filter { p -> cast.values.any { it == p.id } }
    val waiting: List<Player> get() = working.filter { !it.done }
    /** Whose turn it is to record, in the order of the story. Null while all record at once. */
    val turn: Player? get() = if (!rules.turns || phase != Phase.RECORD) null else waiting.minByOrNull { p -> linesOf(p.id).minOf { it.from } }

    companion object {
        const val MOST_PLAYERS = 8
        /** Each is sent to everybody with every change, so there are only a few. */
        const val MOST_WISHES = 4
        const val LONGEST_SCENE = 200
        /** Beyond this the oldest rounds are no longer on the bill. Their points stay. */
        const val MOST_ACTS = 40
        /** As many takes one player can give to the outtakes in a round. */
        const val MOST_OUTS = 3
    }
}

/** What a player wants. Only the host's own phone may send those of [Lead]. */
@Serializable
sealed interface Ask {
    @Serializable @SerialName("claim") data class Claim(val role: Int, val on: Boolean) : Ask
    /** A guest would like to play [clip] next; null takes that back. */
    @Serializable @SerialName("wish") data class Wish(val clip: Clip?) : Ask
    @Serializable @SerialName("part") data class Part(val footage: String, val part: Float, val trouble: String? = null) : Ask
    @Serializable @SerialName("write") data class Write(val line: Int, val text: String) : Ask
    @Serializable @SerialName("done") data class Done(val on: Boolean, val timing: Int = 0, /** How loud the clip is behind the lines of the player, in percent, where they changed it. */ val behind: Map<Int, Int> = emptyMap(), /** Lines with a take for the outtakes, which was handed in before. */ val outs: kotlin.collections.Set<Int> = emptySet()) : Ask
    /** What the player does in the booth, and how many lines they have. */
    @Serializable @SerialName("state") data class State(val busy: Busy, val got: Int) : Ask
    /** The dub of [round] is on this phone and can begin. */
    @Serializable @SerialName("seated") data class Seated(val round: Int) : Ask
    @Serializable @SerialName("vote") data class Vote(val player: String) : Ask
    @Serializable @SerialName("cheer") data class Cheer(val emoji: String, /** Whose line was playing. */ val player: String? = null) : Ask

    sealed interface Lead : Ask
    @Serializable @SerialName("pick") data class Pick(val clip: Clip?, val bed: Boolean) : Lead
    @Serializable @SerialName("rules") data class Set(val rules: Rules) : Lead
    /** What everybody pretends is going on in the clip; null for what it shows. */
    @Serializable @SerialName("scene") data class Scene(val text: String?) : Lead
    @Serializable @SerialName("start") data class Start(val seed: Long, val now: Long, /** Whoever has no clip yet only watches. */ val without: Boolean = false) : Lead
    /** The same clip once more, with new roles. */
    @Serializable @SerialName("again") data class Again(val seed: Long, val now: Long) : Lead
    /** Goes on without waiting for whoever is not done; when they take turns, only without the one whose turn it is. */
    @Serializable @SerialName("next") data class Next(val now: Long) : Lead
    @Serializable @SerialName("mixed") data class Mixed(val trouble: String? = null) : Lead
    /** The outtakes of [round] are one video now, or could not become one. */
    @Serializable @SerialName("reel") data class Reel(val round: Int, val made: Boolean) : Lead
    /** Shows the outtakes on all phones, or goes back to the results. */
    @Serializable @SerialName("outtakes") data class Outtakes(val cue: Cue?) : Lead
    @Serializable @SerialName("play") data class Play(val cue: Cue?) : Lead
    @Serializable @SerialName("kick") data class Kick(val player: String) : Lead
    @Serializable @SerialName("lock") data class Lock(val on: Boolean) : Lead
    /** Ends the evening with the winners of all rounds, or takes that back. */
    @Serializable @SerialName("curtain") data class Curtain(val on: Boolean) : Lead
    /** A new evening with the same people: everybody begins at nothing. */
    @Serializable @SerialName("fresh") data object Fresh : Lead
    @Serializable @SerialName("lobby") data object Lobby : Lead
}
