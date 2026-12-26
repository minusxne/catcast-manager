package dev.minusone.catcast.manager.device

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.PatternMatcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.io.IOException

/**
 * The phone's link to a Chromecast's own setup Wi-Fi. That network has no internet, so Android would rather send
 * traffic anywhere else: calls have to go through the [Network] handed out here. Held until [release].
 */
class SetupNetwork(context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private var callback: ConnectivityManager.NetworkCallback? = null

    /** False once the Chromecast has switched its Wi-Fi off. */
    @Volatile var alive = false
        private set

    /**
     * With [ask] Android shows its own dialog listing the Chromecasts in range and joins the one picked.
     * Without, it uses the Wi-Fi the phone is already on, for devices that dialog can't find.
     */
    suspend fun join(ask: Boolean): Eureka {
        release()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .apply {
                if (ask) setNetworkSpecifier(
                    WifiNetworkSpecifier.Builder().setSsidPattern(PatternMatcher("Chromecast", PatternMatcher.PATTERN_PREFIX)).build()
                )
            }
            .build()
        val joined = CompletableDeferred<Network>()
        val listener = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { alive = true; joined.complete(network) }
            override fun onLost(network: Network) { alive = false }
            override fun onUnavailable() { joined.completeExceptionally(IOException("No Chromecast was picked")) }
        }
        callback = listener
        connectivity.requestNetwork(request, listener)
        val network = try {
            withTimeout(if (ask) 120_000 else 10_000) { joined.await() }
        } catch (e: TimeoutCancellationException) {
            release()
            throw IOException(if (ask) "No Chromecast was picked" else "This phone isn't on a Wi-Fi network", e)
        } catch (e: Exception) {
            release()
            throw e
        }
        return Eureka(ADDRESS) { network.openConnection(it) }
    }

    /** Lets go of the setup Wi-Fi; the phone returns to its usual network. */
    fun release() {
        callback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        callback = null
        alive = false
    }

    private companion object {
        /** Where every Chromecast lives on its own Wi-Fi. */
        const val ADDRESS = "192.168.255.249"
    }
}
