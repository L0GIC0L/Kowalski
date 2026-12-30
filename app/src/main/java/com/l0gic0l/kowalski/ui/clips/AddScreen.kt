package com.l0gic0l.kowalski.ui.clips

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

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import coil3.compose.AsyncImage
import com.l0gic0l.kowalski.clip.Making
import com.l0gic0l.kowalski.clip.Step
import com.l0gic0l.kowalski.clip.Video
import com.l0gic0l.kowalski.clip.YouTube
import kotlinx.coroutines.delay

private val IDEAS = listOf("nature documentary animals", "movie scene public domain", "cooking show fail", "soap opera dramatic scene", "talking animals", "old commercials 1980s", "news bloopers", "infomercial", "black and white film scene", "sports commentary funny", "silent film comedy", "puppet show")

/** From a video to a clip: first which video, then which piece of it. */
@Composable
fun AddScreen(model: AppModel, onBack: () -> Unit, onRequest: (com.l0gic0l.kowalski.post.Request) -> Unit, onDone: (Clip) -> Unit) {
    val cutting by model.cutting.collectAsStateWithLifecycle()
    val busy = cutting != com.l0gic0l.kowalski.ui.Cutting()
    fun back() { if (busy) model.leaveCutting() else onBack() }
    androidx.activity.compose.BackHandler(busy) { model.leaveCutting() }
    if (busy) CutPage(model, ::back, onDone) else FindPage(model, onBack, onRequest, onDone)
}

@Composable
private fun FindPage(model: AppModel, onBack: () -> Unit, onRequest: (com.l0gic0l.kowalski.post.Request) -> Unit, onDone: (Clip) -> Unit) {
    val search by model.search.collectAsStateWithLifecycle()
    var words by rememberSaveable { mutableStateOf(search.words) }
    val keyboard = LocalSoftwareKeyboardController.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? -> uri?.let(model::openFile) }
    val preset = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? -> uri?.let { model.openPack(it, onClip = onDone, onRequest = onRequest) } }
    fun go() { keyboard?.hide(); val link = YouTube.linkIn(words); if (link != null) model.openLink(link) else if (words.isNotBlank()) model.seek(words.trim()) }
    PageScaffold("New clip", onBack, typing = keyboardUp) { m ->
        LazyColumn(m.fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 32.dp + barRoom), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            item {
                OutlinedTextField(words, { words = it }, Modifier.widthIn(max = 720.dp).fillMaxWidth(), placeholder = { Text("Search YouTube or paste a link") }, singleLine = true, shape = CircleShape, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = { if (words.isNotEmpty()) IconButton({ words = "" }) { Icon(Icons.Rounded.Close, "Clear") } }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go() }))
            }
            item {
                Row(Modifier.widthIn(max = 720.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f)) { Icon(Icons.Rounded.VideoLibrary, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Fitting("From this phone") }
                    FilledTonalButton({ preset.launch("*/*") }, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f)) { Icon(Icons.Rounded.FileOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Fitting("Open a file") }
                }
            }
            search.trouble?.let { t -> item { TroubleCard(t, "Again", ::go) } }
            if (search.busy && search.videos.isEmpty()) item { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { ContainedLoadingIndicator() } }
            if (search.videos.isEmpty() && !search.busy) item {
                Column(Modifier.widthIn(max = 720.dp).fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    SectionTitle("Good to dub")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (i in IDEAS) SuggestionChip({ words = i; go() }, { Text(i) }) }
                }
            }
            items(search.videos, { it.link }) { v -> VideoRow(v) { keyboard?.hide(); model.open(v) } }
            if (search.more) item { if (search.busy) LoadingIndicator() else OutlinedButton(model::seekMore, shapes = ButtonDefaults.shapes()) { Text("More videos") } }
        }
    }
}

@Composable
private fun VideoRow(v: Video, onClick: () -> Unit) = Surface(onClick, Modifier.widthIn(max = 720.dp).fillMaxWidth(), shape = corner(22.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
    Row(Modifier.padding(8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.width(140.dp).aspectRatio(16f / 9).clip(corner(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) { AsyncImage(v.picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop); if (v.seconds > 0) LengthMark((v.seconds * 1000).toLong(), Modifier.align(Alignment.BottomEnd)) }
        Column(Modifier.weight(1f)) { Text(v.title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis); Text(v.by, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1); if (v.seconds > YouTube.LONG) Text("Long, so it takes a while to fetch", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary) }
    }
}

@Composable
private fun CutPage(model: AppModel, onBack: () -> Unit, onDone: (Clip) -> Unit) {
    val c by model.cutting.collectAsStateWithLifecycle()
    PageScaffold(if (c.making != null) "Making the clip" else "Choose a piece", onBack, subtitle = c.video?.title?.takeIf { it != "Video" }) { m ->
        Column(m.fillMaxSize()) {
            c.trouble?.let { t -> Box(Modifier.padding(16.dp)) { TroubleCard(t, "Back", onBack) } }
            val making = c.making
            val raw = c.raw
            when {
                making != null -> MakingSteps(making)
                raw != null -> Trimmer(model, raw, ((c.video?.seconds ?: 0.0) * 1000).toLong(), onDone)
                c.part != null -> Column(Modifier.fillMaxWidth().padding(40.dp), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally) {
                    val part = c.part ?: 0f
                    if (part > 0) CircularWavyProgressIndicator({ part }, Modifier.size(96.dp)) else ContainedLoadingIndicator(Modifier.size(96.dp))
                    Text(if (part > 0) "Fetching the video: ${(part * 100).toInt()}%" else "Asking for the video", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

/** How far the making of a clip is, step by step. */
@Composable
fun MakingSteps(making: Making) = Column(Modifier.fillMaxWidth().padding(24.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
    ContainedLoadingIndicator(Modifier.size(110.dp).padding(bottom = 8.dp))
    for (s in Step.entries) {
        val state = s.compareTo(making.step)
        Row(Modifier.widthIn(max = 360.dp).fillMaxWidth().alpha(if (state > 0) 0.5f else 1f), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            val color = MaterialTheme.colorScheme.primary
            Icon(if (state < 0) Icons.Rounded.CheckCircle else if (state == 0) Icons.Rounded.Pending else Icons.Rounded.RadioButtonUnchecked, null, tint = color)
            Text(s.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = if (state == 0) FontWeight.Bold else null)
            if (state == 0) making.part?.let { Text("${(it * 100).toInt()}%") }
        }
    }
}

/** How much of a long video the lower slider shows, in ms. */
private const val VIEW = 6 * 60_000L

/** Chooses which piece of the video becomes the clip. */
@Composable
private fun Trimmer(model: AppModel, raw: com.l0gic0l.kowalski.clip.Raw, length: Long, onDone: (Clip) -> Unit) {
    val projector = rememberProjector(raw)
    LaunchedEffect(projector) { projector.load(raw.video, raw.sound) }
    var from by rememberSaveable(raw) { mutableLongStateOf(0L) }
    var to by rememberSaveable(raw) { mutableLongStateOf(length.coerceAtMost(30_000L)) }
    var playing by remember { mutableStateOf(false) }
    var view by rememberSaveable(raw) { mutableLongStateOf(0L) }
    val place = rememberPlace(projector)
    val most = Clip.LONGEST.coerceAtMost(length)
    fun choose(a: Long, b: Long, first: Boolean) {
        // The end that moves pulls the other one along once the clip is as long as it may be.
        val x = a.coerceIn(0, (length - 1_000).coerceAtLeast(0))
        val y = b.coerceIn(1_000L.coerceAtMost(length), length)
        if (first) { from = x; to = y.coerceIn((x + 1_000).coerceAtMost(length), (x + most).coerceAtMost(length)) } else { to = y; from = x.coerceIn((y - most).coerceAtLeast(0), (y - 1_000).coerceAtLeast(0)) }
    }
    LaunchedEffect(playing) {
        if (!playing) { projector.pause(); return@LaunchedEffect }
        projector.seek(from); projector.play()
        while (projector.position < to && !projector.ended) delay(30)
        playing = false
    }
    Halves(picture = { Picture(projector, Modifier.fillMaxWidth()) }, controls = {
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledIconButton({ playing = !playing }, modifier = Modifier.size(56.dp), shapes = IconButtonDefaults.shapes()) { Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play the piece") }
                Column(Modifier.weight(1f)) { Text("${fineClock(from)} to ${fineClock(to)}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); Text("${(to - from) / 1000} seconds out of ${clock(length)}", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            // In a long video a finger could not hit the second it wants, so the piece is found first and trimmed then.
            val long = length > VIEW * 3 / 2
            if (long) {
                Text("Where in the video", style = MaterialTheme.typography.titleSmall)
                Slider(from.toFloat(), { v -> playing = false; val wide = to - from; from = v.toLong().coerceIn(0, length - wide); to = from + wide; view = (from - VIEW / 6).coerceIn(0, length - VIEW); projector.seek(from) }, Modifier.semantics { contentDescription = "Where in the video" }, valueRange = 0f..length.toFloat())
                Text("The piece", style = MaterialTheme.typography.titleSmall)
            }
            // The arrows can move the piece out of what the slider shows.
            LaunchedEffect(from, to) { if (long && (from < view || to > view + VIEW)) view = (from - VIEW / 6).coerceIn(0, length - VIEW) }
            RangeSlider(from.toFloat()..to.toFloat(), { r -> playing = false; val first = r.start.toLong() != from; choose(r.start.toLong(), r.endInclusive.toLong(), first); projector.seek(if (first) from else to) }, valueRange = if (long) minOf(view, from).toFloat()..maxOf(view + VIEW, to).toFloat() else 0f..length.toFloat().coerceAtLeast(1f))
            Nudges("Start", { playing = false; choose(from + it, to, true); projector.seek(from) }) { choose(place.longValue, to, true) }
            Nudges("End", { playing = false; choose(from, to + it, false); projector.seek(to) }) { choose(from, place.longValue, false) }
            Text("Clips of 15 to 60 seconds work best. The most is five minutes.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        KitCard(model)
        Text("Up to ${Clip.ROOM / 1000} seconds before and after come along, as room for extra sounds.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button({ playing = false; model.make(from, to, onDone) }, enabled = to - from >= 1_000, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Icon(Icons.Rounded.ContentCut, null); Spacer(Modifier.width(8.dp)); Text("Make the clip") }
    })
}

@Composable
private fun Nudges(name: String, onMove: (Long) -> Unit, onHere: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
    for ((label, by) in listOf("-1" to -1_000L, "-.1" to -100L, "+.1" to 100L, "+1" to 1_000L)) { val touch = remember { MutableInteractionSource() }; FilledTonalButton(rememberHold(touch) { onMove(by) }, interactionSource = touch, shapes = ButtonDefaults.shapes(), contentPadding = PaddingValues(horizontal = 6.dp), modifier = Modifier.width(52.dp).semantics { contentDescription = "Move the $name by $label seconds" }) { Text(label, maxLines = 1) } }
    TextButton(onHere, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Here") }
}
