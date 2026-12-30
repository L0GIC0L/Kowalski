package com.l0gic0l.kowalski.ui.components

import kotlin.math.roundToInt
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import com.l0gic0l.kowalski.ui.expressive.*
import com.l0gic0l.kowalski.ui.motion.*
import com.l0gic0l.kowalski.ui.theme.*
import androidx.compose.foundation.layout.Arrangement

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import coil3.compose.AsyncImage
import com.l0gic0l.kowalski.game.Player as Person
import com.l0gic0l.kowalski.play.Projector
import com.l0gic0l.kowalski.sound.Drop
import com.l0gic0l.kowalski.sound.Mixer
import java.io.File

/** "1:05" */
fun clock(ms: Long): String = if (ms < 3_600_000) "%d:%02d".format(ms / 60_000, ms / 1000 % 60) else "%d:%02d:%02d".format(ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60)
/** "1:05.3" */
fun fineClock(ms: Long): String = "${clock(ms)}.${ms / 100 % 10}"

/** The colors of a role or a seat. Neighbors are far apart on the color wheel. */
@Composable
fun voiceTint(n: Int): Tint = tint(TURNS[Math.floorMod(n, TURNS.size)])
private val TURNS = listOf(0f, 150f, 60f, 230f, 100f, 300f, 190f, 30f)

/** The place of [projector] in ms, on every frame while [running]. */
@Composable
fun rememberPlace(projector: Projector?, running: Boolean = true): LongState {
    val place = remember(projector) { mutableLongStateOf(0) }
    LaunchedEffect(projector, running) { if (projector != null) while (running) withInfiniteAnimationFrameNanos { place.longValue = projector.position } }
    return place
}

/** A projector for one page. It stops when the app is left, and goes with the page. */
@Composable
fun rememberProjector(key: Any? = null): Projector {
    val context = LocalContext.current
    val projector = remember(key) { Projector(context) }
    DisposableEffect(projector) { onDispose { projector.close() } }
    LifecycleStartEffect(projector) { onStopOrDispose { projector.pause() } }
    return projector
}

/** The picture of [projector] in its own proportions, with [over] on top of it. */
@Composable
fun Picture(projector: Projector?, modifier: Modifier = Modifier, over: @Composable BoxScope.() -> Unit = {}) {
    var shape by remember(projector) { mutableFloatStateOf(projector?.player?.videoSize?.shape ?: (16f / 9)) }
    if (projector != null) DisposableEffect(projector) {
        val l = object : Player.Listener { override fun onVideoSizeChanged(size: VideoSize) { size.shape?.let { shape = it } } }
        projector.player.addListener(l)
        onDispose { projector.player.removeListener(l) }
    }
    Box(modifier.clip(corner(24.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
        // Tall videos would push everything else off the screen.
        Box(Modifier.aspectRatio(16f / 9), contentAlignment = Alignment.Center) {
            if (projector != null) PlayerSurface(projector.player, if (shape < 16f / 9) Modifier.fillMaxHeight().aspectRatio(shape, matchHeightConstraintsFirst = true) else Modifier.fillMaxWidth().aspectRatio(shape), SURFACE_TYPE_TEXTURE_VIEW)
            over()
        }
    }
}
private val VideoSize.shape: Float? get() = if (width > 0 && height > 0) width * pixelWidthHeightRatio / height else null

/** The poster of a clip or dub, or something colorful where there is none. */
@Composable
fun Poster(file: File, web: String?, title: String, modifier: Modifier = Modifier) {
    val seed = Math.floorMod(title.hashCode(), 8)
    val c = voiceTint(seed)
    Box(modifier.background(Brush.linearGradient(listOf(c.container, c.strong))), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.TheaterComedy, null, Modifier.fillMaxSize(0.4f), tint = c.onStrong.copy(alpha = 0.5f))
        val model: Any? = if (file.exists()) file else web
        if (model != null) AsyncImage(model, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

/** A person: their face on a shape in their color. [part] is a ring around it that fills up. */
@Composable
fun Face(face: String, seat: Int, size: androidx.compose.ui.unit.Dp = 56.dp, part: Float? = null, active: Boolean = false, faded: Boolean = false) {
    val c = voiceTint(seat)
    Box(Modifier.size(size).alpha(if (faded) 0.4f else 1f), contentAlignment = Alignment.Center) {
        if (part != null && part < 1f) CircularWavyProgressIndicator({ part }, Modifier.fillMaxSize(), color = c.strong, trackColor = c.container)
        val shapes = listOf(MaterialShapes.Cookie9Sided, MaterialShapes.Clover4Leaf, MaterialShapes.Sunny, MaterialShapes.Cookie6Sided, MaterialShapes.Flower, MaterialShapes.Cookie7Sided, MaterialShapes.Cookie12Sided, MaterialShapes.Cookie4Sided)
        val shape = rememberMorphingShape(if (active) MaterialShapes.SoftBurst else shapes[Math.floorMod(seat, shapes.size)])
        Box(Modifier.fillMaxSize(if (part != null && part < 1f) 0.74f else 1f).background(if (active) c.strong else c.container, shape), contentAlignment = Alignment.Center) {
            Text(face, fontSize = (size.value * 0.42f).sp, modifier = Modifier.clearAndSetSemantics { })
        }
    }
}

@Composable
fun PersonRow(p: Person, trailing: @Composable () -> Unit = {}) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Face(p.face, p.seat, 44.dp, faded = !p.here)
    Text(p.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    trailing()
}

/** What is on the timeline: the [lines], each in the color that [turn] gives it, the [wave] of a recording, noises and the place that is playing. */
@Composable
fun Timeline(length: Long, lines: List<Line>, turn: (Line) -> Int?, place: LongState, modifier: Modifier = Modifier, strong: (Line) -> Boolean = { true }, wave: FloatArray = FloatArray(0), drops: List<Drop> = emptyList(), onSeek: ((Long) -> Unit)? = null) {
    val tints = (0..7).map { voiceTint(it) }
    val s = MaterialTheme.colorScheme
    val rows = remember(lines) { rowsOf(lines) }
    val touch = if (onSeek == null) Modifier else Modifier.pointerSeek(length, onSeek)
    Canvas(modifier.fillMaxWidth().height(56.dp).clip(corner(16.dp)).background(s.surfaceContainerHighest).then(touch)) {
        fun x(ms: Long) = size.width * ms / length.coerceAtLeast(1)
        for (l in lines) {
            val n = turn(l)
            val c = if (n == null) s.outlineVariant else if (strong(l)) tints[Math.floorMod(n, 8)].strong else tints[Math.floorMod(n, 8)].container
            val (row, of) = rows.getValue(l.id)
            val high = size.height * 0.68f / of
            drawRoundRect(c, Offset(x(l.from), size.height * 0.16f + high * row), Size((x(l.to) - x(l.from) - 1.dp.toPx()).coerceAtLeast(2f), high - if (of > 1) 1.dp.toPx() else 0f), CornerRadius(6.dp.toPx() / of))
        }
        if (wave.isNotEmpty()) for (i in wave.indices) {
            val h = (wave[i] * 2.2f).coerceAtMost(1f) * size.height * 0.6f
            if (h > 1) drawRect(s.onSurface.copy(alpha = 0.75f), Offset(size.width * i / wave.size, (size.height - h) / 2), Size(size.width / wave.size * 0.6f, h))
        }
        for (d in drops) drawCircle(s.tertiary, 4.dp.toPx(), Offset(x(d.at), size.height * 0.1f + 2.dp.toPx()))
        val at = x(place.longValue).coerceIn(0f, size.width)
        drawRoundRect(s.onSurface, Offset(at - 1.5.dp.toPx(), 0f), Size(3.dp.toPx(), size.height), CornerRadius(2.dp.toPx()))
    }
}

/** The row of each line by its id, and how many rows there are where it is: lines at the same time lie below each other. */
internal fun rowsOf(lines: List<Line>): Map<Int, Pair<Int, Int>> {
    val rows = HashMap<Int, Pair<Int, Int>>()
    val group = ArrayList<Pair<Int, Int>>()
    val ends = ArrayList<Long>()
    fun close() { for ((id, row) in group) rows[id] = row to ends.size; group.clear(); ends.clear() }
    for (l in lines.sortedBy { it.from }) {
        if (ends.all { it <= l.from }) close()
        val row = ends.indexOfFirst { it <= l.from }.let { if (it < 0) { ends += 0L; ends.lastIndex } else it }
        ends[row] = l.to
        group += l.id to row
    }
    close()
    return rows
}

private fun Modifier.pointerSeek(length: Long, onSeek: (Long) -> Unit): Modifier = pointerInput(length) {
    fun go(x: Float) = onSeek((length * (x / size.width).coerceIn(0f, 1f)).toLong())
    awaitEachGesture {
        val down = awaitFirstDown()
        go(down.position.x)
        horizontalDrag(down.id) { it.consume(); go(it.position.x) }
    }
}

/** What is read at [t]: the line that is on or comes next, with all that are said at the same time, those that are [mine] first. */
internal fun readAt(lines: List<Line>, t: Long, mine: (Line) -> Boolean): List<Line> {
    val now = lines.filter { t < it.to + 150 }.minByOrNull { it.from }?.takeIf { t >= it.from - 1_200 } ?: return emptyList()
    return lines.filter { it.id == now.id || it.meets(now) && t < it.to + 150 && t >= it.from - 1_200 }.sortedByDescending(mine)
}

/** The words to read: the lines that are on now, filling up in their color as time passes. */
@Composable
fun ReadAlong(lines: List<Line>, text: (Line) -> String, who: (Line) -> String?, turn: (Line) -> Int, mine: (Line) -> Boolean, place: LongState, hidden: Boolean = false) {
    // Read in a derived state, so that only a change of line lays the text out again.
    val now by remember(lines) { derivedStateOf { readAt(lines, place.longValue, mine) } }
    Column(Modifier.fillMaxWidth().heightIn(min = 108.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        AnimatedContent(now, transitionSpec = { (fadeIn(tween(160)) + slideInVertically { it / 4 }) togetherWith fadeOut(tween(90)) }, label = "line") { all ->
            if (all.isEmpty()) Box(Modifier.fillMaxWidth().height(72.dp), contentAlignment = Alignment.Center) { Text("\u2022 \u2022 \u2022", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.outline) }
            else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (l in all) {
                    val c = voiceTint(turn(l))
                    val own = mine(l)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        who(l)?.let { Text(if (own) "$it, that's you" else it, style = MaterialTheme.typography.labelLarge, color = c.strong) }
                        val words = text(l).takeIf { (!hidden || l.sound) && it.isNotBlank() } ?: if (own) "Say something!" else "(makes something up)"
                        FillingText(words, l, place, if (own) c.strong else MaterialTheme.colorScheme.onSurfaceVariant, own)
                    }
                }
            }
        }
    }
}

@Composable
private fun FillingText(words: String, line: Line, place: LongState, color: Color, large: Boolean) {
    val pale = MaterialTheme.colorScheme.onSurface.copy(alpha = if (large) 0.6f else 0.45f)
    val style = (if (large) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium).copy(fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    val shown by remember(words, line) { derivedStateOf { val part = ((place.longValue - line.from).toFloat() / (line.to - line.from).coerceAtLeast(1)).coerceIn(0f, 1f); (words.length * part).toInt() } }
    Text(androidx.compose.ui.text.buildAnnotatedString {
        append(words)
        addStyle(androidx.compose.ui.text.SpanStyle(color = color), 0, shown)
        addStyle(androidx.compose.ui.text.SpanStyle(color = pale), shown, words.length)
    }, style = style, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
}

/**
 * What is looked at and what is touched, shared out by the room there is: on top of each other on a phone, side by side
 * on a wide screen, and on either side of the hinge when the phone stands half open on a table.
 */
@Composable
fun Halves(modifier: Modifier = Modifier, picture: @Composable ColumnScope.() -> Unit, controls: @Composable ColumnScope.() -> Unit) {
    val room = LocalRoom.current
    val fold = currentFold()
    when (room) {
        Room.TABLETOP -> HingeSplit(false, fold.hinge, modifier, { m -> Column(m.padding(horizontal = 16.dp), Arrangement.Center, Alignment.CenterHorizontally, picture) }, { m -> Column(m.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp), content = controls) })
        Room.PAIR, Room.BOOK, Room.RAIL -> HingeSplit(true, fold.hinge, modifier, { m -> Column(m.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 8.dp, bottom = 16.dp), Arrangement.spacedBy(12.dp), content = picture) }, { m -> Column(m.verticalScroll(rememberScrollState()).padding(start = 8.dp, end = 16.dp, bottom = 24.dp), Arrangement.spacedBy(12.dp), content = controls) })
        Room.PHONE -> Column(modifier.fillMaxSize()) {
            // The picture stays in view while the rest scrolls.
            Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), content = picture)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp), content = controls)
        }
    }
}

/** A card in the style of the app. */
@Composable
fun Panel(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surfaceContainer, content: @Composable ColumnScope.() -> Unit) =
    Surface(modifier.fillMaxWidth(), shape = corner(28.dp), color = color) { Column(Modifier.padding(18.dp), Arrangement.spacedBy(12.dp), content = content) }

/** Something that went wrong, and what can be done about it. */
@Composable
fun TroubleCard(words: String, action: String? = null, onAction: () -> Unit = {}) = Surface(Modifier.fillMaxWidth(), shape = corner(20.dp), color = MaterialTheme.colorScheme.errorContainer) {
    Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(Icons.Rounded.ErrorOutline, null)
        Text(words, Modifier.weight(1f))
        if (action != null) TextButton(onAction, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer)) { Text(action) }
    }
}

/** The page of something that is not there yet. */
@Composable
fun Empty(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, about: String, action: String? = null, onAction: () -> Unit = {}) = Column(Modifier.fillMaxWidth().padding(32.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
    ShapeBadge(icon, Badge.PUFFY, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, size = 112.dp)
    Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    Text(about, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    if (action != null) Button(onAction, shapes = ButtonDefaults.shapes()) { Text(action) }
}

/** Scrolls what has just opened into view, once it has unfolded. */
@Composable
fun Modifier.comesIntoView(): Modifier {
    val way = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    LaunchedEffect(way) { kotlinx.coroutines.delay(280); way.bringIntoView() }
    return bringIntoViewRequester(way)
}

/** A slider for what can go either way: it fills from the middle, where nothing is changed. [onDone] comes once the finger lets go. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiddleSlider(now: Int, most: Int, step: Int, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onDone: () -> Unit = {}, onPick: (Int) -> Unit) {
    val state = remember { SliderState(now.toFloat(), steps = 2 * most / step - 1, trackRange = -most.toFloat()..most.toFloat()) }
    LaunchedEffect(now) { state.value = now.toFloat() }
    Slider(
        state, { v -> state.value = v; val to = (v / step).roundToInt() * step; if (to != now) onPick(to) }, modifier.semantics { contentDescription = label }, enabled, onValueChangeFinished = onDone,
        track = { SliderDefaults.CenteredTrack(it, enabled = enabled, drawTick = { _, _ -> }) },
    )
}

/** A slider from nothing to all, in steps of ten percent. [onDone] gets what the finger let go of, and [say] puts it into words. */
@Composable
fun PercentSlider(title: String, about: String, now: Int, say: (Int) -> String, enabled: Boolean = true, onDone: (Int) -> Unit) = Column {
    val state = remember { SliderState(now.toFloat(), steps = 9, trackRange = 0f..100f) }
    LaunchedEffect(now) { state.value = now.toFloat() }
    fun at() = (state.value / 10).roundToInt() * 10
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleSmall); Text(about, style = MaterialTheme.typography.bodySmall) }
        Text(say(at()), Modifier.padding(start = 8.dp), fontWeight = FontWeight.Bold)
    }
    Slider(state, { state.value = it }, Modifier.semantics { contentDescription = title }, enabled, onValueChangeFinished = { onDone(at()) }, track = { SliderDefaults.Track(it, enabled = enabled, drawTick = { _, _ -> }) })
}

/** How loud the clip itself stays while somebody dubs it. */
@Composable
fun BehindSlider(now: Int, enabled: Boolean = true, onDone: (Int) -> Unit) = PercentSlider("The clip's sound here", "If the old voice still shines through, turn it down", now, { when (it) { 0 -> "Blocked out"; 100 -> "As it is"; else -> "$it %" } }, enabled, onDone)

/** How much noise is taken out of what the microphone records. */
@Composable
fun NoiseSlider(now: Int, enabled: Boolean = true, onDone: (Int) -> Unit) = PercentSlider("Take out background noise", "Fans, streets and hiss, in everything you record. Less sounds more natural.", now, { if (it == 0) "Off" else "$it %" }, enabled, onDone)

/** What a button does that can also be held: [act] once for a touch, and again and again, ever faster, while the finger stays on [touch]. */
@Composable
fun rememberHold(touch: MutableInteractionSource, act: () -> Unit): () -> Unit {
    val now by rememberUpdatedState(act)
    val held = remember { booleanArrayOf(false) }
    val pressed by touch.collectIsPressedAsState()
    LaunchedEffect(pressed) {
        if (!pressed) return@LaunchedEffect
        held[0] = false
        kotlinx.coroutines.delay(400)
        var wait = 160L
        while (true) { held[0] = true; now(); kotlinx.coroutines.delay(wait); wait = (wait * 9 / 10).coerceAtLeast(45) }
    }
    return remember { { if (held[0]) held[0] = false else now() } }
}

/** One line from close by: the sound of the clip in grey, and over it what [tape] has of the player. Both are as loud as [Mixer.FINE] ms at a time. */
@Composable
fun Strip(line: Line, length: Long, clip: FloatArray, tape: () -> FloatArray, place: LongState, onSeek: ((Long) -> Unit)?) {
    val s = MaterialTheme.colorScheme
    val from = (line.from - AROUND).coerceAtLeast(0)
    val to = (line.to + AROUND).coerceAtMost(length)
    val seek = rememberUpdatedState(onSeek)
    Box(Modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(68.dp).clip(corner(16.dp)).background(s.surfaceContainerHighest).then(if (onSeek == null) Modifier else Modifier.pointerSeek(to - from) { seek.value?.invoke(from + it) }).semantics { contentDescription = "The sound of the original and yours" }) {
            fun x(ms: Long) = size.width * (ms - from) / (to - from).coerceAtLeast(1)
            // The time of the line itself.
            drawRect(s.primary.copy(alpha = 0.10f), Offset(x(line.from), 0f), Size(x(line.to) - x(line.from), size.height))
            val bar = 3.dp.toPx()
            // The words above have a strip of their own.
            val top = 16.dp.toPx()
            val room = size.height - top - 4.dp.toPx()
            val n = (size.width / bar).toInt()
            fun draw(of: FloatArray, color: Color, wide: Float) {
                val a = (from / Mixer.FINE).toInt(); val b = (to / Mixer.FINE).toInt()
                var most = 0.02f
                for (i in a until minOf(b, of.size)) most = maxOf(most, of[i])
                for (k in 0 until n) {
                    var v = 0f
                    for (i in a + (b - a) * k / n until maxOf(a + (b - a) * (k + 1) / n, a + (b - a) * k / n + 1)) v = maxOf(v, of.getOrElse(i) { 0f })
                    val h = v / most * room
                    if (h > 1.5f) drawRoundRect(color, Offset(k * bar + bar * (1 - wide) / 2, top + (room - h) / 2), Size(bar * wide, h), CornerRadius(bar / 2))
                }
            }
            draw(clip, s.outline.copy(alpha = 0.55f), 0.9f)
            // Read with the place, so that it is drawn again while the clip runs.
            val at = x(place.longValue).coerceIn(0f, size.width)
            draw(tape(), s.primary, 0.5f)
            drawRoundRect(s.onSurface, Offset(at - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height), CornerRadius(1.dp.toPx()))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), Arrangement.SpaceBetween) {
            for ((words, color) in listOf("Original" to s.onSurfaceVariant, "You" to s.primary)) Text(words, style = MaterialTheme.typography.labelSmall, color = color)
        }
    }
}

/** How much is seen on either side of a line, in ms. */
private const val AROUND = 1_000L
