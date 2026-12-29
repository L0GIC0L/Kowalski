package com.l0gic0l.kowalski.play

import com.l0gic0l.kowalski.clip.Trouble
import com.l0gic0l.kowalski.sound.OwnNoise
import com.l0gic0l.kowalski.sound.Pcm
import com.l0gic0l.kowalski.sound.Wav
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The noises that the person has made, each a file in [folder]. They stay for the next show. */
class Noises(private val folder: File) {
    private fun found(): List<OwnNoise> = folder.listFiles().orEmpty().mapNotNull { f -> f.name.removeSuffix(".wav").toIntOrNull()?.let { it to f } }.sortedBy { it.first }.map { (n, f) -> OwnNoise(f, "Mine $n") }
    private val list = MutableStateFlow(found())
    val all: StateFlow<List<OwnNoise>> = list.asStateFlow()

    fun add(sound: ShortArray): OwnNoise {
        if (list.value.size >= MOST) throw Trouble("There is room for $MOST noises. Delete one first.")
        folder.mkdirs()
        val file = File(folder, "${(list.value.maxOfOrNull { it.file.name.removeSuffix(".wav").toInt() } ?: 0) + 1}.wav")
        Wav.write(file, Pcm(1, sound))
        list.value = found()
        return list.value.first { it.file == file }
    }

    /** What was dropped into the dub of now stays there. */
    fun delete(noise: OwnNoise) { noise.sound; noise.file.delete(); list.value = list.value.filter { it.file != noise.file } }

    companion object { const val MOST = 12 }
}
