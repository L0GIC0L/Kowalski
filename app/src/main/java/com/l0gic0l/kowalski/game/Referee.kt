package com.l0gic0l.kowalski.game

import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Line
import com.l0gic0l.kowalski.sound.Effect
import kotlin.random.Random

/** The rules of the game, as changes from one state of a show to the next. */
object Referee {
    /** How long the votes are open, in ms. */
    const val VOTING = 30_000L
    const val VOTE_POINTS = 100
    const val CHEER_POINTS = 5
    /** Cheers beyond this many bring no more points. */
    const val MOST_CHEERS = 20
    private const val LONGEST_LINE = 200

    fun join(s: Show, id: String, name: String, face: String): Show {
        val known = s.player(id)
        val tidy = name.trim().take(20).ifEmpty { "Player" }
        if (known != null) return s.copy(players = s.players.map { if (it.id == id) it.copy(name = tidy, face = face.take(16), here = true, lost = false) else it })
        if (!room(s, id)) return s
        val seat = (0 until Show.MOST_PLAYERS).first { n -> s.players.none { it.seat == n } }
        return s.copy(players = s.players + Player(id, tidy, face.take(16), seat, /* Whoever left between two rounds gets back what they had. */ points = s.bill.sumOf { it.gained[id] ?: 0 }))
    }

    fun room(s: Show, id: String): Boolean = s.player(id) != null || !s.locked && s.players.size < Show.MOST_PLAYERS

    /** The connection of [id] broke. Their place is kept, and they are waited for. */
    fun lose(s: Show, id: String): Show = s.copy(players = s.players.map { if (it.id == id) it.copy(lost = true, busy = Busy.NOTHING) else it })

    /** The show without [id], who does not come back. */
    fun leave(s: Show, id: String, now: Long): Show {
        // Between two rounds nobody misses them. During one their lines stay theirs, in case they come back.
        val left = if (s.phase == Phase.LOBBY || s.phase == Phase.RESULTS) s.copy(players = s.players.filter { it.id != id }, claims = s.claims.filterValues { it != id }, wishes = s.wishes - id) else s.copy(players = s.players.map { if (it.id == id) it.copy(here = false, lost = false) else it })
        return timed(s, onward(left, now), now)
    }

    /** The show after [from] asked for [ask]; the same one if they may not, or if it makes no sense now. */
    fun after(s: Show, from: String, ask: Ask, now: Long): Show = timed(s, change(s, from, ask, now), now)

    /** The time of the next one begins when their turn does. */
    private fun timed(before: Show, s: Show, now: Long) = if (s.turn == null || before.phase != s.phase || before.turn?.id == s.turn?.id) s else s.copy(until = deadline(s, now))

    private fun change(s: Show, from: String, ask: Ask, now: Long): Show {
        val me = s.player(from) ?: return s
        fun mine(f: Player.() -> Player) = s.copy(players = s.players.map { if (it.id == from) it.f() else it })
        if (ask is Ask.Lead && from != s.host) return s
        return when (ask) {
            is Ask.Claim -> if (s.phase != Phase.LOBBY || ask.role !in s.clip?.roles.orEmpty().indices) s
                else if (ask.on) (if (s.claims[ask.role] == null) s.copy(claims = s.claims + (ask.role to from)) else s) else if (s.claims[ask.role] == from) s.copy(claims = s.claims - ask.role) else s
            is Ask.Wish -> {
                val clip = ask.clip?.takeIf { it.link != null && it.length in Clip.SHORTEST..Clip.LONGEST }?.tidy()
                if (s.phase != Phase.LOBBY || from == s.host) s else if (ask.clip == null) s.copy(wishes = s.wishes - from) else if (clip == null || clip.parts.isEmpty()) s
                else s.copy(wishes = (s.wishes - from).entries.toList().takeLast(Show.MOST_WISHES - 1).associate { it.toPair() } + (from to clip.copy(title = clip.title.take(100), by = clip.by.take(60), heard = null, lines = clip.lines.map { it.copy(text = it.text.take(LONGEST_LINE)) })))
            }
            is Ask.Part -> if (ask.footage != s.clip?.footage) s else mine { copy(part = ask.part.coerceIn(0f, 1f), trouble = ask.trouble?.take(200)) }
            is Ask.Write -> if (s.phase != Phase.WRITE || s.cast[ask.line] != from) s else s.copy(words = s.words + (ask.line to ask.text.replace('\n', ' ').take(LONGEST_LINE)))
            is Ask.Done -> if (s.phase != Phase.WRITE && s.phase != Phase.RECORD || s.working.none { it.id == from } || s.rules.turns && s.phase == Phase.RECORD && s.turn?.id != from) s else onward(mine { copy(done = ask.on, timing = if (s.phase == Phase.RECORD) ask.timing.coerceIn(0, 100) else timing) }.copy(clip = s.clip?.hushed(ask.behind.filterKeys { s.cast[it] == from }), outs = if (s.phase == Phase.RECORD) s.outs.filter { s.cast[it] != from }.toSet() + ask.outs.filter { s.cast[it] == from }.take(Show.MOST_OUTS) else s.outs), now)
            is Ask.State -> if (s.phase != Phase.RECORD) s else mine { copy(busy = ask.busy, got = ask.got.coerceIn(0, s.linesOf(from).size)) }
            is Ask.Seated -> if (s.phase < Phase.SCREEN || ask.round != s.round) s else mine { copy(seated = true) }
            is Ask.Vote -> if (s.phase != Phase.VOTE || ask.player == from || s.player(ask.player) == null) s else onward(s.copy(votes = s.votes + (from to ask.player)), now)
            is Ask.Cheer -> if (s.phase != Phase.SCREEN || ask.player == null || ask.player == me.id || s.player(ask.player) == null) s else s.copy(cheers = s.cheers + (ask.player to (s.cheers[ask.player] ?: 0) + 1))
            is Ask.Pick -> if (s.phase != Phase.LOBBY) s else s.copy(clip = ask.clip?.tidy(), scene = s.scene.takeIf { ask.clip?.id == s.clip?.id }, bed = ask.bed, wishes = s.wishes.filterValues { it.footage != ask.clip?.footage }, claims = if (ask.clip?.id == s.clip?.id) s.claims.filterKeys { it in ask.clip?.roles.orEmpty().indices } else emptyMap(), players = if (ask.clip?.footage == s.clip?.footage) s.players else s.players.map { it.copy(part = 0f, trouble = null) })
            is Ask.Set -> if (s.phase != Phase.LOBBY) s else s.copy(rules = ask.rules.copy(minutes = ask.rules.minutes.coerceIn(0, 15)))
            is Ask.Scene -> if (s.phase != Phase.LOBBY || s.clip == null) s else s.copy(scene = ask.text?.replace('\n', ' ')?.trim()?.take(Show.LONGEST_SCENE)?.ifEmpty { null })
            is Ask.Start -> start(s, ask.seed, now, ask.without)
            is Ask.Again -> if (s.phase != Phase.RESULTS) s else start(change(s, from, Ask.Lobby, now), ask.seed, now, true)
            is Ask.Next -> when (s.phase) {
                Phase.LOBBY, Phase.RESULTS -> s
                Phase.WRITE -> record(s, now)
                Phase.RECORD -> if (s.turn != null) onward(s.copy(players = s.players.map { if (it.id == s.turn?.id) it.copy(done = true) else it }), now) else if (s.working.none { it.done }) s else s.copy(phase = Phase.MIX, until = null)
                Phase.MIX -> s
                Phase.SCREEN -> vote(s, now)
                Phase.VOTE -> results(s)
            }
            is Ask.Mixed -> if (s.phase != Phase.MIX) s else if (ask.trouble != null) s.copy(trouble = ask.trouble) else s.copy(phase = Phase.SCREEN, trouble = null, cue = null)
            is Ask.Reel -> if (s.phase < Phase.SCREEN || ask.round != s.round || s.outs.isEmpty()) s else if (ask.made) s.copy(reel = true) else s.copy(outs = emptySet())
            is Ask.Outtakes -> if (s.phase != Phase.RESULTS || !s.reel) s else s.copy(outtakes = ask.cue)
            is Ask.Play -> if (s.phase != Phase.SCREEN && s.phase != Phase.VOTE && s.phase != Phase.RESULTS) s else s.copy(cue = ask.cue)
            is Ask.Kick -> if (ask.player == s.host) s else onward(s.copy(players = s.players.filter { it.id != ask.player }, claims = s.claims.filterValues { it != ask.player }, wishes = s.wishes - ask.player), now)
            is Ask.Lock -> s.copy(locked = ask.on)
            is Ask.Curtain -> if (s.phase != Phase.RESULTS || ask.on && !canEnd(s)) s else s.copy(curtain = ask.on, outtakes = null)
            Ask.Fresh -> if (s.phase != Phase.RESULTS) s else lobby(s).let { l -> l.copy(bill = emptyList(), evening = null, players = l.players.map { it.copy(points = 0) }) }
            Ask.Lobby -> lobby(s)
        }
    }

    /** One round has its own results, and alone nobody wins. */
    fun canEnd(s: Show): Boolean = s.phase == Phase.RESULTS && s.bill.size >= 2 && s.players.size >= 2

    fun canStart(s: Show): Boolean = s.phase == Phase.LOBBY && s.clip != null && s.clip.parts.isNotEmpty() && s.present.isNotEmpty() && s.present.all { it.ready }

    /** Whether it could begin for those who have the clip, while others only watch. */
    fun canStartWithout(s: Show): Boolean = canStart(s.copy(players = s.players.filter { it.ready })) && s.player(s.host)?.ready == true

    private fun start(s: Show, seed: Long, now: Long, without: Boolean): Show {
        if (!canStart(s) && !(without && canStartWithout(s))) return s
        val random = Random(seed)
        val clip = s.clip!!
        val cast = cast(clip, s.present.filter { it.ready }.map { it.id }, s.claims, s.rules.casting, random)
        val surprise = if (s.rules.effects == EffectMode.SURPRISE) clip.parts.filter { random.nextInt(100) < 45 }.associate { it.id to Effect.real.random(random) } else emptyMap()
        val ready = s.copy(cast = cast, surprise = surprise, words = emptyMap(), votes = emptyMap(), cheers = emptyMap(), cue = null, outs = emptySet(), reel = false, outtakes = null, trouble = null, round = s.round + 1, evening = s.evening ?: "${java.lang.Long.toHexString(now)}-${java.lang.Long.toHexString(seed)}", players = s.players.map { it.copy(done = false, gained = 0, timing = 0, seated = false) })
        return if (s.rules.script == ScriptMode.REWRITE) ready.copy(phase = Phase.WRITE, until = deadline(s, now)) else record(ready, now)
    }

    private fun deadline(s: Show, now: Long) = if (s.rules.minutes > 0) now + s.rules.minutes * 60_000L else null

    private fun record(s: Show, now: Long) = s.copy(phase = Phase.RECORD, until = deadline(s, now), players = s.players.map { it.copy(done = false, busy = Busy.NOTHING, got = 0) })

    private fun lobby(s: Show) = s.copy(phase = Phase.LOBBY, curtain = false, cast = emptyMap(), words = emptyMap(), surprise = emptyMap(), votes = emptyMap(), cheers = emptyMap(), claims = emptyMap(), wishes = s.wishes.filterKeys { s.player(it)?.here == true }, cue = null, outs = emptySet(), reel = false, outtakes = null, until = null, trouble = null, players = s.players.filter { it.here }.map { it.copy(done = false, gained = 0, timing = 0, seated = false) })

    /** The next phase, once nobody has to be waited for. */
    private fun onward(s: Show, now: Long): Show = when (s.phase) {
        Phase.WRITE -> if (s.waiting.isNotEmpty()) s else if (s.working.isNotEmpty()) record(s, now) else lobby(s)
        // Who has handed in and left is heard all the same. When everybody left without a word there is nothing to go on with.
        Phase.RECORD -> if (s.waiting.isNotEmpty()) s else if (s.players.any { it.done && it.id in s.cast.values }) s.copy(phase = Phase.MIX, until = null) else lobby(s)
        Phase.VOTE -> if (s.present.all { it.id in s.votes }) results(s) else s
        else -> s
    }

    /** With fewer than three there is nobody to choose between. */
    private fun vote(s: Show, now: Long) = if (s.present.size >= 3 && s.cast.values.toSet().size >= 2) s.copy(phase = Phase.VOTE, until = now + VOTING) else results(s)

    private fun results(s: Show): Show = s.copy(phase = Phase.RESULTS, until = null, players = s.players.map { p ->
        val gained = if (p.id in s.cast.values) s.votes.values.count { it == p.id } * VOTE_POINTS + (s.cheers[p.id] ?: 0).coerceAtMost(MOST_CHEERS) * CHEER_POINTS + p.timing else 0
        p.copy(gained = gained, points = p.points + gained)
    }).let { r -> r.copy(bill = (r.bill + Act(r.clip?.title.orEmpty(), r.players.filter { it.gained > 0 }.associate { it.id to it.gained }, awards(r).toMap())).takeLast(Show.MOST_ACTS)) }

    /** Gives every line to somebody, so that all have about as much to say and nobody is left out while there are lines. */
    fun cast(clip: Clip, players: List<String>, claims: Map<Int, String>, how: Casting, random: Random): Map<Int, String> {
        val lines = clip.parts
        if (players.isEmpty() || lines.isEmpty()) return emptyMap()
        val order = players.shuffled(random)
        val cast = HashMap<Int, String>()
        // Nobody can say two things at once, so whoever speaks then already is passed over while others are free.
        fun free(l: Line, p: String) = lines.none { cast[it.id] == p && it.id != l.id && it.meets(l) }
        fun hand(l: Line, first: Int) { cast[l.id] = order.indices.map { order[(first + it) % order.size] }.let { all -> all.firstOrNull { free(l, it) } ?: all.first() } }
        when (how) {
            Casting.RELAY -> lines.forEachIndexed { i, l -> hand(l, (i.toLong() * minOf(order.size, lines.size) / lines.size).toInt()) }
            Casting.CHAOS -> lines.shuffled(random).forEachIndexed { i, l -> hand(l, i % order.size) }
            Casting.ROLES -> {
                val time = order.associateWithTo(LinkedHashMap()) { 0L }
                fun give(l: Line, to: String) { cast[l.id]?.let { time[it] = time.getValue(it) - (l.to - l.from) }; cast[l.id] = to; time[to] = time.getValue(to) + l.to - l.from }
                val roles = lines.groupBy { it.role }.toList().sortedByDescending { (_, all) -> all.sumOf { it.to - it.from } }
                val (asked, open) = roles.partition { claims[it.first] in players }
                for ((role, all) in asked) all.forEach { give(it, claims.getValue(role)) }
                // The longest roles go first, each to whoever has the least to say, and is not needed elsewhere at the same time.
                for ((_, all) in open) { val to = time.keys.minWith(compareBy({ p -> all.count { !free(it, p) } }, { time.getValue(it) })); all.forEach { give(it, to) } }
                // Whoever has nothing shares the lines of the one with the most of them.
                for (p in order.filter { p -> cast.values.none { it == p } }) {
                    val (_, most) = lines.groupBy { cast.getValue(it.id) }.maxBy { it.value.size }.toPair()
                    if (most.size < 2) break
                    most.filterIndexed { i, _ -> i % 2 == 1 }.forEach { give(it, p) }
                }
            }
        }
        return cast
    }

    /** Everybody with their place, the best first. Whoever has as many points shares a place. */
    fun standings(s: Show): List<Pair<Int, Player>> = s.players.sortedByDescending { it.points }.map { p -> 1 + s.players.count { it.points > p.points } to p }

    /** Who got each honor most often over the evening, and how often. One that nobody leads in is left out. */
    fun honors(s: Show): List<Triple<String, String, Int>> = s.bill.flatMap { it.honors.keys }.distinct().mapNotNull { title ->
        val times = s.bill.mapNotNull { it.honors[title] }.filter { s.player(it) != null }.groupingBy { it }.eachCount()
        times.entries.filter { it.value == times.values.max() }.singleOrNull()?.let { Triple(title, it.key, it.value) }
    }

    /** The evening in words, to send to somebody. */
    fun words(s: Show): String = buildString {
        appendLine("\uD83C\uDFAD ${s.name}")
        for ((place, p) in standings(s)) appendLine("$place. ${p.face} ${p.name}: ${p.points}")
        if (s.bill.isNotEmpty()) { appendLine(); appendLine("We dubbed:"); s.bill.forEach { appendLine("\u2022 ${it.title}") } }
    }.trim()

    /** Small honors for the end of a round, by player. */
    fun awards(s: Show): List<Pair<String, String>> = buildList {
        val dubbed = s.players.filter { it.id in s.cast.values }
        if (dubbed.size < 2) return@buildList
        fun best(title: String, of: (Player) -> Int) { val top = dubbed.maxOf(of); val who = dubbed.filter { of(it) == top }; if (top > 0 && who.size == 1) add(title to who[0].id) }
        best("\uD83C\uDFC6 Best performance") { p -> s.votes.values.count { it == p.id } }
        best("\uD83D\uDC4F Crowd favorite") { s.cheers[it.id] ?: 0 }
        best("\u23F1\uFE0F Best timing") { it.timing }
        best("\uD83D\uDCAC Most to say") { p -> (s.linesOf(p.id).sumOf { it.to - it.from } / 100).toInt() }
    }
}
