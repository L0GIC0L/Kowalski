package com.l0gic0l.kowalski.clip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeTest {
    private val link = "https://youtu.be/jNQXAC9IVRw?si=x"

    private fun trouble(json: String) = assertThrows(Trouble::class.java) { YouTube.videoOf(parse(json), link) }.message.orEmpty()

    @Test fun aVideoIsRead() {
        val v = YouTube.videoOf(parse("""{"title":"Me at the zoo","channel":"jawed","duration":19,"live_status":"not_live"}"""), link)
        assertEquals("Me at the zoo", v.title)
        assertEquals(19.0, v.seconds, 0.0)
    }

    @Test fun aVideoThatIsHeldBackIsNotCalledLive() {
        assertTrue("does not give out" in trouble("""{"id":"jNQXAC9IVRw","title":"youtube video #jNQXAC9IVRw","duration":null,"formats":[]}"""))
        assertTrue("Live" in trouble("""{"title":"News","live_status":"is_live"}"""))
        assertTrue("longer" in trouble("""{"title":"Film","duration":20000}"""))
    }

    @Test fun nothingIsHiddenInASearch() {
        val found = YouTube.videosOf(parse("""{"entries":[{"id":"aaaaaaaaaaa","title":"Planet","duration":3480},{"id":"bbbbbbbbbbb","title":"No length told"},{"id":"ccccccccccc","title":"On the air","live_status":"is_live"},{"id":"ddddddddddd","title":"Short","duration":40}]}"""))
        assertEquals(listOf("Planet" to 3480.0, "No length told" to 0.0, "Short" to 40.0), found.map { it.title to it.seconds })
        assertEquals(3480.0, YouTube.videoOf(parse("""{"title":"Planet","duration":3480}"""), link).seconds, 0.0)
    }

    @Test fun addressesAreFound() {
        val s = YouTube.sourcesOf(parse("""{"requested_formats":[{"url":"https://a/v","protocol":"https","vcodec":"avc1.4d401e","acodec":"none","ext":"mp4","filesize":1000,"available_at":1790000012,"http_headers":{"User-Agent":"x"}},{"url":"https://a/s","protocol":"https","vcodec":"none","ext":"m4a","available_at":1790000005}]}"""))!!
        assertEquals(listOf("avc1.mp4" to Source("https://a/v", mapOf("User-Agent" to "x"), 1000), "none.m4a" to Source("https://a/s")), s.files)
        assertEquals(1790000012000, s.from)
        assertEquals(listOf("avc1.mp4"), YouTube.sourcesOf(parse("""{"url":"https://a/b","protocol":"https","vcodec":"avc1.42","ext":"mp4"}"""))!!.files.map { it.first })
        assertEquals(null, YouTube.sourcesOf(parse("""{"url":"https://a/b.m3u8","protocol":"m3u8_native","vcodec":"avc1.42","ext":"mp4"}""")))
        assertEquals(null, YouTube.sourcesOf(parse("""{"id":"x"}""")))
    }
}
