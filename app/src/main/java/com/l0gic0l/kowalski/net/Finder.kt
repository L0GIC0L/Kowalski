package com.l0gic0l.kowalski.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.l0gic0l.kowalski.data.Journal
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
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
    private var looking: Job? = null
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
        val job = SupervisorJob(scope.coroutineContext[Job])
        looking = job
        CoroutineScope(scope.coroutineContext + job + Dispatchers.Default).launch {
            var times = 0
            while (true) {
                search()
                if (times++ == 0) Journal.note("Finder", "Nothing there yet, asking again")
                delay(1_000)
            }
        }
    }

    /** Asks who is there, once, and follows whoever answers. It ends if nobody has for a while, as the question or its answer can get lost, or if Android gives up. */
    private suspend fun search() = coroutineScope {
        val searches = ConcurrentHashMap<String, Job>()
        val over = CompletableDeferred<Unit>()
        fun gone(name: String) { searches.remove(name)?.cancel(); seen.update { all -> all.filter { it.name != name } } }
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onServiceFound(i: NsdServiceInfo) { searches.put(i.serviceName, launch { follow(i) })?.cancel() }
            override fun onServiceLost(i: NsdServiceInfo) = gone(i.serviceName)
            override fun onDiscoveryStopped(type: String) { over.complete(Unit) }
            override fun onStartDiscoveryFailed(type: String, error: Int) { Journal.note("Finder", "Cannot look: $error"); over.complete(Unit) }
            override fun onStopDiscoveryFailed(type: String, error: Int) { over.complete(Unit) }
        }
        try {
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l)
            while (withTimeoutOrNull(PATIENCE) { over.await() } == null) if (searches.isEmpty()) break
        } catch (e: RuntimeException) {
            if (e is CancellationException) throw e
            Journal.note("Finder", "Cannot look: $e")
        } finally {
            runCatching { nsd.stopServiceDiscovery(l) }
            searches.values.forEach { it.cancel() }
        }
    }

    fun rest() { if (--lookers > 0) return; lookers = 0; looking?.cancel(); looking = null; if (told == null) runCatching { ears.release() } }

    /** Learns where [i] is, and hears of it when that changes, until the coroutine is cancelled. */
    private suspend fun follow(i: NsdServiceInfo) {
        fun at(port: Int, addresses: List<InetAddress>) {
            // A link-local address only means something together with the Wi-Fi it is in, which its text names.
            val best = addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull { !it.isLinkLocalAddress } ?: addresses.firstOrNull()
            val address = best?.hostAddress ?: return Journal.note("Finder", "${i.serviceType} without an address")
            seen.update { all -> all.filter { it.name != i.serviceName } + Found(i.serviceName, address, port) }
        }
        if (Build.VERSION.SDK_INT >= 34) {
            val l = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(error: Int) = Journal.note("Finder", "Cannot ask where it is: $error")
                override fun onServiceUpdated(now: NsdServiceInfo) = at(now.port, now.hostAddresses)
                override fun onServiceLost() = Unit
                override fun onServiceInfoCallbackUnregistered() = Unit
            }
            nsd.registerServiceInfoCallback(i, Runnable::run, l)
            try { awaitCancellation() } finally { runCatching { nsd.unregisterServiceInfoCallback(l) } }
        }
        // Older ones answer one question at a time, and in a busy Wi-Fi the answer to it is easily lost.
        var tries = 0
        while (true) {
            val r = one.withLock { withTimeoutOrNull(5_000) { resolve(i) } }
            @Suppress("DEPRECATION") if (r != null) return at(r.port, listOfNotNull(r.host))
            if (tries++ == 0) Journal.note("Finder", "No answer about where it is yet")
            delay(500L * tries.coerceAtMost(6))
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun resolve(i: NsdServiceInfo): NsdServiceInfo? = suspendCancellableCoroutine { c ->
        val l = object : NsdManager.ResolveListener {
            override fun onResolveFailed(i: NsdServiceInfo, error: Int) { if (c.isActive) c.resume(null) }
            override fun onServiceResolved(i: NsdServiceInfo) { if (c.isActive) c.resume(i) }
        }
        runCatching { nsd.resolveService(i, l) }.onFailure { if (c.isActive) c.resume(null) }
    }

    /**
     * A connection to [address], by the network that it is in. Android would prefer mobile data to a Wi-Fi without internet,
     * and a phone can be in a Wi-Fi and open a hotspot at the same time.
     */
    @Suppress("DEPRECATION")
    fun socket(address: String): Socket {
        val net = context.getSystemService(ConnectivityManager::class.java)
        val to = runCatching { InetAddress.getByName(address) }.getOrNull() ?: return Socket()
        val all = net.allNetworks.filter { net.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == false }
        all.firstOrNull { n -> net.getLinkProperties(n)?.linkAddresses.orEmpty().any { Code.near(it.address, it.prefixLength, to) } }?.let { return it.socketFactory.createSocket() }
        // The hotspot of this phone is none of Android's networks. What nobody chose a network for finds it.
        if (Code.own().any { Code.near(it.address, it.networkPrefixLength.toInt(), to) }) return Socket()
        return all.firstOrNull { net.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }?.socketFactory?.createSocket() ?: Socket()
    }

    /** Whether a VPN is on. Many of them keep this phone from others in the same Wi-Fi. */
    @Suppress("DEPRECATION")
    fun hidden(): Boolean = context.getSystemService(ConnectivityManager::class.java).let { net -> net.allNetworks.any { net.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true } }

    companion object {
        const val SHOWS = "_kowalski._tcp."
        const val REQUESTS = "_kowalskipost._tcp."
        private val one = Mutex()
        /** How long to wait for a first answer before asking again, in ms. */
        private const val PATIENCE = 10_000L
    }
}
