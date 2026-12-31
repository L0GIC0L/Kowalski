package com.l0gic0l.kowalski.ui.settings

import androidx.compose.foundation.layout.Box
import com.l0gic0l.kowalski.ui.components.NoiseSlider
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.l0gic0l.kowalski.BuildConfig
import com.l0gic0l.kowalski.clip.Tool
import com.l0gic0l.kowalski.data.*
import com.l0gic0l.kowalski.ui.AppModel
import com.l0gic0l.kowalski.ui.clips.KitCard
import com.l0gic0l.kowalski.ui.clips.megabytes
import com.l0gic0l.kowalski.ui.components.MiddleSlider

/** One setting. The search looks through [title] and [words]. */
internal class SettingRow(val title: String, val words: String, val content: @Composable () -> Unit)

internal class SettingGroup(val title: String?, val rows: List<SettingRow>)

/** One page of Settings. [turn] is how far round the color wheel its colors are from the theme's own. */
internal class SettingPage(val id: String, val title: String, val icon: ImageVector, val turn: Float, val groups: List<SettingGroup>)

/** What rows ask of the screen they are on. */
internal class SettingsActions(val folder: () -> Unit = {}, val restore: () -> Unit = {}, val openKit: () -> Unit = {}, /** Whether the model that has ideas is there. */ val writes: Boolean = false, val openWriter: () -> Unit = {}, val reset: () -> Unit = {}, val browse: (String) -> Unit = {})

private class Rows(private val change: (UiPrefs.() -> UiPrefs) -> Unit) {
    val list = mutableListOf<SettingRow>()

    fun row(title: String, words: String = "", content: @Composable () -> Unit) { list += SettingRow(title, words, content) }
    /** [about] is for the search; only what a person must know before a touch is [said] below the title. */
    fun switch(title: String, about: String?, icon: ImageVector, on: Boolean, enabled: Boolean = true, said: String? = null, set: UiPrefs.(Boolean) -> UiPrefs) = row(title, about.orEmpty() + said.orEmpty()) { SwitchRow(title, said, icon, on, enabled) { v -> change { set(v) } } }
    fun <T> pick(title: String, about: String?, icon: ImageVector, options: List<T>, now: T, label: (T) -> String, said: String? = null, set: UiPrefs.(T) -> UiPrefs) =
        row(title, about.orEmpty() + " " + options.joinToString(" ", transform = label)) { ChoiceRow(title, said, icon, options.map(label), options.indexOf(now)) { i -> change { set(options[i]) } } }
    fun action(title: String, about: String?, icon: ImageVector, onClick: () -> Unit) = row(title, about.orEmpty()) { ActionRow(title, about, icon, onClick) }
}

private const val IDEAS = "Thinks of scenes and silly lines for your shows"

/** Everything that can be set, by page. [there] is what the phone has of the auto kit, and [home] the name of the folder for copies. */
internal fun settingsPages(p: UiPrefs, model: AppModel, there: Set<Tool> = emptySet(), home: String? = null, act: SettingsActions = SettingsActions()): List<SettingPage> {
    fun group(title: String?, rows: Rows.() -> Unit) = SettingGroup(title, Rows { f -> model.app.prefs.change(f) }.apply(rows).list)
    val new = Build.VERSION.SDK_INT >= 31
    return listOf(
        SettingPage("recording", "Recording", Icons.Rounded.Mic, 0f, listOf(
            group("In the booth") {
                pick("Hear the clip while you record", "Sound, headphones, microphone", Icons.Rounded.Headphones, Guide.entries, p.guide, { it.label }, if (p.guide == Guide.ALWAYS) "Without headphones the microphone hears it too" else null) { copy(guide = it) }
                switch("Play each line first", "Original, before you record, listen, watch", Icons.Rounded.Movie, p.playFirst, said = "You hear the original, then you choose when to record") { copy(playFirst = it) }
                row("Take out background noise", "Noise cancellation, hiss, fan, microphone, clean") { Box(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) { NoiseSlider(p.clean) { v -> model.app.prefs.change { copy(clean = v) } } } }
                switch("Try effects at once", "A touch on a voice effect or the pitch plays your line with it", Icons.Rounded.GraphicEq, p.tryEffects) { copy(tryEffects = it) }
                row("Move every recording", "Bluetooth headphones, late, early, delay, timing") {
                    Column {
                        RowFrame("Move every recording", "For Bluetooth headphones, whose sound comes late", Icons.Rounded.Timer) { Text(if (p.nudge == 0) "Off" else "${p.nudge} ms", fontWeight = FontWeight.Bold) }
                        MiddleSlider(p.nudge, 400, 10, "Move every recording", Modifier.padding(start = 18.dp, end = 18.dp, bottom = 8.dp)) { v -> model.app.prefs.change { copy(nudge = v) } }
                    }
                }
            },
            group("At the premiere") { switch("Sound from every phone", "Speaker, volume", Icons.Rounded.Speaker, p.everyPhone, said = "Off, only the host's phone is heard") { copy(everyPhone = it) } },
        )),
        SettingPage("clips", "Clips and YouTube", Icons.Rounded.ContentCut, 40f, listOf(
            group("New clips") {
                switch("Use YouTube captions", "Off, the caption writer always listens for itself", Icons.Rounded.ClosedCaption, p.captions) { copy(captions = it) }
                switch("Sharper pictures", "720p instead of 480p", Icons.Rounded.Hd, p.sharp, said = "Takes longer to fetch") { copy(sharp = it) }
            },
            group("When videos do not arrive") { action("Update yt-dlp", "It also looks for itself every week", Icons.Rounded.SystemUpdateAlt) { model.updateYouTube() } },
        )),
        SettingPage("kit", "Auto kit", Icons.Rounded.AutoAwesome, 85f, listOf(group(null) {
            if (there.size < Tool.entries.size) row("Get the auto kit", "Download voice removal, captions, speakers, sounds") { KitCard(model) }
            for (t in Tool.entries.filter { it in there }) row(t.label, t.about) { RowFrame(t.label, t.about, Icons.Rounded.CheckCircle, active = true) }
            if (act.writes) row("Idea writer", IDEAS) { RowFrame("Idea writer", IDEAS, Icons.Rounded.CheckCircle, active = true) }
            else action("Get the idea writer", "$IDEAS. A language model of 2.6 GB or more, kept in Tritomite.", Icons.Rounded.TheaterComedy, act.openWriter)
            if (there.isNotEmpty() || act.writes) action("Open Tritomite", "It keeps the auto kit, and can delete it", Icons.Rounded.Widgets, act.openKit)
        })),
        SettingPage("dubs", "Finished dubs", Icons.Rounded.Movie, 130f, listOf(group(null) {
            switch("Export finished dubs", "Gallery, Movies, folder", Icons.Rounded.SaveAlt, p.export, said = if (home != null) "Each one goes to $home" else if (Build.VERSION.SDK_INT >= 29) "Each one goes to Movies/Kowalski" else "Choose a folder for them below") { copy(export = it) }
            switch("Words on the video", "Subtitles, captions, on shared and exported dubs", Icons.Rounded.Subtitles, p.subtitles, said = "On dubs that you share or export") { copy(subtitles = it) }
            action(if (home != null) "Folder: $home" else "Choose a folder", if (home != null) "For dubs and a backup of your clips. Tap to change it." else if (p.folder != null) "The last one is gone. Choose it again." else "For dubs, and a backup of your clips after every change", Icons.Rounded.Folder, act.folder)
            if (p.folder != null) action("Forget the folder", "What is in it stays there", Icons.Rounded.FolderOff) { model.app.keeper.forget() }
        })),
        SettingPage("look", "Look", Icons.Rounded.Palette, 270f, listOf(
            group("Colors") {
                pick("Theme", null, Icons.Rounded.Brightness4, ThemeMode.entries, p.theme, { it.name.lowercase().replaceFirstChar(Char::uppercase) }) { copy(theme = it) }
                switch("Colors from the wallpaper", null, Icons.Rounded.Wallpaper, p.dynamicColor, new, if (new) null else "Needs Android 12") { copy(dynamicColor = it) }
                row("Accent color", AccentColor.entries.joinToString(" ") { it.label }) { AccentRow(p.accent, p.customHue, !p.dynamicColor || !new, { v -> model.app.prefs.change { copy(accent = v, customHue = if (v == AccentColor.CUSTOM && accent != AccentColor.CUSTOM) accentHue else customHue) } }) { v -> model.app.prefs.change { copy(customHue = v) } } }
                pick("Palette", null, Icons.Rounded.ColorLens, PaletteStyle.entries, p.palette, { it.label }) { copy(palette = it) }
                switch("Pure black", "In the dark theme", Icons.Rounded.InvertColors, p.pureBlack) { copy(pureBlack = it) }
                pick("Contrast", null, Icons.Rounded.Contrast, Contrast.entries, p.contrast, { it.label }) { copy(contrast = it) }
            },
            group("Shapes") {
                pick("Corners", null, Icons.Rounded.RoundedCorner, Corners.entries, p.corners, { it.label }) { copy(corners = it) }
                pick("Icon shapes", "Badges", Icons.Rounded.Category, IconShape.entries, p.iconShape, { it.label }) { copy(iconShape = it) }
                pick("Background", "What drifts behind the stage", Icons.Rounded.BlurOn, Backdrop.entries, p.backdrop, { it.label }) { copy(backdrop = it) }
            },
        )),
        SettingPage("motion", "Motion and touch", Icons.Rounded.Animation, 305f, listOf(group(null) {
            pick("Springs", "Style", Icons.Rounded.Animation, MotionStyle.entries, p.motion, { it.label }) { copy(motion = it) }
            pick("Pace", "Speed", Icons.Rounded.Speed, MotionSpeed.entries, p.motionSpeed, { it.label }) { copy(motionSpeed = it) }
            pick("Pages open", null, Icons.Rounded.Slideshow, ScreenTransition.entries, p.transition, { it.label }) { copy(transition = it) }
            switch("Reduce motion", "Nothing moves by itself", Icons.Rounded.MotionPhotosOff, p.reduceMotion) { copy(reduceMotion = it) }
            pick("Vibration", null, Icons.Rounded.Vibration, HapticStrength.entries, p.haptics, { it.label }) { copy(haptics = it) }
        })),
        SettingPage("data", "Backup and log", Icons.Rounded.Backup, 335f, listOf(
            group("By hand") {
                action("Send a backup", "To your cloud storage or another phone", Icons.Rounded.Share) { model.shareBackup() }
                action("Bring a backup back", "Clips that are here already stay as they are", Icons.Rounded.Restore, act.restore)
                action("Share the log", "What the app did and what went wrong", Icons.AutoMirrored.Rounded.Article) { model.shareLog() }
                action("Reset settings", null, Icons.Rounded.RestartAlt, act.reset)
            },
            group("Automatic") {
                action("Automatic backup", if (home != null) "After every change, in $home" else "Choose a folder to turn it on", Icons.Rounded.EventRepeat, act.folder)
                if (home != null) action("Back up now", "Links, lines and timing. YouTube videos are fetched again when needed.", Icons.Rounded.Backup) { model.backUpNow() }
            },
        )),
        SettingPage("about", "About", Icons.Rounded.Info, 15f, listOf(group(null) {
            action("Kowalski ${BuildConfig.VERSION_NAME}", "GPL 3. No server, no account, no tracking.", Icons.Rounded.Code) { act.browse("https://github.com/L0GIC0L/Kowalski") }
            action("New versions", "What changed, and the newest file", Icons.Rounded.NewReleases) { act.browse("https://github.com/L0GIC0L/Kowalski/releases") }
            action("Tritomite", "Keeps and runs the auto kit", Icons.Rounded.AutoAwesome) { act.browse("https://github.com/L0GIC0L/Tritomite") }
            action("yt-dlp", "Fetches the videos. The Unlicense.", Icons.Rounded.OndemandVideo) { act.browse("https://github.com/yt-dlp/yt-dlp") }
        })),
    )
}
