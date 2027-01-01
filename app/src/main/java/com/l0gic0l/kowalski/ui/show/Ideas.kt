package com.l0gic0l.kowalski.ui.show

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.l0gic0l.kowalski.data.Journal
import com.l0gic0l.kowalski.game.*
import com.l0gic0l.kowalski.net.Seat
import com.l0gic0l.kowalski.play.Muse
import com.l0gic0l.kowalski.ui.components.*
import com.l0gic0l.kowalski.ui.motion.*
import com.l0gic0l.kowalski.ui.theme.*
import com.l0gic0l.tritomite.client.TritomiteTrouble
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** Whether [muse] can think of something. Looks again whenever the app comes back, as the model may be new or gone. */
@Composable
fun museReady(muse: Muse): Boolean {
    LifecycleStartEffect(muse) { val job = lifecycleScope.launch { muse.look() }; onStopOrDispose { job.cancel() } }
    return muse.ready.collectAsStateWithLifecycle(muse.readyNow).value
}

/**
 * A button that has the muse think, and what came of it. [think] gets the ideas that were there already. [onTake] gets the one that
 * is touched, and [taken] is the one in use. Leaving the page stops the thinking. [key] tells one thing to think about from the next.
 */
@Composable
fun Ideas(key: String, label: String, think: (List<String>) -> Flow<List<String>>, modifier: Modifier = Modifier, enabled: Boolean = true, taken: String? = null, onTake: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var ideas by rememberSaveable(key) { mutableStateOf(emptyList<String>()) }
    var seen by rememberSaveable(key) { mutableStateOf(emptyList<String>()) }
    var trouble by remember(key) { mutableStateOf<String?>(null) }
    var job by remember(key) { mutableStateOf<Job?>(null) }
    // Not told by the job: it may be over before it is kept here, and would then seem to go on for ever.
    var thinking by remember(key) { mutableStateOf(false) }
    DisposableEffect(key) { onDispose { job?.cancel() } }
    val tick = rememberTick()
    fun ask() {
        trouble = null
        thinking = true
        val before = seen
        job = scope.launch {
            try {
                // The old ideas stay until there is a new one.
                think(before).collect { if (it.isNotEmpty()) { ideas = it; seen = before + it } }
            } catch (e: TritomiteTrouble) {
                Journal.note("Muse", "No ideas: ${e.message}")
                trouble = e.message
            } finally { thinking = false }
        }
    }
    Column(modifier.fillMaxWidth().animateContentSize(), Arrangement.spacedBy(8.dp)) {
        for (i in ideas) {
            val on = i == taken
            val color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest
            val words = @Composable {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Text(i, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    if (on) Icon(Icons.Rounded.Check, "In use", Modifier.size(20.dp))
                }
            }
            Surface({ tick(); onTake(i) }, Modifier.fillMaxWidth(), enabled = enabled, shape = corner(16.dp), color = color, content = words)
        }
        trouble?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        if (thinking) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LoadingIndicator(Modifier.size(32.dp))
            Text("Thinking. The first time takes longer.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton({ job?.cancel() }) { Text("Stop") }
        } else TextButton({ tick(); ask() }, enabled = enabled) { Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if (ideas.isEmpty()) label else "Other ideas") }
    }
}

/** Where the host lets the muse think of a scene, and picks one for everybody. Others see it once there is one. */
@Composable
fun SceneCard(muse: Muse, seat: Seat, s: Show) {
    val clip = s.clip ?: return
    if (!seat.hosting) { SceneNote(s); return }
    val ready = museReady(muse)
    if (!ready && s.scene == null) return
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Scene", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(s.scene ?: "What if something else is going on here? Everybody sees the scene you pick.", color = if (s.scene != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (s.scene != null) IconButton({ seat.ask(Ask.Scene(null)) }) { Icon(Icons.Rounded.Close, "Play without a scene") }
        }
        if (ready) Ideas("scene ${clip.id}", "Think of a scene", { muse.scenes(clip, it) }, taken = s.scene) { seat.ask(Ask.Scene(it)) }
    }
}

/** The scene that everybody plays, if there is one. */
@Composable
fun SceneNote(s: Show) {
    val c = voiceTint(2)
    AnimatedVisibility(s.scene != null) {
        Surface(Modifier.fillMaxWidth(), shape = corner(20.dp), color = c.container, contentColor = c.onContainer) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Icon(Icons.Rounded.TheaterComedy, null)
                Column { Text("The scene", style = MaterialTheme.typography.labelLarge); Text(s.scene.orEmpty()) }
            }
        }
    }
}
