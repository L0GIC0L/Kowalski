package com.l0gic0l.kowalski

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.l0gic0l.kowalski.clip.Raw
import com.l0gic0l.kowalski.clip.Video
import com.l0gic0l.kowalski.data.Line
import com.l0gic0l.kowalski.game.Ask
import com.l0gic0l.kowalski.game.Phase
import com.l0gic0l.kowalski.net.Files
import com.l0gic0l.kowalski.net.Guest
import com.l0gic0l.kowalski.net.Host
import com.l0gic0l.kowalski.play.Booth
import com.l0gic0l.kowalski.play.Session
import com.l0gic0l.kowalski.sound.Decoder
import com.l0gic0l.kowalski.sound.Pad
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What only a real Android can show: its codecs, its player, its microphone and its network. */
@RunWith(AndroidJUnit4::class)
class PhoneTest {
    private val phone = InstrumentationRegistry.getInstrumentation()
    private val app = KowalskiApp.of(phone.targetContext)
    private val box = File(app.cacheDir, "phone-test")

    @Before fun start() {
        box.deleteRecursively(); box.mkdirs()
        // UiAutomation has a call for this only from Android 9 on. The permission is there once the command's output has ended.
        phone.uiAutomation.executeShellCommand("pm grant ${app.packageName} ${Manifest.permission.RECORD_AUDIO}")
            .let(ParcelFileDescriptor::AutoCloseInputStream).use { it.readBytes() }
        assertEquals(PackageManager.PERMISSION_GRANTED, app.checkSelfPermission(Manifest.permission.RECORD_AUDIO))
    }

    private fun asset(name: String) = File(box, name).also { to -> phone.context.assets.open(name).use { from -> to.outputStream().use(from::copyTo) } }

    private fun check(file: File, length: Long) = MediaMetadataRetriever().run {
        setDataSource(file.path)
        val ms = extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        assertTrue("$ms ms and not $length", abs(ms - length) < 250)
        assertEquals("yes", extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))
        assertEquals("yes", extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
        release()
    }

    /** The loudness of 200 ms at [at]. */
    private fun loud(file: File, at: Long): Float = Decoder.read(file, 10_000)!!.let { p -> val i = (at * 44.1).toInt(); (i until i + 8_820).maxOf { abs(p.data[it * p.channels].toInt()) } / 32768f }

    @Test fun clipsAreCutWhereTheyShouldBe() = runBlocking {
        // The tone is on in every even second, so what is heard tells where the cut was made.
        val whole = asset("whole.mp4")
        val a = File(box, "a.mp4")
        app.studio.cut(Raw(whole), 3_000, 8_000, false, a) {}
        check(a, 5_000)
        assertTrue(loud(a, 300) < 0.05f); assertTrue(loud(a, 1_400) > 0.15f); assertTrue(loud(a, 2_400) < 0.05f)
        // YouTube sends pictures and sound as two files.
        val b = File(box, "b.mp4")
        app.studio.cut(Raw(asset("video.mp4"), asset("sound.m4a")), 3_000, 8_000, false, b) {}
        check(b, 5_000)
        assertTrue(loud(b, 300) < 0.05f); assertTrue(loud(b, 1_400) > 0.15f)
        val poster = File(box, "p.jpg")
        app.studio.poster(a, 5_000, poster)
        assertTrue(poster.length() > 1_000)
    }

    private suspend fun Session.idle(): Booth = withTimeout(180_000) { booth.first { it.doing != com.l0gic0l.kowalski.play.Doing.NOTHING }; booth.first { it.doing == com.l0gic0l.kowalski.play.Doing.NOTHING } }

    /** Two phones in one: a host and a guest play a round, from the first cut to the finished dub. */
    @Test fun aWholeShow() = runBlocking {
        val made = app.maker.make(Video("", "Test", "", null, 12.0), Raw(asset("whole.mp4")), 2_000, 8_000) {}
        assertTrue(made.lines.isNotEmpty())
        val clip = made.copy(lines = listOf(Line(0, 1_000, 2_500, "One", 0), Line(1, 3_000, 4_500, "Two", 1)))
        app.shelf.save(clip)
        val dubs = app.shelf.dubs.value.size
        lateinit var host: Host
        val hostBox = File(box, "host").apply { mkdirs() }
        val guestBox = File(box, "guest").apply { mkdirs() }
        host = Host("Ada", "A", "host", hostBox, files = { n -> when (n) { Files.video(clip.footage) -> app.shelf.video(clip); Files.dub(host.show.value!!.round) -> File(hostBox, "$n.mp4"); else -> null } })
        host.open()
        val guest = Guest("127.0.0.1", host.port, "Milo", "M", "guest")
        guest.open()
        try {
            withContext(Dispatchers.Main) {
                val a = Session(app, host, app.shelf, app.maker, app.studio, app.prefs, hostBox)
                val b = Session(app, guest, app.shelf, app.maker, app.studio, app.prefs, guestBox)
                withTimeout(20_000) { host.show.first { it!!.players.size == 2 } }
                host.ask(Ask.Pick(clip, false))
                withTimeout(60_000) { host.show.first { s -> s!!.players.all { it.ready } } }
                host.ask(Ask.Start(7, host.now()))
                withTimeout(10_000) { guest.show.first { it?.phase == Phase.RECORD } }
                a.video.first { it != null }; b.video.first { it != null }
                for (s in listOf(a, b)) {
                    s.record()
                    val booth = s.idle()
                    assertNull(booth.trouble)
                    assertEquals(1, booth.recorded.size)
                }
                a.drop(Pad.HORN)
                a.listen()
                assertNull(a.idle().trouble)
                a.submit(); b.submit()
                withTimeout(400_000) { host.show.first { it!!.phase == Phase.SCREEN || it.trouble != null } }.let { assertNull(it!!.trouble) }
                val dub = withTimeout(120_000) { b.dub.first { it != null }!! }
                withContext(Dispatchers.IO) { check(dub, 6_000); check(a.dub.value!!, 6_000) }
                // Android lets one player of a phone be heard and pauses the other. Two phones would not do that to each other.
                for (s in listOf(a, b)) s.projector.player.run { setAudioAttributes(audioAttributes, false) }
                a.screen(true, 0)
                kotlinx.coroutines.delay(3_500)
                val how = listOf(a, b).joinToString { s -> s.projector.player.run { "state $playbackState, wanted $playWhenReady, held back $playbackSuppressionReason, at $currentPosition, $playerError" } }
                assertTrue("both play: $how", a.projector.player.isPlaying && b.projector.player.isPlaying)
                val apart = abs(a.projector.position - b.projector.position)
                assertTrue("$apart ms apart", apart < 200)
                a.close(); b.close()
            }
            assertEquals(dubs + 2, app.shelf.dubs.value.size)
        } finally { guest.close(); host.close() }
    }

    @Test fun roomsAreFound() = runBlocking {
        val host = Host("Ada", "A", "host", box, files = { null })
        host.open()
        app.finder.tell("Ada's show", host.port)
        withContext(Dispatchers.Main) { app.finder.look(app.scope) }
        try {
            val found = withTimeout(30_000) { app.finder.found.first { all -> all.any { it.port == host.port } } }.first { it.port == host.port }
            assertEquals("Ada's show", found.name)
        } finally { app.finder.rest(); app.finder.hush(); host.close() }
    }

    @Test fun ytDlpStarts() = runBlocking {
        // YouTube turns the machines of GitHub away, so all that is asked for is that yt-dlp runs and asks it.
        val e = runCatching { app.youtube.look("https://www.youtube.com/watch?v=jNQXAC9IVRw") }
        e.getOrNull()?.let { assertEquals("Me at the zoo", it.title) }
        // "[youtube]" is how yt-dlp begins what YouTube told it, and a video without a length is an answer too. When it does not start at all, both are missing.
        val why = e.exceptionOrNull()
        assertTrue("$why, ${why?.cause}", why == null || "[youtube]" in why.cause?.message.orEmpty() || "does not give out this video" in why.message.orEmpty())
    }
}
