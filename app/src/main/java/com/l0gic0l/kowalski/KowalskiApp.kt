package com.l0gic0l.kowalski

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.l0gic0l.kowalski.clip.Kit
import com.l0gic0l.kowalski.clip.Maker
import com.l0gic0l.kowalski.clip.Studio
import com.l0gic0l.kowalski.clip.Trouble
import com.l0gic0l.kowalski.clip.YouTube
import com.l0gic0l.kowalski.data.Dub
import com.l0gic0l.kowalski.data.Journal
import com.l0gic0l.kowalski.data.Keeper
import com.l0gic0l.kowalski.data.Prefs
import com.l0gic0l.kowalski.data.Shelf
import com.l0gic0l.kowalski.net.Finder
import com.l0gic0l.kowalski.post.Posts
import com.l0gic0l.kowalski.play.Muse
import com.l0gic0l.tritomite.client.Tritomite
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient

/** Holds what there is one of in the app. */
class KowalskiApp : Application(), SingletonImageLoader.Factory {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client by lazy { OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build() }
    val prefs by lazy { Prefs(File(filesDir, "settings.json"), File(noBackupFilesDir, "key")) }
    val shelf by lazy { Shelf(File(filesDir, "clips"), File(filesDir, "dubs"), File(cacheDir, "guests").apply { mkdirs() }) }
    val youtube by lazy { YouTube(this) { client } }
    private val tritomite by lazy { Tritomite(this) }
    val kit by lazy { Kit(this, scope, tritomite) }
    val muse by lazy { Muse(tritomite) }
    val studio by lazy { Studio(this) }
    val maker by lazy { Maker(shelf, youtube, kit, studio, prefs, File(cacheDir, "scratch")) }
    val finder by lazy { Finder(this) }
    /** Finds requests that others offer in this network. */
    val nearby by lazy { Finder(this, Finder.REQUESTS) }
    val drafts by lazy { com.l0gic0l.kowalski.play.Drafts(File(filesDir, "drafts")) }
    val posts by lazy { Posts(File(filesDir, "posts").apply { mkdirs() }, shelf, maker, studio, File(cacheDir, "scratch")) }
    val keeper by lazy { Keeper(this, shelf, prefs, scope, ::outgoing) }
    val backstage by lazy { Backstage(this) }

    override fun onCreate() {
        super.onCreate()
        Journal.open(File(filesDir, "log"))
    }

    private val wording = Mutex()
    /** The file of [dub] to give away: with its words on the picture if the person wants them there. */
    suspend fun outgoing(dub: Dub): File {
        if (!prefs.now.subtitles || dub.captions.isEmpty()) return shelf.video(dub)
        return wording.withLock {
            val to = shelf.worded(dub)
            try { if (!to.exists()) studio.word(shelf.video(dub), dub.captions, to); to } catch (e: Trouble) { Journal.note("App", "The dub goes out without its words: $e"); shelf.video(dub) }
        }
    }

    private var awake = false
    /** What has time until somebody sees the app: getting yt-dlp ready, and looking after the backup. */
    fun wake() {
        if (awake) return
        awake = true
        keeper.start()
        scope.launch { youtube.warm() }
        scope.launch { delay(8_000); maker.hearOld() }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context).components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }.crossfade(true).build()

    companion object { fun of(context: Context) = context.applicationContext as KowalskiApp }
}
