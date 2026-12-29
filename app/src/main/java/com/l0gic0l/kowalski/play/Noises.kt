package com.l0gic0l.kowalski.play

import com.l0gic0l.kowalski.clip.Trouble
import com.l0gic0l.kowalski.sound.OwnNoise
import com.l0gic0l.kowalski.sound.Pcm
import com.l0gic0l.kowalski.sound.Wav
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The noises that the person has made, each a file in [folder] called by its number and its name. They stay for the next show. */
class Noises(private val folder: File) {
    private val list = MutableStateFlow(folder.listFiles().orEmpty().mapNotNull { f ->
        val number = f.name.substringBefore(' ').toIntOrNull() ?: return@mapNotNull null
        OwnNoise(f, number, f.name.substringAfter(' ').removeSuffix(".wav"))
    }.sortedBy { it.number })
    val all: StateFlow<List<OwnNoise>> = list.asStateFlow()

    fun add(sound: ShortArray): OwnNoise {
        if (list.value.size >= MOST) throw Trouble("There is room for $MOST noises. Delete one first.")
        folder.mkdirs()
        val number = (list.value.maxOfOrNull { it.number } ?: 0) + 1
        return OwnNoise(File(folder, "$number Mine $number.wav"), number, "Mine $number").also { Wav.write(it.file, Pcm(1, sound)); list.value += it }
    }

    fun rename(noise: OwnNoise, name: String) {
        val label = name.filter { it.isLetterOrDigit() || it in " -!?'" }.trim().take(LONGEST_NAME).ifEmpty { return }
        val file = File(folder, "${noise.number} $label.wav")
        if (file != noise.file && !noise.file.renameTo(file)) return
        list.value = list.value.map { if (it.number == noise.number) OwnNoise(file, it.number, label) else it }
    }

    /** What was dropped into the dub of now stays there. */
    fun delete(noise: OwnNoise) { noise.sound; noise.file.delete(); list.value = list.value.filter { it.number != noise.number } }

    companion object { const val MOST = 12; const val LONGEST_NAME = 16 }
}
