package com.l0gic0l.kowalski.ui.post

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
import kotlinx.coroutines.delay
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.compose.LifecycleStartEffect
import com.l0gic0l.kowalski.post.Request
import com.l0gic0l.kowalski.ui.settings.SwitchRow

/** The requests on this phone, and those that others in this Wi-Fi offer. */
@Composable
fun Requests(model: AppModel, onRequest: (Request) -> Unit, onAdd: () -> Unit, onClip: (Clip) -> Unit, onClips: () -> Unit) = Panel {
    val all by model.posts.all.collectAsStateWithLifecycle()
    val nearby by model.app.nearby.found.collectAsStateWithLifecycle()
    val open = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { model.openPack(it, onAdd, onClip, onRequest) } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Dub requests", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        FilledTonalButton({ open.launch("*/*") }, shapes = ButtonDefaults.shapes()) { Icon(Icons.Rounded.FileOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Open") }
    }
    val new = nearby.filter { n -> all.none { it.mark in n.name } }
    if (all.isEmpty() && new.isEmpty()) {
        Text("Send a clip to friends. Each records their voices when they have time, and the app puts it all together.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClips, shapes = ButtonDefaults.shapes()) { Text("Choose a clip to send") }
    }
    Stack(new) { n, shape -> RequestRow(n.name.substringBeforeLast(" #"), "In this Wi-Fi. Tap to take part.", Icons.Rounded.Wifi, shape) { model.fetchRequest(n, onRequest) } }
    Stack(all) { r, shape -> RequestRow(r.clip.title, stateOf(r), if (r.dub != null || r.sent) Icons.Rounded.CheckCircle else if (r.mine) Icons.AutoMirrored.Rounded.Send else Icons.Rounded.Mic, shape) { onRequest(r) } }
}

private fun stateOf(r: Request): String = when {
    r.dub != null -> "The dub is finished"
    r.mine -> "${r.roles.size - r.open.size} of ${r.roles.size} voices are there"
    r.sent -> "Handed in to ${r.from}"
    r.answers.isNotEmpty() -> "Recorded. Send it back to ${r.from}."
    else -> "${r.from} asks for your voice"
}

@Composable
private fun RequestRow(title: String, about: String, icon: androidx.compose.ui.graphics.vector.ImageVector, shape: Shape, onClick: () -> Unit) = Surface(onClick, Modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
    Row(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Icon(Icons.AutoMirrored.Rounded.ArrowForward, null)
    }
}

/** One request: which voices are there, and what is to be done next. */
@Composable
fun RequestScreen(model: AppModel, id: String, onBack: () -> Unit, onClip: (Clip) -> Unit, onRequest: (Request) -> Unit, onDub: (String) -> Unit) {
    val all by model.posts.all.collectAsStateWithLifecycle()
    val r = all.firstOrNull { it.id == id }
    if (r == null) { LaunchedEffect(Unit) { onBack() }; return }
    val dubs by model.shelf.dubs.collectAsStateWithLifecycle()
    val joining by model.joining.collectAsStateWithLifecycle()
    val offering by model.offering.collectAsStateWithLifecycle()
    var chosen by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    var deleting by remember { mutableStateOf(false) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { model.openPack(it, onClip = onClip, onRequest = onRequest) } }
    LifecycleStartEffect(model) { model.app.nearby.look(model.app.scope); onStopOrDispose { model.app.nearby.rest() } }
    PageScaffold(r.clip.title, onBack, subtitle = if (r.mine) "Your request" else "${r.from} asks for your voice", actions = { IconButton({ deleting = true }) { Icon(Icons.Rounded.Delete, "Delete the request") } }) { m ->
        PageColumns(m, {
            dubs.firstOrNull { it.id == r.dub }?.let { d -> Button({ onDub(d.id) }, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Icon(Icons.Rounded.Movie, null); Spacer(Modifier.width(8.dp)); Text("Watch the dub") } }
            joining?.takeIf { it.first == r.id }?.let { (_, p) -> Panel { Text("Putting the dub together", style = MaterialTheme.typography.titleMedium); LinearWavyProgressIndicator({ p }, Modifier.fillMaxWidth()) } }
            SectionTitle(if (r.mine) "Voices" else "Which voices are yours?")
            Stack(r.roles) { role, shape ->
                val by = r.answers.lastOrNull { role in it.roles }
                val c = voiceTint(role)
                val on = role in chosen
                Surface({ chosen = if (on) chosen - role else chosen + role }, Modifier.fillMaxWidth().semantics { contentDescription = r.clip.roleName(role) + if (on) ", chosen" else "" }, shape = shape, color = if (on) c.container else MaterialTheme.colorScheme.surfaceContainer, contentColor = if (on) c.onContainer else MaterialTheme.colorScheme.onSurface) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        if (by != null) Face(by.face, role, 44.dp) else Box(Modifier.size(44.dp).background(c.container, CircleShape), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Mic, null, tint = c.onContainer) }
                        val lines = r.clip.parts.count { it.role == role }
                        Column(Modifier.weight(1f)) { Text(r.clip.roleName(role), style = MaterialTheme.typography.titleMedium); Text("$lines ${if (lines == 1) "line" else "lines"}, " + (by?.let { "recorded by ${it.name}" } ?: "still open"), style = MaterialTheme.typography.bodySmall) }
                        Checkbox(on, null)
                    }
                }
            }
            Button({ model.record(r, chosen.toSet()); chosen = emptyList() }, enabled = chosen.isNotEmpty(), shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Icon(Icons.Rounded.Mic, null); Spacer(Modifier.width(8.dp)); Text(if (chosen.isEmpty()) "Tap the voices you want to record" else "Record ${chosen.size} ${if (chosen.size == 1) "voice" else "voices"}") }
        }, {
            if (r.mine) {
                SectionTitle("Send it to the others")
                Text("They open the file in Kowalski, record their voices, and send a file back to you.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button({ model.shareRequest(r) }, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Icon(Icons.Rounded.Share, null); Spacer(Modifier.width(8.dp)); Text("Send in a messaging app") }
                Surface(shape = corner(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) { SwitchRow("Offer it in this Wi-Fi", "It shows up on the stage of the others, and their recordings come back by themselves", Icons.Rounded.Wifi, offering == r.id) { if (it) model.offer(r) else model.withdraw() } }
                SectionTitle("What came back")
                FilledTonalButton({ open.launch("*/*") }, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth()) { Icon(Icons.Rounded.FileOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Open a recording you were sent") }
                for (a in r.answers) Panel { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Face(a.face, a.roles.min(), 44.dp); Column(Modifier.weight(1f)) { Text(a.name, style = MaterialTheme.typography.titleMedium); Text(a.roles.sorted().joinToString { r.clip.roleName(it) }, style = MaterialTheme.typography.bodySmall) }; IconButton({ model.posts.remove(r, a) }) { Icon(Icons.Rounded.Delete, "Remove the recording of ${a.name}") } } }
                if (r.answers.isNotEmpty() && (r.dub == null || dubs.none { it.id == r.dub })) OutlinedButton({ model.combine(r) }, enabled = joining == null, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth()) { Text(if (r.open.isEmpty()) "Put it together" else "Put it together without the rest") }
                if (r.open.isNotEmpty()) Text("With the last voice the dub is put together by itself.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else r.answers.firstOrNull()?.let { a ->
                SectionTitle(if (r.sent) "Handed in" else "Send it back")
                Button({ model.shareAnswer(r, a) }, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Icon(Icons.Rounded.Share, null); Spacer(Modifier.width(8.dp)); Text("Send in a messaging app") }
                FilledTonalButton({ model.handIn(r, a) }, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Wifi, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Hand in over this Wi-Fi") }
            }
        })
    }
    if (deleting) AlertDialog({ deleting = false }, title = { Text("Delete this request?") }, text = { Text("Its recordings go with it. A finished dub stays.") }, confirmButton = { TextButton({ deleting = false; if (offering == r.id) model.withdraw(); model.posts.delete(r) }) { Text("Delete") } }, dismissButton = { TextButton({ deleting = false }) { Text("Keep") } })
}
