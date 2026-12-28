package com.l0gic0l.kowalski.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.l0gic0l.kowalski.data.Journal
import java.net.Inet4Address
import java.net.Socket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** A show that somebody in the same network hosts. */
data class Found(val name: String, val address: String, val port: Int)

/** Makes a show known in the local network and finds those of others, with Android's own service discovery. */
class Finder(private val context: Context, /** Shows and requests are looked for apart from each other. */ private val type: String = SHOWS) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val seen = MutableStateFlow<List<Found>>(emptyList())
    val found: StateFlow<List<Found>> = seen.asStateFlow()

    private var told: NsdManager.RegistrationListener? = null
    private var looking: NsdManager.DiscoveryListener? = null
    /** Without it some phones do not hear what is meant for all. */
    private val ears by lazy { context.getSystemService(WifiManager::class.java).createMulticastLock("kowalski").apply { setReferenceCounted(false) } }

    fun tell(name: String, port: Int) {
        hush()
        val info = NsdServiceInfo().apply { serviceName = name.take(60); serviceType = type; this.port = port }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(i: NsdServiceInfo, error: Int) = Journal.note("Finder", "Could not be made known: $error")
            override fun onServiceUnregistered(i: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(i: NsdServiceInfo, error: Int) = Unit
        }
        told = l
        runCatching { ears.acquire() }
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }.onFailure { told = null }
    }

    fun hush() { told?.let { runCatching { nsd.unregisterService(it) } }; told = null; if (looking == null) runCatching { ears.release() } }

    /** How many pages want to see what is there. */
    private var lookers = 0

    fun look(scope: CoroutineScope) {
        lookers++
        if (looking != null) return
        seen.value = emptyList()
        runCatching { ears.acquire() }
        // Android resolves only one name at a time.
        val names = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val job = scope.launch(Dispatchers.Default) {
            for (i in names) {
                val r = one.withLock { withTimeoutOrNull(5_000) { resolve(i) } } ?: continue
                @Suppress("DEPRECATION") val address = (r.host as? Inet4Address)?.hostAddress ?: continue
                seen.update { all -> all.filter { it.name != i.serviceName } + Found(i.serviceName, address, r.port) }
            }
        }
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onServiceFound(i: NsdServiceInfo) { names.trySend(i) }
            override fun onServiceLost(i: NsdServiceInfo) { seen.update { all -> all.filter { it.name != i.serviceName } } }
            override fun onDiscoveryStopped(type: String) { job.cancel() }
            override fun onStartDiscoveryFailed(type: String, error: Int) { Journal.note("Finder", "Cannot look: $error"); job.cancel() }
            override fun onStopDiscoveryFailed(type: String, error: Int) { job.cancel() }
        }
        looking = l
        runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l) }.onFailure { looking = null; job.cancel() }
    }

    fun rest() { if (--lookers > 0) return; lookers = 0; looking?.let { runCatching { nsd.stopServiceDiscovery(it) } }; looking = null; if (told == null) runCatching { ears.release() } }

    @Suppress("DEPRECATION")
    private suspend fun resolve(i: NsdServiceInfo): NsdServiceInfo? = suspendCancellableCoroutine { c ->
        val l = object : NsdManager.ResolveListener {
            override fun onResolveFailed(i: NsdServiceInfo, error: Int) { if (c.isActive) c.resume(null) }
            override fun onServiceResolved(i: NsdServiceInfo) { if (c.isActive) c.resume(i) }
        }
        runCatching { nsd.resolveService(i, l) }.onFailure { if (c.isActive) c.resume(null) }
    }

    /** A connection over Wi-Fi, even when Android prefers mobile data because that Wi-Fi has no internet. */
    fun socket(): Socket {
        val net = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        val wifi = net.allNetworks.firstOrNull { net.getNetworkCapabilities(it)?.let { c -> c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) } == true }
        return wifi?.socketFactory?.createSocket() ?: Socket()
    }

    companion object {
        const val SHOWS = "_kowalski._tcp."
        const val REQUESTS = "_kowalskipost._tcp."
        private val one = Mutex()
    }
}
