package com.l0gic0l.kowalski.ui.dubs

import com.l0gic0l.kowalski.clip.Titles
import com.l0gic0l.kowalski.clip.titlesAt
import com.l0gic0l.kowalski.ui.settings.SwitchRow
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas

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

import android.os.Build
import android.text.format.DateUtils
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.grid.items

/** Every dub this phone has taken part in. */
@Composable
fun DubsScreen(model: AppModel, onStage: () -> Unit, onProgramme: (Programme) -> Unit, onDub: (Dub) -> Unit) {
    val dubs by model.shelf.dubs.collectAsStateWithLifecycle()
    val sections = remember(dubs) { dubs.byEvening() }
    PageScaffold("Dubs", null) { m ->
        LazyVerticalGrid(GridCells.Adaptive(168.dp), m.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (dubs.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Empty(Icons.Rounded.Movie, "No dubs yet", "Every finished show ends up here, on the phone of each player.", "To the stage", onStage) }
            for ((evening, some) in sections) {
                if (evening != null) item("evening-${evening.id}", { GridItemSpan(maxLineSpan) }) { EveningHead(evening, Modifier.animateItem()) { onProgramme(evening) } }
                else if (sections.size > 1) item("single-${some.first().id}", { GridItemSpan(maxLineSpan) }) { Text("Single dubs", Modifier.animateItem().padding(start = 4.dp, top = 14.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                items(some, key = { it.id }) { d -> DubCard(model, d, Modifier.animateItem()) { onDub(d) } }
            }
        }
    }
}

/** Whose evening it was, and a way to see all of it. */
@Composable
private fun EveningHead(evening: Programme, modifier: Modifier, onPlay: () -> Unit) = Row(modifier.padding(start = 4.dp, top = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(evening.show.ifEmpty { "An evening" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(about(evening), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    FilledTonalButton(onPlay, shapes = ButtonDefaults.shapes()) { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Play all") }
}

private fun about(evening: Programme) = "${DateUtils.getRelativeTimeSpanString(evening.made)}, ${evening.dubs.size} dubs, ${clock(evening.length)}"

@Composable
fun DubScreen(model: AppModel, id: String, onBack: () -> Unit) {
    val dubs by model.shelf.dubs.collectAsStateWithLifecycle()
    val dub = dubs.firstOrNull { it.id == id }
    if (dub == null) { LaunchedEffect(Unit) { onBack() }; return }
    val prefs by model.prefs.collectAsStateWithLifecycle()
    val projector = rememberProjector()
    LaunchedEffect(projector) { projector.load(model.shelf.video(dub)); projector.play() }
    val place = rememberPlace(projector)
    // Read with the place, which moves as long as there is something to see.
    val playing by remember { derivedStateOf { place.longValue; projector.player.isPlaying } }
    var deleting by remember { mutableStateOf(false) }
    PageScaffold(dub.title, onBack, subtitle = DateUtils.getRelativeTimeSpanString(dub.made).toString()) { m ->
        Halves(m, picture = {
            Picture(projector, Modifier.fillMaxWidth()) {
                if (prefs.subtitles) Words(dub, place)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledIconButton({ if (projector.player.isPlaying) projector.pause() else projector.play() }, modifier = Modifier.size(52.dp), shapes = IconButtonDefaults.shapes()) { Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play") }
                Slider(place.longValue.toFloat().coerceIn(0f, dub.length.toFloat().coerceAtLeast(1f)), { projector.seek(it.toLong()) }, Modifier.weight(1f).semantics { contentDescription = "Place in the dub" }, valueRange = 0f..dub.length.toFloat().coerceAtLeast(1f))
                Text(clock(dub.length))
            }
        }, controls = {
            if (dub.cast.isNotEmpty()) Panel { Text("Voices", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); for (c in dub.cast) Text(c, style = MaterialTheme.typography.titleMedium) }
            if (dub.captions.isNotEmpty()) Surface(shape = corner(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) { SwitchRow("Words on the video", "Here, and on what you share or save", Icons.Rounded.Subtitles, prefs.subtitles) { on -> model.app.prefs.change { copy(subtitles = on) } } }
            Button({ model.shareDub(dub) }, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Icon(Icons.Rounded.Share, null); Spacer(Modifier.width(8.dp)); Text("Share") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (Build.VERSION.SDK_INT >= 29 || prefs.folder != null) FilledTonalButton({ model.saveDub(dub) }, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f)) { Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if (prefs.folder != null) "Folder" else "Gallery") }
                FilledTonalButton({ deleting = true }, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f)) { Icon(Icons.Rounded.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Delete") }
            }
        })
    }
    if (deleting) AlertDialog({ deleting = false }, title = { Text("Delete this dub?") }, text = { Text("The other players keep theirs.") }, confirmButton = { TextButton({ deleting = false; model.shelf.delete(dub) }) { Text("Delete") } }, dismissButton = { TextButton({ deleting = false }) { Text("Keep") } })
}

/** The words of [dub], drawn as they will be on the file, so that what is seen here is what is sent. */
@Composable
internal fun BoxScope.Words(dub: Dub, place: LongState) {
    if (dub.captions.isEmpty()) return
    val now by remember(dub.captions, place) { derivedStateOf { titlesAt(dub.captions, place.longValue) } }
    if (now.isNotEmpty()) Canvas(Modifier.matchParentSize().semantics { contentDescription = now.joinToString(" ") { it.text } }) { drawIntoCanvas { c -> c.nativeCanvas.run { save(); translate(0f, size.height / 2); clipRect(0f, 0f, size.width, size.height / 2); saveLayer(0f, 0f, size.width, size.height / 2, null); Titles.draw(this, now, size.width.toInt(), (size.height / 2).toInt()); restore(); restore() } } }
}
