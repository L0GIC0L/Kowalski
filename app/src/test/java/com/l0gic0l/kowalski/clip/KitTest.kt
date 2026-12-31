package com.l0gic0l.kowalski.clip

import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.os.Bundle
import android.os.ParcelFileDescriptor
import com.l0gic0l.kowalski.data.Turn
import com.l0gic0l.kowalski.sound.Pcm
import com.l0gic0l.kowalski.sound.RATE
import com.l0gic0l.tritomite.client.IAnswer
import com.l0gic0l.tritomite.client.ITritomite
import com.l0gic0l.tritomite.client.Jobs
import com.l0gic0l.tritomite.client.Tritomite
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Kowalski with Tritomite, without it, and with a kit of its own from older days. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class KitTest {
    private val app = RuntimeEnvironment.getApplication()
    private val kit = Kit(app, CoroutineScope(Dispatchers.Default))
    private val old = File(app.noBackupFilesDir, "kit")

    private class Fake : ITritomite.Stub() {
        val parts = mutableSetOf<String>()
        val given = mutableListOf<String>()
        val asked = mutableListOf<Pair<String, Bundle>>()
        var refuse: String? = null
        override fun state() = Bundle().apply { putInt(Jobs.VERSION_KEY, 1); putStringArray(Jobs.READY, parts.toTypedArray()) }
        override fun work(job: String, s: Bundle, input: ParcelFileDescriptor?, output: ParcelFileDescriptor?, answer: IAnswer) {
            asked += job to s
            refuse?.let { answer.failed(it); return }
            answer.done(when (job) {
                Jobs.GIVE -> { given += "${s.getString(Jobs.PART)}/${s.getString(Jobs.FILE)}"; val part = s.getString(Jobs.PART)!!; if (given.count { it.startsWith("$part/") } == Tool.entries.first { it.id == part }.files.size) parts += part; null }
                Jobs.WORDS -> Bundle().apply { putStringArray(Jobs.TOKENS, arrayOf(" Mind", " your", " head")); putFloatArray(Jobs.TIMES, floatArrayOf(0.5f, 1f, 1.5f)) }
                Jobs.SPEAKERS -> Bundle().apply { putFloatArray(Jobs.FROM, floatArrayOf(0f, 1.5f)); putFloatArray(Jobs.TO, floatArrayOf(1f, 2f)); putIntArray(Jobs.WHO, intArrayOf(0, 1)) }
                else -> Bundle().apply { putIntArray(Jobs.COUNT, IntArray(200)) }
            })
        }
        override fun stop(answer: IAnswer) = Unit
    }
    private val fake = Fake()

    private fun install() {
        val key = arrayOf(Signature("0a"))
        val pm = shadowOf(app.packageManager)
        pm.getInternalMutablePackageInfo(app.packageName).signatures = key
        @Suppress("DEPRECATION") pm.installPackage(PackageInfo().apply { packageName = Tritomite.PACKAGE; signatures = key })
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(Tritomite.PACKAGE, "x"), fake)
        shadowOf(app).setBindServiceCallsOnServiceConnectedDirectly(true)
    }
    private fun fetched(vararg tools: Tool) = tools.forEach { t -> val home = File(old, t.name.lowercase()).apply { mkdirs() }; for (n in t.files + "done") File(home, n).writeText(n) }
    private fun look() = runBlocking(Dispatchers.Default) { withTimeout(20_000) { kit.look() } }
    private val sound = Pcm(2, ShortArray(RATE * 4) { if (it / 100 % 2 == 0) 9_000 else -9_000 })

    @Test fun `listens through Tritomite`() {
        install(); fake.parts += Tool.entries.map { it.id }; look()
        assertEquals(Tool.entries.toSet(), kit.there.value)
        assertEquals(listOf("Mind", "your", "head"), kit.words(sound)!!.words)
        assertEquals(listOf(Turn(0, 1000, 0), Turn(1500, 2000, 1)), kit.speakers(sound))
        assertTrue(kit.words(Pcm(2, ShortArray(RATE * 2)))!!.words.isEmpty())
        assertEquals("silence is not worth a call", 1, fake.asked.count { it.first == Jobs.WORDS })
        fake.refuse = "Tritomite ran out of memory"
        assertEquals("Tritomite ran out of memory", assertThrows(Trouble::class.java) { kit.words(sound) }.message)
        assertFalse(kit.withoutVoices(sound, File(app.cacheDir, "x.wav")))
    }

    @Test fun `long sounds go over in parts`() {
        install(); fake.parts += Jobs.PART_SOUNDS; look()
        assertTrue(kit.sounds(FloatArray(Kit.SMALL * 250))!!.isEmpty())
        // 497 looks, 200 at a time.
        assertEquals(3, fake.asked.count { it.first == Jobs.SOUNDS })
        val heard = Bundle().apply { putIntArray(Jobs.COUNT, intArrayOf(2, 0, 1)); putIntArray(Jobs.MARKS, intArrayOf(7, 9, 7)); putFloatArray(Jobs.SURE, floatArrayOf(0.5f, 0.2f, 0.9f)) }
        assertEquals(listOf(mapOf(7 to 0.5f, 9 to 0.2f), emptyMap(), mapOf(7 to 0.9f)), Kit.marks(heard))
    }

    @Test fun `without Tritomite the old kit waits`() {
        fetched(Tool.VOICES); look()
        assertFalse(kit.home); assertTrue(kit.there.value.isEmpty()); assertTrue(File(old, "voices/done").exists())
        assertNull(kit.words(sound)); assertNull(kit.speakers(sound)); assertFalse(kit.withoutVoices(sound, File(app.cacheDir, "x.wav")))
    }

    @Test fun `the old kit moves`() {
        install(); fetched(Tool.VOICES, Tool.WHO); fake.parts += Jobs.PART_WHO; fake.refuse = "There is not enough free space on this phone"; look()
        assertTrue(File(old, "voices/vocals.int8.onnx").exists())
        fake.refuse = null; look()
        assertEquals("what Tritomite has stays out of it", listOf("voices/vocals.int8.onnx", "voices/accompaniment.int8.onnx"), fake.given)
        assertEquals(setOf(Tool.VOICES, Tool.WHO), kit.there.value); assertFalse(old.exists()); assertNull(kit.moving.value)
    }
}
