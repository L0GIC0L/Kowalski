package com.l0gic0l.kowalski.data

import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable

/** When the sound of the clip is heard while the microphone is on. */
enum class Guide(val label: String) { HEADPHONES("Headphones"), ALWAYS("Always"), NEVER("Never") }

/** Everything that is set in Settings. */
@Serializable
data class UiPrefs(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val pureBlack: Boolean = false,
    val accent: AccentColor = AccentColor.PURPLE,
    val customHue: Float = 50f,
    val palette: PaletteStyle = PaletteStyle.VIBRANT,
    val contrast: Contrast = Contrast.NORMAL,
    val corners: Corners = Corners.ROUND,
    val iconShape: IconShape = IconShape.MIXED,
    val backdrop: Backdrop = Backdrop.SHAPES,
    val motion: MotionStyle = MotionStyle.BOUNCY,
    val motionSpeed: MotionSpeed = MotionSpeed.NORMAL,
    val transition: ScreenTransition = ScreenTransition.GROW,
    val reduceMotion: Boolean = false,
    val haptics: HapticStrength = HapticStrength.LIGHT,

    /** Who the person is to the others. */
    val name: String = "",
    val face: String = "\uD83D\uDC27",

    /** The original of a line plays when it comes up, before anything is recorded. */
    val playFirst: Boolean = true,
    /** How much of a steady noise is taken out of recordings, from 0 to 100. */
    val clean: Int = 50,
    val guide: Guide = Guide.HEADPHONES,
    /** Moves everything that is recorded, in ms, for headphones that are late. */
    val nudge: Int = 0,
    /** The sound of the finished dub comes from every phone, and not from the host's alone. */
    val everyPhone: Boolean = false,
    /** A touch on an effect plays the line with it. */
    val tryEffects: Boolean = true,
    val captions: Boolean = true,
    val sharp: Boolean = false,

    /** Finished dubs go to the gallery, or to [folder], by themselves. */
    val export: Boolean = true,
    /** Dubs that leave the app have the words on them. */
    val subtitles: Boolean = false,
    /** A folder that the person chose for dubs and backups, as the address Android gave it. */
    val folder: String? = null,
    /** Android was asked once whether the app may show notices. */
    val askedNotices: Boolean = false,
) {
    val accentHue: Float get() = if (accent == AccentColor.CUSTOM) customHue else accent.hueShift
}

/** A file with JSON in it that is either the old one or the new one, never half of one. */
fun File.replaceText(text: String) {
    parentFile?.mkdirs()
    val draft = File(parentFile, "$name.new")
    draft.writeText(text)
    if (!draft.renameTo(this)) { delete(); draft.renameTo(this) }
}

/** What the person has chosen, in [file]. [secret] holds what belongs to this phone alone. */
class Prefs(private val file: File, private val secret: File) {
    private val all = MutableStateFlow(runCatching { AppJson.decodeFromString(UiPrefs.serializer(), file.readText()) }.getOrDefault(UiPrefs()))
    val state: StateFlow<UiPrefs> = all.asStateFlow()
    val now: UiPrefs get() = all.value

    /**
     * The secret by which a host knows this phone again. Android copies the settings to the other phones of the same person,
     * and with this among them a host would take a guest for itself.
     */
    val key: String by lazy { runCatching { secret.readText() }.getOrNull()?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString().also { runCatching { secret.replaceText(it) } } }

    init { save() }

    fun change(f: UiPrefs.() -> UiPrefs) { all.update { it.f() }; save() }

    private fun save() { runCatching { file.replaceText(AppJson.encodeToString(UiPrefs.serializer(), now)) } }
}
