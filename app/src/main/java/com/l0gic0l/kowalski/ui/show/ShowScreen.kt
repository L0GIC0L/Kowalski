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

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import com.l0gic0l.kowalski.game.*
import androidx.lifecycle.compose.LifecycleStartEffect
import com.l0gic0l.kowalski.play.Doing
import com.l0gic0l.kowalski.play.Session
import com.l0gic0l.kowalski.post.Desk
import kotlinx.coroutines.delay

/** A show from the lobby to the points. Covers the whole app while it lasts. */
@Composable
fun ShowScreen(model: AppModel, session: Session, onNewClip: () -> Unit) {
    val seat = session.seat
    val show by seat.show.collectAsStateWithLifecycle()
    val trouble by seat.trouble.collectAsStateWithLifecycle()
    val over by seat.over.collectAsStateWithLifecycle()
    var leaving by rememberSaveable { mutableStateOf(false) }
    fun leave() { if (model.inTheMiddle) leaving = true else model.leave() }
    BackHandler { leave() }
    val activity = LocalActivity.current
    DisposableEffect(activity) { activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) } }

    // Nobody records a phone that is in a pocket.
    LifecycleStartEffect(session) { onStopOrDispose { if (session.booth.value.doing.let { it == Doing.COUNTING || it == Doing.RECORDING || it == Doing.PLAYING }) session.stop() } }

    val s = show
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            over -> Column(Modifier.fillMaxSize().safeDrawingPadding(), Arrangement.Center) { Empty(Icons.Rounded.Curtains, "The show is over", trouble ?: "The host has closed it.", "Back to the stage", model::leave) }
            s == null || s.player(seat.me) == null -> Column(Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                ContainedLoadingIndicator(Modifier.size(120.dp))
                Text("Knocking on the door", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                trouble?.let { Text(it, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                OutlinedButton(model::leave, shapes = ButtonDefaults.shapes()) { Text("Cancel") }
            }
            else -> PageScaffold(titleOf(s), ::leave, subtitle = s.clip?.title?.takeIf { s.phase != Phase.LOBBY }, typing = keyboardUp, actions = { Deadline(s, seat::now) }) { m ->
                Column(m.fillMaxSize()) {
                    AnimatedVisibility(trouble != null) { Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { TroubleCard(trouble.orEmpty()) } }
                    AnimatedContent(s.phase, Modifier.weight(1f), transitionSpec = { (fadeIn(tween(260, 80)) + scaleIn(tween(320, 80), 0.94f)) togetherWith fadeOut(tween(120)) }, label = "phase") { phase ->
                        Box(Modifier.fillMaxSize()) {
                            when (phase) {
                                Phase.LOBBY -> if (seat is Desk) Arriving(s) else LobbyPage(model, session, s, onNewClip)
                                Phase.WRITE -> WritePage(session, s)
                                Phase.RECORD -> BoothPage(session, s)
                                Phase.MIX -> MixPage(session, s)
                                Phase.SCREEN, Phase.VOTE, Phase.RESULTS -> PremierePage(model, session, s)
                            }
                        }
                    }
                }
            }
        }
    }
    if (leaving) AlertDialog({ leaving = false }, title = { Text(if (seat.hosting) "Close the show?" else "Leave the show?") }, text = { Text(if (seat.hosting) "It ends for everybody." else "What you have recorded in this round is lost.") }, confirmButton = { TextButton({ leaving = false; model.leave() }) { Text(if (seat.hosting) "Close it" else "Leave") } }, dismissButton = { TextButton({ leaving = false }) { Text("Stay") } })
}

/** While the clip of a request is on its way. */
@Composable
private fun Arriving(s: Show) = Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    val p = s.players.first()
    if (p.part > 0) CircularWavyProgressIndicator({ p.part }, Modifier.size(96.dp)) else ContainedLoadingIndicator(Modifier.size(96.dp))
    Text(if (p.part > 0) "Fetching the clip: ${(p.part * 100).toInt()}%" else "Asking for the clip", style = MaterialTheme.typography.titleMedium)
    p.trouble?.let { TroubleCard(it) }
}

private fun titleOf(s: Show) = when (s.phase) {
    Phase.LOBBY -> s.name
    Phase.WRITE -> "Write your lines"
    Phase.RECORD -> "Recording booth"
    Phase.MIX -> "Cutting the tape"
    Phase.SCREEN -> "Premiere"
    Phase.VOTE -> "Best performance"
    Phase.RESULTS -> "Final bow"
}

/** The time that is left of a phase. */
@Composable
private fun Deadline(s: Show, now: () -> Long) {
    val until = s.until ?: return
    var left by remember(until) { mutableLongStateOf(until - now()) }
    LaunchedEffect(until) { while (true) { left = until - now(); delay(250) } }
    val late = left < 15_000
    Surface(Modifier.padding(end = 12.dp), shape = CircleShape, color = if (late) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer) {
        RollingText(if (left > 0) clock(left + 999) else "Time is up", Modifier.padding(horizontal = 14.dp, vertical = 6.dp), style = MaterialTheme.typography.titleMedium)
    }
}

/** Who is done and who is not, and the host's button that goes on without the rest. */
@Composable
fun Waiting(session: Session, s: Show, action: String) {
    // Alone there is nobody to wait for.
    if (s.working.size < 2 && s.waiting.all { it.id == session.seat.me }) return
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) { Text("${s.working.count { it.done }} of ${s.working.size} done", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); if (s.player(session.seat.me)?.done == true && s.waiting.isNotEmpty()) LoadingIndicator(Modifier.size(32.dp)) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (p in s.players.filter { it.id in s.cast.values }) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Box { Face(p.face, p.seat, 52.dp, active = p.done, faded = !p.here); if (p.done) Icon(Icons.Rounded.CheckCircle, "Done", Modifier.align(Alignment.BottomEnd).background(MaterialTheme.colorScheme.surface, CircleShape).size(20.dp), tint = MaterialTheme.colorScheme.primary) }
                Text(p.name, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
        val enough = s.phase != Phase.RECORD || s.working.any { it.done }
        if (session.seat.hosting && s.waiting.any { it.id != session.seat.me } && enough) OutlinedButton({ session.seat.ask(Ask.Next(session.seat.now())) }, shapes = ButtonDefaults.shapes()) { Text(action) }
    }
}
