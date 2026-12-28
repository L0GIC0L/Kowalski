package com.l0gic0l.kowalski.clip

import com.l0gic0l.kowalski.data.AppJson
import com.l0gic0l.kowalski.data.Said
import java.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** Something that went wrong, in words for the person. */
class Trouble(message: String, cause: Throwable? = null) : IOException(message, cause)

internal fun parse(text: String): JsonObject = runCatching { AppJson.parseToJsonElement(text).jsonObject }.getOrElse { throw Trouble("The answer could not be read.", it) }
internal fun JsonObject.arr(key: String): List<JsonElement> = (get(key) as? JsonArray).orEmpty()
internal fun JsonObject.words(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

/** What marks a change of speaker in captions. */
private val TURN = Regex("^(>>+|&gt;&gt;|[-\u2013\u2014](?=\\s|\\p{L}))\\s*")
/** What is heard but not said, like [Music] or (laughs). */
private val NOISE = Regex("\\[[^\\]]*]|\\([^)]*\\)|[\u266A\u266B]")

/** The words of captions in YouTube's own form. Where it gives times for whole lines only, the words share them by their length. */
internal fun captionsOf(j: JsonObject): Said? {
    val words = ArrayList<String>()
    val at = ArrayList<Long>()
    val turns = HashSet<Int>()
    var turned = false
    fun add(text: String, time: Long) {
        var w = text
        TURN.find(w)?.let { turned = true; w = w.removeRange(it.range) }
        if (w.isBlank() || w.none { it.isLetterOrDigit() }) return
        if (turned && words.isNotEmpty()) turns += words.size
        turned = false
        words += w
        at += maxOf(time, at.lastOrNull() ?: 0)
    }
    for (e in j.arr("events").mapNotNull { it as? JsonObject }) {
        val start = e.words("tStartMs")?.toLongOrNull() ?: continue
        val long = e.words("dDurationMs")?.toLongOrNull() ?: 0
        val pieces = e.arr("segs").mapNotNull { it as? JsonObject }
        fun JsonObject.said() = (get("utf8") as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (pieces.all { it.said().replace(NOISE, "").isBlank() }) continue
        if (pieces.size > 1 || pieces[0].words("tOffsetMs") != null || "aAppend" in e) {
            for (p in pieces) for (w in p.said().replace(NOISE, "").trim().split(Regex("\\s+"))) add(w, start + (p.words("tOffsetMs")?.toLongOrNull() ?: 0))
        } else {
            // Two speakers in one caption stand on lines of their own.
            val all = pieces[0].said().replace(NOISE, "").trim().split(Regex("\\s+"))
            val whole = all.sumOf { it.length + 1 }
            var before = 0
            for (w in all) { add(w, start + long * before / whole); before += w.length + 1 }
        }
    }
    return if (words.isEmpty()) null else Said(words, at, turns)
}
