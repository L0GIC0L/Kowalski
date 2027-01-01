package com.l0gic0l.kowalski.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.l0gic0l.kowalski.KowalskiApp
import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Dub
import com.l0gic0l.kowalski.data.Line
import com.l0gic0l.kowalski.data.ThemeMode
import com.l0gic0l.kowalski.data.UiPrefs
import com.l0gic0l.kowalski.data.byEvening
import com.l0gic0l.kowalski.game.Act
import com.l0gic0l.kowalski.game.Ask
import com.l0gic0l.kowalski.game.Phase
import com.l0gic0l.kowalski.game.Player
import com.l0gic0l.kowalski.game.Rules
import com.l0gic0l.kowalski.game.ScriptMode
import com.l0gic0l.kowalski.game.Show
import com.l0gic0l.kowalski.net.Seat
import com.l0gic0l.kowalski.data.Pack
import com.l0gic0l.kowalski.post.Answer
import com.l0gic0l.kowalski.post.Posts
import com.l0gic0l.kowalski.sound.Pcm
import com.l0gic0l.kowalski.sound.Wav
import com.l0gic0l.kowalski.play.Session
import com.l0gic0l.kowalski.ui.adaptive.Fold
import com.l0gic0l.kowalski.ui.adaptive.LocalRoom
import com.l0gic0l.kowalski.ui.adaptive.roomFor
import com.l0gic0l.kowalski.ui.show.ShowScreen
import com.l0gic0l.kowalski.ui.theme.KowalskiTheme
import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import com.l0gic0l.kowalski.ui.components.ReadAlong
import com.l0gic0l.kowalski.ui.components.Timeline
import com.l0gic0l.kowalski.data.Script
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Walks through the app and takes a picture of every page. */
@RunWith(RobolectricTestRunner::class)
class ScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<KowalskiApp>()
    private val model by lazy { AppModel(app) }
    private var session: Session? = null

    private val clip = Clip(
        "penguins", "Penguins argue over a pebble", "Nature Channel", "https://www.youtube.com/watch?v=abcdefghijk", null, 12_000, 40_000, listOf("Big penguin", "Small penguin", "Narrator"),
        listOf(
            Line(0, 300, 3_600, "Excuse me, that is my pebble.", 0), Line(1, 4_000, 6_800, "Finders keepers, my friend.", 1), Line(2, 7_400, 12_000, "The colony watches in silence.", 2),
            Line(3, 12_600, 15_000, "I carried it all the way from the beach!", 0), Line(4, 15_200, 17_000, "And I carried it from you.", 1), Line(5, 18_000, 22_000, "It will be a long winter.", 2), Line(6, 23_000, 26_000, "", Line.ORIGINAL),
        ), made = 5,
    )
    private val people = listOf("Ada" to "\uD83D\uDC27", "Milo" to "\uD83E\uDD8A", "Juno" to "\uD83D\uDC38", "Theo" to "\uD83E\uDD96").mapIndexed { i, (n, f) -> Player("p$i", n, f, i, part = 1f) }
    private val cast = mapOf(0 to "p0", 1 to "p1", 2 to "p2", 3 to "p0", 4 to "p1", 5 to "p3")

    private inner class Chair(override val hosting: Boolean, first: Show) : Seat {
        override val me = if (hosting) "p0" else "p1"
        override val show = MutableStateFlow<Show?>(first)
        override val trouble = MutableStateFlow<String?>(null)
        override val over = MutableStateFlow(false)
        override val cheers = MutableSharedFlow<String>()
        val asked = mutableListOf<Ask>()
        override fun now() = 100_000L
        override fun ask(ask: Ask) { synchronized(asked) { asked += ask } }
        override suspend fun get(name: String, to: File, onPart: (Float) -> Unit) { to.parentFile?.mkdirs(); to.writeText("x") }
        override suspend fun put(name: String, file: File, onPart: (Float) -> Unit) = Unit
        override fun close() = Unit
    }

    private fun picture(to: File, a: Int, b: Int) {
        val bitmap = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawRect(0f, 0f, 320f, 180f, Paint().apply { shader = LinearGradient(0f, 0f, 320f, 180f, a, b, Shader.TileMode.CLAMP) })
        to.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    }

    /** Waits for something that comes from another thread. waitUntil alone only sleeps here, and what was posted to the main thread would never run. */
    private fun await(ms: Long, that: () -> Boolean) = rule.waitUntil(ms) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); that() }

    private fun fill() {
        for ((i, c) in listOf(clip, clip.copy(id = "news", title = "Weatherman loses his umbrella", made = 4), clip.copy(id = "cook", title = "The soup that fought back", made = 3)).withIndex()) {
            model.shelf.folder(c).mkdirs(); model.shelf.video(c).writeText("x"); picture(model.shelf.poster(c), 0xFF2B5876.toInt() + i * 0x401000, 0xFF4E9FAF.toInt() + i * 0x300000); model.shelf.save(c)
        }
        val file = File(app.cacheDir, "dub").apply { writeText("x") }
        model.shelf.add(Dub("d1", "Penguins argue over a pebble", listOf("\uD83D\uDC27 Ada", "\uD83E\uDD8A Milo"), System.currentTimeMillis() - 7_200_000, 28_000), file)
    }

    /**
     * Opens one picture before the pages open several at once: when two threads are the first to do so, the Android of
     * Robolectric ends the whole test program with "Class not found: java/nio/FloatBuffer".
     */
    private fun warm() { val f = File(app.cacheDir, "warm.jpg"); picture(f, 0, 0); ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) }

    @Before fun start() { warm(); app.prefs.change { UiPrefs(dynamicColor = false, reduceMotion = true, name = "Ada", playFirst = false) }; model.shelf.clips.value.forEach(model.shelf::delete); model.shelf.dubs.value.forEach(model.shelf::delete) }
    @After fun end() { session?.close(); model.leave(); app.drafts.all.value.forEach { app.drafts.delete(it.key) } }

    private fun show(fold: Fold = Fold(), opening: Opening? = null) = mutableStateOf(opening).let { o -> rule.setContent { Shell(model, o, fold) } }
    private fun play(show: Show, hosting: Boolean = true): Chair {
        val chair = Chair(hosting, show)
        val s = Session(app, chair, model.shelf, app.maker, app.studio, app.prefs, File(app.cacheDir, "box"), app.drafts).also { session = it }
        rule.setContent { KowalskiTheme(app.prefs.now) { BoxWithConstraints { CompositionLocalProvider(LocalRoom provides roomFor(maxWidth, maxHeight, Fold())) { ShowScreen(model, s) {} } } } }
        return chair
    }
    private fun room(phase: Phase, round: Int = 1) = Show("Ada's show", "p0", people, clip, bed = true, phase = phase, cast = if (phase == Phase.LOBBY) emptyMap() else cast, round = round)
    private fun shot(name: String) { rule.waitForIdle(); captureScreenRoboImage("src/test/screenshots/$name.png") }
    private fun tab(name: String) = rule.onAllNodesWithText(name).onLast().performClick()

    @Test fun `asks for a name first`() {
        app.prefs.change { copy(name = "") }
        show()
        shot("name")
                rule.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test fun `every tab`() {
        fill(); show(); shot("stage")
        tab("Clips"); shot("clips")
        tab("Dubs"); shot("dubs")
        tab("Settings"); shot("settings")
        rule.onNodeWithText("Recording").performClick(); shot("settings-recording")
        rule.onNodeWithText("Try effects at once").performClick()
        assertTrue(!app.prefs.now.tryEffects)
        rule.onNodeWithContentDescription("Back").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Finished dubs").performScrollTo().performClick(); shot("settings-dubs")
        rule.onNodeWithContentDescription("Back").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Search settings").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithContentDescription("Search settings").performTextInput("bluetooth"); shot("settings-search")
        rule.onNodeWithText("Move every recording").assertExists()
        rule.onNodeWithContentDescription("Close search").performClick(); rule.waitForIdle()
        tab("Clips"); rule.onNodeWithText("New clip", useUnmergedTree = true).performClick(); shot("add")
        rule.onNodeWithText("Good to dub").assertExists()
    }

    @Test fun `every setting is found`() {
        val pages = com.l0gic0l.kowalski.ui.settings.settingsPages(app.prefs.now, model, com.l0gic0l.kowalski.clip.Tool.entries.toSet(), "Dubs")
        fun find(words: String) = com.l0gic0l.kowalski.ui.settings.findSettings(pages, words)
        for (p in pages) for (r in p.groups.flatMap { it.rows }) assertTrue(r.title, find(r.title).any { (page, rows) -> page === p && r in rows })
        assertEquals(listOf("Look"), find("accent colour").map { it.first.title })
        assertEquals(listOf("Finished dubs"), find("subtitles").map { it.first.title })
        assertTrue(find("no such thing").isEmpty())
    }

    @Test @Config(qualifiers = "w900dp-h700dp-xhdpi") fun `settings lie beside each other on a wide screen`() {
        show(); tab("Settings"); shot("wide-settings")
        rule.onNodeWithText("Hear the clip while you record").assertExists()
        rule.onNodeWithText("Look").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Accent color").assertExists()
        shot("wide-settings-look")
    }

    @Test fun `suggestions of guests`() {
        fill()
        val wish = clip.copy(id = "w", title = "Two cats discuss the weather", link = "https://www.youtube.com/watch?v=abcdefghijk")
        play(room(Phase.LOBBY, 0).copy(wishes = mapOf("p1" to wish)))
        rule.onNodeWithText("Two cats discuss the weather").performScrollTo()
        shot("lobby-wish")
        rule.onNodeWithText("From Milo").assertExists()
        rule.onNodeWithText("Play").assertIsEnabled()
    }

    @Test fun `a guest suggests a clip`() {
        fill()
        val seat = play(room(Phase.LOBBY, 0), hosting = false)
        rule.onNodeWithText("Suggest a clip").performScrollTo()
        shot("lobby-guest")
        rule.runOnUiThread { seat.show.value = seat.show.value!!.copy(wishes = mapOf(seat.me to clip.copy(title = "Mine"))) }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Take your suggestion back").performScrollTo().performClick()
        assertTrue(seat.asked.any { it == Ask.Wish(null) })
    }

    @Test fun `words on a dub`() {
        val file = File(app.cacheDir, "dub").apply { writeText("x") }
        model.shelf.add(Dub("d2", "Penguins argue over a pebble", listOf("\uD83D\uDC27 Ada"), System.currentTimeMillis(), 28_000, listOf(com.l0gic0l.kowalski.data.Caption(0, 4_000, "Excuse me, that is my pebble, and I have been looking for it since Tuesday.", 0), com.l0gic0l.kowalski.data.Caption(1_000, 3_000, "Prove it!", 1))), file)
        app.prefs.change { copy(subtitles = true) }
        show(); tab("Dubs"); rule.onNodeWithText("Penguins argue over a pebble").performClick()
        shot("dub-words")
        rule.onNodeWithText("Words on the video").performScrollTo().performClick()
        assertTrue(!app.prefs.now.subtitles)
    }

    @Test fun `an evening is watched in a row`() {
        val file = File(app.cacheDir, "dub").apply { writeText("x") }
        val now = System.currentTimeMillis()
        fun add(id: String, title: String, ago: Long, evening: String?) = model.shelf.add(Dub(id, title, listOf("\uD83D\uDC27 Ada", "\uD83E\uDD8A Milo"), now - ago * 60_000, 28_000, evening = evening, show = evening?.let { "Ada's show" }), file)
        add("e1", "Penguins argue over a pebble", 90, "e"); add("e2", "Weatherman loses his umbrella", 70, "e"); add("e3", "The soup that fought back", 50, "e")
        add("s1", "Two cats discuss the weather", 300, null); add("s2", "Alone on its evening", 200, "f")
        assertEquals(listOf("e" to listOf("e1", "e2", "e3"), null to listOf("s2", "s1")), model.shelf.dubs.value.byEvening().map { (p, d) -> p?.id to d.map { it.id } })
        show(); tab("Dubs"); shot("dubs-evening")
        rule.onNodeWithText("Single dubs").assertExists()
        rule.onNodeWithText("Play all").performClick(); shot("programme")
        rule.onNodeWithContentDescription("Pause").performClick(); rule.waitForIdle()
        rule.onNodeWithContentDescription("Play").assertExists()
        rule.onNodeWithContentDescription("Next dub").performClick(); rule.waitForIdle()
        rule.onNodeWithContentDescription("Next dub").performClick(); rule.waitForIdle()
        rule.onNodeWithContentDescription("Next dub").assertIsNotEnabled()
        rule.onAllNodesWithText("The soup that fought back").assertCountEquals(2)
        rule.runOnUiThread { listOf("e1", "e2").forEach { id -> model.shelf.delete(model.shelf.dubs.value.first { it.id == id }) } }
        rule.waitForIdle()
        rule.onNodeWithText("Play all").assertDoesNotExist()
        rule.onNodeWithText("The soup that fought back").assertExists()
    }

    @Test fun `every tab when empty and dark`() {
        app.prefs.change { copy(theme = ThemeMode.DARK) }
        show(); shot("stage-empty")
        tab("Clips"); shot("clips-empty")
        rule.onNodeWithText("No clips yet").assertExists()
        tab("Dubs"); rule.onNodeWithText("No dubs yet").assertExists()
    }

    @Test @Config(qualifiers = "w900dp-h700dp-xhdpi") fun `on a wide screen`() {
        fill(); show(); shot("wide-stage")
        tab("Clips"); rule.onNodeWithText(clip.title).performClick(); shot("wide-editor")
    }

    @Test fun `the script can be edited and undone`() {
        fill(); show()
        tab("Clips"); rule.onNodeWithText(clip.title).performClick(); shot("editor")
        rule.onNodeWithText("Finders keepers, my friend.").performScrollTo().performClick(); shot("editor-line")
        rule.onNodeWithText("Split").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(8, model.shelf.clip("penguins")!!.lines.size)
        rule.onNodeWithContentDescription("Undo").performClick()
        rule.waitForIdle()
        assertEquals(clip.lines, model.shelf.clip("penguins")!!.lines)
        rule.onNodeWithText("Voices").performScrollTo().performClick()
        rule.onNodeWithContentDescription("One voice less").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(2, model.shelf.clip("penguins")!!.roles.size)
    }

    @Test fun `a room is opened, waits while a clip is chosen, and is left`() {
        fill(); show()
        rule.onNodeWithText("Host a show").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Pick a clip").performClick()
        rule.onNodeWithText("New clip").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Good to dub").assertExists()
        assertNotNull(model.session.value)
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("What shall we dub?").assertExists()
        rule.onNodeWithText("Pick a clip").performClick()
        rule.onNodeWithText(clip.title).performClick()
        await(20_000) { model.session.value?.seat?.show?.value?.clip?.id == "penguins" }
        rule.waitForIdle()
        rule.onNodeWithText("Start the show").assertIsEnabled()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        assertNull(model.session.value)
        rule.onNodeWithText("Host a show").assertExists()
    }

    @Test fun `a wrong code says so`() {
        show(opening = Opening(code = "nonsense"))
        rule.waitForIdle()
        assertNull(model.session.value)
        rule.onNodeWithText("No show has that code").assertExists()
    }

    @Test fun lobby() {
        fill()
        val seat = play(room(Phase.LOBBY, 0).copy(players = people.mapIndexed { i, p -> p.copy(part = if (i == 2) 0.6f else 1f) }, claims = mapOf(0 to "p1"), rules = Rules(minutes = 2)))
        shot("lobby")
        rule.onNodeWithText("Waiting for the clip on Juno").assertIsNotEnabled()
        rule.onNodeWithText("Start without Juno").performClick()
        assertTrue((seat.asked.last() as Ask.Start).without)
        seat.show.value = seat.show.value!!.copy(players = people)
        rule.waitForIdle()
        rule.onNodeWithText("Start the show").assertIsEnabled().performClick()
        assertTrue(seat.asked.any { it is Ask.Start })
        rule.onNodeWithText("In turns").performScrollTo().performClick()
        assertTrue((seat.asked.last { it is Ask.Set } as Ask.Set).rules.turns)
        rule.onNodeWithText("Rewrite").performScrollTo().performClick()
        shot("lobby-rules")
        assertEquals(ScriptMode.REWRITE, (seat.asked.last { it is Ask.Set } as Ask.Set).rules.script)
    }

    @Test fun `a request goes out, comes in on another phone, and its answer comes back`() {
        fill(); show()
        model.shelf.bed(clip).writeText("bed")
        tab("Clips"); rule.onNodeWithText(clip.title).performClick()
        rule.onNodeWithText("Ask others for their voices").performScrollTo().performClick()
        await(20_000) { model.posts.all.value.isNotEmpty() }
        shot("request-mine")
        val mine = model.posts.all.value.single()
        assertEquals(listOf(0, 1, 2), mine.open)
        rule.onNodeWithText("Send in a messaging app").performScrollTo().assertIsEnabled()

        // The other phone has a shelf and requests of its own.
        fun box(name: String) = File(app.cacheDir, name).apply { deleteRecursively(); mkdirs() }
        val theirs = Posts(box("theirs"), model.shelf, app.maker, app.studio, box("s"))
        val sent = File(app.cacheDir, "sent").apply { outputStream().use { model.posts.write(mine, it) } }
        val got = box("got").let { b -> assertEquals(Pack.REQUEST, sent.inputStream().use { Pack.read(it, b) }); theirs.openRequest(b) }
        assertEquals(mine.clip, got.clip); assertTrue(!got.mine); assertEquals("bed", theirs.bed(got).readText())
        val wav = File(app.cacheDir, "w.wav").also { Wav.write(it, Pcm(1, ShortArray(1000) { 5 })) }
        val done = theirs.answer(got.id, Answer(got.id, "m", "Milo", "\uD83E\uDD8A", setOf(1, 9)), wav)
        val back = File(app.cacheDir, "back").apply { outputStream().use { theirs.write(done, done.answers.single(), it) } }
        val now = box("back2").let { b -> assertEquals(Pack.ANSWER, back.inputStream().use { Pack.read(it, b) }); model.posts.openAnswer(b) }
        assertEquals(listOf(0, 2), now.open)
        assertEquals(1000, Wav.read(model.posts.take(now, now.answers.single())).data.size)
        shot("request-answered")
        rule.onNodeWithText("1 line, recorded by Milo", substring = true).assertDoesNotExist()
        rule.onNodeWithText("2 lines, recorded by Milo").assertExists()
        // Neither who sent it nor who recorded matters: a third phone gets all of it from the second one, and can finish it.
        val third = Posts(box("third"), model.shelf, app.maker, app.studio, box("s"))
        val on = File(app.cacheDir, "on").apply { outputStream().use { theirs.write(done, it) } }
        fun opened(p: Posts, f: File) = box("on2").let { b -> f.inputStream().use { Pack.read(it, b) }; p.openRequest(b) }
        val passed = opened(third, on)
        assertEquals(listOf("Milo") to setOf(1), passed.answers.map { it.name } to passed.answers.single().roles)
        val full = third.answer(passed.id, Answer(passed.id, "t", "Theo", "x", setOf(0, 2), at = 1), wav)
        assertTrue(full.open.isEmpty())
        // Back on the first phone only what is new is taken in, and opening it twice changes nothing.
        val whole = File(app.cacheDir, "whole").apply { outputStream().use { third.write(full, it) } }
        assertEquals(setOf("Milo", "Theo"), opened(model.posts, whole).answers.map { it.name }.toSet())
        assertEquals(2, opened(model.posts, whole).answers.size)
        assertTrue(model.posts.all.value.single().let { it.mine && it.open.isEmpty() })
        // Someone else for one of two voices takes only that one.
        val less = model.posts.answer(mine.id, Answer(mine.id, "k", "Kim", "x", setOf(0)), wav)
        assertEquals(setOf(2), less.answers.first { it.name == "Theo" }.roles)
        // Someone else for the same voice takes the place of the first.
        assertEquals(listOf("Juno"), model.posts.answer(mine.id, Answer(mine.id, "j", "Juno", "x", setOf(0, 1, 2)), wav).answers.map { it.name })
        model.posts.delete(mine)
        rule.waitForIdle()
        rule.onNodeWithText("Dub requests").assertDoesNotExist()
        theirs.delete(got)
    }

    @Test fun `a request is recorded without a room`() {
        fill(); show()
        rule.onNodeWithText("Dub requests").performScrollTo()
        shot("stage-requests")
        val r = kotlinx.coroutines.runBlocking { model.posts.ask(clip, "Ada", "x") }
        rule.runOnUiThread { model.record(r, setOf(0)) }
        await(10_000) { model.session.value?.seat?.show?.value?.phase == Phase.LOBBY || model.session.value?.seat?.show?.value?.phase == Phase.RECORD }
        await(10_000) { model.session.value?.seat?.show?.value?.phase == Phase.RECORD }
        shot("request-booth")
        rule.onNodeWithText("Tap the microphone to record").assertExists()
        rule.onNodeWithContentDescription("Play").assertExists()
        assertEquals(setOf(0, 3), model.session.value!!.seat.show.value!!.cast.keys)
        model.posts.delete(r)
    }

    @Test fun `a backup brings the scripts back`() {
        fill(); show()
        val file = File(app.cacheDir, "b.zip").apply { outputStream().use { app.keeper.write(it) } }
        model.shelf.clips.value.forEach(model.shelf::delete)
        val box = File(app.cacheDir, "unzipped").apply { deleteRecursively() }
        assertEquals(Pack.BACKUP, file.inputStream().use { Pack.read(it, box) })
        assertEquals(3, app.keeper.read(box))
        assertEquals(0, app.keeper.read(box))
        assertEquals(clip.lines, model.shelf.away.value.first { it.id == "penguins" }.lines)
        tab("Clips"); shot("clips-away")
        rule.onNodeWithText("From your backup").assertExists()
        model.shelf.away.value.forEach(model.shelf::delete)
    }

    @Test fun writing() {
        fill()
        val seat = play(room(Phase.WRITE))
        rule.onAllNodesWithText("What do they say now?").onFirst().performTextInput("Hand over the sandwich, Gerald.")
        rule.mainClock.advanceTimeBy(500)
        shot("write")
        assertEquals(Ask.Write(0, "Hand over the sandwich, Gerald."), seat.asked.last { it is Ask.Write })
    }

    private val answer = "1. \"Hand over the sandwich, Gerald.\"\n2. **My mother knits submarines.**\n3. Is this the queue for the moon?"

    @Test fun `ideas for a line`() {
        fill(); com.l0gic0l.kowalski.play.FakeWriter(answer).install(app)
        val seat = play(room(Phase.WRITE).copy(scene = "Two penguins run a very bad hotel."))
        await(20_000) { rule.onAllNodesWithText("Ideas for this line").fetchSemanticsNodes().size == 2 }
        rule.onNodeWithText("Two penguins run a very bad hotel.").assertExists()
        rule.onAllNodesWithText("Ideas for this line").onFirst().performScrollTo().performClick()
        await(20_000) { rule.onAllNodesWithText("My mother knits submarines.").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("My mother knits submarines.").performScrollTo().performClick()
        await(20_000) { rule.mainClock.advanceTimeBy(100); synchronized(seat.asked) { Ask.Write(0, "My mother knits submarines.") in seat.asked } }
        shot("write-ideas")
        // The ideas are there a moment before the model is done.
        await(20_000) { rule.onAllNodesWithText("Other ideas").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun `ideas while improvising`() {
        fill(); com.l0gic0l.kowalski.play.FakeWriter(answer).install(app)
        play(room(Phase.RECORD).copy(rules = Rules(script = ScriptMode.IMPROVISE)))
        await(20_000) { rule.onAllNodesWithText("What could I say?").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("What could I say?").performScrollTo().performClick()
        await(20_000) { rule.onAllNodesWithText("Hand over the sandwich, Gerald.").fetchSemanticsNodes().isNotEmpty() }
        // What is picked stands under the picture, to be read like any other line.
        rule.onNodeWithText("Hand over the sandwich, Gerald.").performScrollTo().performClick(); rule.waitForIdle(); shot("booth-ideas")
        rule.onAllNodesWithText("Hand over the sandwich, Gerald.").assertCountEquals(2)
        rule.onNodeWithText("Say something!").assertDoesNotExist()
        // Each line has ideas of its own.
        rule.onNodeWithContentDescription("The next line").performClick(); rule.waitForIdle()
        rule.onNodeWithText("My mother knits submarines.").assertDoesNotExist()
        rule.onNodeWithText("What could I say?").assertExists()
    }

    @Test fun `the host picks a scene`() {
        fill(); val writer = com.l0gic0l.kowalski.play.FakeWriter("Two penguins run a very bad hotel.\nThe pebble is a job interview.\nThey are spies who forgot the password."); writer.install(app)
        val seat = play(room(Phase.LOBBY, 0))
        await(20_000) { rule.onAllNodesWithText("Think of a scene").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Think of a scene").performScrollTo().performClick()
        await(20_000) { rule.onAllNodesWithText("The pebble is a job interview.").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("The pebble is a job interview.").performScrollTo(); shot("lobby-scene")
        rule.onNodeWithText("The pebble is a job interview.").performClick()
        assertEquals(Ask.Scene("The pebble is a job interview."), seat.asked.last())
        writer.refuse = "Tritomite ran out of memory"
        await(20_000) { rule.onAllNodesWithText("Other ideas").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Other ideas").performScrollTo().performClick()
        await(20_000) { rule.onAllNodesWithText("Tritomite ran out of memory").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("The pebble is a job interview.").assertExists()
    }

    @Test fun `without the model there is no word of ideas`() {
        fill(); play(room(Phase.LOBBY, 0))
        rule.waitForIdle()
        rule.onNodeWithText("Think of a scene").assertDoesNotExist(); rule.onNodeWithText("Scene").assertDoesNotExist()
        rule.runOnUiThread { (session!!.seat.show as MutableStateFlow<Show?>).value = room(Phase.WRITE) }; rule.waitForIdle()
        rule.onAllNodesWithText("What do they say now?").assertCountEquals(2)
        rule.onNodeWithText("Ideas for this line").assertDoesNotExist()
    }

    @Test fun `sounds and noises in the booth`() {
        fill()
        // Two of Ada's three lines are at the same time, and the second of them is a scream.
        val loud = clip.copy(lines = clip.lines.map { if (it.id == 1) it.copy(from = 1_000, to = 3_000, text = "Scream", sound = true) else it })
        val seat = play(room(Phase.RECORD).copy(clip = loud, cast = cast + (1 to "p0")))
        rule.onNodeWithText("Or 2 lines in one go").assertExists()
        rule.onNodeWithContentDescription("The next line").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Small penguin, a sound, 2.0 seconds").assertExists()
        rule.onNodeWithText("(Scream)").assertExists()
        shot("booth-sound")
        session!!.noises.add(ShortArray(4_000) { 9_000 })
        rule.onNodeWithText("Noises").performScrollTo().performClick()
        rule.onNodeWithText("Record a noise of your own").performScrollTo()
        shot("booth-noises")
        rule.onNodeWithText("Mine 1").performClick()
        assertEquals("Mine 1", session!!.booth.value.drops.single().pad.label)
        rule.onNodeWithContentDescription("Delete Mine 1").performClick()
        assertTrue(session!!.noises.all.value.isEmpty())
        assertEquals("what was dropped stays", 1, session!!.booth.value.drops.size)
        assertTrue(seat.asked.none { it is Ask.Done })
        @Suppress("UNCHECKED_CAST") val state = com.l0gic0l.kowalski.play.Session::class.java.getDeclaredField("state").apply { isAccessible = true }.get(session) as kotlinx.coroutines.flow.MutableStateFlow<com.l0gic0l.kowalski.play.Booth>
        rule.runOnUiThread { state.value = state.value.copy(recorded = setOf(1), older = setOf(1)) }
        rule.onNodeWithText("Change to the take before").performScrollTo(); shot("booth-before")
        rule.onNodeWithText("Volume").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithContentDescription("The clip's sound here").performScrollTo(); shot("booth-loud")
        rule.runOnUiThread { session!!.behind(30, 1) }; rule.waitForIdle()
        rule.onNodeWithText("30 %").assertExists()
        val made = session!!.noises.add(ShortArray(4_000) { 9_000 })
        state.value = state.value.copy(fresh = made) // a dialog with a text field never comes to rest in Robolectric, PhoneTest opens it
        session!!.name("Evil laugh")
        assertEquals(listOf("Evil laugh"), session!!.noises.all.value.map { it.label })
        assertEquals(null, session!!.booth.value.fresh)
    }

    @Test fun `a sound is added to the script`() {
        fill(); show()
        tab("Clips"); rule.onNodeWithText(clip.title).performClick()
        rule.onNodeWithText("Sound").performScrollTo().performClick(); rule.waitForIdle()
        shot("editor-sound")
        rule.onNodeWithText("Which sound").performTextInput("Evil laugh")
        rule.waitForIdle()
        val line = model.shelf.clip(clip.id)!!.lines.single { it.sound }
        assertEquals("Evil laugh", line.text); assertEquals("(Evil laugh)", line.read())
    }

    @Test fun `a part of a clip is blocked out`() {
        fill(); show()
        tab("Clips"); rule.onNodeWithText(clip.title).performClick()
        rule.onNodeWithText("Clip sound").performScrollTo().performClick(); rule.waitForIdle(); shot("editor-sounds")
        rule.onNodeWithText("Block out a part at 0:00.0").performScrollTo().performClick(); rule.waitForIdle()
        val cover = model.shelf.clip("penguins")!!.lines.single { it.cover }
        assertEquals(Triple(0L, 1_500L, 0), Triple(cover.from, cover.to, cover.behind))
        rule.onNodeWithText("(blocked out)").performScrollTo(); shot("editor-blocked")
        rule.onNodeWithText("Blocked out").assertExists()
    }

    @Test fun `a long video is found and a piece of it chosen`() {
        fill(); show(); tab("Clips"); rule.onNodeWithText("New clip", useUnmergedTree = true).performClick(); rule.waitForIdle()
        fun state(name: String) = AppModel::class.java.getDeclaredField(name).apply { isAccessible = true }.get(model)
        val planet = com.l0gic0l.kowalski.clip.Video("https://youtu.be/aaaaaaaaaaa", "A whole evening with the emperor penguins", "Nature channel", null, 5_400.0)
        // YouTube is not asked in a test, so what it would have answered is made up.
        @Suppress("UNCHECKED_CAST") (state("searching") as kotlinx.coroutines.flow.MutableStateFlow<Search>).value = Search("nature documentary", videos = listOf(planet, planet.copy(link = "https://youtu.be/bbbbbbbbbbb", title = "Penguins in two minutes", seconds = 120.0)), more = true, asked = 30)
        shot("add-found")
        rule.onAllNodesWithText("Long, so it takes a while to fetch").assertCountEquals(1)
        rule.onNodeWithText("More videos").assertExists()
        val file = File(app.cacheDir, "long.mp4").apply { writeText("x") }
        @Suppress("UNCHECKED_CAST") (state("cut") as kotlinx.coroutines.flow.MutableStateFlow<Cutting>).value = Cutting(planet, com.l0gic0l.kowalski.clip.Raw(file))
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Where in the video").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(3_600_000f) }
        shot("add-trim")
        rule.onNodeWithText("1:00:00.0 to 1:00:30.0").assertExists()
        rule.onNodeWithContentDescription("Move the End by +1 seconds").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("1:00:00.0 to 1:00:31.0").assertExists()
    }

    @Test fun `recordings are back after the app was closed`() {
        fill()
        val tone = ShortArray(com.l0gic0l.kowalski.sound.samples(3_500)) { i -> (9_000 * kotlin.math.sin(i * 0.05) * kotlin.math.abs(kotlin.math.sin(i * 0.00009))).toInt().toShort() }
        app.drafts.save(com.l0gic0l.kowalski.play.Draft("show penguins", clip, System.currentTimeMillis(), 2, mapOf(0 to com.l0gic0l.kowalski.sound.samples(300)), pitches = mapOf(0 to 3), alone = true), mapOf(0 to com.l0gic0l.kowalski.sound.Take(com.l0gic0l.kowalski.sound.samples(300), tone)))
        play(room(Phase.RECORD))
        await(20_000) { session!!.booth.value.back }
        rule.waitForIdle()
        assertEquals(setOf(0), session!!.booth.value.recorded); assertEquals(mapOf(0 to 3), session!!.booth.value.pitches)
        rule.onNodeWithText("Line 2 of 2").assertExists(); shot("booth-back")
        rule.onNodeWithContentDescription("The line before").performClick(); rule.waitForIdle()
        @Suppress("UNCHECKED_CAST") (Session::class.java.getDeclaredField("drawnClip").apply { isAccessible = true }.get(session) as kotlinx.coroutines.flow.MutableStateFlow<FloatArray>).value = FloatArray(2_800) { i -> if (i in 60..330 || i > 380) 0.5f * kotlin.math.abs(kotlin.math.sin(i * 0.05f) * kotlin.math.cos(i * 0.31f)) else 0.04f }
        shot("booth-wave")
        // Leaving at once still keeps what was changed last.
        session!!.pitch(5, 0); session!!.close()
        await(20_000) { app.drafts.find("show penguins")?.pitches == mapOf(0 to 5) }
    }

    @Test fun `recordings of last time can be thrown away`() {
        fill()
        app.drafts.save(com.l0gic0l.kowalski.play.Draft("show penguins", clip, System.currentTimeMillis(), 2, mapOf(0 to 0), alone = true), mapOf(0 to com.l0gic0l.kowalski.sound.Take(0, ShortArray(20_000) { 900 })))
        play(room(Phase.RECORD)); await(20_000) { session!!.booth.value.back }; rule.waitForIdle()
        rule.onNodeWithText("Start over").performScrollTo().performClick(); rule.waitForIdle()
        assertTrue(session!!.booth.value.recorded.isEmpty()); assertTrue(app.drafts.all.value.isEmpty())
    }

    @Test fun `the stage leads back to what was begun, and a held button goes on`() {
        fill()
        app.drafts.save(com.l0gic0l.kowalski.play.Draft("show penguins", clip, System.currentTimeMillis(), 6, mapOf(0 to 0, 1 to 0), alone = true), emptyMap())
        show(); rule.onNodeWithText("Go on recording").assertExists(); shot("stage-draft")
        rule.onNodeWithContentDescription("Throw these recordings away").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Go on recording").assertDoesNotExist()
        tab("Clips"); rule.onNodeWithText(clip.title).performClick()
        rule.onNodeWithText("Finders keepers, my friend.").performScrollTo().performClick(); rule.waitForIdle()
        fun end() = model.shelf.clip("penguins")!!.lines.first { it.text.startsWith("Finders") }.to
        val before = end()
        rule.onNodeWithContentDescription("Ends a tenth later").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(before + 100, end())
        rule.onNodeWithContentDescription("Ends a tenth earlier").performTouchInput { down(center); advanceEventTime(1_500); up() }; rule.waitForIdle()
        assertTrue("${end()}", end() < before - 200)
        rule.onNodeWithContentDescription("Undo").performClick(); rule.waitForIdle()
        assertEquals("a touch and holding are taken back together or one by one", true, end() in setOf(before, before + 100))
    }

    @Test fun `the original plays first`() {
        fill(); app.prefs.change { copy(playFirst = true) }
        val seat = play(room(Phase.RECORD), hosting = true)
        await(20_000) { session!!.booth.value.original }
        rule.onNodeWithText("The original. Record whenever you are ready.").assertExists()
        assertTrue(seat.asked.none { it is Ask.Done })
    }

    @Test fun booth() {
        fill()
        val seat = play(room(Phase.RECORD).copy(until = 190_000))
        shot("booth")
        rule.onNodeWithText("Line 1 of 2").assertExists()
        // There is no microphone here, so what it would have recorded is made up.
        @Suppress("UNCHECKED_CAST") val state = com.l0gic0l.kowalski.play.Session::class.java.getDeclaredField("state").apply { isAccessible = true }.get(session) as kotlinx.coroutines.flow.MutableStateFlow<com.l0gic0l.kowalski.play.Booth>
        state.value = state.value.copy(recorded = setOf(0))
        shot("booth-one")
        rule.onNodeWithText("Good, on to line 2").assertIsDisplayed()
        state.value = state.value.copy(recorded = setOf(0, 3))
        shot("booth-all")
        rule.onNodeWithText("Hand it in").assertIsDisplayed()
        rule.onNodeWithContentDescription("The next line").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Line 2 of 2").assertExists()
        // The effects lie in a row of their own, so the page is scrolled to what is below them.
        rule.onNodeWithContentDescription("Pitch of your voice").performScrollTo()
        rule.onAllNodesWithText("Giant").onFirst().performClick()
        rule.waitForIdle()
        assertEquals(mapOf(3 to com.l0gic0l.kowalski.sound.Effect.GIANT), session!!.booth.value.effects)
        rule.onNodeWithContentDescription("Pitch of your voice").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(4f) }
        rule.waitForIdle()
        assertEquals(mapOf(3 to 4), session!!.booth.value.pitches)
        rule.onNodeWithText("4 semitones higher").assertExists()
        shot("booth-pitch")
        rule.onNodeWithText("Use this voice for all 2 lines").performScrollTo().performClick()
        assertEquals(mapOf(0 to 4, 3 to 4), session!!.booth.value.pitches)
        rule.onNodeWithText("Noises").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Boing").performScrollTo().performClick()
        shot("booth-pads")
        assertEquals(1, session!!.booth.value.drops.size)
        assertTrue(seat.asked.none { it is Ask.Done })
    }

    @Test fun `in turns, and what the others do`() {
        fill()
        val busy = people.mapIndexed { i, p -> when (i) { 0 -> p.copy(done = true, got = 2); 1 -> p.copy(busy = com.l0gic0l.kowalski.game.Busy.RECORDING, got = 1); else -> p } }
        val seat = play(room(Phase.RECORD).copy(players = busy, rules = Rules(turns = true)), hosting = false)
        shot("booth-mine")
        rule.onNodeWithText("Done").assertExists()
        seat.show.value = room(Phase.RECORD).copy(rules = Rules(turns = true))
        shot("booth-turns")
        rule.onNodeWithText("Ada records now").assertExists()
        rule.onNodeWithText("You are next. You will hear what Ada said.").assertExists()
        seat.show.value = room(Phase.RECORD).copy(players = busy.map { it.copy(done = it.id != "p2") })
        shot("booth-done")
        rule.onNodeWithText("Still at it: Juno").assertExists()
    }

    @Test fun `two speak at once`() {
        fill()
        val both = Script.together(clip, 0)!!
        model.shelf.save(both)
        rule.setContent { KowalskiTheme(app.prefs.now) { Column { ReadAlong(both.parts, { it.text }, { "Voice ${it.role}" }, { it.role }, { it.role == 1 }, remember { mutableLongStateOf(1_500) }); Timeline(both.length, both.parts, { it.role }, remember { mutableLongStateOf(1_500) }) } } }
        shot("together")
        rule.onAllNodesWithText("Excuse me, that is my pebble.").assertCountEquals(2)
        rule.onNodeWithText("Voice 1, that's you").assertExists()
    }

    @Test fun `a voice is added to a line`() {
        fill(); show()
        tab("Clips"); rule.onNodeWithText(clip.title).performClick()
        rule.onNodeWithText("Finders keepers, my friend.").performScrollTo().performClick()
        rule.onNodeWithText("Add a voice").performScrollTo().performClick()
        shot("editor-together")
        assertEquals(listOf(1, 0), model.shelf.clip("penguins")!!.lines.filter { it.text.startsWith("Finders") }.map { it.role })
    }

    @Test fun premiere() {
        fill()
        val seat = play(room(Phase.SCREEN), hosting = false)
        shot("premiere")
        rule.onNodeWithText("It begins once all have the dub.", substring = true).assertExists()
        rule.onNodeWithText("\uD83D\uDC4F").performClick()
        rule.waitForIdle()
        assertTrue(seat.asked.any { it is Ask.Cheer })
        seat.show.value = room(Phase.VOTE)
        shot("vote")
        rule.onNodeWithText("Juno").performClick()
        assertEquals(Ask.Vote("p2"), seat.asked.last())
        seat.show.value = room(Phase.RESULTS).copy(players = people.mapIndexed { i, p -> p.copy(points = 340 - i * 70, gained = 140 - i * 20, timing = 90 - i) }, votes = mapOf("p0" to "p2", "p1" to "p2"), cheers = mapOf("p0" to 7))
        shot("results")
        rule.onNodeWithText("\uD83C\uDFC6 Best performance").assertExists()
    }

    @Test fun `the evening ends with a podium`() {
        fill()
        val bill = listOf(Act("Penguins argue over a pebble", mapOf("p0" to 140), mapOf("\uD83C\uDFC6 Best performance" to "p2")), Act("Weatherman loses his umbrella", mapOf("p2" to 90), mapOf("\uD83C\uDFC6 Best performance" to "p2")))
        val seat = play(room(Phase.RESULTS).copy(bill = bill, players = people.mapIndexed { i, p -> p.copy(points = 340 - i * 70, gained = 140 - i * 20) }), hosting = true)
        rule.onNodeWithText("End the evening").performScrollTo().performClick()
        assertEquals(Ask.Curtain(true), seat.asked.last())
        seat.show.value = seat.show.value!!.copy(curtain = true)
        rule.mainClock.advanceTimeBy(6_000)
        shot("ceremony")
        rule.onNodeWithText("Weatherman loses his umbrella").assertExists()
        rule.onNodeWithText("New evening").performScrollTo().performClick()
        assertEquals(Ask.Fresh, seat.asked.last())
    }

    @Test fun `mixing goes wrong, and the show ends`() {
        fill()
        val seat = play(room(Phase.MIX).copy(trouble = "The dub could not be put together."), hosting = true)
        rule.waitForIdle()
        rule.onNodeWithText("Again").assertExists()
        shot("mix-trouble")
        seat.over.value = true
        rule.waitForIdle()
        rule.onNodeWithText("The show is over").assertExists()
    }

    @Test fun `outtakes after the dub`() {
        fill()
        val seat = play(room(Phase.RESULTS).copy(outs = setOf(0, 1)))
        rule.onNodeWithText("They are being cut").performScrollTo().assertIsNotEnabled()
        rule.runOnUiThread { seat.show.value = seat.show.value!!.copy(reel = true) }
        rule.waitForIdle()
        rule.onNodeWithText("2 takes that did not make it, given away by you and Milo.").assertExists()
        rule.onNodeWithText("Show the outtakes").performScrollTo(); shot("outtakes")
        rule.onNodeWithText("Show the outtakes").performClick()
        assertTrue(seat.asked.any { it is Ask.Outtakes && it.cue?.on == true })
    }
}
