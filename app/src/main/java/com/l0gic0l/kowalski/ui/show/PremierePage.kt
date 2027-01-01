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

import android.os.Build
import com.l0gic0l.kowalski.game.*
import com.l0gic0l.kowalski.play.*
import kotlinx.coroutines.delay
import kotlin.random.Random

/** The host puts the voices together. */
@Composable
fun MixPage(session: Session, s: Show) {
    val b by session.booth.collectAsStateWithLifecycle()
    val trouble = s.trouble ?: b.trouble
    Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        if (trouble == null) ContainedLoadingIndicator(Modifier.size(140.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (p in s.players.filter { it.id in s.cast.values }) Face(p.face, p.seat, 48.dp) }
        Text(if (trouble == null) "Putting everybody's voices into the clip" else "That did not work", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        if (trouble != null) TroubleCard(trouble, if (session.seat.hosting) "Again" else null, session::mixAgain)
        if (trouble != null && session.seat.hosting) TextButton({ session.seat.ask(Ask.Lobby) }) { Text("Back to the lobby") }
    }
}

private val CHEERS = listOf("\uD83D\uDE02", "\uD83D\uDC4F", "\uD83D\uDD25", "\u2764\uFE0F", "\uD83D\uDE31", "\uD83C\uDF45")
private val PARTY = listOf("\uD83C\uDF89", "\uD83C\uDF1F", "\uD83C\uDF8A", "\uD83C\uDF39")
private class Flying(val emoji: String, val x: Float, val id: Long)

/** The finished dub on all phones at once, and after it the votes and the points. */
@Composable
fun PremierePage(model: AppModel, session: Session, s: Show) {
    val seat = session.seat
    val clip = s.clip ?: return
    val dub by session.dub.collectAsStateWithLifecycle()
    val b by session.booth.collectAsStateWithLifecycle()
    val place = rememberPlace(session.projector.takeIf { dub != null })
    val flying = remember { mutableStateListOf<Flying>() }
    fun fly(e: String) { if (flying.size < 40) flying += Flying(e, Random.nextFloat() * 0.8f + 0.1f, System.nanoTime() + Random.nextInt(1000)) }
    LaunchedEffect(seat) { seat.cheers.collect(::fly) }
    val festive = decorativeMotion()
    LaunchedEffect(s.curtain) { if (s.curtain && festive) repeat(30) { fly(PARTY[it % PARTY.size]); delay(110) } }
    Halves(picture = {
        Picture(session.projector, Modifier.fillMaxWidth()) {
            if (dub == null) ContainedLoadingIndicator(Modifier.size(80.dp))
            for (f in flying) key(f.id) { Flight(f) { flying.remove(f) } }
        }
        if (s.phase == Phase.SCREEN) ReadAlong(clip.parts, { s.said(it) }, { l -> s.player(s.cast[l.id])?.let { "${it.face} ${it.name}" } }, { l -> s.player(s.cast[l.id])?.seat ?: 0 }, { false }, place, hidden = s.rules.script == ScriptMode.IMPROVISE)
        if (s.outtakes == null) Timeline(clip.length, clip.parts, { l -> s.player(s.cast[l.id])?.seat }, place)
    }, controls = {
        b.trouble?.let { TroubleCard(it) }
        val on = s.cue?.on == true
        val late = s.present.filter { !it.seated }
        if (s.phase == Phase.SCREEN && s.cue == null) Text(if (late.isEmpty()) "Curtain up!" else "It begins once all have the dub. Waiting for ${late.joinToString { if (it.id == seat.me) "you" else it.name }}.", style = MaterialTheme.typography.titleMedium)
        if (seat.hosting && s.outtakes == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button({ session.screen(!on || session.projector.ended) }, enabled = dub != null, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f).heightIn(min = 56.dp)) { Icon(if (on) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(8.dp)); Fitting(if (on) "Pause" else if (s.cue == null) "Begin now" else "Play") }
            FilledTonalIconButton({ session.screen(true, 0) }, enabled = dub != null, modifier = Modifier.size(56.dp), shapes = IconButtonDefaults.shapes()) { Icon(Icons.Rounded.Replay, "From the start") }
        } 
        when (s.phase) {
            Phase.SCREEN -> {
                val tick = rememberTick()
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    for (e in CHEERS) FilledTonalIconButton({
                        tick(); fly(e)
                        val t = place.longValue
                        val last = clip.parts.lastOrNull { t in it.from..it.to + 1_500 }
                        // While two speak, chance decides whom it is for.
                        seat.ask(Ask.Cheer(e, clip.parts.filter { it === last || last != null && it.meets(last) && t in it.from..it.to }.randomOrNull()?.let { s.cast[it.id] }))
                    }, modifier = Modifier.size(52.dp), shapes = IconButtonDefaults.shapes()) { Text(e, fontSize = 24.sp) }
                }
                Text("A cheer goes to whoever is speaking.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (s.surprise.isNotEmpty()) Text("Surprise effects are in this one.", style = MaterialTheme.typography.bodyMedium)
                if (seat.hosting) OutlinedButton({ session.screen(false); seat.ask(Ask.Next(seat.now())) }, enabled = s.cue != null, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth()) { Text(if (s.present.size >= 3 && s.cast.values.toSet().size >= 2) "On to the votes" else "On to the results") }
            }
            Phase.VOTE -> Votes(session, s)
            else -> if (s.curtain) Ceremony(model, session, s) else Results(model, session, s)
        }
    })
}

@Composable
private fun BoxScope.Flight(f: Flying, onGone: () -> Unit) {
    val at = remember { Animatable(0f) }
    LaunchedEffect(Unit) { at.animateTo(1f, tween(1_800, easing = LinearOutSlowInEasing)); onGone() }
    BoxWithConstraints(Modifier.matchParentSize()) { Text(f.emoji, Modifier.graphicsLayer { translationX = constraints.maxWidth * f.x; translationY = constraints.maxHeight * (0.85f - at.value * 0.85f); alpha = 1 - at.value; val z = 0.7f + at.value; scaleX = z; scaleY = z }, fontSize = 32.sp) }
}

@Composable
private fun Votes(session: Session, s: Show) {
    val mine = s.votes[session.seat.me]
    Text("Who was the best? You cannot vote for yourself.", style = MaterialTheme.typography.titleMedium)
    Stack(s.players.filter { it.id in s.cast.values && it.id != session.seat.me }) { p, shape ->
        val c = voiceTint(p.seat)
        Surface({ session.seat.ask(Ask.Vote(p.id)) }, Modifier.fillMaxWidth(), shape = shape, color = if (mine == p.id) c.container else MaterialTheme.colorScheme.surfaceContainer) { Box(Modifier.padding(14.dp)) { PersonRow(p) { if (mine == p.id) Icon(Icons.Rounded.HowToVote, "Your vote", tint = c.strong) } } }
    }
    Text("${s.votes.size} of ${s.present.size} have voted", color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (session.seat.hosting && s.votes.isNotEmpty()) OutlinedButton({ session.seat.ask(Ask.Next(session.seat.now())) }, shapes = ButtonDefaults.shapes()) { Text("Count the votes") }
}

@Composable
private fun Results(model: AppModel, session: Session, s: Show) {
    val mine by session.saved.collectAsStateWithLifecycle()
    // First, so that the next round is one tap away.
    if (session.seat.hosting) {
        Button({ session.seat.ask(Ask.Lobby) }, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Next clip") }
        OutlinedButton({ session.seat.ask(Ask.Again(Random.nextLong(), session.seat.now())) }, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth()) { Text(if (s.players.size > 1) "Same clip, new roles" else "Same clip again") }
        if (Referee.canEnd(s)) OutlinedButton({ session.seat.ask(Ask.Curtain(true)) }, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth()) { Icon(Icons.Rounded.EmojiEvents, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("End the evening") }
    } else Text("The host opens the next round.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (s.players.size > 1) {
        Stack(s.players.sortedByDescending { it.points }) { p, shape ->
            Surface(Modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.surfaceContainer) { Box(Modifier.padding(14.dp)) { PersonRow(p) { Text("+${p.gained}", color = MaterialTheme.colorScheme.onSurfaceVariant); RollingText("${p.points}", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)) } } }
        }
        for ((title, who) in Referee.awards(s)) Row(Modifier.padding(horizontal = 8.dp)) { Text(title, Modifier.weight(1f)); Text(s.player(who)?.name.orEmpty(), fontWeight = FontWeight.Bold) }
    }
    if (s.outs.isNotEmpty()) Panel {
        val from = Reel.pieces(s).mapNotNull { s.player(it.player) }.distinct()
        Text("Outtakes", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text("${s.outs.size} ${if (s.outs.size == 1) "take" else "takes"} that did not make it, given away by ${from.map { if (it.id == session.seat.me) "you" else it.name }.let { n -> if (n.size < 2) n.joinToString() else n.dropLast(1).joinToString() + " and " + n.last() }}.")
        if (session.seat.hosting) FilledTonalButton({ session.showOuttakes(s.outtakes == null) }, enabled = s.reel, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth()) {
            Icon(if (s.outtakes == null) Icons.Rounded.TheaterComedy else Icons.Rounded.Stop, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if (!s.reel) "They are being cut" else if (s.outtakes == null) "Show the outtakes" else "Back to the results")
        } else Text(if (!s.reel) "They are being cut." else if (s.outtakes == null) "The host can show them." else "They are on now.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    mine?.let { mine -> Panel {
        Text("The dub is on your shelf", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ model.shareDub(mine) }, shapes = ButtonDefaults.shapes()) { Icon(Icons.Rounded.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Share") }
            if (Build.VERSION.SDK_INT >= 29) FilledTonalButton({ model.saveDub(mine) }, shapes = ButtonDefaults.shapes()) { Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Gallery") }
        }
    } }
}
