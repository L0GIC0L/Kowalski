package com.l0gic0l.kowalski

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.activity.compose.setContent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.l0gic0l.kowalski.clip.Kit
import com.l0gic0l.kowalski.clip.Raw
import com.l0gic0l.kowalski.clip.Video
import com.l0gic0l.kowalski.data.Journal
import com.l0gic0l.kowalski.data.Caption
import com.l0gic0l.kowalski.data.Line
import com.l0gic0l.kowalski.game.Ask
import com.l0gic0l.kowalski.game.Phase
import com.l0gic0l.kowalski.game.Rules
import com.l0gic0l.kowalski.net.Files
import com.l0gic0l.kowalski.net.Guest
import com.l0gic0l.kowalski.net.Host
import com.l0gic0l.kowalski.play.Drafts
import com.l0gic0l.kowalski.play.Booth
import com.l0gic0l.kowalski.play.Session
import com.l0gic0l.kowalski.sound.Decoder
import com.l0gic0l.kowalski.post.Answer
import com.l0gic0l.kowalski.sound.Pad
import com.l0gic0l.kowalski.sound.Pcm
import com.l0gic0l.kowalski.sound.Wav
import com.l0gic0l.kowalski.sound.samples
import java.io.File
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        shell("pm grant ${app.packageName} ${Manifest.permission.RECORD_AUDIO}")
        assertEquals(PackageManager.PERMISSION_GRANTED, app.checkSelfPermission(Manifest.permission.RECORD_AUDIO))
    }

    private fun shell(command: String): String = phone.uiAutomation.executeShellCommand(command).let(ParcelFileDescriptor::AutoCloseInputStream).use { it.readBytes().decodeToString() }
    private fun service() = shell("dumpsys activity services ${app.packageName}").substringAfter("BackstageService", "")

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

    @Test fun wordsAreWrittenOnTheVideo() = runBlocking {
        val whole = asset("whole.mp4")
        val a = File(box, "plain.mp4")
        app.studio.cut(Raw(whole), 3_000, 8_000, false, a) {}
        val to = File(box, "words.mp4")
        app.studio.word(a, listOf(Caption(1_000, 3_000, "These are words", 1)), to)
        check(to, 5_000)
        assertTrue("the sound stays", loud(to, 1_400) > 0.15f)
        // How much of the lower half differs from the picture without words.
        fun change(ms: Long): Int {
            fun at(f: File) = MediaMetadataRetriever().run { setDataSource(f.path); getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)!!.also { release() } }
            val x = at(a); val y = at(to)
            assertEquals(x.width to x.height, y.width to y.height)
            var n = 0
            for (r in x.height / 2 until x.height step 2) for (c in 0 until x.width step 2) { val p = x.getPixel(c, r); val q = y.getPixel(c, r); if (abs(android.graphics.Color.green(p) - android.graphics.Color.green(q)) > 90) n++ }
            return n
        }
        val with = change(2_000); val without = change(4_300)
        assertTrue("$with with words, $without without", with > 300 && without < with / 5)
    }

    private suspend fun Session.idle(): Booth = withTimeout(180_000) { booth.first { it.doing != com.l0gic0l.kowalski.play.Doing.NOTHING }; booth.first { it.doing == com.l0gic0l.kowalski.play.Doing.NOTHING } }

    /**
     * Two phones in one play two rounds, from the first cut to the finished dub. In the first both record at once. In the
     * second they take turns, and the guest's connection breaks in between. Nobody taps anything after handing in.
     */
    @Test fun aWholeShow() = runBlocking {
        val made = app.maker.make(Video("", "Test", "", null, 12.0), Raw(asset("whole.mp4")), 2_000, 8_000) {}
        assertTrue(made.lines.isNotEmpty())
        // Two seconds of the video come along before and after, and no line is made there.
        assertEquals(listOf(0L, 10_000L, 2_000L, 2_000L), listOf(made.start, made.end, made.lead, made.tail))
        assertTrue(made.lines.all { it.from >= 2_000 && it.to <= 8_000 })
        val clip = made.copy(lines = listOf(Line(0, 1_000, 2_500, "One", 0), Line(1, 3_000, 4_500, "Two", 1)))
        app.shelf.save(clip)
        val dubs = app.shelf.dubs.value.size
        lateinit var host: Host
        val hostBox = File(box, "host").apply { mkdirs() }
        val guestBox = File(box, "guest").apply { mkdirs() }
        host = Host("Ada", "A", "host", hostBox, files = { n -> val round = host.show.value!!.round; when { n == Files.video(clip.footage) -> app.shelf.video(clip); n == Files.dub(round) -> File(hostBox, "$n.m4a"); n == Files.reel(round) -> File(hostBox, "$n.mp4"); n.startsWith("take-$round-") -> File(hostBox, n); else -> null } })
        host.open()
        val sockets = java.util.concurrent.CopyOnWriteArrayList<java.net.Socket>()
        val guest = Guest("127.0.0.1", host.port, "Milo", "M", "guest", sockets = { java.net.Socket().also { sockets += it } })
        guest.open()
        try {
            withContext(Dispatchers.Main) {
                val a = Session(app, host, app.shelf, app.maker, app.studio, app.prefs, hostBox)
                val b = Session(app, guest, app.shelf, app.maker, app.studio, app.prefs, guestBox)
                // Android lets one player of a phone be heard and pauses the other. Two phones would not do that to each other.
                for (s in listOf(a, b)) s.projector.player.run { setAudioAttributes(audioAttributes, false) }
                withTimeout(20_000) { host.show.first { it!!.players.size == 2 } }
                host.ask(Ask.Pick(clip, false))
                withTimeout(60_000) { host.show.first { s -> s!!.players.all { it.ready } } }
                host.ask(Ask.Start(7, host.now()))
                withTimeout(10_000) { guest.show.first { it?.phase == Phase.RECORD } }
                a.video.first { it != null }; b.video.first { it != null }
                for (s in listOf(a, b)) {
                    // Without a wait, as the news of the round and the first tap may come at the same moment.
                    s.record(s.seat.show.value!!.linesOf(s.seat.me).single(), again = true)
                    val booth = s.idle()
                    assertNull(booth.trouble)
                    assertEquals(Journal.text().takeLast(2_500), 1, booth.recorded.size)
                }
                withTimeout(5_000) { host.show.first { s -> s!!.players.all { it.got == 1 } } }
                // The second take is the better one, and the first is for laughing.
                val first = b.seat.show.value!!.linesOf(guest.me).single()
                b.record(first)
                assertNull(b.idle().trouble)
                b.giveAway(first)
                assertEquals(setOf(first.id), b.booth.value.outs)
                a.drop(Pad.HORN)
                a.listen()
                assertNull(a.idle().trouble)
                a.submit(); b.submit()
                premiere(a, b, host)
                withTimeout(120_000) { guest.show.first { it!!.reel || it.outs.isEmpty() } }
                assertTrue(Journal.text().takeLast(2_500), guest.show.value!!.reel)
                withTimeout(60_000) { b.reel.first { it != null } }
                check(b.reel.value!!, 3_300)
                withTimeout(30_000) { host.show.first { it?.phase == Phase.RESULTS } }
                a.showOuttakes(true)
                withTimeout(10_000) { guest.show.first { it!!.outtakes != null } }
                withTimeout(60_000) { guest.show.first { it!!.outtakes == null } }

                host.ask(Ask.Lobby)
                host.ask(Ask.Set(Rules(turns = true)))
                host.ask(Ask.Start(8, host.now()))
                withTimeout(10_000) { guest.show.first { it?.phase == Phase.RECORD && it.round == 2 } }
                for (n in 0..1) {
                    val s = if (host.show.value!!.turn!!.id == host.me) a else b
                    withTimeout(10_000) { s.seat.show.first { it!!.turn?.id == s.seat.me } }
                    // The Wi-Fi is gone for a moment. The show goes on where it was.
                    if (s === b) { sockets.forEach { it.close() } }
                    s.record()
                    val booth = s.idle()
                    assertNull(Journal.text().takeLast(2_500), booth.trouble)
                    assertEquals(1, booth.recorded.size)
                    withTimeout(20_000) { host.show.first { it!!.players.none { p -> p.lost } && it.turn?.id == s.seat.me } }
                    s.submit()
                    withTimeout(40_000) { host.show.first { it!!.player(s.seat.me)!!.done || it.phase != Phase.RECORD } }
                }
                premiere(a, b, host)
                a.close(); b.close()
            }
            withTimeout(30_000) { app.shelf.dubs.first { it.size == dubs + 6 } }
            val new = app.shelf.dubs.value.take(6)
            for (d in new) check(app.shelf.video(d), if (d.title.startsWith("Outtakes")) 3_300 else 10_000)
            assertEquals(2, new.count { it.title.startsWith("Outtakes") })
            val evening = new.map { it.evening }.distinct().single()
            assertTrue("both rounds are one evening: $evening", evening != null)
        } finally { guest.close(); host.close() }
    }

    /** One player has two lines at the same time, records both, and makes a noise. */
    @Test fun oneIsTwoVoicesAtOnce() = runBlocking {
        val made = app.maker.make(Video("", "Both", "", null, 12.0), Raw(asset("whole.mp4")), 2_000, 8_000) {}
        val clip = made.copy(lines = listOf(Line(0, 1_000, 2_500, "One", 0), Line(1, 1_200, 2_600, "Scream", 1, sound = true)))
        app.shelf.save(clip)
        val at = File(box, "both").apply { mkdirs() }
        val host = Host("Ada", "A", "both", at, files = { null })
        host.open()
        try {
            withContext(Dispatchers.Main) {
                val s = Session(app, host, app.shelf, app.maker, app.studio, app.prefs, at)
                host.ask(Ask.Pick(clip, false))
                withTimeout(60_000) { host.show.first { x -> x!!.clip != null && x.players.all { it.ready } } }
                host.ask(Ask.Start(7, host.now()))
                withTimeout(10_000) { host.show.first { it?.phase == Phase.RECORD } }
                s.record(); assertEquals("in one go", setOf(0), s.idle().recorded)
                s.record(clip.lines[1]); assertEquals(setOf(0, 1), s.idle().recorded)
                s.noise(); kotlinx.coroutines.delay(1_500); s.enough()
                // The microphone of an emulator may hear nothing at all, and then the app says so.
                val after = withTimeout(20_000) { s.booth.first { it.doing == com.l0gic0l.kowalski.play.Doing.NOTHING } }
                assertTrue("${after.trouble}", after.trouble != null || s.noises.all.value.isNotEmpty())
                s.submit()
                withTimeout(120_000) { host.show.first { it!!.phase >= Phase.SCREEN || it.trouble != null } }.let { assertNull(it!!.trouble) }
                withTimeout(30_000) { s.saved.first { it != null } }
                s.close()
            }
        } finally { host.close() }
    }

    /** Somebody leaves right after recording, and finds everything again in the next show with this clip. */
    @Test fun recordingsAreKept() = runBlocking {
        val made = app.maker.make(Video("", "Kept", "", null, 12.0), Raw(asset("whole.mp4")), 2_000, 8_000) {}
        val clip = made.copy(lines = listOf(Line(0, 1_000, 1_800, "One", 0), Line(1, 2_600, 3_400, "Two", 1)))
        app.shelf.save(clip)
        val folder = File(box, "drafts")
        /** A show by one person, up to the booth. */
        suspend fun inBooth(name: String, drafts: Drafts, then: suspend (Session) -> Unit) {
            val at = File(box, name).apply { mkdirs() }
            val host = Host("Ada", "A", name, at, files = { null })
            host.open()
            try {
                withContext(Dispatchers.Main) {
                    val s = Session(app, host, app.shelf, app.maker, app.studio, app.prefs, at, drafts)
                    host.ask(Ask.Pick(clip, false))
                    withTimeout(60_000) { host.show.first { x -> x!!.clip != null && x.players.all { it.ready } } }
                    host.ask(Ask.Start(7, host.now()))
                    withTimeout(10_000) { host.show.first { it?.phase == Phase.RECORD } }
                    then(s)
                    s.close()
                }
            } finally { host.close() }
        }
        val first = Drafts(folder)
        var before = 0L
        inBooth("first", first) { s ->
            s.record(clip.lines[0]); s.idle()
            s.record(clip.lines[1]); s.idle(); s.record(clip.lines[1]); s.idle()
            // The third recording of a line looks like the second to the booth, and has to be written all the same.
            before = System.currentTimeMillis()
            s.record(clip.lines[1]); assertEquals(setOf(0, 1), s.idle().recorded)
        }
        withTimeout(10_000) { first.all.first { d -> d.any { it.takes.keys == setOf(0, 1) && it.at >= before } } }
        // As after a restart: only what is on the disk counts.
        val again = Drafts(folder)
        val draft = again.find("show ${clip.id}")!!
        assertTrue(draft.alone)
        assertEquals(setOf(0, 1), again.takes(draft, clip.lines).keys)
        inBooth("second", again) { s ->
            assertEquals(setOf(0, 1), withTimeout(10_000) { s.booth.first { it.back } }.recorded)
            s.submit()
            withTimeout(120_000) { s.seat.show.first { it!!.phase >= Phase.SCREEN || it.trouble != null } }.let { assertNull(it!!.trouble) }
            // They go once the dub is on the shelf, and not before.
            withTimeout(30_000) { s.saved.first { it != null } }
            assertTrue(again.all.value.isEmpty())
        }
    }

    /** Without Tritomite there is no kit, and nothing minds. */
    @Test fun worksWithoutTheKit() = runBlocking {
        app.kit.look()
        assertFalse(app.kit.home)
        assertTrue(app.kit.there.value.isEmpty())
        assertNull(app.kit.sounds(FloatArray(Kit.SMALL * 4)))
    }

    /** From the last voice to the points, all by itself. */
    private suspend fun premiere(a: Session, b: Session, host: Host) {
        val began = System.nanoTime()
        withTimeout(120_000) { host.show.first { it!!.phase == Phase.SCREEN || it.trouble != null } }.let { assertNull(it!!.trouble) }
        withTimeout(60_000) { host.show.first { it!!.cue != null } }
        Journal.note("PhoneTest", "The curtain rose after ${(System.nanoTime() - began) / 1_000_000} ms")
        kotlinx.coroutines.delay(4_000)
        val how = listOf(a, b).joinToString { s -> s.projector.player.run { "state $playbackState, wanted $playWhenReady, held back $playbackSuppressionReason, at $currentPosition, $playerError" } }
        assertTrue("both play: $how", a.projector.player.isPlaying && b.projector.player.isPlaying)
        // Whoever began up to 600 ms late catches up by 50 ms a second, see Projector.follow, so on a slow phone it takes longer than this.
        fun apart() = abs(a.projector.position - b.projector.position)
        val soon = System.nanoTime() + 7_000_000_000
        while (apart() >= 200 && System.nanoTime() < soon) kotlinx.coroutines.delay(100)
        apart().let { assertTrue("$it ms apart", it < 200) }
        withTimeout(30_000) { host.show.first { it!!.phase == Phase.RESULTS } }
        withTimeout(30_000) { a.saved.first { it != null }; b.saved.first { it != null } }
    }

    /** A request is asked for, answered and put together while the screen is off, and the dub ends up in the gallery. */
    @Test fun aRequestWithTheScreenOff() = runBlocking {
        shell("am start -W -n ${app.packageName}/${MainActivity::class.java.name}")
        val dub = try {
            app.backstage.during("Working") { tell ->
                shell("input keyevent 223")
                val made = app.maker.make(Video("", "Request", "", null, 12.0), Raw(asset("whole.mp4")), 2_000, 8_000) { tell(it.step.label, it.part) }
                assertTrue("in the foreground: ${service().take(3000)}", "isForeground=true" in service())
                val clip = made.copy(lines = listOf(Line(0, 1_000, 2_500, "One", 0), Line(1, 3_000, 4_500, "Two", 1)), roles = listOf("A", "B"))
                val r = app.posts.ask(clip, "Ada", "A")
                val wav = File(box, "take.wav")
                for ((who, role) in listOf("Milo" to 0, "Juno" to 1)) {
                    val line = clip.lines[role]
                    Wav.write(wav, Pcm(1, ShortArray(samples(clip.length)) { i -> if (i in samples(line.from)..samples(line.to)) (6_000 * sin(i * 0.05)).toInt().toShort() else 0 }))
                    app.posts.answer(r.id, Answer(r.id, who, who, "x", setOf(role)), wav)
                }
                assertTrue(app.posts.request(r.id)!!.open.isEmpty())
                app.posts.combine(r.id).also { assertEquals(it.id, app.posts.request(r.id)!!.dub) }
            }
        } finally { shell("input keyevent 224") }
        check(app.shelf.video(dub), 10_000)
        assertTrue(loud(app.shelf.video(dub), 1_600) > 0.1f); assertTrue(loud(app.shelf.video(dub), 3_600) > 0.1f)
        withTimeout(20_000) { while ("isForeground=true" in service()) delay(300) }
        if (Build.VERSION.SDK_INT >= 29) withTimeout(20_000) {
            while (app.contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, null, "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?", arrayOf("Request (dub)%"), null)!!.use { it.count } == 0) delay(300)
        }
    }

    /** One dub follows the other by itself, and after the last it is over. */
    @Test fun anEveningPlaysInARow() = runBlocking {
        val whole = asset("whole.mp4")
        for (n in 1..2) {
            val cut = File(box, "row$n.mp4")
            app.studio.cut(Raw(whole), 3_000, 5_000, false, cut) {}
            app.shelf.add(com.l0gic0l.kowalski.data.Dub("row$n", "Dub $n", emptyList(), n.toLong(), 2_000, evening = "row", show = "Row"), cut)
        }
        val page = phone.startActivitySync(android.content.Intent(phone.targetContext, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            phone.runOnMainSync { page.setContent { com.l0gic0l.kowalski.ui.theme.KowalskiTheme(app.prefs.now) { com.l0gic0l.kowalski.ui.dubs.ProgrammeScreen(androidx.lifecycle.viewmodel.compose.viewModel(page), "row") {} } } }
            phone.uiAutomation.serviceInfo = phone.uiAutomation.serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
            // Each is asked anew, as the app reports no changes to this test, and what was read before would be read again.
            fun all(n: android.view.accessibility.AccessibilityNodeInfo?): List<android.view.accessibility.AccessibilityNodeInfo> = if (n == null || !n.refresh()) emptyList() else listOf(n) + (0 until n.childCount).flatMap { all(n.getChild(it)) }
            val seen = mutableListOf<String>()
            val until = android.os.SystemClock.elapsedRealtime() + 90_000
            while ("Play again" !in seen && android.os.SystemClock.elapsedRealtime() < until) {
                val nodes = phone.uiAutomation.windows.flatMap { all(it.root) }
                // The row of the dub that plays is the selected one, which Android may also call checked.
                nodes.filter { it.isSelected || it.isChecked }.flatMap { all(it) }.firstNotNullOfOrNull { Regex("Dub [12]").find("${it.text} ${it.contentDescription}")?.value }?.let { if (it !in seen) seen += it }
                if (nodes.any { it.contentDescription?.toString() == "Play again" }) seen += "Play again"
                delay(200)
            }
            val last = phone.uiAutomation.windows.flatMap { all(it.root) }.filter { it.packageName == app.packageName }.joinToString { "${it.className}: ${it.text}/${it.contentDescription}/${it.isSelected}/${it.isChecked}" }
            assertEquals(last, listOf("Dub 1", "Dub 2", "Play again"), seen)
        } finally {
            phone.runOnMainSync { page.finish() }
            app.shelf.dubs.value.filter { it.evening == "row" }.forEach(app.shelf::delete)
        }
    }

    /** A dialog with a text field never comes to rest in Robolectric, so it is tried here. */
    @Test fun aNoiseGetsAName() {
        val here = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val got = java.util.concurrent.atomic.AtomicReference<String?>()
        val page = here.startActivitySync(android.content.Intent(here.targetContext, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        here.runOnMainSync { page.setContent { com.l0gic0l.kowalski.ui.show.Naming("Mine 1", {}) { got.set(it) } } }
        fun all(n: android.view.accessibility.AccessibilityNodeInfo?): List<android.view.accessibility.AccessibilityNodeInfo> = if (n == null) emptyList() else listOf(n) + (0 until n.childCount).flatMap { all(n.getChild(it)) }
        here.uiAutomation.serviceInfo = here.uiAutomation.serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        fun seen() = here.uiAutomation.windows.flatMap { all(it.root) }
        fun find(what: String, fits: (android.view.accessibility.AccessibilityNodeInfo) -> Boolean): android.view.accessibility.AccessibilityNodeInfo {
            // Not only in the window in front, as a message of the system may lie over the app on an emulator that has just started.
            repeat(200) { seen().firstOrNull(fits)?.let { return it }; Thread.sleep(100) }
            throw AssertionError("There is no $what, but " + seen().filter { it.packageName == app.packageName }.joinToString { "${it.packageName}/${it.className}: ${it.text ?: it.contentDescription}" } + shell("dumpsys window").lines().filter { "mCurrentFocus" in it || "mFocusedApp" in it })
        }
        val field = find("field") { it.isEditable }
        android.util.Log.i("PhoneTest", "In front: " + shell("dumpsys window").lines().filter { "mCurrentFocus" in it })
        // The field may have been drawn anew since it was found, and then the text goes nowhere. What is read back comes from a cache that
        // forgets only when the app reports a change, which it may not do yet right after its start. So the field itself is asked again.
        var typed = field
        for (turn in 1..20) {
            val taken = typed.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply { putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Evil laugh") })
            Thread.sleep(500)
            typed = find("field") { it.isEditable }
            val cached = typed.text
            val there = typed.refresh()
            android.util.Log.i("PhoneTest", "Typed, turn $turn: taken $taken, cached '$cached', now '${typed.text}', there $there")
            if (typed.text?.toString() == "Evil laugh") break
        }
        assertEquals("Evil laugh", typed.text?.toString())
        find("button") { it.isClickable && all(it).any { n -> n.text?.toString() == "Keep" } }.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
        repeat(50) { if (got.get() == null) Thread.sleep(100) }
        here.runOnMainSync { page.finish() }
        assertEquals("Evil laugh", got.get())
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
        // It has run when it gave an answer, even one without the video, or passed on what YouTube said ("[youtube] ...").
        val trouble = e.exceptionOrNull()
        assertTrue("$trouble, ${trouble?.cause}", trouble == null || "does not give out" in trouble.message.orEmpty() || "[youtube]" in trouble.cause?.message.orEmpty())
    }
}
