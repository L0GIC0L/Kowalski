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

import kotlinx.coroutines.delay

/** The script of a clip, by hand: who says what, and when. Every change is kept at once. */
@Composable
fun EditorScreen(model: AppModel, id: String, onBack: () -> Unit, onAsk: (Clip) -> Unit, onPlay: (Clip) -> Unit) {
    val clips by model.shelf.clips.collectAsStateWithLifecycle()
    val clip = clips.firstOrNull { it.id == id }
    if (clip == null) { LaunchedEffect(Unit) { onBack() }; return }
    val busy by model.busy.collectAsStateWithLifecycle()
    val working = busy?.takeIf { it.first == id }?.second
    val projector = rememberProjector()
    val place = rememberPlace(projector)
    var playing by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    // The clip can be heard as it came, or as it will be behind a dub.
    var under by rememberSaveable { mutableStateOf(false) }
    var mixing by remember { mutableStateOf(false) }
    var then by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    val bed = working == null && model.hasBed(clip)
    LaunchedEffect(id, under, if (under) clip.lines.map { listOf(it.from, it.to, it.role, it.behind) } else null, if (under) clip.original else null, if (under) bed else null) {
        val at = projector.position
        if (!under) projector.load(model.shelf.video(clip))
        else {
            playing = null
            mixing = true
            // While the edge of a line is being moved there is no need to do it for every step.
            try { delay(300); projector.load(model.shelf.video(clip), model.behind(clip), again = true) }
            catch (e: java.io.IOException) { under = false; model.tell("This clip has no sound that could be played") }
            finally { mixing = false }
        }
        projector.seek(at)
        then?.let { playing = it; then = null }
    }
    LaunchedEffect(playing) {
        val (from, to) = playing ?: run { projector.pause(); return@LaunchedEffect }
        projector.seek(from); projector.play()
        while (projector.position < to && !projector.ended) delay(30)
        playing = null
    }
    var open by rememberSaveable { mutableStateOf<Int?>(null) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val kit by model.kit.there.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(false) }
    // The time by which the script was changed last, to be able to take the changes back.
    val before = remember { mutableStateListOf<Clip>() }
    var changed by remember { mutableLongStateOf(0L) }
    // Typing, or a button that is held, is one change to take back and not fifty.
    fun save(c: Clip) { val now = android.os.SystemClock.uptimeMillis(); if (now - changed > 700 || before.isEmpty()) before += clip; changed = now; if (before.size > 50) before.removeAt(0); model.save(c) }
    fun change(line: Line, f: Line.() -> Line) = save(clip.copy(lines = clip.lines.map { if (it.id == line.id) it.f() else it }))

    PageScaffold(clip.title, onBack, subtitle = "${clip.parts.size} lines, ${clock(clip.length)}. Changes are saved at once.", typing = keyboardUp, actions = {
        IconButton({ changed = 0; before.removeLastOrNull()?.let(model::save) }, enabled = before.isNotEmpty()) { Icon(Icons.AutoMirrored.Rounded.Undo, "Undo") }
        Box {
            IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Rename") }, { menu = false; naming = true }, leadingIcon = { Icon(Icons.Rounded.Edit, null) })
                DropdownMenuItem({ Text("Write the script again") }, { menu = false; before += clip; open = null; model.rewrite(clip) }, leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null) })
                if (com.l0gic0l.kowalski.clip.Tool.SOUNDS in kit) DropdownMenuItem({ Text("Find screams, laughs and the like") }, { menu = false; before += clip; model.findSounds(clip) }, leadingIcon = { Icon(Icons.Rounded.GraphicEq, null) })
                DropdownMenuItem({ Text("Empty script, only timing") }, { menu = false; open = null; save(clip.copy(lines = Script.blank(clip.length, clip.roles.size))) }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.NoteAdd, null) })
                if (clip.link != null) DropdownMenuItem({ Text("Share as preset") }, { menu = false; model.sharePreset(clip) }, leadingIcon = { Icon(Icons.Rounded.Share, null) })
                DropdownMenuItem({ Text("Delete") }, { menu = false; deleting = true }, leadingIcon = { Icon(Icons.Rounded.Delete, null) })
            }
        }
    }, bottomBar = {
        if (!keyboardUp) PlayBar(
            clip.length, clip.lines, { if (it.dubbed) it.role else null }, place, playing != null, { playing = if (playing != null) null else (if (projector.ended) 0 else place.longValue) to Long.MAX_VALUE },
            enabled = working == null && !mixing, strong = { open == null || it.id == open }, working = working?.step?.label ?: if (mixing) "Mixing what is behind the dub" else null, part = working?.part,
        ) { at -> val on = playing; projector.seek(at); if (on != null) playing = at to Long.MAX_VALUE }
    }) { m ->
        if (working != null) { Column(m) { MakingSteps(working) }; return@PageScaffold }
        Halves(m, picture = {
            Picture(projector, Modifier.fillMaxWidth())
        }, controls = {
            Button({ onPlay(clip) }, enabled = clip.parts.isNotEmpty(), shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Icon(Icons.Rounded.TheaterComedy, null); Spacer(Modifier.width(8.dp)); Text("Dub this clip") }
            FilledTonalButton({ onAsk(clip) }, enabled = clip.parts.isNotEmpty(), shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth()) { Icon(Icons.AutoMirrored.Rounded.Send, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Ask others for their voices") }
            if (clip.original == Original.REMOVE && !model.hasBed(clip)) KitCard(model)
            ConnectedChoice(listOf("Script", "Voices", "Clip sound"), tab) { tab = it }
            if (tab == 1) Voices(clip, ::save)
            if (tab == 2) {
                Panel {
                    Text("The original voices", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    ConnectedChoice(Original.entries.map { it.label }, clip.original.ordinal) { save(clip.copy(original = Original.entries[it])) }
                    Text(clip.original.about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val there by model.kit.there.collectAsStateWithLifecycle()
                    if (clip.original == Original.REMOVE && !model.hasBed(clip)) {
                        if (com.l0gic0l.kowalski.clip.Tool.VOICES in there) FilledTonalButton({ model.mute(clip) }, shapes = ButtonDefaults.shapes()) { Text("Take the voices out now") }
                        else Text("The auto kit is not on this phone, so lines are muted instead.", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Panel {
                    Text("Hear the clip", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    ConnectedChoice(listOf("As it came", "Behind a dub"), if (under) 1 else 0) { under = it == 1 }
                    Text(if (under) "This is what stays under your voices. Where the old ones still shine through, block that part out or turn it down." else "With its own voices.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton({ val more = Script.cover(clip, place.longValue); save(more); tab = 0; open = more.lines.firstOrNull { l -> clip.lines.none { it.id == l.id } }?.id }, shapes = ButtonDefaults.shapes()) { Icon(Icons.AutoMirrored.Rounded.VolumeOff, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Block out a part at ${fineClock(place.longValue / 100 * 100)}") }
                }
            }
            if (tab == 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("Script", Modifier.weight(1f))
                    fun add(sound: Boolean) {
                        val more = Script.add(clip, place.longValue, sound)
                        if (more == null) model.tell("Every voice speaks here already") else { save(more); open = more.lines.firstOrNull { l -> clip.lines.none { it.id == l.id } }?.id }
                    }
                    TextButton({ add(true) }) { Icon(Icons.Rounded.GraphicEq, null, Modifier.size(20.dp)); Spacer(Modifier.width(4.dp)); Text("Sound") }
                    TextButton({ add(false) }) { Icon(Icons.Rounded.Add, null); Text("Line at ${fineClock(place.longValue / 100 * 100)}") }
                }
                Stack(clip.lines) { l, shape ->
                    LineRow(clip, l, shape, open == l.id, last = !Script.merges(clip, l.id), onOpen = { open = if (open == l.id) null else l.id; playing = null; projector.seek(l.from) }, onPlay = { playing = l.from to l.to }, onBehind = { n -> if (under && n == l.behind) playing = l.from to l.to else { then = l.from to l.to; under = true; if (n != l.behind) change(l) { copy(behind = n) } } }, onChange = { f -> change(l, f) },
                        onSplit = { save(Script.split(clip, l.id)) }, onMerge = { save(Script.merge(clip, l.id)) }, onTogether = { val more = Script.together(clip, l.id); if (more == null) model.tell("Every voice speaks here already") else { save(more); open = more.lines.firstOrNull { n -> clip.lines.none { it.id == n.id } }?.id } }, onDelete = { open = null; save(clip.copy(lines = clip.lines.filter { it.id != l.id })) }, here = { place.longValue })
                }
            }
            Spacer(Modifier.height(24.dp))
        })
    }
    if (deleting) AlertDialog({ deleting = false }, title = { Text("Delete this clip?") }, text = { Text("Dubs that were made of it stay.") }, confirmButton = { TextButton({ deleting = false; model.shelf.delete(clip) }) { Text("Delete") } }, dismissButton = { TextButton({ deleting = false }) { Text("Keep") } })
    if (naming) { var title by rememberSaveable { mutableStateOf(clip.title) }; AlertDialog({ naming = false }, title = { Text("Name of the clip") }, text = { OutlinedTextField(title, { title = it.take(100) }, shape = corner(18.dp)) }, confirmButton = { TextButton({ naming = false; save(clip.copy(title = title.trim())) }, enabled = title.isNotBlank()) { Text("Save") } }, dismissButton = { TextButton({ naming = false }) { Text("Cancel") } }) }
}

/** How many voices there are, and what they are called. */
@Composable
private fun Voices(clip: Clip, save: (Clip) -> Unit) = Panel {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Voices", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        FilledTonalIconButton({ save(Script.voices(clip, clip.roles.size - 1)) }, enabled = clip.roles.size > 1) { Icon(Icons.Rounded.Remove, "One voice less") }
        RollingText("${clip.roles.size}", Modifier.padding(horizontal = 14.dp))
        FilledTonalIconButton({ save(Script.voices(clip, clip.roles.size + 1)) }, enabled = clip.roles.size < Clip.MOST_ROLES) { Icon(Icons.Rounded.Add, "One voice more") }
    }
    clip.roles.forEachIndexed { i, name ->
        var text by remember(clip.id, clip.roles.size, name) { mutableStateOf(name) }
        val c = voiceTint(i)
        OutlinedTextField(text, { t -> text = t.take(24); if (t.isNotBlank()) save(clip.copy(roles = clip.roles.mapIndexed { n, r -> if (n == i) text else r })) }, Modifier.fillMaxWidth(), singleLine = true, shape = corner(16.dp),
            leadingIcon = { Box(Modifier.size(24.dp).background(c.strong, rememberMorphingShape(MaterialShapes.Cookie6Sided))) }, trailingIcon = { val n = clip.lines.count { it.role == i }; Text("$n ${if (n == 1) "line" else "lines"}", Modifier.padding(end = 14.dp), style = MaterialTheme.typography.labelMedium) })
    }
}

@Composable
private fun LineRow(clip: Clip, l: Line, shape: Shape, open: Boolean, last: Boolean, onOpen: () -> Unit, onPlay: () -> Unit, onBehind: (Int) -> Unit, onChange: (Line.() -> Line) -> Unit, onSplit: () -> Unit, onMerge: () -> Unit, onTogether: () -> Unit, onDelete: () -> Unit, here: () -> Long) {
    val c = if (l.dubbed) voiceTint(l.role) else Tint(MaterialTheme.colorScheme.outline, MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant)
    Surface(Modifier.fillMaxWidth(), shape = shape, color = if (open) c.container else MaterialTheme.colorScheme.surfaceContainer, contentColor = if (open) c.onContainer else MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.animateContentSize()) {
            Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Close" else "Edit", onClick = onOpen).padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(6.dp).height(40.dp).background(c.strong, CircleShape))
                Column(Modifier.weight(1f)) {
                    Text("${if (l.cover) "Only the clip's sound" else clip.roleName(l.role)}  ${fineClock(l.from)}", style = MaterialTheme.typography.labelMedium, color = if (open) c.onContainer else c.strong)
                    Text(if (l.cover) (if (l.behind == 0) "(blocked out)" else "(${l.behind} % as loud)") else l.read().ifBlank { "(no words)" }, maxLines = if (open) 6 else 2, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onPlay) { Icon(Icons.Rounded.PlayArrow, "Play this line") }
            }
            if (open) Column(Modifier.comesIntoView().padding(start = 14.dp, end = 14.dp, bottom = 10.dp), Arrangement.spacedBy(10.dp)) {
                // What is typed must not wait for the script to be saved and to come back.
                var text by remember(l.id) { mutableStateOf(l.text) }
                if (!l.cover) OutlinedTextField(text, { text = it.take(300); onChange { copy(text = text) } }, Modifier.fillMaxWidth(), label = { Text(if (l.sound) "Which sound" else "Words") }, shape = corner(16.dp))
                if (!l.cover) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    clip.roles.forEachIndexed { i, r -> FilterChip(l.role == i, { onChange { copy(role = i) } }, { Text(r) }) }
                    FilterChip(!l.dubbed, { onChange { copy(role = Line.ORIGINAL) } }, { Text("Original voice") })
                }
                BehindSlider(l.behind, onDone = onBehind)
                if (!l.cover) FilterChip(l.sound, { onChange { copy(sound = !sound) } }, { Text("A sound, no words") }, leadingIcon = { Icon(if (l.sound) Icons.Rounded.Check else Icons.Rounded.GraphicEq, null, Modifier.size(18.dp)) })
                Edge("Starts", l.from, { d -> onChange { copy(from = (from + d).coerceIn(0, to - Clip.SHORTEST)) } }) { onChange { copy(from = here().coerceIn(0, to - Clip.SHORTEST)) } }
                Edge("Ends", l.to, { d -> onChange { copy(to = (to + d).coerceIn(from + Clip.SHORTEST, clip.length)) } }) { onChange { copy(to = here().coerceIn(from + Clip.SHORTEST, clip.length)) } }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val colors = ButtonDefaults.textButtonColors(contentColor = c.onContainer)
                    TextButton(onSplit, enabled = l.to - l.from >= Clip.SHORTEST * 2, colors = colors) { Icon(Icons.AutoMirrored.Rounded.CallSplit, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Split") }
                    TextButton(onMerge, enabled = !last, colors = colors) { Icon(Icons.AutoMirrored.Rounded.CallMerge, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Join next") }
                    TextButton(onTogether, colors = colors) { Icon(Icons.Rounded.Group, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add a voice") }
                    TextButton(onDelete, colors = colors) { Icon(Icons.Rounded.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Delete") }
                }
            }
        }
    }
}

@Composable
private fun Edge(name: String, at: Long, onMove: (Long) -> Unit, onHere: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
    val less = remember { MutableInteractionSource() }
    val more = remember { MutableInteractionSource() }
    FilledTonalIconButton(rememberHold(less) { onMove(-100) }, interactionSource = less) { Icon(Icons.Rounded.Remove, "$name a tenth earlier") }
    Text(fineClock(at), Modifier.padding(horizontal = 6.dp), fontWeight = FontWeight.Bold)
    FilledTonalIconButton(rememberHold(more) { onMove(100) }, interactionSource = more) { Icon(Icons.Rounded.Add, "$name a tenth later") }
    TextButton(onHere) { Text("Here") }
}
