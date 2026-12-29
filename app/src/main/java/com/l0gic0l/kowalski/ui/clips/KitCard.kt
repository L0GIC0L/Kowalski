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

import com.l0gic0l.kowalski.clip.Tool

fun megabytes(bytes: Long): String = "${(bytes + 500_000) / 1_000_000} MB"

/** Offers the auto kit where it is not there yet, and shows how it comes. Nothing once it is all there. */
@Composable
fun KitCard(model: AppModel) {
    val there by model.kit.there.collectAsStateWithLifecycle()
    val getting by model.kit.getting.collectAsStateWithLifecycle()
    val missing = Tool.entries.filter { it !in there }
    if (missing.isEmpty()) return
    val c = voiceTint(5)
    Surface(Modifier.fillMaxWidth(), shape = corner(28.dp), color = c.container, contentColor = c.onContainer) {
        Column(Modifier.padding(18.dp), Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                ShapeBadge(Icons.Rounded.AutoAwesome, Badge.SUNNY, c.strong, c.onStrong, size = 52.dp, active = getting != null)
                Column(Modifier.weight(1f)) {
                    Text("Get the auto kit", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Cuts the voices out, writes missing captions and finds out who speaks. It runs on this phone alone.", style = MaterialTheme.typography.bodyMedium)
                }
            }
            val g = getting
            if (g != null && g.trouble == null) {
                LinearWavyProgressIndicator({ g.part }, Modifier.fillMaxWidth(), color = c.strong, trackColor = c.onContainer.copy(alpha = 0.2f))
                Row(verticalAlignment = Alignment.CenterVertically) { Text("${(g.part * 100).toInt()}%", Modifier.weight(1f)); TextButton(model.kit::stop, colors = ButtonDefaults.textButtonColors(contentColor = c.onContainer)) { Text("Stop") } }
            } else {
                g?.trouble?.let { Text(it, fontWeight = FontWeight.Bold) }
                Button({ model.kit.fetch() }, shapes = ButtonDefaults.shapes(), colors = ButtonDefaults.buttonColors(c.strong, c.onStrong)) { Text("Download ${megabytes(missing.sumOf { it.bytes })}") }
            }
        }
    }
}
