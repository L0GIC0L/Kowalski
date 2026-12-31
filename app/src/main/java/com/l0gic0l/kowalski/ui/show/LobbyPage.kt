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
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.l0gic0l.kowalski.game.*
import com.l0gic0l.kowalski.play.Session
import com.l0gic0l.kowalski.ui.clips.ClipCard

private val MINUTES = listOf(0, 1, 2, 3, 5)

/** Everybody gathers, the host picks a clip and the rules, and each phone gets the clip. */
@Composable
fun LobbyPage(model: AppModel, session: Session, s: Show, onNewClip: () -> Unit) {
    val seat = session.seat
    val code by model.code.collectAsStateWithLifecycle()
    val vpn by model.vpn.collectAsStateWithLifecycle(false)
    val unreachable by model.unreachable.collectAsStateWithLifecycle()
    // After a round the host comes here to pick the next clip, so that is what opens.
    var choosing by rememberSaveable { mutableStateOf(seat.hosting && s.round > 0) }
    // Asked while there is time, and not when the others are recording already.
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(s.clip != null) { if (s.clip != null && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.RECORD_AUDIO) }
    val clips by model.shelf.clips.collectAsStateWithLifecycle()
    val alone = seat.hosting && code == null && !unreachable && s.players.size == 1
    Column {
        PageColumns(Modifier.weight(1f), {
            code?.let { CodeCard(it) }
            if (seat.hosting && code != null && s.players.size == 1 && vpn) TroubleCard("A VPN is on. If the others cannot join, turn it off on this phone.")
            if (unreachable) TroubleCard("Nobody can join yet: this phone is in no Wi-Fi. Connect to one, or open a hotspot and let the others join that.")
            ClipChoice(model, session, s) { if (clips.isEmpty()) onNewClip() else choosing = true }
            SceneCard(model.muse, seat, s)
            if (seat.hosting) Wishes(model, session, s) { }
            if (s.clip != null && s.rules.casting == Casting.ROLES && s.players.size > 1) Roles(session, s)
        }, {
            if (!alone) Players(session, s)
            // Guests first want to see who is there.
            if (!seat.hosting) Wishes(model, session, s) { if (clips.none { it.link != null }) onNewClip() else choosing = true }
            if (seat.hosting) RulesCard(s, alone) { seat.ask(Ask.Set(it)) } else Panel {
                Text("Rules of this round", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                for ((a, b) in listOf(s.rules.casting.label to s.rules.casting.about, s.rules.script.label to s.rules.script.about, "Effects: ${s.rules.effects.label}" to s.rules.effects.about, if (s.rules.turns) "In turns" to "One after the other, and you hear who came before you" else "All at once" to "Nobody hears the others before the premiere")) Column { Text(a, style = MaterialTheme.typography.titleSmall); Text(b, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        })
        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().windowInsetsPadding(bottomInsets).padding(16.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                val missing = s.present.filter { !it.ready }
                val words = when {
                    s.clip == null -> if (seat.hosting) "Pick a clip first" else "The host picks a clip"
                    s.clip.parts.isEmpty() -> "This clip has no lines to dub"
                    missing.isNotEmpty() -> "Waiting for the clip on ${missing.joinToString { it.name }}"
                    !seat.hosting -> "Ready. The host starts the show."
                    else -> "Start the show"
                }
                if (seat.hosting) Button({ seat.ask(Ask.Start(kotlin.random.Random.nextLong(), seat.now())) }, enabled = Referee.canStart(s), shapes = ButtonDefaults.shapes(), modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(min = 56.dp)) { Fitting(words, style = MaterialTheme.typography.titleMedium) }
                if (seat.hosting && missing.isNotEmpty() && Referee.canStartWithout(s)) TextButton({ seat.ask(Ask.Start(kotlin.random.Random.nextLong(), seat.now(), without = true)) }) { Text("Start without ${missing.joinToString { it.name }}") }
                if (!seat.hosting) Text(words, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            }
        }
    }
    if (choosing) ModalBottomSheet({ choosing = false }) {
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Row(verticalAlignment = Alignment.CenterVertically) { Text(if (seat.hosting) "Which clip?" else "Suggest a clip", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold); FilledTonalButton({ choosing = false; onNewClip() }, shapes = ButtonDefaults.shapes()) { Text("New clip") } } }
            items(clips.filter { seat.hosting || it.link != null }.chunked(2)) { row -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { for (c in row) ClipCard(model, c, Modifier.weight(1f)) { model.choose(c); choosing = false }; if (row.size == 1) Spacer(Modifier.weight(1f)) } }
        }
    }
}

@Composable
private fun CodeCard(code: String) {
    val c = voiceTint(0)
    var large by rememberSaveable { mutableStateOf(false) }
    Surface(onClick = { large = !large }, modifier = Modifier.fillMaxWidth(), shape = corner(28.dp), color = c.container, contentColor = c.onContainer) {
        Row(Modifier.padding(16.dp).animateContentSize(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            if (!large) Column(Modifier.weight(1f)) {
                Text("Code to join", style = MaterialTheme.typography.labelLarge)
                Text("${code.take(3)} ${code.drop(3)}", style = MaterialTheme.typography.headlineLarge.copy(letterSpacing = 3.sp), fontWeight = FontWeight.Black, maxLines = 1, softWrap = false)
                Text("Same Wi-Fi or hotspot. Or scan the square.", style = MaterialTheme.typography.bodySmall)
            }
            Square("kowalski://join/$code", if (large) Modifier.weight(1f).aspectRatio(1f) else Modifier.size(104.dp))
        }
    }
}

/** A QR code, always dark on light so that every camera reads it. */
@Composable
private fun Square(text: String, modifier: Modifier) {
    val bits = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2)) }
    Canvas(modifier.clip(corner(16.dp)).background(Color.White).semantics { contentDescription = "Square code to scan" }) {
        val u = size.width / bits.width
        for (y in 0 until bits.height) for (x in 0 until bits.width) if (bits[x, y]) drawRect(Color.Black, Offset(x * u, y * u), Size(u + 0.5f, u + 0.5f))
    }
}

@Composable
private fun ClipChoice(model: AppModel, session: Session, s: Show, onChoose: () -> Unit) {
    val clip = s.clip
    val host = session.seat.hosting
    if (clip == null) { Panel { if (host) Empty(Icons.Rounded.Movie, "What shall we dub?", "Pick a clip from this phone or cut a new one.", "Pick a clip", onChoose) else Empty(Icons.Rounded.Movie, "No clip yet", "The host is choosing.") }; return }
    Surface(Modifier.fillMaxWidth(), shape = corner(28.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9)) { Poster(model.shelf.poster(clip), clip.picture, clip.title, Modifier.fillMaxSize()); LengthMark(clip.length, Modifier.align(Alignment.BottomEnd)) }
            Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(clip.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${clip.parts.size} lines, ${clip.roles.size} voices. ${if (clip.original == Original.KEEP) "Original stays quietly" else if (s.bed) "Original voices are cut out" else "Original is muted under each line"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (host) FilledTonalButton(onChoose, shapes = ButtonDefaults.shapes()) { Text("Change") }
            }
        }
    }
    if (clip.link == null && host && s.players.size > 1) Text("This clip is not from YouTube, so the others get it from your phone.", Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** What guests would like to play next. The host takes one with a touch. */
@Composable
private fun Wishes(model: AppModel, session: Session, s: Show, onSuggest: () -> Unit) {
    val seat = session.seat
    val busy by model.busy.collectAsStateWithLifecycle()
    if (seat.hosting && s.wishes.isEmpty()) return
    Panel {
        Text("Suggestions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        for ((id, clip) in s.wishes) {
            val making = busy?.takeIf { it.first == clip.id }?.second
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.width(104.dp).aspectRatio(16f / 9).clip(corner(14.dp))) { Poster(model.shelf.poster(clip), clip.picture, clip.title, Modifier.fillMaxSize()); LengthMark(clip.length, Modifier.align(Alignment.BottomEnd)) }
                    Column(Modifier.weight(1f)) {
                        Text(clip.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(if (id == seat.me) "Your suggestion" else "From ${s.player(id)?.name ?: "a guest"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (seat.hosting) FilledTonalButton({ model.grant(clip) }, enabled = busy == null, shapes = ButtonDefaults.shapes()) { Text("Play") }
                    else if (id == seat.me) IconButton({ seat.ask(Ask.Wish(null)) }) { Icon(Icons.Rounded.Close, "Take your suggestion back") }
                }
                if (making != null) { Text(making.step.label, style = MaterialTheme.typography.labelMedium); making.part?.let { p -> LinearWavyProgressIndicator({ p }, Modifier.fillMaxWidth()) } ?: LinearWavyProgressIndicator(Modifier.fillMaxWidth()) }
            }
        }
        if (!seat.hosting) {
            if (s.wishes.isEmpty()) Text("Know a good one? The host sees it and can play it with one touch.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton(onSuggest, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Lightbulb, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if (seat.me in s.wishes) "Suggest another" else "Suggest a clip") }
        }
    }
}

/** Each player may ask for characters. Those that nobody wants are shared out. */
@Composable
private fun Roles(session: Session, s: Show) = Panel {
    Text("Who plays whom?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    val me = session.seat.me
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        s.clip?.roles.orEmpty().forEachIndexed { i, name ->
            val who = s.player(s.claims[i])
            val c = voiceTint(i)
            FilterChip(who != null, { session.seat.ask(Ask.Claim(i, who == null)) }, { Text(name) }, enabled = who == null || who.id == me, leadingIcon = { if (who != null) Text(who.face) else Icon(Icons.Rounded.PersonAdd, null, Modifier.size(18.dp)) }, colors = FilterChipDefaults.filterChipColors(selectedContainerColor = c.container, selectedLabelColor = c.onContainer, disabledSelectedContainerColor = c.container.copy(alpha = 0.6f)))
        }
    }
    Text("What nobody picks is shared out evenly.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Players(session: Session, s: Show) = Panel {
    val host = session.seat.hosting
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${s.players.size} of ${Show.MOST_PLAYERS} players", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (host) FilledTonalIconToggleButton(s.locked, { session.seat.ask(Ask.Lock(it)) }) { Icon(if (s.locked) Icons.Rounded.Lock else Icons.Rounded.LockOpen, if (s.locked) "Let others in" else "Let nobody else in") }
    }
    for (p in s.players) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Face(p.face, p.seat, 52.dp, part = if (s.clip == null) null else p.part)
        Column(Modifier.weight(1f)) {
            Text(p.name + if (p.id == session.seat.me) " (you)" else "", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(p.trouble ?: when { s.clip == null -> if (p.id == s.host) "Host" else "Here"; p.ready -> "Has the clip"; else -> "Getting the clip: ${(p.part * 100).toInt()}%" }, style = MaterialTheme.typography.bodySmall, color = if (p.trouble != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (p.points > 0) Text("${p.points}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        if (host && p.id != session.seat.me) IconButton({ session.seat.ask(Ask.Kick(p.id)) }) { Icon(Icons.Rounded.PersonRemove, "Send ${p.name} out") }
    }
    if (s.clip != null) s.player(session.seat.me)?.trouble?.let { FilledTonalButton({ session.fetch(s.clip) }, shapes = ButtonDefaults.shapes()) { Text("Try the download again") } }
}

@Composable
private fun RulesCard(s: Show, alone: Boolean, set: (Rules) -> Unit) = Panel {
    val r = s.rules
    @Composable fun <T> pick(title: String, all: List<T>, now: T, label: (T) -> String, about: String?, on: (T) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        ConnectedChoice(all.map(label), all.indexOf(now), perRow = 5) { on(all[it]) }
        if (about != null) Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text("Rules", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    if (!alone) pick("Casting", Casting.entries, r.casting, { it.label }, r.casting.about) { set(r.copy(casting = it)) }
    if (!alone) pick("Recording", listOf(false, true), r.turns, { if (it) "In turns" else "All at once" }, if (r.turns) "One after the other, and you hear who came before you" else "Nobody waits, and nobody hears the others before the premiere") { set(r.copy(turns = it)) }
    pick("Script", ScriptMode.entries, r.script, { it.label }, r.script.about) { set(r.copy(script = it)) }
    pick("Voice effects", EffectMode.entries, r.effects, { it.label }, r.effects.about) { set(r.copy(effects = it)) }
    if (!alone) pick("Time to record", MINUTES, r.minutes, { if (it == 0) "Any" else "$it min" }, null) { set(r.copy(minutes = it)) }
}
