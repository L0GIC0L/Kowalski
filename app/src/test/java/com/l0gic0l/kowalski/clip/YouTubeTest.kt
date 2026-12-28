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
        assertTrue("longer" in trouble("""{"title":"Film","duration":7200}"""))
    }
}
