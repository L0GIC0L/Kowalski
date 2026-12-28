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
import com.l0gic0l.kowalski.sound.Pad
import kotlin.math.ceil

/** Where the voices are recorded: the clip, the words to read, and the buttons under them. */
@Composable
fun BoothPage(session: Session, s: Show) {
    val seat = session.seat
    val clip = s.clip ?: return
    val mine = s.linesOf(seat.me)
    val b by session.booth.collectAsStateWithLifecycle()
    val wave by session.wave.collectAsStateWithLifecycle()
    val video by session.video.collectAsStateWithLifecycle()
    val place = rememberPlace(session.projector.takeIf { video != null })
    val done = s.player(seat.me)?.done == true
    val context = LocalContext.current
    var refused by rememberSaveable { mutableStateOf(false) }
    var wanted by remember { mutableStateOf<Line?>(null) }
    var picked by rememberSaveable { mutableStateOf<Int?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes -> refused = !yes; if (yes) session.record(wanted) }
    fun record(line: Line?) { wanted = line; if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { refused = false; session.record(line) } else ask.launch(Manifest.permission.RECORD_AUDIO) }
    val live = b.doing == Doing.COUNTING || b.doing == Doing.RECORDING

    // From where the clip is now, or from its beginning once it is over.
    fun from() = if (place.longValue >= clip.length - 300) 0 else place.longValue
    fun play() { if (b.doing == Doing.PLAYING) session.stop() else if (b.recorded.isNotEmpty() || b.drops.isNotEmpty()) session.listen(from = from()) else session.watch(from = from()) }

    Column(Modifier.fillMaxSize()) {
    Halves(Modifier.weight(1f), picture = {
        Picture(session.projector, Modifier.fillMaxWidth()) {
            if (b.doing == Doing.COUNTING) Count(b.count)
            if (b.doing == Doing.RECORDING) LiveMark(session, Modifier.align(Alignment.TopStart))
        }
        ReadAlong(clip.parts, { s.textOf(it) }, { l -> s.player(s.cast[l.id])?.name }, { l -> s.player(s.cast[l.id])?.seat ?: 0 }, { s.cast[it.id] == seat.me }, place, hidden = s.rules.script == ScriptMode.IMPROVISE)
    }, controls = {
        b.trouble?.let { TroubleCard(it) }
        if (refused) TroubleCard("Without the microphone there is no voice.", "Allow") { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) }
        if (mine.isEmpty()) { Text("You have no lines this time. Enjoy the show.", style = MaterialTheme.typography.titleMedium); Waiting(session, s, "Go on without the rest"); return@Halves }
        if (done) {
            Panel { Text("Handed in", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); Text("Timing: ${b.timing} of 100", color = MaterialTheme.colorScheme.onSurfaceVariant); if (s.waiting.isNotEmpty()) OutlinedButton({ seat.ask(Ask.Done(false)) }, shapes = ButtonDefaults.shapes()) { Text("Wait, do it again") } }
            Waiting(session, s, "Go on without the rest")
            return@Halves
        }
        Main(session, b, live, enabled = video != null, ::record)
        Submit(session, b, mine.size)
        if (s.rules.effects == EffectMode.SURPRISE) Text("Some lines get a surprise effect at the premiere.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SectionTitle("Your lines")
        Stack(mine) { l, shape -> OwnLine(s, l, shape, b, live, picked == l.id, { picked = if (picked == l.id) null else l.id }, { record(l) }, { session.listen(l) }, { if (video != null) session.watch(l) }) { e -> session.effect(e, l.id) } }
        if (s.rules.effects == EffectMode.OWN) { SectionTitle("Effect for all of your lines"); Effects(mine.map { b.effects[it.id] ?: Effect.NONE }.distinct().singleOrNull(), !live) { session.effect(it, null) } }
        SectionTitle("Noises")
        Text("They land where the bar below stands. Move it, or tap them while you listen.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Pads(session, b)
        Shift(session, b, live)
        Waiting(session, s, "Go on without the rest")
    })
    PlayBar(
        clip.length, clip.parts, { l -> s.player(s.cast[l.id])?.seat }, place, b.doing == Doing.PLAYING, ::play, enabled = video != null && b.idle && !live, strong = { s.cast[it.id] == seat.me }, wave = wave, drops = b.drops,
        working = when (b.doing) { Doing.WORKING -> "Mixing your dub"; Doing.SENDING -> "Handing in"; else -> if (video == null) "Fetching the clip" else null }, part = s.player(seat.me)?.part?.takeIf { video == null }, onSeek = session::seek,
    )
    }
}

@Composable
private fun BoxScope.Count(ms: Long) {
    val n = ceil(ms / 1000f).toInt().coerceAtLeast(1)
    AnimatedContent(n, transitionSpec = { (scaleIn(tween(180), 1.6f) + fadeIn(tween(120))) togetherWith fadeOut(tween(160)) }, label = "count", modifier = Modifier.align(Alignment.Center)) { Text("$it", color = Color.White, fontSize = 96.sp, fontWeight = FontWeight.Black, style = androidx.compose.ui.text.TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.7f), blurRadius = 24f))) }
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
private fun Main(session: Session, b: Booth, live: Boolean, enabled: Boolean, record: (Line?) -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
    val tick = rememberTick()
    FilledTonalIconButton({ if (b.doing == Doing.PLAYING) session.stop() else session.watch() }, enabled = enabled && b.idle, modifier = Modifier.size(60.dp), shapes = IconButtonDefaults.shapes()) { Icon(if (b.doing == Doing.PLAYING) Icons.Rounded.Stop else Icons.Rounded.Movie, if (b.doing == Doing.PLAYING) "Stop" else "Watch the original") }
    val c = if (live) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val touch = remember { MutableInteractionSource() }
    Surface({ tick(); if (live) session.enough() else record(null) }, Modifier.size(96.dp).pressScale(touch), enabled = enabled && (live || b.idle), shape = rememberMorphingShape(if (live) MaterialShapes.Square else MaterialShapes.Cookie12Sided), color = c.copy(alpha = if (enabled) 1f else 0.4f), interactionSource = touch) {
        Box(contentAlignment = Alignment.Center) { Icon(if (live) Icons.Rounded.Stop else Icons.Rounded.Mic, if (live) "Stop recording" else "Record all of your lines", Modifier.size(44.dp)) }
    }
    FilledTonalIconButton({ session.listen() }, enabled = enabled && b.idle && (b.recorded.isNotEmpty() || b.drops.isNotEmpty()), modifier = Modifier.size(60.dp), shapes = IconButtonDefaults.shapes()) { if (b.doing == Doing.WORKING) LoadingIndicator(Modifier.size(32.dp)) else Icon(Icons.Rounded.Headphones, "Listen to your dub") }
}

@Composable
private fun Submit(session: Session, b: Booth, lines: Int) {
    val missing = lines - b.recorded.size
    Button(session::submit, enabled = b.idle && b.recorded.isNotEmpty(), shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        if (b.doing == Doing.SENDING) { LoadingIndicator(Modifier.size(28.dp)); Spacer(Modifier.width(8.dp)) }
        Text(when { b.doing == Doing.SENDING -> "Handing in"; b.recorded.isEmpty() -> "Tap the microphone to record"; missing > 0 -> "Hand in, $missing ${if (missing == 1) "line" else "lines"} still silent"; else -> "Hand it in" })
    }
}

@Composable
private fun OwnLine(s: Show, l: Line, shape: Shape, b: Booth, live: Boolean, open: Boolean, onOpen: () -> Unit, onRecord: () -> Unit, onListen: () -> Unit, onWatch: () -> Unit, onEffect: (Effect) -> Unit) {
    val has = l.id in b.recorded
    val active = b.line == l.id
    Surface(Modifier.fillMaxWidth(), shape = shape, color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.animateContentSize()) {
            Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Close" else "Effects", onClick = onOpen).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("${fineClock(l.from)}  ${s.clip?.roleName(l.role)}" + (b.effects[l.id]?.takeIf { it != Effect.NONE }?.let { "  ${it.emoji}" } ?: ""), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(if (s.rules.script == ScriptMode.IMPROVISE) "(make something up)" else s.textOf(l).ifBlank { "(make something up)" }, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                if (has) IconButton(onListen, enabled = b.idle) { Icon(Icons.Rounded.PlayArrow, "Listen to this line") }
                FilledTonalIconButton(onRecord, enabled = b.idle && !live, shapes = IconButtonDefaults.shapes()) { Icon(if (has) Icons.Rounded.Replay else Icons.Rounded.Mic, if (has) "Record this line again" else "Record this line") }
            }
            if (open) Column(Modifier.comesIntoView().padding(start = 12.dp, end = 12.dp, bottom = 8.dp)) {
                TextButton(onWatch, enabled = b.idle) { Icon(Icons.Rounded.Movie, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Hear the original") }
                if (s.rules.effects == EffectMode.OWN) Effects(b.effects[l.id] ?: Effect.NONE, !live, onEffect)
            }
        }
    }
}

@Composable
private fun Effects(now: Effect?, enabled: Boolean, onPick: (Effect) -> Unit) = LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    items(Effect.entries) { e -> FilterChip(e == now, { onPick(e) }, { Text(e.label) }, enabled = enabled, leadingIcon = { Text(e.emoji) }) }
}

@Composable
private fun Pads(session: Session, b: Booth) {
    val tick = rememberTick()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in Pad.entries.chunked(4)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (p in row) { val c = voiceTint(p.ordinal); Surface({ tick(); session.drop(p) }, Modifier.weight(1f), shape = corner(18.dp), color = c.container, contentColor = c.onContainer) { Column(Modifier.padding(vertical = 10.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) { Text(p.emoji, fontSize = 24.sp); Fitting(p.label, style = MaterialTheme.typography.labelSmall) } } }
        }
        if (b.drops.isNotEmpty()) TextButton(session::undrop) { Icon(Icons.AutoMirrored.Rounded.Undo, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Take ${b.drops.last().pad.label} back, ${b.drops.size} in all") }
    }
}

@Composable
private fun Shift(session: Session, b: Booth, live: Boolean) = Panel {
    Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Timing", style = MaterialTheme.typography.titleSmall); Text("If your voice is early or late, move it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Text(if (b.shift == 0) "Exact" else "${if (b.shift > 0) "+" else ""}${b.shift} ms", fontWeight = FontWeight.Bold) }
    Slider(b.shift.toFloat(), { session.shift((it / 10).toInt() * 10) }, enabled = !live, valueRange = -500f..500f, modifier = Modifier.semantics { contentDescription = "Move your voice" })
}
