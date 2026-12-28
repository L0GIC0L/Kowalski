package com.l0gic0l.kowalski.ui

import android.graphics.Bitmap
import android.graphics.Canvas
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
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.l0gic0l.kowalski.KowalskiApp
import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Dub
import com.l0gic0l.kowalski.data.Line
import com.l0gic0l.kowalski.data.ThemeMode
import com.l0gic0l.kowalski.data.UiPrefs
import com.l0gic0l.kowalski.game.Ask
import com.l0gic0l.kowalski.game.Phase
import com.l0gic0l.kowalski.game.Player
import com.l0gic0l.kowalski.game.Rules
import com.l0gic0l.kowalski.game.ScriptMode
import com.l0gic0l.kowalski.game.Show
import com.l0gic0l.kowalski.net.Seat
import com.l0gic0l.kowalski.play.Session
import com.l0gic0l.kowalski.ui.adaptive.Fold
import com.l0gic0l.kowalski.ui.adaptive.LocalRoom
import com.l0gic0l.kowalski.ui.adaptive.roomFor
import com.l0gic0l.kowalski.ui.show.ShowScreen
import com.l0gic0l.kowalski.ui.theme.KowalskiTheme
import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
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

    private fun fill() {
        for ((i, c) in listOf(clip, clip.copy(id = "news", title = "Weatherman loses his umbrella", made = 4), clip.copy(id = "cook", title = "The soup that fought back", made = 3)).withIndex()) {
            model.shelf.folder(c).mkdirs(); model.shelf.video(c).writeText("x"); picture(model.shelf.poster(c), 0xFF2B5876.toInt() + i * 0x401000, 0xFF4E9FAF.toInt() + i * 0x300000); model.shelf.save(c)
        }
        val file = File(app.cacheDir, "dub").apply { writeText("x") }
        model.shelf.add(Dub("d1", "Penguins argue over a pebble", listOf("\uD83D\uDC27 Ada", "\uD83E\uDD8A Milo"), System.currentTimeMillis() - 7_200_000, 28_000), file)
    }

    @Before fun start() { app.prefs.change { UiPrefs(dynamicColor = false, reduceMotion = true, name = "Ada", key = "k") }; model.shelf.clips.value.forEach(model.shelf::delete); model.shelf.dubs.value.forEach(model.shelf::delete) }
    @After fun end() { session?.close(); model.leave() }

    private fun show(fold: Fold = Fold(), opening: Opening? = null) = mutableStateOf(opening).let { o -> rule.setContent { Shell(model, o, fold) } }
    private fun play(show: Show, hosting: Boolean = true): Chair {
        val chair = Chair(hosting, show)
        val s = Session(app, chair, model.shelf, app.maker, app.studio, app.prefs, File(app.cacheDir, "box")).also { session = it }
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
        tab("Clips"); rule.onNodeWithText("New clip", useUnmergedTree = true).performClick(); shot("add")
        rule.onNodeWithText("Good to dub").assertExists()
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
        rule.waitUntil(5_000) { model.session.value?.seat?.show?.value?.clip?.id == "penguins" }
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
        val seat = play(room(Phase.LOBBY).copy(players = people.mapIndexed { i, p -> p.copy(part = if (i == 2) 0.6f else 1f) }, claims = mapOf(0 to "p1"), rules = Rules(minutes = 2)))
        shot("lobby")
        rule.onNodeWithText("Waiting for the clip on Juno").assertIsNotEnabled()
        seat.show.value = seat.show.value!!.copy(players = people)
        rule.waitForIdle()
        rule.onNodeWithText("Start the show").assertIsEnabled().performClick()
        assertTrue(seat.asked.any { it is Ask.Start })
        rule.onNodeWithText("Rewrite").performScrollTo().performClick()
        shot("lobby-rules")
        assertEquals(ScriptMode.REWRITE, (seat.asked.last { it is Ask.Set } as Ask.Set).rules.script)
    }

    @Test fun writing() {
        fill()
        val seat = play(room(Phase.WRITE))
        rule.onAllNodesWithText("What do they say now?").onFirst().performTextInput("Hand over the sandwich, Gerald.")
        rule.mainClock.advanceTimeBy(500)
        shot("write")
        assertEquals(Ask.Write(0, "Hand over the sandwich, Gerald."), seat.asked.last { it is Ask.Write })
    }

    @Test fun booth() {
        fill()
        val seat = play(room(Phase.RECORD).copy(until = 190_000))
        shot("booth")
        rule.onNodeWithText("I carried it all the way from the beach!").performScrollTo().performClick()
        shot("booth-line")
        rule.mainClock.advanceTimeBy(500); shot("booth-line")
        rule.onAllNodesWithText("Giant").onFirst().performClick()
        rule.waitForIdle()
        assertEquals(mapOf(3 to com.l0gic0l.kowalski.sound.Effect.GIANT), session!!.booth.value.effects)
        rule.onNodeWithText("Boing").performScrollTo().performClick()
        shot("booth-pads")
        assertEquals(1, session!!.booth.value.drops.size)
        assertTrue(seat.asked.none { it is Ask.Done })
    }

    @Test fun premiere() {
        fill()
        val seat = play(room(Phase.SCREEN), hosting = false)
        shot("premiere")
        rule.onNodeWithText("The host starts the premiere.").assertExists()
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
}
