package com.l0gic0l.kowalski.ui.home

import com.l0gic0l.kowalski.post.Request
import com.l0gic0l.kowalski.ui.post.Requests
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

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.lifecycle.compose.LifecycleStartEffect

val FACES = listOf("\uD83D\uDC27", "\uD83E\uDD8A", "\uD83D\uDC38", "\uD83D\uDC19", "\uD83E\uDD84", "\uD83D\uDC3C", "\uD83E\uDD96", "\uD83D\uDC35", "\uD83E\uDD89", "\uD83D\uDC2F", "\uD83D\uDC14", "\uD83D\uDC28", "\uD83D\uDC3A", "\uD83D\uDC22", "\uD83D\uDC1D", "\uD83D\uDC7D", "\uD83E\uDD16", "\uD83D\uDC7B", "\uD83E\uDDD9", "\uD83E\uDD21", "\uD83E\uDD20", "\uD83D\uDE0E", "\uD83D\uDE3C", "\uD83D\uDC80")

/** Where shows are opened and joined. */
@Composable
fun StageScreen(model: AppModel, onClips: () -> Unit, onRequest: (Request) -> Unit, onAdd: () -> Unit, onClip: (Clip) -> Unit, onDub: (Dub) -> Unit) {
    val prefs by model.prefs.collectAsStateWithLifecycle()
    val dubs by model.shelf.dubs.collectAsStateWithLifecycle()
    val clips by model.shelf.clips.collectAsStateWithLifecycle()
    val rooms by model.app.finder.found.collectAsStateWithLifecycle()
    val vpn by model.vpn.collectAsStateWithLifecycle(false)
    var profile by rememberSaveable { mutableStateOf(false) }
    var code by rememberSaveable { mutableStateOf(false) }
    LifecycleStartEffect(model) { model.app.finder.look(model.app.scope); model.app.nearby.look(model.app.scope); onStopOrDispose { model.app.finder.rest(); model.app.nearby.rest() } }
    PageScaffold("Kowalski", null, subtitle = "Dub it together", clear = true, actions = {
        Surface(onClick = { profile = true }, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.padding(end = 8.dp)) {
            Row(Modifier.padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Face(prefs.face, 0, 32.dp); Text(prefs.name.ifEmpty { "Your name" }, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
        }
    }) { m ->
        val unfinished by model.unfinished.collectAsStateWithLifecycle(emptyList())
        PageColumns(m, {
            for (d in unfinished.take(3)) Surface({ model.goOn(d) }, Modifier.fillMaxWidth(), shape = corner(28.dp), color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer) {
                Row(Modifier.padding(start = 18.dp, top = 12.dp, bottom = 12.dp, end = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Mic, null)
                    Column(Modifier.weight(1f)) { Text("Go on recording", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Text("${d.clip.title}: ${d.takes.size} of ${d.of} lines", style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    IconButton({ model.drop(d) }) { Icon(Icons.Rounded.Close, "Throw these recordings away") }
                }
            }
            BigCard("Host a show", "Pick a clip. Up to 8 phones join over your Wi-Fi.", Icons.Rounded.TheaterComedy, voiceTint(0)) { model.host(alone = false) }
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Join a show", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    FilledTonalButton({ code = true }, shapes = ButtonDefaults.shapes()) { Icon(Icons.Rounded.Dialpad, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Code") }
                }
                if (rooms.isEmpty()) Row(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    LoadingIndicator(Modifier.size(40.dp))
                    Text("Looking for shows on this network. All phones have to be on the same Wi-Fi or hotspot.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (vpn) TroubleCard("A VPN is on. If you cannot find or join a show, turn it off.")
                Stack(rooms) { r, shape ->
                    Surface(onClick = { model.join(r.address, r.port) }, shape = shape, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Icon(Icons.Rounded.MeetingRoom, null, tint = MaterialTheme.colorScheme.primary); Text(r.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); Icon(Icons.AutoMirrored.Rounded.ArrowForward, null) }
                    }
                }
            }
        }, {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallCard("Solo take", if (clips.isEmpty()) "Make a clip first" else "All voices are yours", Icons.Rounded.Mic, voiceTint(1), sideShape(0, 2), Modifier.weight(1f)) { if (clips.isEmpty()) onClips() else model.host(alone = true) }
                SmallCard("Clip maker", "${clips.size} ${if (clips.size == 1) "clip" else "clips"} on this phone", Icons.Rounded.ContentCut, voiceTint(2), sideShape(1, 2), Modifier.weight(1f), onClips)
            }
            Requests(model, onRequest, onAdd, onClip, onClips)
            if (dubs.isNotEmpty()) {
                SectionTitle("Fresh from the booth")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) { items(dubs.take(8), { it.id }) { d -> DubCard(model, d, Modifier.width(220.dp)) { onDub(d) } } }
            } else Panel {
                Text("How it goes", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                listOf("Cut a clip out of a YouTube video" to Icons.Rounded.ContentCut, "Share out the voices and record them" to Icons.Rounded.Mic, "Watch the dub on every phone at once" to Icons.Rounded.Movie, "Cheer, vote and go again" to Icons.Rounded.EmojiEvents).forEachIndexed { i, (t, icon) ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { val c = voiceTint(i); ShapeBadge(icon, Badge.COOKIE, c.container, c.onContainer, size = 38.dp); Text(t) }
                }
            }
        })
    }
    if (profile || prefs.name.isEmpty() && code) ProfileSheet(prefs, onClose = { profile = false; if (prefs.name.isEmpty()) code = false }) { name, face -> model.app.prefs.change { copy(name = name, face = face) } }
    else if (code) CodeDialog({ code = false }) { t -> model.join(t).also { if (it) code = false } }
}

@Composable
private fun BigCard(title: String, about: String, icon: androidx.compose.ui.graphics.vector.ImageVector, c: Tint, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    Surface(onClick, Modifier.fillMaxWidth().pressScale(touch, 0.97f), shape = corner(32.dp), color = c.strong, contentColor = c.onStrong, interactionSource = touch) {
        Row(Modifier.padding(22.dp), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
            ShapeBadge(icon, Badge.PUFFY, c.container, c.onContainer, size = 84.dp)
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) { Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold); Text(about) }
        }
    }
}

@Composable
private fun SmallCard(title: String, about: String, icon: androidx.compose.ui.graphics.vector.ImageVector, c: Tint, shape: Shape, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick, modifier, shape = shape, color = c.container, contentColor = c.onContainer) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            ShapeBadge(icon, Badge.CLOVER, c.strong, c.onStrong, size = 48.dp)
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(about, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Who the person is to the others. */
@Composable
fun ProfileSheet(prefs: UiPrefs, onClose: () -> Unit, onSave: (String, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(prefs.name) }
    var face by rememberSaveable { mutableStateOf(prefs.face) }
    ModalBottomSheet(onClose) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
            Face(face, 0, 96.dp)
            OutlinedTextField(name, { name = it.take(20) }, Modifier.fillMaxWidth(), label = { Text("Your name") }, singleLine = true, shape = corner(18.dp), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (f in FACES) Surface(onClick = { face = f }, shape = if (f == face) rememberMorphingShape(MaterialShapes.Cookie9Sided) else CircleShape, color = if (f == face) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest) { Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Text(f, fontSize = 24.sp) } }
            }
            Button({ onSave(name.trim(), face); onClose() }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = name.isNotBlank(), shapes = ButtonDefaults.shapes()) { Text("Save") }
        }
    }
}

@Composable
private fun CodeDialog(onClose: () -> Unit, onJoin: (String) -> Boolean) {
    var text by rememberSaveable { mutableStateOf("") }
    var wrong by remember { mutableIntStateOf(0) }
    fun go() { if (!onJoin(text)) wrong++ }
    AlertDialog(onClose, confirmButton = { Button(::go, enabled = text.length == 7, shapes = ButtonDefaults.shapes()) { Text("Join") } }, dismissButton = { TextButton(onClose) { Text("Cancel") } }, title = { Text("Code of the show") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("It is on the host's screen. Your camera can also scan the square code there.")
            OutlinedTextField(text, { t -> text = t.uppercase().filter { it.isLetterOrDigit() }.take(7); wrong = 0 }, Modifier.fillMaxWidth().shaking(wrong), singleLine = true, isError = wrong > 0, supportingText = { Text(if (wrong > 0) "No show has that code" else "7 letters and digits") }, shape = corner(18.dp),
                textStyle = MaterialTheme.typography.headlineMedium.copy(letterSpacing = 4.sp, textAlign = TextAlign.Center), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { go() }))
        }
    })
}
