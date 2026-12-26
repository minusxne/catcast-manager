package dev.minusone.catcast.manager

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.minusone.catcast.manager.cast.CastRemote
import dev.minusone.catcast.manager.device.Choice
import dev.minusone.catcast.manager.device.DeviceInfo
import dev.minusone.catcast.manager.device.Discovery
import dev.minusone.catcast.manager.device.Eureka
import dev.minusone.catcast.manager.device.Remembered
import dev.minusone.catcast.manager.device.RememberedDevice
import dev.minusone.catcast.manager.device.WifiNetwork
import dev.minusone.catcast.manager.device.reflects
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException

sealed interface Screen {
    data object Home : Screen
    data class Device(val host: String) : Screen
    data object Setup : Screen
}

/** A Chromecast on this network. [info] is null when it announces itself but won't answer questions. */
data class Device(val host: String, val name: String, val model: String?, val info: DeviceInfo?)

/** The device page's extras, loaded after the basics. */
data class Details(
    val saved: List<WifiNetwork> = emptyList(),
    val locales: List<Choice> = emptyList(),
    val timezones: List<Choice> = emptyList(),
)

class ManagerModel(app: Application) : AndroidViewModel(app) {
    private val remembered = Remembered(app)
    private val discovery = Discovery(app, viewModelScope)
    val setup = SetupFlow(app, viewModelScope, remembered, ::findOnNetwork)

    var screen by mutableStateOf<Screen>(Screen.Home); private set
    private val online = mutableStateMapOf<String, Device>()
    val devices get() = online.values.sortedBy { it.name.lowercase() }
    var known by mutableStateOf(remembered.devices()); private set

    /** Devices set up or seen before that aren't answering now. */
    val missing get() = known.filter { k -> online.values.none { it.info?.mac == k.mac } }

    var details by mutableStateOf(Details()); private set
    var remote by mutableStateOf<CastRemote?>(null); private set
    var busy by mutableStateOf(false); private set
    private val messages = Channel<String>(Channel.BUFFERED)
    val notices = messages.receiveAsFlow()
    private var searching: Job? = null
    private var remoteJob: Job? = null

    init {
        viewModelScope.launch {
            discovery.found.collect { a -> launch { look(a.host, a.name, a.model) } }
        }
    }

    // ---- finding devices ----

    fun startSearching() {
        if (searching?.isActive == true) return
        discovery.start()
        searching = viewModelScope.launch {
            while (isActive) {
                // Known addresses too: multicast often doesn't make it through extenders and guest networks.
                val hosts = known.map { it.host }.filter { it.isNotEmpty() } + online.keys
                hosts.distinct().forEach { host -> launch { look(host) } }
                delay(15_000)
            }
        }
    }

    fun stopSearching() {
        searching?.cancel()
        discovery.stop()
    }

    /** Asks whoever is at [host] who it is and updates the list with the answer. */
    private suspend fun look(host: String, name: String? = null, model: String? = null): Device? {
        val info = quietly { Eureka(host).info() }
        val old = online[host]
        if (info == null && name == null) { online.remove(host); return null }
        val device = Device(host, info?.name ?: name!!, model ?: old?.model ?: info?.model, info)
        // The router may have given it a new address since.
        online.values.filter { it.host != host && it.info?.mac != null && it.info.mac == info?.mac }.forEach { online.remove(it.host) }
        online[host] = device
        // One that isn't on a network was just reset: its factory defaults mustn't replace what we'd restore.
        if (info != null && info.connected) { remembered.remember(host, info); known = remembered.devices() }
        return device
    }

    /**
     * For setup: the device with this [mac] once it shows up here, at [hint] if it told us its new address.
     * Sends it [settings] again if they got lost on the way.
     */
    private suspend fun findOnNetwork(mac: String?, hint: String?, settings: JSONObject): Device? {
        startSearching()
        try {
            repeat(20) {
                hint?.let { look(it) }
                val device = online.values.firstOrNull { it.info?.mac != null && it.info.mac == mac }
                if (device != null) {
                    if (device.info!!.reflects(settings)) return device
                    quietly { Eureka(device.host).change(settings) }
                    return look(device.host) ?: device
                }
                delay(3_000)
            }
            return null
        } finally {
            stopSearching()
        }
    }

    fun addByAddress(host: String) = task {
        look(host.trim()) ?: throw IOException("No Chromecast at ${host.trim()}")
        screen = Screen.Device(host.trim())
    }

    fun forgetDevice(device: RememberedDevice) {
        remembered.forgetDevice(device.mac)
        known = remembered.devices()
    }

    // ---- one device ----

    fun device(host: String) = online[host]

    fun open(host: String) {
        details = Details()
        screen = Screen.Device(host)
    }

    /** While its page is on screen. */
    fun watch(host: String) {
        val r = CastRemote(host)
        remote = r
        remoteJob?.cancel()
        remoteJob = viewModelScope.launch {
            launch { r.run() }
            look(host)
            val api = Eureka(host)
            quietly { api.savedNetworks() }?.let { details = details.copy(saved = it) }
            quietly { api.locales() }?.let { details = details.copy(locales = it) }
            quietly { api.timezones() }?.let { details = details.copy(timezones = it) }
        }
    }

    fun unwatch() {
        remoteJob?.cancel()
        remote = null
    }

    fun change(host: String, settings: JSONObject) = task {
        Eureka(host).change(settings)
        val now = look(host)?.info
        if (now != null && !now.reflects(settings)) messages.send("The Chromecast didn't keep that change")
    }

    fun forgetNetwork(host: String, network: WifiNetwork) = task {
        val api = Eureka(host)
        api.forgetNetwork(network.id ?: return@task)
        quietly { api.savedNetworks() }?.let { details = details.copy(saved = it) }
        messages.send("Forgot ${network.ssid}")
    }

    fun restart(host: String) = task {
        Eureka(host).restart()
        messages.send("Restarting. It'll be back in a minute.")
    }

    /** Wipes it, then goes straight to setting it up again as it was. */
    fun factoryReset(host: String) = task {
        look(host) // remembers its current state
        Eureka(host).factoryReset()
        online.remove(host)
        openSetup()
    }

    fun setVolume(level: Float) = task { remote?.setVolume(level) }
    fun setMuted(muted: Boolean) = task { remote?.setMuted(muted) }
    fun stopApp() = task { remote?.stopApp() }

    // ---- navigation ----

    fun openSetup() {
        setup.start()
        screen = Screen.Setup
    }

    fun home() {
        if (screen == Screen.Setup) setup.leave()
        known = remembered.devices()
        screen = Screen.Home
    }

    private fun task(block: suspend () -> Unit) {
        viewModelScope.launch {
            busy = true
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                messages.send(e.message ?: "Something went wrong")
            } finally {
                busy = false
            }
        }
    }

    override fun onCleared() {
        discovery.stop()
        setup.leave()
    }
}

/** null instead of an exception, for things that are fine to go without. */
internal suspend fun <T> quietly(block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}
