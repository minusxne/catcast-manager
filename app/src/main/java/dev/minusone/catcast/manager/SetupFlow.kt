package dev.minusone.catcast.manager

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.minusone.catcast.manager.device.Choice
import dev.minusone.catcast.manager.device.DeviceInfo
import dev.minusone.catcast.manager.device.Eureka
import dev.minusone.catcast.manager.device.Remembered
import dev.minusone.catcast.manager.device.SetupNetwork
import dev.minusone.catcast.manager.device.WifiNetwork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.TimeZone

sealed interface SetupStep {
    data object Prepare : SetupStep
    data object Connecting : SetupStep
    data object Choose : SetupStep
    data class Working(val stage: Stage) : SetupStep

    /** [device] is null when it joined but can't be seen from this phone. */
    data class Done(val device: Device?) : SetupStep
}

enum class Stage { SEND, JOIN, FIND }

/** What to set the Chromecast up as. */
data class Plan(
    val name: String,
    val locale: String?,
    val timezone: String?,
    val use24Hour: Boolean,
    val network: WifiNetwork?,
    val password: String,
    val rememberPassword: Boolean = true,
) {
    val ready get() = name.isNotBlank() && network != null && network.ssid.isNotBlank() && password.length >= network.minPassword
}

/** Takes a freshly reset Chromecast from its own Wi-Fi onto yours. */
class SetupFlow(
    private val app: Application,
    private val scope: CoroutineScope,
    private val remembered: Remembered,
    private val findOnNetwork: suspend (mac: String?, hint: String?, settings: JSONObject) -> Device?,
) {
    var step by mutableStateOf<SetupStep>(SetupStep.Prepare); private set
    var error by mutableStateOf<String?>(null); private set
    var plan by mutableStateOf(Plan("", null, null, true, null, "")); private set
    var networks by mutableStateOf<List<WifiNetwork>>(emptyList()); private set
    var locales by mutableStateOf<List<Choice>>(emptyList()); private set
    var timezones by mutableStateOf<List<Choice>>(emptyList()); private set
    var scanning by mutableStateOf(false); private set

    /** The name this device had before its reset, if the app has seen it before. */
    var knownAs by mutableStateOf<String?>(null); private set

    private val link = SetupNetwork(app)
    private var api: Eureka? = null
    private var info: DeviceInfo? = null
    private var job: Job? = null

    /** The switches to restore. Without any from before, nothing is sent to Google. */
    private var switches = JSONObject()

    fun start() {
        leave()
        step = SetupStep.Prepare
        error = null
        knownAs = null
        networks = emptyList()
    }

    fun leave() {
        job?.cancel()
        link.release()
        api = null
    }

    fun update(plan: Plan) { this.plan = plan }

    fun pick(network: WifiNetwork) {
        plan = plan.copy(network = network, password = remembered.password(network.ssid).orEmpty())
    }

    /** [ask]: through Android's dialog. Otherwise over the Wi-Fi the phone is on already. */
    fun connect(ask: Boolean) = run(onError = SetupStep.Prepare) {
        step = SetupStep.Connecting
        val eureka = link.join(ask)
        api = eureka
        val device = retry(3) { eureka.setupInfo() }
        if (device.publicKey == null) throw IOException("This Chromecast isn't in setup mode. Hold its button until the light flashes, then try again.")
        info = device
        locales = quietly { eureka.locales() }.orEmpty()
        timezones = quietly { eureka.timezones() }.orEmpty()
        plan = proposal(device)
        step = SetupStep.Choose
        scan(eureka)
    }

    fun rescan() = run(onError = SetupStep.Choose) { scan(api ?: throw IOException(LOST)) }

    private suspend fun scan(eureka: Eureka) {
        scanning = true
        try {
            eureka.startScan()
            // First-generation ones need about four seconds, and return an empty or partial list before that.
            for (attempt in 1..4) {
                delay(if (attempt == 1) 4_000 else 2_000)
                networks = eureka.scanResults()
                if (networks.isNotEmpty()) break
            }
            if (plan.network == null) preferredNetwork()?.let(::pick)
        } finally {
            scanning = false
        }
    }

    /** The network it was on before, or failing that any whose password we have. */
    private fun preferredNetwork(): WifiNetwork? {
        val before = info?.mac?.let(remembered::device)?.ssid
        return networks.firstOrNull { it.ssid == before } ?: networks.firstOrNull { remembered.password(it.ssid) != null }
    }

    /** As it was before the reset; for a new one, the phone's own language and time. */
    private fun proposal(device: DeviceInfo): Plan {
        val before = device.mac?.let(remembered::device)
        val old = before?.settings?.optJSONObject("settings")
        knownAs = before?.name
        switches = before?.settings?.optJSONObject("opt_in") ?: JSONObject().put("stats", false)
        val phone = Locale.getDefault()
        val phoneLocale = locales.firstOrNull { it.value == phone.toLanguageTag() } ?: locales.firstOrNull { it.value == phone.language }
        val phoneZone = timezones.firstOrNull { it.value == TimeZone.getDefault().id }
        return Plan(
            name = before?.name ?: device.name,
            locale = old?.optString("locale")?.ifEmpty { null } ?: phoneLocale?.value ?: device.locale,
            timezone = old?.optString("timezone")?.ifEmpty { null } ?: phoneZone?.value,
            use24Hour = old?.optInt("time_format")?.takeIf { it != 0 }?.let { it == 2 } ?: android.text.format.DateFormat.is24HourFormat(app),
            network = null,
            password = "",
        )
    }

    fun finish() = run(onError = SetupStep.Choose) {
        val eureka = api ?: throw IOException(LOST)
        val device = info ?: throw IOException(LOST)
        val wanted = plan
        val network = wanted.network ?: return@run

        step = SetupStep.Working(Stage.SEND)
        val settings = settingsFor(wanted)
        quietly { eureka.change(settings) } // checked again once it's on the network
        eureka.connectWifi(network, wanted.password, device.publicKey!!)
        eureka.saveWifi()

        step = SetupStep.Working(Stage.JOIN)
        val address = awaitJoin(eureka, network)
        // It took the password, so it's worth keeping (or not, as asked).
        if (!network.open) remembered.rememberPassword(network.ssid, wanted.password.takeIf { wanted.rememberPassword })
        link.release()
        api = null

        step = SetupStep.Working(Stage.FIND)
        step = SetupStep.Done(findOnNetwork(device.mac, address, settings))
    }

    /**
     * The setup Wi-Fi stays up until the Chromecast is on the real one. So either it tells us it's connected, or its
     * Wi-Fi goes away, which means the same. If neither happens it couldn't join. Returns its new address if it said.
     */
    private suspend fun awaitJoin(eureka: Eureka, network: WifiNetwork): String? {
        var silent = 0
        repeat(20) {
            delay(2_000)
            if (!link.alive) return null
            val now = quietly { eureka.setupInfo() }
            if (now == null) { if (++silent == 2) return null else return@repeat }
            silent = 0
            if (now.connected && now.ssid == network.ssid) return now.ip?.takeIf { it != eureka.host }
        }
        throw IOException("It couldn't join ${network.ssid}. Check the password" + if (network.open) "." else ", and that this is a 2.4 GHz network.")
    }

    private fun settingsFor(plan: Plan): JSONObject {
        val settings = JSONObject().put("time_format", if (plan.use24Hour) 2 else 1)
        plan.locale?.let { settings.put("locale", it) }
        plan.timezone?.let { settings.put("timezone", it) }
        return JSONObject().put("name", plan.name.trim()).put("settings", settings).put("opt_in", switches)
    }

    private suspend fun <T> retry(times: Int, block: suspend () -> T): T {
        repeat(times - 1) {
            quietly { block() }?.let { return it }
            delay(1_000)
        }
        return block()
    }

    private fun run(onError: SetupStep, block: suspend () -> Unit) {
        job?.cancel()
        error = null
        job = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val lost = onError != SetupStep.Prepare && !link.alive
                error = if (lost) LOST else e.message ?: "Something went wrong"
                step = if (lost) SetupStep.Prepare else onError
                if (step == SetupStep.Prepare) link.release()
            }
        }
    }

    private companion object {
        const val LOST = "Lost the Chromecast's Wi-Fi. Connect to it again to continue."
    }
}
