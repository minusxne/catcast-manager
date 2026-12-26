package dev.minusone.catcast.manager.device

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** A Cast device that announced itself on this network. */
data class Announced(val host: String, val name: String, val model: String?)

/** Listens for `_googlecast._tcp` on the local network. */
class Discovery(context: Context, private val scope: CoroutineScope) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val _found = MutableSharedFlow<Announced>(extraBufferCapacity = 32)
    val found: SharedFlow<Announced> = _found
    private var listener: NsdManager.DiscoveryListener? = null
    private var resolving: Job? = null

    fun start() {
        if (listener != null) return
        val queue = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        // Android before 14 resolves one service at a time and fails the rest, hence a queue with retries.
        resolving = scope.launch {
            for (service in queue) for (attempt in 1..3) {
                val info = withTimeoutOrNull(6_000) { resolve(service) }
                if (info == null) { delay(500); continue }
                announce(info)
                break
            }
        }
        val l = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(service: NsdServiceInfo) { queue.trySend(service) }
            override fun onServiceLost(service: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, error: Int) = Unit
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
        }
        listener = l
        runCatching { nsd.discoverServices("_googlecast._tcp", NsdManager.PROTOCOL_DNS_SD, l) }
    }

    fun stop() {
        listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        listener = null
        resolving?.cancel()
    }

    private suspend fun announce(info: NsdServiceInfo) {
        if (info.port != CAST_PORT) return // speaker groups share a real device's address on another port
        @Suppress("DEPRECATION") val host = info.host?.hostAddress ?: return
        fun txt(key: String) = info.attributes[key]?.decodeToString()?.takeIf { it.isNotBlank() }
        _found.emit(Announced(host, txt("fn") ?: "Chromecast", txt("md")))
    }

    @Suppress("DEPRECATION") // the replacement needs Android 14
    private suspend fun resolve(service: NsdServiceInfo): NsdServiceInfo? = suspendCancellableCoroutine { c ->
        nsd.resolveService(service, object : NsdManager.ResolveListener {
            override fun onServiceResolved(info: NsdServiceInfo) { if (c.isActive) c.resume(info) }
            override fun onResolveFailed(info: NsdServiceInfo, error: Int) { if (c.isActive) c.resume(null) }
        })
    }

    private companion object { const val CAST_PORT = 8009 }
}
