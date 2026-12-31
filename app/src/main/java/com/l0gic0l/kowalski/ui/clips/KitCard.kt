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
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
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

/** Offers the auto kit where it is not there yet, and shows how an old one moves. Nothing once it is all there. */
@Composable
fun KitCard(model: AppModel) {
    val there by model.kit.there.collectAsStateWithLifecycle()
    val moving by model.kit.moving.collectAsStateWithLifecycle()
    val missing = Tool.entries.filter { it !in there }
    if (missing.isEmpty() && moving == null) return
    // It may arrive while the card is on the screen.
    LifecycleStartEffect(model) { val job = lifecycleScope.launch { model.kit.watch() }; onStopOrDispose { job.cancel() } }
    KitCard(missing.sumOf { it.bytes }, moving, model.kit.home, model::openTritomite)
}

/** [missing] is in bytes, [moving] says how far the old kit is on its way, and [home] whether Tritomite is there. */
@Composable
internal fun KitCard(missing: Long, moving: Float?, home: Boolean, onOpen: () -> Unit) {
    val c = voiceTint(5)
    Surface(Modifier.fillMaxWidth(), shape = corner(28.dp), color = c.container, contentColor = c.onContainer) {
        Column(Modifier.padding(18.dp), Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                ShapeBadge(Icons.Rounded.AutoAwesome, Badge.SUNNY, c.strong, c.onStrong, size = 52.dp, active = moving != null)
                Column(Modifier.weight(1f)) {
                    Text(if (moving != null) "Moving the auto kit" else "Get the auto kit", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        if (moving != null) "It goes to Tritomite, where your other apps can use it too. Nothing is downloaded again."
                        else "Cuts the voices out, writes missing captions and finds out who speaks. It is kept in Tritomite, an app that all your apps can share, and runs on this phone alone.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (moving != null) {
                LinearWavyProgressIndicator({ moving }, Modifier.fillMaxWidth(), color = c.strong, trackColor = c.onContainer.copy(alpha = 0.2f))
                Text("${(moving * 100).toInt()}%")
            } else {
                Button(onOpen, shapes = ButtonDefaults.shapes(), colors = ButtonDefaults.buttonColors(c.strong, c.onStrong)) { Text(if (home) "Get ${megabytes(missing)} in Tritomite" else "Get Tritomite") }
            }
        }
    }
}
