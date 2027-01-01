package com.l0gic0l.kowalski.ui.dubs

import android.text.format.DateUtils
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.l0gic0l.kowalski.data.Dub
import com.l0gic0l.kowalski.data.byEvening
import com.l0gic0l.kowalski.ui.AppModel
import com.l0gic0l.kowalski.ui.components.*
import com.l0gic0l.kowalski.ui.expressive.Stack
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** How long the title of a dub stands before it begins. */
private const val TITLE = 2_200L

/** All dubs of one evening, one after the other, each with its title before it. */
@Composable
fun ProgrammeScreen(model: AppModel, id: String, onBack: () -> Unit) {
    val dubs by model.shelf.dubs.collectAsStateWithLifecycle()
    val evening = remember(dubs) { dubs.byEvening().firstNotNullOfOrNull { (p, _) -> p?.takeIf { it.id == id } } }
    if (evening == null) { LaunchedEffect(Unit) { onBack() }; return }
    val prefs by model.prefs.collectAsStateWithLifecycle()
    val projector = rememberProjector()
    val place = rememberPlace(projector)
    var at by rememberSaveable { mutableStateOf(evening.dubs.first().id) }
    // Counts the starts, so that a dub can also be begun again.
    var start by remember { mutableIntStateOf(0) }
    var title by remember { mutableStateOf(true) }
    var on by remember { mutableStateOf(true) }
    var over by remember { mutableStateOf(false) }
    val dub = evening.dubs.firstOrNull { it.id == at } ?: evening.dubs.first()
    val next = evening.dubs.getOrNull(evening.dubs.indexOf(dub) + 1)
    val following by rememberUpdatedState(next)
    fun begin(d: Dub) { at = d.id; over = false; on = true; start++ }

    LaunchedEffect(projector, dub.id, start) {
        title = true
        projector.load(model.shelf.video(dub))
        projector.pause()
        projector.seek(0)
        delay(TITLE)
        // Paused or left while the title stood: it goes on from here.
        snapshotFlow { on }.first { it }
        title = false
        projector.play()
        while (!projector.ended && projector.player.playerError == null) delay(100)
        following?.let(::begin) ?: run { over = true; on = false }
    }
    // Nothing begins while nobody is looking.
    LifecycleStartEffect(Unit) { onStopOrDispose { on = false } }
    // The projector also stops by itself, as when a call comes in.
    LaunchedEffect(projector, dub.id, start) {
        var was = false
        while (true) { delay(100); val plays = projector.player.playWhenReady; if (was && !plays && !projector.ended) on = false; was = plays }
    }
    val activity = LocalActivity.current
    DisposableEffect(activity, on) {
        if (on) activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    fun toggle() {
        if (over) return begin(evening.dubs.first())
        on = !on
        if (!title) { if (on) projector.play() else projector.pause() }
    }

    PageScaffold(evening.show.ifEmpty { "An evening" }, onBack, subtitle = "${DateUtils.getRelativeTimeSpanString(evening.made)}, ${clock(evening.length)}") { m ->
        Halves(m, picture = {
            Picture(projector, Modifier.fillMaxWidth()) {
                if (prefs.subtitles && !title) Words(dub, place)
                androidx.compose.animation.AnimatedVisibility(title || over, Modifier.matchParentSize(), enter = fadeIn(), exit = fadeOut()) {
                    Column(Modifier.fillMaxSize().background(Color.Black).padding(20.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                        Text(if (over) "The end" else dub.title, color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        if (!over && dub.cast.isNotEmpty()) Text("with ${dub.cast.joinToString("  ")}", color = Color.White.copy(alpha = 0.75f), textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledIconButton(::toggle, modifier = Modifier.size(52.dp), shapes = IconButtonDefaults.shapes()) { Icon(if (over) Icons.Rounded.Replay else if (on) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (over) "Play again" else if (on) "Pause" else "Play") }
                Slider(if (title) 0f else place.longValue.toFloat().coerceIn(0f, dub.length.toFloat().coerceAtLeast(1f)), { projector.seek(it.toLong()) }, Modifier.weight(1f).semantics { contentDescription = "Place in the dub" }, enabled = !title && !over, valueRange = 0f..dub.length.toFloat().coerceAtLeast(1f))
                FilledTonalIconButton({ next?.let(::begin) }, enabled = next != null, shapes = IconButtonDefaults.shapes()) { Icon(Icons.Rounded.SkipNext, "Next dub") }
            }
        }, controls = {
            Stack(evening.dubs) { d, shape ->
                val now = d.id == dub.id && !over
                Surface({ begin(d) }, Modifier.fillMaxWidth().semantics { selected = now }, shape = shape, color = if (now) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
                    Row(Modifier.padding(16.dp, 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                        Text("${evening.dubs.indexOf(d) + 1}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Column(Modifier.weight(1f)) {
                            Text(d.title, fontWeight = if (now) FontWeight.Bold else null, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (d.cast.isNotEmpty()) Text(d.cast.joinToString("  "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(clock(d.length), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        })
    }
}
