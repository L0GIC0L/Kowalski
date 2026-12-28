package com.l0gic0l.kowalski.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
import com.l0gic0l.kowalski.BuildConfig
import com.l0gic0l.kowalski.clip.Tool
import com.l0gic0l.kowalski.ui.clips.KitCard
import com.l0gic0l.kowalski.ui.clips.megabytes

/** Everything that can be set, on one page. */
@Composable
fun SettingsScreen(model: AppModel) {
    val p by model.prefs.collectAsStateWithLifecycle()
    val there by model.kit.there.collectAsStateWithLifecycle()
    fun set(f: UiPrefs.() -> UiPrefs) = model.app.prefs.change(f)
    var clearing by remember { mutableStateOf(false) }

    val home by produceState<String?>(null, p.folder) { value = withContext(Dispatchers.IO) { model.app.keeper.folderName() } }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(model::chooseFolder) }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { model.openPack(it, onClip = {}, onRequest = {}) } }
    PageScaffold("Settings", null) { m ->
        PageColumns(m, {
            Rows("Recording", 0f, listOf(
                { ChoiceRow("Hear the clip while you record", if (p.guide == Guide.ALWAYS) "Without headphones the microphone hears it too" else null, Icons.Rounded.Headphones, Guide.entries.map { it.label }, p.guide.ordinal) { set { copy(guide = Guide.entries[it]) } } },
                {
                    Column {
                        RowFrame("Move every recording", "For Bluetooth headphones, whose sound comes late", Icons.Rounded.Timer) { Text(if (p.nudge == 0) "Off" else "${p.nudge} ms", fontWeight = FontWeight.Bold) }
                        Slider(p.nudge.toFloat(), { v -> set { copy(nudge = (v / 10).toInt() * 10) } }, valueRange = -400f..400f, modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 8.dp).semantics { contentDescription = "Move every recording" })
                    }
                },
                { SwitchRow("Sound from every phone", "At the premiere. Off, only the host's phone is heard.", Icons.Rounded.Speaker, p.everyPhone) { set { copy(everyPhone = it) } } },
            ))
            Rows("Clips", 60f, listOf(
                { SwitchRow("Use YouTube captions", "Off, the caption writer always listens for itself", Icons.Rounded.ClosedCaption, p.captions) { set { copy(captions = it) } } },
                { SwitchRow("Sharper pictures", "720p instead of 480p. Takes longer to fetch.", Icons.Rounded.Hd, p.sharp) { set { copy(sharp = it) } } },
                { ActionRow("Update yt-dlp", "If videos no longer arrive. It also looks for itself every week.", Icons.Rounded.SystemUpdateAlt) { model.updateYouTube() } },
            ))
            Rows("Copies", 90f, listOfNotNull(
                { SwitchRow("Export finished dubs", if (home != null) "Each one goes to $home" else if (Build.VERSION.SDK_INT >= 29) "Each one goes to Movies/Kowalski" else "Choose a folder for them below", Icons.Rounded.SaveAlt, p.export) { set { copy(export = it) } } },
                { ActionRow(if (home != null) "Folder: $home" else "Choose a folder", if (home != null) "Dubs and an up to date backup of your clips are there. Tap to change it." else if (p.folder != null) "The last one is gone. Choose it again." else "For dubs, and a backup of your clips after every change", Icons.Rounded.Folder) { choose.launch(null) } },
                if (home != null) ({ ActionRow("Back up now", "Links, lines and timing. YouTube videos are fetched again when needed.", Icons.Rounded.Backup) { model.backUpNow() } }) else null,
                { ActionRow("Send a backup", "To your cloud storage or another phone", Icons.Rounded.Share) { model.shareBackup() } },
                { ActionRow("Bring a backup back", "Clips that are here already stay as they are", Icons.Rounded.Restore) { restore.launch("*/*") } },
                if (p.folder != null) ({ ActionRow("Forget the folder", "What is in it stays there", Icons.Rounded.FolderOff) { model.app.keeper.forget() } }) else null,
            ))
            SectionTitle("Auto kit")
            KitCard(model)
            if (there.isNotEmpty()) Rows(null, 120f, Tool.entries.filter { it in there }.map { t -> @Composable { RowFrame(t.label, t.about, Icons.Rounded.CheckCircle, active = true) } } + { ActionRow("Delete the auto kit", "Frees about ${megabytes(there.sumOf { it.bytes })}", Icons.Rounded.Delete) { clearing = true } })
        }, {
            Rows("Look", 200f, listOfNotNull(
                { ChoiceRow("Theme", null, Icons.Rounded.DarkMode, listOf("System", "Light", "Dark"), p.theme.ordinal) { set { copy(theme = ThemeMode.entries[it]) } } },
                { SwitchRow("Black background", "In the dark theme", Icons.Rounded.Contrast, p.pureBlack) { set { copy(pureBlack = it) } } },
                if (Build.VERSION.SDK_INT >= 31) ({ SwitchRow("Wallpaper colors", null, Icons.Rounded.Wallpaper, p.dynamicColor) { set { copy(dynamicColor = it) } } }) else null,
                { AccentRow(p.accent, p.customHue, !p.dynamicColor || Build.VERSION.SDK_INT < 31, { set { copy(accent = it) } }) { set { copy(customHue = it) } } },
                { ChoiceRow("Palette", null, Icons.Rounded.Palette, PaletteStyle.entries.map { it.label }, p.palette.ordinal) { set { copy(palette = PaletteStyle.entries[it]) } } },
                { ChoiceRow("Contrast", null, Icons.Rounded.Tonality, Contrast.entries.map { it.label }, p.contrast.ordinal) { set { copy(contrast = Contrast.entries[it]) } } },
                { ChoiceRow("Corners", null, Icons.Rounded.RoundedCorner, Corners.entries.map { it.label }, p.corners.ordinal) { set { copy(corners = Corners.entries[it]) } } },
                { ChoiceRow("Badges", null, Icons.Rounded.Interests, IconShape.entries.map { it.label }, p.iconShape.ordinal) { set { copy(iconShape = IconShape.entries[it]) } } },
                { ChoiceRow("Behind the stage", null, Icons.Rounded.Curtains, Backdrop.entries.map { it.label }, p.backdrop.ordinal) { set { copy(backdrop = Backdrop.entries[it]) } } },
            ))
            Rows("Motion", 280f, listOf(
                { SwitchRow("Reduce motion", null, Icons.Rounded.MotionPhotosOff, p.reduceMotion) { set { copy(reduceMotion = it) } } },
                { ChoiceRow("Style", null, Icons.Rounded.Animation, MotionStyle.entries.map { it.label }, p.motion.ordinal) { set { copy(motion = MotionStyle.entries[it]) } } },
                { ChoiceRow("Speed", null, Icons.Rounded.Speed, MotionSpeed.entries.map { it.label }, p.motionSpeed.ordinal) { set { copy(motionSpeed = MotionSpeed.entries[it]) } } },
                { ChoiceRow("Pages open with", null, Icons.Rounded.Layers, ScreenTransition.entries.map { it.label }, p.transition.ordinal) { set { copy(transition = ScreenTransition.entries[it]) } } },
                { ChoiceRow("Vibration", null, Icons.Rounded.Vibration, HapticStrength.entries.map { it.label }, p.haptics.ordinal) { set { copy(haptics = HapticStrength.entries[it]) } } },
            ))
            Rows("About", 320f, listOf(
                { ActionRow("Share the log", "What the app did and what went wrong. It is sent nowhere by itself.", Icons.AutoMirrored.Rounded.Article) { model.shareLog() } },
                { RowFrame("Kowalski ${BuildConfig.VERSION_NAME}", "No server, no account, no tracking. Free software under the GPL 3.", Icons.Rounded.Info) },
            ))
        })
    }
    if (clearing) AlertDialog({ clearing = false }, title = { Text("Delete the auto kit?") }, text = { Text("Your clips stay as they are. New ones get no automatic captions or voice removal.") }, confirmButton = { TextButton({ clearing = false; model.kit.delete() }) { Text("Delete") } }, dismissButton = { TextButton({ clearing = false }) { Text("Keep") } })
}

@Composable
private fun Rows(title: String?, turn: Float, rows: List<@Composable () -> Unit>) = CompositionLocalProvider(LocalPageTint provides tint(turn)) {
    Column {
        if (title != null) SectionTitle(title)
        Stack(rows) { row, shape -> Surface(Modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.surfaceContainer) { row() } }
    }
}
