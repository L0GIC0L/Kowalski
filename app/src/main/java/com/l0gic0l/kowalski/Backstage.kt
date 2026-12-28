package com.l0gic0l.kowalski

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.l0gic0l.kowalski.data.Journal
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Something that goes on while nobody looks: its name, and how much of it is done. */
data class Work(val id: Int, val label: String, val part: Float? = null)

/** Keeps the app awake while it has work to do, also with the screen off or behind another app. */
class Backstage(private val context: Context) {
    private val all = MutableStateFlow<List<Work>>(emptyList())
    val works: StateFlow<List<Work>> = all.asStateFlow()
    private val count = AtomicInteger()
    /** Whether the person has the app in front of them. */
    @Volatile var seen = false

    /** Does [f] without Android putting the app to sleep in the meantime. */
    suspend fun <T> during(label: String, f: suspend (tell: (String, Float?) -> Unit) -> T): T {
        val id = begin(label)
        try { return f { l, p -> all.update { a -> a.map { if (it.id == id) Work(id, l, p) else it } } } } finally { end(id) }
    }

    fun begin(label: String): Int {
        val id = count.incrementAndGet()
        all.update { it + Work(id, label) }
        // Android allows this only while the app is in front, which it is when somebody starts something.
        try { ContextCompat.startForegroundService(context, Intent(context, BackstageService::class.java)) } catch (e: IllegalStateException) { Journal.note("Backstage", "No service: $e") }
        return id
    }

    fun end(id: Int) = all.update { a -> a.filter { it.id != id } }

    /** Tells the person that something is finished, if they are looking elsewhere. */
    fun call(title: String, words: String) {
        if (seen || !mayCall(context)) return
        val manager = channels(context)
        try { manager.notify(DONE, note(context, "done", title).setContentText(words).setAutoCancel(true).build()) } catch (e: SecurityException) { Journal.note("Backstage", "$e") }
    }

    companion object {
        const val GOING = 1
        private const val DONE = 2

        fun mayCall(context: Context) = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        internal fun channels(context: Context): NotificationManager = context.getSystemService(NotificationManager::class.java).also {
            it.createNotificationChannel(NotificationChannel("work", "Work in the background", NotificationManager.IMPORTANCE_LOW))
            it.createNotificationChannel(NotificationChannel("done", "Clips and dubs that are ready", NotificationManager.IMPORTANCE_DEFAULT))
        }

        internal fun note(context: Context, channel: String, title: String) = NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_note).setContentTitle(title).setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE))
    }
}

/** The notice that Android wants for work in the background. It goes when the last piece of work is done. */
class BackstageService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var last = 0
    private var watching = false
    private val awake by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kowalski:work").apply { setReferenceCounted(false) } }
    @Suppress("DEPRECATION") private val wifi by lazy { (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "kowalski:work").apply { setReferenceCounted(false) } }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun note(works: List<Work>): Notification {
        val w = works.lastOrNull { it.part != null } ?: works.lastOrNull()
        return Backstage.note(this, "work", w?.label ?: "Finishing").setOngoing(true).setSilent(true).apply { if (w?.part != null) setProgress(100, (w.part * 100).toInt(), false) }.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        last = startId
        val works = KowalskiApp.of(this).backstage.works
        val manager = Backstage.channels(this)
        try {
            ServiceCompat.startForeground(this, Backstage.GOING, note(works.value), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        } catch (e: IllegalStateException) { Journal.note("Backstage", "Not in the foreground: $e"); stopSelf(startId); return START_NOT_STICKY }
        if (watching) return START_NOT_STICKY
        watching = true
        awake.acquire(6 * 3600_000L)
        runCatching { wifi.acquire() }
        scope.launch {
            works.collect { all ->
                // Work that comes right behind the last one needs no new notice. A newer start keeps the service.
                if (all.isEmpty()) { delay(400); if (works.value.isEmpty()) { stopSelf(last); return@collect } }
                manager.notify(Backstage.GOING, note(works.value))
                delay(500)
            }
        }
        return START_NOT_STICKY
    }

    /** Android allows six hours a day. */
    override fun onTimeout(startId: Int, fgsType: Int) { Journal.note("Backstage", "Out of time"); stopSelf() }

    override fun onDestroy() {
        scope.cancel()
        runCatching { awake.release() }
        runCatching { wifi.release() }
        super.onDestroy()
    }
}
