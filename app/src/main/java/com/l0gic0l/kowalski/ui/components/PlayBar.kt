package com.l0gic0l.kowalski.ui.components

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
import com.l0gic0l.kowalski.ui.expressive.*
import com.l0gic0l.kowalski.ui.motion.*
import com.l0gic0l.kowalski.ui.theme.*
import androidx.compose.foundation.layout.Arrangement
import kotlinx.coroutines.delay
import com.l0gic0l.kowalski.sound.Drop

/**
 * The bar at the very bottom of a page with a clip: plays, shows and moves the place in it. While something is [working]
 * it says so, and how far that is, if [part] is known.
 */
@Composable
fun PlayBar(
    length: Long, lines: List<Line>, turn: (Line) -> Int?, place: LongState, playing: Boolean, onPlay: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    strong: (Line) -> Boolean = { true }, wave: FloatArray = FloatArray(0), drops: List<Drop> = emptyList(), working: String? = null, part: Float? = null, onSeek: ((Long) -> Unit)?,
) = Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
    Column(Modifier.windowInsetsPadding(bottomInsets).padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(6.dp)) {
        AnimatedVisibility(working != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Text(working.orEmpty(), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                if (part != null) LinearWavyProgressIndicator({ part }, Modifier.weight(1f)) else LinearWavyProgressIndicator(Modifier.weight(1f))
                if (part != null) Text("${(part * 100).toInt()}%", style = MaterialTheme.typography.labelLarge)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledIconButton(onPlay, enabled = enabled, modifier = Modifier.size(48.dp), shapes = IconButtonDefaults.shapes()) { Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play") }
            Timeline(length, lines, turn, place, Modifier.weight(1f), strong, wave, drops, if (enabled) onSeek else null)
            Column(horizontalAlignment = Alignment.End) {
                // The whole time is measured too, so that the bar does not twitch with every digit.
                Text(fineClock(place.longValue.coerceAtMost(length)), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Text(fineClock(length), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
