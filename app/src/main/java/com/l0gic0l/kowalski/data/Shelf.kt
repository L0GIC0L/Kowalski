package com.l0gic0l.kowalski.data

import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable

/** What is said from one time of a dub to another, and by whom, as the number of their color. */
@Serializable
data class Caption(val from: Long, val to: Long, val text: String, val who: Int? = null)

/** A finished dub. */
@Serializable
data class Dub(val id: String, val title: String, val cast: List<String> = emptyList(), val made: Long = 0, val length: Long = 0, val captions: List<Caption> = emptyList(),
    /** What the evening goes by that it was made on, and whose show that was. */
    val evening: String? = null, val show: String? = null)

/** What was dubbed on one evening, in the order it was played. */
data class Programme(val id: String, val show: String, val dubs: List<Dub>) {
    val length: Long get() = dubs.sumOf { it.length }
    val made: Long get() = dubs.last().made
}

/** Evenings with more than one dub, and between them the dubs that stand alone. The newest is first. */
fun List<Dub>.byEvening(): List<Pair<Programme?, List<Dub>>> {
    val evenings = filter { it.evening != null }.groupBy { it.evening!! }.filterValues { it.size > 1 }
        .mapValues { (id, all) -> all.sortedBy { it.made }.let { Programme(id, it.firstNotNullOfOrNull { d -> d.show }.orEmpty(), it) } }
    val sections = mutableListOf<Pair<Programme?, List<Dub>>>()
    for (d in sortedByDescending { it.made }) {
        val p = evenings[d.evening]
        if (p != null) { if (sections.none { it.first == p }) sections += p to p.dubs }
        else if (sections.isNotEmpty() && sections.last().first == null) sections[sections.lastIndex] = null to sections.last().second + d
        else sections += null to listOf(d)
    }
    return sections
}

/** The clips and dubs on the phone. Each has a folder of its own with everything that belongs to it. */
class Shelf(private val clipsAt: File, private val dubsAt: File, /** Holds the pictures of clips that only came along with a room. */ private val guestsAt: File) {
    private val clipList = MutableStateFlow(read(clipsAt, "clip.json", Clip.serializer()).filter { video(it).exists() }.sortedByDescending { it.made })
    val clips: StateFlow<List<Clip>> = clipList.asStateFlow()
    private val dubList = MutableStateFlow(read(dubsAt, "dub.json", Dub.serializer()).filter { video(it).exists() }.sortedByDescending { it.made })
    val dubs: StateFlow<List<Dub>> = dubList.asStateFlow()
    /** Clips out of a backup whose pictures have to be fetched again. */
    private val awayList = MutableStateFlow(read(clipsAt, "clip.json", Clip.serializer()).filter { !video(it).exists() && it.link != null }.sortedByDescending { it.made })
    val away: StateFlow<List<Clip>> = awayList.asStateFlow()
    /** Hears of every new dub. */
    var onDub: (Dub) -> Unit = {}

    private fun <T> read(folder: File, name: String, kind: KSerializer<T>): List<T> =
        folder.listFiles().orEmpty().mapNotNull { f -> runCatching { AppJson.decodeFromString(kind, File(f, name).readText()) }.getOrNull() }

    fun folder(clip: Clip) = File(clipsAt, safe(clip.id))
    fun video(clip: Clip) = File(folder(clip), "clip.mp4")
    /** The sound without its voices. */
    fun bed(clip: Clip) = File(folder(clip), "bed.m4a")
    fun poster(clip: Clip) = File(folder(clip), "poster.jpg")
    fun clip(id: String): Clip? = clips.value.firstOrNull { it.id == id }

    /** Pictures that are on the phone already for this very piece of video. */
    fun footage(clip: Clip): File? = clips.value.firstOrNull { it.footage == clip.footage && video(it).exists() }?.let(::video) ?: guest(clip).takeIf { it.exists() }
    fun guest(clip: Clip) = File(guestsAt, "${safe(clip.footage)}.mp4")
    /** Keeps the newest few of the videos that rooms have brought. */
    fun trimGuests() { guestsAt.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(6).forEach { it.delete() } }

    fun save(clip: Clip) {
        val tidy = clip.tidy()
        File(folder(tidy), "clip.json").replaceText(AppJson.encodeToString(Clip.serializer(), tidy))
        clipList.update { all -> (all.filter { it.id != tidy.id } + tidy).sortedByDescending { it.made } }
        awayList.update { all -> all.filter { it.id != tidy.id } }
    }

    /** Takes in clips without their pictures, but for those that are here already. Says how many were new. */
    fun recall(some: List<Clip>): Int {
        val had = (clips.value + away.value).map { it.id }.toSet()
        val new = some.filter { it.id !in had && it.link != null }.map { it.tidy() }
        for (c in new) File(folder(c), "clip.json").replaceText(AppJson.encodeToString(Clip.serializer(), c))
        awayList.update { all -> (all + new).sortedByDescending { it.made } }
        return new.size
    }

    fun delete(clip: Clip) {
        clipList.update { all -> all.filter { it.id != clip.id } }
        awayList.update { all -> all.filter { it.id != clip.id } }
        folder(clip).deleteRecursively()
    }

    fun folder(dub: Dub) = File(dubsAt, safe(dub.id))
    fun video(dub: Dub) = File(folder(dub), "dub.mp4")
    /** The same with its words on the picture, once somebody has asked for that. */
    fun worded(dub: Dub) = File(folder(dub), "words.mp4")
    fun poster(dub: Dub) = File(folder(dub), "poster.jpg")

    /** Takes over the finished [file]. */
    fun add(dub: Dub, file: File, poster: File? = null) {
        val to = video(dub)
        to.parentFile?.mkdirs()
        file.copyTo(to, overwrite = true)
        if (poster?.exists() == true) poster.copyTo(poster(dub), overwrite = true)
        File(folder(dub), "dub.json").replaceText(AppJson.encodeToString(Dub.serializer(), dub))
        dubList.update { all -> (all.filter { it.id != dub.id } + dub).sortedByDescending { it.made } }
        onDub(dub)
    }

    fun delete(dub: Dub) {
        dubList.update { all -> all.filter { it.id != dub.id } }
        folder(dub).deleteRecursively()
    }

    /** Ids can come from other phones, and must never lead out of a folder. */
    private fun safe(id: String) = id.filter { it.isLetterOrDigit() || it == '-' }.take(64).ifEmpty { "x" }
}
