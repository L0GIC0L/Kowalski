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

import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.grid.items

/** The clips on the phone. */
@Composable
fun ClipsScreen(model: AppModel, onAdd: () -> Unit, onClip: (Clip) -> Unit) {
    val clips by model.shelf.clips.collectAsStateWithLifecycle()
    val away by model.shelf.away.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    PageScaffold("Clips", null, subtitle = if (clips.isEmpty()) null else "Tap one to edit its script", floating = {
        ExtendedFloatingActionButton(onClick = onAdd, icon = { Icon(Icons.Rounded.Add, null) }, text = { Text("New clip") })
    }) { m ->
        LazyVerticalGrid(GridCells.Adaptive(168.dp), m.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) { KitCard(model) }
            if (clips.isEmpty() && away.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Empty(Icons.Rounded.ContentCut, "No clips yet", "Cut up to five minutes out of a YouTube video. The script is written for you.", "Make the first one", onAdd) }
            items(clips, key = { it.id }) { c -> ClipCard(model, c, Modifier.animateItem()) { onClip(c) } }
            if (away.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Column { SectionTitle("From your backup"); Text("The scripts are here. Tap a clip to fetch its video again.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
            items(away, key = { "away-${it.id}" }) { c ->
                val making = busy?.takeIf { it.first == c.id }?.second
                Column(Modifier.animateItem(), Arrangement.spacedBy(6.dp)) {
                    ClipCard(model, c, Modifier.alpha(if (making != null) 1f else 0.7f)) { model.bring(c) }
                    if (making != null) { Text(making.step.label + (making.part?.let { ": ${(it * 100).toInt()}%" } ?: ""), Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelMedium); LinearWavyProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) }
                    else TextButton({ model.shelf.delete(c) }) { Text("Forget it") }
                }
            }
        }
    }
}

@Composable
fun ClipCard(model: AppModel, clip: Clip, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    Surface(onClick, modifier.pressScale(touch), shape = corner(24.dp), color = MaterialTheme.colorScheme.surfaceContainer, interactionSource = touch) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9)) { Poster(model.shelf.poster(clip), clip.picture, clip.title, Modifier.fillMaxSize()); LengthMark(clip.length, Modifier.align(Alignment.BottomEnd)) }
            Column(Modifier.padding(12.dp)) {
                Text(clip.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${clip.parts.size} lines, ${clip.roles.size} ${if (clip.roles.size == 1) "voice" else "voices"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
