package com.l0gic0l.kowalski.ui.show

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.l0gic0l.kowalski.game.Ask
import com.l0gic0l.kowalski.game.Player
import com.l0gic0l.kowalski.game.Referee
import com.l0gic0l.kowalski.game.Show
import com.l0gic0l.kowalski.play.Session
import com.l0gic0l.kowalski.ui.AppModel
import com.l0gic0l.kowalski.ui.components.*
import com.l0gic0l.kowalski.ui.expressive.*
import com.l0gic0l.kowalski.ui.motion.decorativeMotion
import kotlinx.coroutines.delay

/** The end of the evening: a podium, who took which honor most often, and everything that was played. */
@Composable
internal fun Ceremony(model: AppModel, session: Session, s: Show) {
    val standings = Referee.standings(s)
    Podium(standings.take(3), session.seat.me)
    if (standings.size > 3) Stack(standings.drop(3)) { (place, p), shape ->
        Surface(Modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.surfaceContainer) { Box(Modifier.padding(14.dp)) { PersonRow(p) { Text("$place.", color = MaterialTheme.colorScheme.onSurfaceVariant); Text("${p.points}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) } } }
    }
    for ((title, who, times) in Referee.honors(s)) Row(Modifier.padding(horizontal = 8.dp)) { Text(title, Modifier.weight(1f)); Text(s.player(who)?.name.orEmpty() + if (times > 1) ", $times times" else "", fontWeight = FontWeight.Bold) }
    if (session.seat.hosting) {
        Button({ session.seat.ask(Ask.Lobby) }, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Play on") }
        OutlinedButton({ session.seat.ask(Ask.Fresh) }, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth()) { Text("New evening") }
        Text("A new evening keeps everybody here and begins with no points.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Panel {
        Text("Tonight's bill", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        s.bill.forEachIndexed { i, act ->
            val most = act.gained.values.maxOrNull()
            val best = act.gained.filterValues { it == most }.keys.singleOrNull()?.let(s::player)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${i + 1}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(act.title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (best != null) Text("${best.face} ${best.name}", fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        Text("The dubs of this evening are kept together under Dubs, where you can watch them in a row.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FilledTonalButton({ model.shareWords(Referee.words(s)) }, shapes = ButtonDefaults.shapes()) { Icon(Icons.Rounded.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Share the evening") }
    }
}

/** The first three on steps, the winner in the middle. The third rises first. */
@Composable
private fun Podium(top: List<Pair<Int, Player>>, me: String) = Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.Bottom) {
    for (i in listOf(1, 0, 2)) top.getOrNull(i)?.let { (place, p) -> key(p.id) { Step(place, p, p.id == me, (top.size - 1 - i) * 550L, Modifier.weight(1f, fill = false).widthIn(max = 140.dp).fillMaxWidth()) } }
}

@Composable
private fun Step(place: Int, p: Player, mine: Boolean, wait: Long, modifier: Modifier) {
    val c = voiceTint(p.seat)
    val moves = decorativeMotion()
    val up = remember { Animatable(if (moves) 0f else 1f) }
    LaunchedEffect(Unit) { if (moves) { delay(wait); up.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessLow)) } }
    val name = if (mine) "You" else p.name
    Column(modifier.clearAndSetSemantics { contentDescription = "Place $place: $name, ${p.points} points" }, horizontalAlignment = Alignment.CenterHorizontally) {
        Face(p.face, p.seat, if (place == 1) 72.dp else 56.dp, active = place == 1)
        Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 6.dp))
        // The step has its full height from the start, so that nothing below it moves.
        val height = when (place) { 1 -> 132.dp; 2 -> 100.dp; else -> 76.dp }
        Box(Modifier.fillMaxWidth().height(height), Alignment.BottomCenter) {
            Box(Modifier.fillMaxWidth().height(height * up.value.coerceIn(0f, 1f)).background(c.container, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 8.dp, bottomEnd = 8.dp)))
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("$place", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Black, color = c.onContainer)
                Text("${p.points}", style = MaterialTheme.typography.titleMedium, color = c.onContainer)
            }
        }
    }
}
