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

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.l0gic0l.kowalski.game.*
import com.l0gic0l.kowalski.play.*
import kotlinx.coroutines.delay

/** New words for the player's own lines, with the clip at hand to see what fits. */
@Composable
fun WritePage(session: Session, s: Show, muse: Muse) {
    val seat = session.seat
    val clip = s.clip ?: return
    val mine = s.linesOf(seat.me)
    val video by session.video.collectAsStateWithLifecycle()
    val booth by session.booth.collectAsStateWithLifecycle()
    val place = rememberPlace(session.projector.takeIf { video != null })
    val done = s.player(seat.me)?.done == true
    val ready = museReady(muse)
    Column(Modifier.fillMaxSize()) {
    if (!keyboardUp) Crew(s, seat.me)
    Halves(Modifier.weight(1f), picture = {
        Picture(session.projector, Modifier.fillMaxWidth())
    }, controls = {
        SceneNote(s)
        if (mine.isEmpty()) Text("You have no lines this time. Enjoy the show.", style = MaterialTheme.typography.titleMedium)
        for (l in mine) {
            var text by rememberSaveable(s.round, l.id) { mutableStateOf(s.words[l.id].orEmpty()) }
            // Not every letter is worth a message to all phones.
            LaunchedEffect(text) { if (text != s.words[l.id].orEmpty()) { delay(350); seat.ask(Ask.Write(l.id, text)) } }
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("${clip.roleName(l.role)}, ${"%.1f".format((l.to - l.from) / 1000f)} seconds", style = MaterialTheme.typography.labelLarge, color = voiceTint(s.player(seat.me)?.seat ?: 0).strong); Text(l.read().ifBlank { "(no words)" }, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    IconButton({ session.watch(l) }) { Icon(Icons.Rounded.PlayArrow, "Watch this line") }
                }
                OutlinedTextField(text, { text = it.take(200) }, Modifier.fillMaxWidth(), placeholder = { Text("What do they say now?") }, shape = corner(16.dp), enabled = !done, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next))
                Fit(text, l)
                // A sound has no words to make up.
                if (ready && !done && !l.sound) Ideas("${s.round} ${l.id}", "Ideas for this line", { muse.lines(s, l, it) }, taken = text) { text = it }
            }
        }
        if (mine.isNotEmpty()) Button({ seat.ask(Ask.Done(!done)) }, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(if (done) "Wait, change something" else "Done writing") }
        Waiting(session, s, "Go on without the rest")
    })
    if (!keyboardUp) PlayBar(clip.length, clip.parts, { l -> s.player(s.cast[l.id])?.seat }, place, booth.doing == Doing.PLAYING, { if (booth.doing == Doing.PLAYING) session.stop() else session.watch(from = if (place.longValue >= clip.length - 300) 0 else place.longValue) }, enabled = video != null, strong = { s.cast[it.id] == seat.me }, onSeek = session::seek)
    }
}

/** Whether the words can be said in the time there is. */
@Composable
private fun Fit(text: String, l: Line) {
    if (text.isBlank()) return
    // About fifteen letters a second is brisk but clear.
    val part = text.length / ((l.to - l.from) / 1000f * 15f)
    val (words, color) = when { part > 1.4f -> "Too long, you will have to rush" to MaterialTheme.colorScheme.error; part > 1f -> "Tight, speak fast" to MaterialTheme.colorScheme.tertiary; part < 0.4f -> "Short, take your time" to MaterialTheme.colorScheme.onSurfaceVariant; else -> "Fits well" to MaterialTheme.colorScheme.primary }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { LinearProgressIndicator({ (part / 1.4f).coerceIn(0f, 1f) }, Modifier.weight(1f), color = color); Text(words, style = MaterialTheme.typography.labelMedium, color = color) }
}
