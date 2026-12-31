package com.l0gic0l.kowalski.play

import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.os.Bundle
import android.os.ParcelFileDescriptor
import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.data.Line
import com.l0gic0l.kowalski.game.Phase
import com.l0gic0l.kowalski.game.Show
import com.l0gic0l.tritomite.client.IAnswer
import com.l0gic0l.tritomite.client.ITritomite
import com.l0gic0l.tritomite.client.Jobs
import com.l0gic0l.tritomite.client.Tritomite
import com.l0gic0l.tritomite.client.TritomiteTrouble
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A Tritomite whose model always writes [text], a few letters at a time. */
class FakeWriter(var text: String) : ITritomite.Stub() {
    val asked = mutableListOf<Bundle>()
    var refuse: String? = null
    override fun state() = Bundle().apply { putInt(Jobs.VERSION_KEY, 1); putStringArray(Jobs.READY, arrayOf(Jobs.PART_TEXT)) }
    override fun work(job: String, s: Bundle, input: ParcelFileDescriptor?, output: ParcelFileDescriptor?, answer: IAnswer) {
        assertEquals(Jobs.WRITE, job)
        asked += s
        refuse?.let { answer.failed(it); return }
        text.chunked(7).forEach(answer::piece)
        answer.done(Bundle().apply { putString(Jobs.TEXT, text) })
    }
    override fun stop(answer: IAnswer) = Unit

    fun install(app: Application) {
        val key = arrayOf(Signature("0a"))
        val pm = shadowOf(app.packageManager)
        pm.getInternalMutablePackageInfo(app.packageName).signatures = key
        @Suppress("DEPRECATION") pm.installPackage(PackageInfo().apply { packageName = Tritomite.PACKAGE; signatures = key })
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(Tritomite.PACKAGE, "x"), this)
        shadowOf(app).setBindServiceCallsOnServiceConnectedDirectly(true)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MuseTest {
    private val app = RuntimeEnvironment.getApplication()
    private val muse = Muse(Tritomite(app))
    private val clip = Clip("c", "Penguins argue", end = 40_000, roles = listOf("Big", "Small"), lines = List(20) { Line(it, it * 2_000L, it * 2_000L + 1_800, "Line $it", it % 2) })
    private val show = Show("s", "p0", clip = clip, phase = Phase.WRITE, words = mapOf(4 to "I sold your igloo"), scene = "They run a hotel.")
    private fun <T> all(f: Flow<T>): List<T> = runBlocking(Dispatchers.Default) { withTimeout(20_000) { f.toList() } }

    @Test fun `ideas come one after the other`() {
        val fake = FakeWriter("Here you go:\n1. One pebble, please\n2. \"Who are you?\"\n- Line 5\n3. I am the pebble").also { it.install(app) }
        val got = all(muse.lines(show, clip.lines[5]))
        assertEquals(listOf(listOf("One pebble, please"), listOf("One pebble, please", "Who are you?"), listOf("One pebble, please", "Who are you?", "I am the pebble")), got.dropWhile { it.isEmpty() })
        val wish = fake.asked.single().getString(Jobs.PROMPT)!!
        assertTrue(wish, ">> Small: Line 5\n" in wish && "Big: I sold your igloo\n" in wish && "They run a hotel." in wish)
        assertTrue("only what is near", "Line 12" !in wish && "at most 4 words" in wish)
        all(muse.lines(show, clip.lines[5], listOf("Something else")))
        assertTrue("Something else" in fake.asked.last().getString(Jobs.PROMPT)!!)
    }

    @Test fun `a line that is too long is better than none`() {
        val long = "This is a very long line that nobody could ever say in less than two seconds"
        FakeWriter("$long\nShort one").also { it.install(app) }
        assertEquals(listOf("Short one"), all(muse.lines(show, clip.lines[5])).last())
        FakeWriter(long).install(app)
        assertEquals(listOf(long), all(Muse(Tritomite(app)).lines(show, clip.lines[5])).last())
    }

    @Test fun `trouble is told`() {
        val fake = FakeWriter("\n").also { it.install(app) }
        assertThrows(TritomiteTrouble::class.java) { all(muse.scenes(clip)) }
        fake.refuse = "Not enough memory"
        assertEquals("Not enough memory", assertThrows(TritomiteTrouble::class.java) { all(muse.scenes(clip)) }.message)
    }

    @Test fun `without Tritomite nothing is offered`() {
        runBlocking(Dispatchers.Default) { muse.look() }
        assertFalse(muse.readyNow)
        assertTrue(muse.opening().dataString!!.endsWith("Tritomite/releases/latest"))
        FakeWriter("x").install(app)
        runBlocking(Dispatchers.Default) { muse.look() }
        assertTrue(muse.readyNow)
    }

    @Test fun `the answers of models are tidied`() {
        assertEquals(listOf("A b", "Two words", "C, d!"), Muse.ideas("Sure! Three ideas:\n\n* **A b**\n2) \u201CTwo words\u201D\n\u2022 C, d!\n4. Too many", 50))
        assertEquals(listOf("New"), Muse.ideas("<think>Hm\nOld</think>\nold.\nNew\nNEW!", 50, listOf("Old")))
        assertTrue(Muse.ideas("<think>still at it\nand on", 50).isEmpty())
        assertEquals("numbers that belong to the words stay", listOf("3 penguins walk in"), Muse.ideas("3 penguins walk in", 50))
    }
}
