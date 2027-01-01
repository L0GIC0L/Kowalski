package com.l0gic0l.kowalski.ui.show

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.l0gic0l.kowalski.data.*
import com.l0gic0l.kowalski.ui.AppModel
import com.l0gic0l.kowalski.ui.adaptive.*
import com.l0gic0l.kowalski.ui.components.*
import com.l0gic0l.kowalski.ui.expressive.*
import com.l0gic0l.kowalski.ui.motion.*
import com.l0gic0l.kowalski.ui.theme.*
import androidx.compose.foundation.layout.Arrangement

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import com.l0gic0l.kowalski.game.*
import com.l0gic0l.kowalski.play.*
import com.l0gic0l.kowalski.sound.Effect
import com.l0gic0l.kowalski.sound.Mixer
import com.l0gic0l.kowalski.sound.Pad
import kotlin.math.abs

/** What can be done about a line besides recording it. */
private enum class Tool(val label: String) { VOICE("Voice"), VOLUME("Volume"), NOISES("Noises"), TIMING("Timing") }

/** Where the voices are recorded, one line after the other: record it, hear it, go on to the next. */
@Composable
fun BoothPage(session: Session, s: Show, muse: Muse) {
    val seat = session.seat
    val clip = s.clip ?: return
    val mine = s.linesOf(seat.me)
    val b by session.booth.collectAsStateWithLifecycle()
    val wave by session.wave.collectAsStateWithLifecycle()
    val video by session.video.collectAsStateWithLifecycle()
    val place = rememberPlace(session.projector.takeIf { video != null })
    val done = s.player(seat.me)?.done == true
    val turn = s.turn
    val ready = museReady(muse)
    val free = s.rules.script == ScriptMode.IMPROVISE
    // Ideas to read out while improvising, by line. Only this phone knows of them.
    var picked by rememberSaveable(s.round) { mutableStateOf(emptyMap<Int, String>()) }
    val context = LocalContext.current
    var refused by rememberSaveable { mutableStateOf(false) }
    var wanted by remember { mutableStateOf<(() -> Unit)?>(null) }
    var at by rememberSaveable(s.round) { mutableIntStateOf(0) }
    val line = mine.getOrNull(at.coerceIn(0, (mine.size - 1).coerceAtLeast(0)))
    // Set while the place in the clip belongs to the line, and not to where the person has moved it.
    var home by remember { mutableStateOf(true) }
    fun begin(line: Line?) { home = line != null; session.record(line, again = true) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes -> refused = !yes; if (yes) wanted?.invoke() }
    fun allowed(act: () -> Unit) { wanted = act; if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { refused = false; act() } else ask.launch(Manifest.permission.RECORD_AUDIO) }
    fun record(line: Line?) = allowed { begin(line) }
    fun go(to: Int) { home = true; at = to }
    val live = b.doing == Doing.COUNTING || b.doing == Doing.RECORDING
    val quiet = b.doing == Doing.NOTHING
    // The words of the line stand under the picture until it is recorded, and again after it.
    LaunchedEffect(line?.id, quiet, video) { if (home && quiet && line != null) session.seek(line.from) }

    // With recordings of last time the first line that is missing comes up.
    LaunchedEffect(b.back) { if (b.back) mine.indexOfFirst { it.id !in b.recorded }.let { if (it >= 0) go(it) } }
    // Each line is heard once as it was, and then it is up to the player when to record.
    var heard by rememberSaveable(s.round) { mutableStateOf(emptyList<Int>()) }
    val up = line != null && video != null && !done && (turn == null || turn.id == seat.me)
    LaunchedEffect(line?.id, up) { if (up && line != null && session.playsFirst && line.id !in b.recorded && line.id !in heard) { heard = heard + line.id; home = true; session.watch(line) } }

    // From where the clip is now, or from its beginning once it is over.
    fun from() = if (place.longValue >= clip.length - 300) 0 else place.longValue
    fun play() { home = false; if (b.doing == Doing.PLAYING) session.stop() else if (b.recorded.isNotEmpty() || b.drops.isNotEmpty() || s.rules.turns) session.listen(from = from()) else session.watch(from = from()) }

    Column(Modifier.fillMaxSize()) {
    Crew(s, seat.me)
    Halves(Modifier.weight(1f), picture = {
        Picture(session.projector, Modifier.fillMaxWidth()) {
            if (b.doing == Doing.COUNTING) ComingUp(b.near, Modifier.align(Alignment.TopStart))
            if (b.doing == Doing.RECORDING || b.doing == Doing.NOISE) LiveMark(session, Modifier.align(Alignment.TopStart))
        }
        ReadAlong(clip.parts, { if (free && !it.sound) picked[it.id].orEmpty() else s.said(it) }, { l -> s.player(s.cast[l.id])?.name }, { l -> s.player(s.cast[l.id])?.seat ?: 0 }, { s.cast[it.id] == seat.me }, place)
    }, controls = {
        b.trouble?.let { TroubleCard(it) }
        if (!done) SceneNote(s)
        if (refused) TroubleCard("Without the microphone there is no voice.", "Allow") { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) }
        if (line == null) { Panel { Text("You have no lines this time", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); Text("Enjoy the show. It begins as soon as the others are done.") }; Waiting(session, s, "Go on without the rest"); return@Halves }
        if (done) {
            Panel {
                Text("Handed in", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Timing: ${b.timing} of 100", color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (s.waiting.isNotEmpty() && !s.rules.turns) OutlinedButton({ seat.ask(Ask.Done(false)) }, shapes = ButtonDefaults.shapes()) { Text("Wait, do it again") }
            }
            Waiting(session, s, "Go on without the rest")
            return@Halves
        }
        if (turn != null && turn.id != seat.me) {
            val before = s.waiting.count { p -> s.linesOf(p.id).minOf { it.from }.let { it < mine.minOf { l -> l.from } } }
            Panel {
                Text("${turn.name} records now", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(if (before <= 1) "You are next. You will hear what ${turn.name} said." else "$before before you. Read your lines in the meantime.")
                for (l in mine) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Text(fineClock(l.from), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(wordsOf(s, l)) }
            }
            Waiting(session, s, "Go on without ${turn.name}")
            return@Halves
        }
        val has = line.id in b.recorded
        // Two lines at the same time cannot be said in one go.
        val flow = Mixer.apart(mine).size
        val next = (1 until mine.size).map { (at + it) % mine.size }.firstOrNull { mine[it].id !in b.recorded }
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ go(at - 1) }, enabled = b.idle && at > 0) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "The line before") }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Line ${at + 1} of ${mine.size}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("${clip.roleName(line.role)}, ${if (line.sound) "a sound, " else ""}${"%.1f".format((line.to - line.from) / 1000f)} seconds", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (mine.size > 1) Steps(mine, b, at) { if (b.idle) go(it) }
                }
                IconButton({ go(at + 1) }, enabled = b.idle && at < mine.lastIndex) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "The next line") }
            }
            val clipWave by session.clipWave.collectAsStateWithLifecycle()
            Strip(line, clip.length, clipWave, { session.tape }, place, if (b.idle) { at -> home = false; session.seek(at) } else null)
            Main(session, b, live, has, enabled = video != null, onOriginal = { home = true; session.watch(line) }, onRecord = { record(line) }, onListen = { home = true; session.listen(line) })
            @Composable fun hint() = Text(when { b.doing == Doing.COUNTING -> "The clip runs up to your line"; b.doing == Doing.RECORDING -> if (line.sound) "Now, let it out" else "Speak now"; b.doing == Doing.NOISE -> "Make your noise"; b.original && b.line != null -> "The original. Record whenever you are ready."; b.doing == Doing.PLAYING && b.line != null -> "This is how it sounds"; has -> "Not happy? Record it again."; else -> "Tap the microphone to record" }, Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // What comes next stays in reach, so the hint is only above it while there is something to wait for.
            if (!has || !b.idle) hint()
            // Whoever makes something up may get stuck.
            if (ready && free && !line.sound) Ideas("${s.round} ${line.id}", "What could I say?", { muse.lines(s, line, it) }, enabled = !live, taken = picked[line.id]) { picked = if (picked[line.id] == it) picked - line.id else picked + (line.id to it) }
            if (next != null) {
                if (has) Button({ go(next) }, enabled = b.idle, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Fitting("Good, on to line ${next + 1}"); Spacer(Modifier.width(8.dp)); Icon(Icons.AutoMirrored.Rounded.ArrowForward, null) }
                if (b.recorded.isEmpty() && flow > 1) TextButton({ record(null) }, enabled = video != null && b.idle, modifier = Modifier.fillMaxWidth()) { Text("Or ${if (flow == mine.size) "all " else ""}$flow lines in one go") }
            }
            if (b.recorded.isNotEmpty()) { Submit(session, b, mine.size); Text("Saved on this phone until you hand it in", Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (has && b.idle) hint()
            if (has && line.id in b.older) TextButton({ home = true; session.swap(line) }, enabled = b.idle, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Rounded.SwapHoriz, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Change to the take before") }
            if (session.outtakes && has && (line.id in b.older || line.id in b.outs)) {
                val given = line.id in b.outs
                TextButton({ session.giveAway(line) }, enabled = b.idle && (given || b.outs.size < Show.MOST_OUTS), modifier = Modifier.fillMaxWidth()) {
                    Icon(if (given) Icons.Rounded.Check else Icons.Rounded.TheaterComedy, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                    Fitting(if (given) "An earlier take is in the outtakes. Take it back" else if (b.outs.size < Show.MOST_OUTS) "Give the take before to the outtakes" else "You gave ${Show.MOST_OUTS} takes to the outtakes")
                }
            }
            if (b.recorded.size == mine.size && mine.size > 1) OutlinedButton({ home = false; session.listen() }, enabled = b.idle, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Headphones, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Hear all of it") }
        }
        if (b.back) Panel { Row(verticalAlignment = Alignment.CenterVertically) { Text("Your recordings from last time are back", Modifier.weight(1f)); TextButton({ go(0); session.afresh() }, enabled = b.idle) { Text("Start over") } } }
        if (s.rules.effects == EffectMode.SURPRISE) Text("Some lines get a surprise effect at the premiere.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val tools = Tool.entries.filter { it != Tool.VOICE || s.rules.effects == EffectMode.OWN }
        var tool by rememberSaveable { mutableStateOf(tools.first()) }
        ConnectedChoice(tools.map { it.label }, tools.indexOf(tool).coerceAtLeast(0)) { tool = tools[it] }
        when (tool) {
            Tool.VOICE -> {
                Effects(b.effects[line.id] ?: Effect.NONE, !live) { session.effect(it, line.id); home = true; session.taste(line) }
                Pitch(b.pitches[line.id] ?: 0, !live, { session.pitch(it, line.id) }) { home = true; session.taste(line) }
                if (mine.size > 1) {
                    val same = mine.all { (b.effects[it.id] ?: Effect.NONE) == (b.effects[line.id] ?: Effect.NONE) && (b.pitches[it.id] ?: 0) == (b.pitches[line.id] ?: 0) }
                    TextButton({ session.spread(line.id) }, enabled = !live && !same, modifier = Modifier.fillMaxWidth()) { Text(if (same) "All of your lines sound like this" else "Use this voice for all ${mine.size} lines") }
                }
            }
            Tool.VOLUME -> {
                Loud(b.louds[line.id] ?: 0, !live, { session.loud(it, line.id) }) { home = true; session.taste(line) }
                val clean by session.clean.collectAsStateWithLifecycle(50)
                Panel { NoiseSlider(clean, !live) { session.clean(it); home = true; session.taste(line) } }
                // Heard at once, also before anything is recorded, as this is about the clip.
                Panel { BehindSlider(b.behind[line.id] ?: line.behind, !live) { session.behind(it, line.id); home = true; if (b.idle || b.doing == Doing.WORKING) session.listen(line) } }
            }
            Tool.NOISES -> {
                Text("They land where the bar below stands. Move it, or tap them while you listen.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Pads(session, b) { allowed(session::noise) }
            }
            Tool.TIMING -> {
                Shift(session, b, live)
                if (flow > 1) OutlinedButton({ record(null) }, enabled = video != null && b.idle, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth()) { Text("Record ${if (flow == mine.size) "all " else ""}$flow lines in one go") }
            }
        }
        Waiting(session, s, if (turn != null) null else "Go on without the rest")
    })
    PlayBar(
        clip.length, clip.parts, { l -> s.player(s.cast[l.id])?.seat }, place, b.doing == Doing.PLAYING, ::play, enabled = video != null && b.idle && !live, strong = { s.cast[it.id] == seat.me }, wave = wave, drops = b.drops,
        working = when (b.doing) { Doing.WORKING -> "Mixing your dub"; Doing.SENDING -> "Handing in"; else -> if (video == null) "Fetching the clip" else null }, part = s.player(seat.me)?.part?.takeIf { video == null }, onSeek = { home = false; session.seek(it) },
    )
    }
}

private fun wordsOf(s: Show, l: Line) = if (l.sound) s.said(l) else if (s.rules.script == ScriptMode.IMPROVISE) "(make something up)" else s.textOf(l).ifBlank { "(make something up)" }

/** A mark for each of the player's lines: filled once it is recorded, and long for the one that is up. */
@Composable
private fun Steps(mine: List<Line>, b: Booth, at: Int, onPick: (Int) -> Unit) = FlowRow(Modifier.fillMaxWidth(), Arrangement.Center) {
    mine.forEachIndexed { i, l ->
        val has = l.id in b.recorded
        Box(Modifier.clickable(onClickLabel = "Go to line ${i + 1}") { onPick(i) }.semantics { contentDescription = "Line ${i + 1}, ${if (has) "recorded" else "not recorded"}" }.padding(horizontal = 3.dp, vertical = 8.dp)) {
            val wide by animateDpAsState(if (i == at) 32.dp else 14.dp, label = "step")
            Box(Modifier.size(wide, 8.dp).background(if (has) MaterialTheme.colorScheme.primary else if (i == at) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant, CircleShape))
        }
    }
}

/** Fills up while the clip runs towards the line, so that nobody has to count. */
@Composable
private fun ComingUp(near: Float, modifier: Modifier) = Row(modifier.padding(12.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape).padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Text("Your line", color = Color.White, style = MaterialTheme.typography.labelLarge)
    Canvas(Modifier.size(90.dp, 8.dp)) { val r = CornerRadius(4.dp.toPx()); drawRoundRect(Color.White.copy(alpha = 0.25f), cornerRadius = r); drawRoundRect(Color(0xFFFFC24B), size = Size(size.width * near.coerceIn(0f, 1f), size.height), cornerRadius = r) }
}

/** Says that the microphone is on, and how loud it is there. */
@Composable
private fun LiveMark(session: Session, modifier: Modifier) {
    var level by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(session) { while (true) withInfiniteAnimationFrameNanos { level = maxOf(session.level, level * 0.9f) } }
    Row(modifier.padding(12.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape).padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(Color(0xFFFF4B4B), CircleShape))
        Text("REC", color = Color.White, style = MaterialTheme.typography.labelLarge)
        Canvas(Modifier.size(60.dp, 8.dp)) { drawRoundRect(Color.White.copy(alpha = 0.25f), cornerRadius = CornerRadius(4.dp.toPx())); drawRoundRect(if (level > 0.95f) Color(0xFFFF4B4B) else Color(0xFF7CF29A), size = Size(size.width * level.coerceIn(0f, 1f), size.height), cornerRadius = CornerRadius(4.dp.toPx())) }
    }
}

@Composable
private fun Main(session: Session, b: Booth, live: Boolean, has: Boolean, enabled: Boolean, onOriginal: () -> Unit, onRecord: () -> Unit, onListen: () -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
    val tick = rememberTick()
    @Composable fun side(icon: androidx.compose.ui.graphics.vector.ImageVector, words: String, label: String, on: Boolean, busy: Boolean, act: () -> Unit) = Column(Modifier.width(76.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        FilledTonalIconButton(act, enabled = on, modifier = Modifier.size(56.dp), shapes = IconButtonDefaults.shapes()) { if (busy) LoadingIndicator(Modifier.size(32.dp)) else Icon(icon, words) }
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
    val playing = b.doing == Doing.PLAYING
    side(if (playing) Icons.Rounded.Stop else Icons.Rounded.Movie, if (playing) "Stop" else "Hear the original", if (playing) "Stop" else "Original", enabled && b.idle, false) { if (playing) session.stop() else onOriginal() }
    val c = if (live) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val touch = remember { MutableInteractionSource() }
    Surface({ tick(); if (live) session.enough() else onRecord() }, Modifier.size(84.dp).pressScale(touch), enabled = enabled && (live || b.idle), shape = rememberMorphingShape(if (live) MaterialShapes.Square else MaterialShapes.Cookie12Sided), color = c.copy(alpha = if (enabled) 1f else 0.4f), interactionSource = touch) {
        Box(contentAlignment = Alignment.Center) { Icon(if (live) Icons.Rounded.Stop else if (has) Icons.Rounded.Replay else Icons.Rounded.Mic, if (live) "Stop recording" else if (has) "Record this line again" else "Record this line", Modifier.size(44.dp)) }
    }
    side(Icons.Rounded.Headphones, "Listen to this line", "Yours", enabled && b.idle && has, b.doing == Doing.WORKING, onListen)
}

@Composable
private fun Submit(session: Session, b: Booth, lines: Int) {
    val missing = lines - b.recorded.size
    val words = if (b.doing == Doing.SENDING) "Handing in" else if (missing > 0) "Hand in, $missing ${if (missing == 1) "line" else "lines"} still silent" else "Hand it in"
    if (missing > 0) TextButton(session::submit, enabled = b.idle, modifier = Modifier.fillMaxWidth()) { Text(words) }
    else Button(session::submit, enabled = b.idle, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        if (b.doing == Doing.SENDING) { LoadingIndicator(Modifier.size(28.dp)); Spacer(Modifier.width(8.dp)) }
        Text(words)
    }
}

@Composable
private fun Effects(now: Effect, enabled: Boolean, onPick: (Effect) -> Unit) = LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    items(Effect.entries) { e -> FilterChip(e == now, { onPick(e) }, { Text(e.label) }, enabled = enabled, leadingIcon = { Text(e.emoji) }) }
}

/** Moves the voice up or down, by half a tone at a time. [onDone] comes once the finger lets go. */
@Composable
private fun Pitch(now: Int, enabled: Boolean, onPick: (Int) -> Unit, onDone: () -> Unit) = Panel {
    val tick = rememberTick()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text("Pitch", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Text(if (now == 0) "Your own voice" else "${abs(now)} ${if (abs(now) == 1) "semitone" else "semitones"} ${if (now > 0) "higher" else "lower"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (now != 0) TextButton({ onPick(0); onDone() }, enabled = enabled) { Text("Reset") }
    }
    MiddleSlider(now, Effect.MOST_PITCH, 1, "Pitch of your voice", enabled = enabled, onDone = onDone) { tick(); onPick(it) }
}

@Composable
private fun Pads(session: Session, b: Booth, onRecord: () -> Unit) {
    val tick = rememberTick()
    val own by session.noises.all.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in Pad.entries.chunked(4)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (p in row) { val c = voiceTint(p.ordinal); Surface({ tick(); session.drop(p) }, Modifier.weight(1f), shape = corner(18.dp), color = c.container, contentColor = c.onContainer) { Column(Modifier.padding(vertical = 10.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) { Text(p.emoji, fontSize = 24.sp); Fitting(p.label, style = MaterialTheme.typography.labelSmall) } } }
        }
        if (own.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (n in own) InputChip(false, { tick(); session.drop(n) }, { Text(n.label) }, leadingIcon = { Text(n.emoji) }, trailingIcon = { Icon(Icons.Rounded.Close, "Delete ${n.label}", Modifier.size(20.dp).clickable { session.noises.delete(n) }) })
        }
        b.fresh?.let { Naming(it.label, { Projector.hear(it) }, session::name) }
        val on = b.doing == Doing.NOISE
        FilledTonalButton({ tick(); if (on) session.enough() else onRecord() }, enabled = on || b.idle, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth()) { Icon(if (on) Icons.Rounded.Stop else Icons.Rounded.Mic, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if (on) "Stop, that was it" else "Record a noise of your own") }
        if (b.drops.isNotEmpty()) TextButton(session::undrop) { Icon(Icons.AutoMirrored.Rounded.Undo, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Take ${b.drops.last().pad.label} back, ${b.drops.size} in all") }
    }
}

/** How loud a line is, in decibels more or less than the others. */
@Composable
private fun Loud(now: Int, enabled: Boolean, onPick: (Int) -> Unit, onDone: () -> Unit) = Panel {
    Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Loudness of this line", style = MaterialTheme.typography.titleSmall); Text("All voices are brought to the same loudness. This is for a whisper or a shout.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Text(if (now == 0) "Even" else "${if (now > 0) "+" else ""}$now dB", fontWeight = FontWeight.Bold) }
    MiddleSlider(now, Session.MOST_LOUD, 2, "Loudness of this line", enabled = enabled, onDone = onDone, onPick = onPick)
}

/** Asks what the new noise [label] is called, and gives the name to [onDone], or null to throw it away. */
@Composable
internal fun Naming(label: String, onHear: () -> Unit, onDone: (String?) -> Unit) {
    var name by rememberSaveable(label) { mutableStateOf("") }
    AlertDialog({ onDone(name) }, title = { Text("What is it?") }, text = { OutlinedTextField(name, { name = it.take(Noises.LONGEST_NAME) }, placeholder = { Text(label) }, singleLine = true, shape = corner(18.dp)) },
        confirmButton = { TextButton({ onDone(name) }) { Text("Keep") } }, dismissButton = { Row { TextButton(onHear) { Text("Hear it") }; TextButton({ onDone(null) }) { Text("Throw away") } } })
}

@Composable
private fun Shift(session: Session, b: Booth, live: Boolean) = Panel {
    Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Timing", style = MaterialTheme.typography.titleSmall); Text("If your voice is early or late, move it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Text(if (b.shift == 0) "Exact" else "${if (b.shift > 0) "+" else ""}${b.shift} ms", fontWeight = FontWeight.Bold) }
    MiddleSlider(b.shift, 500, 10, "Move your voice", enabled = !live) { session.shift(it) }
}
