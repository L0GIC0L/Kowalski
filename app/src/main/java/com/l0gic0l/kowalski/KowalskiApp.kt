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
import com.l0gic0l.kowalski.clip.YouTube
import com.l0gic0l.kowalski.data.Journal
import com.l0gic0l.kowalski.data.Prefs
import com.l0gic0l.kowalski.data.Shelf
import com.l0gic0l.kowalski.net.Finder
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient

/** Holds what there is one of in the app. */
class KowalskiApp : Application(), SingletonImageLoader.Factory {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client by lazy { OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build() }
    val prefs by lazy { Prefs(File(filesDir, "settings.json")) }
    val shelf by lazy { Shelf(File(filesDir, "clips"), File(filesDir, "dubs"), File(cacheDir, "guests").apply { mkdirs() }) }
    val youtube by lazy { YouTube(this) }
    val kit by lazy { Kit(this, { client }, scope) }
    val studio by lazy { Studio(this) }
    val maker by lazy { Maker(shelf, youtube, kit, studio, prefs, File(cacheDir, "scratch")) }
    val finder by lazy { Finder(this) }

    override fun onCreate() {
        super.onCreate()
        Journal.open(File(filesDir, "log"))
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context).components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }.crossfade(true).build()

    companion object { fun of(context: Context) = context.applicationContext as KowalskiApp }
}
