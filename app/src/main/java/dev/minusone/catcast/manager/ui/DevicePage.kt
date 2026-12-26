package dev.minusone.catcast.manager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.minusone.catcast.manager.ManagerModel
import dev.minusone.catcast.manager.cast.CastRemote
import dev.minusone.catcast.manager.device.DeviceInfo
import dev.minusone.catcast.manager.device.Switch
import dev.minusone.catcast.manager.device.WifiNetwork
import org.json.JSONObject

private enum class Ask { RENAME, RESTART, RESET }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicePage(model: ManagerModel, host: String, snackbar: SnackbarHostState) {
    LifecycleStartEffect(host) {
        model.watch(host)
        onStopOrDispose { model.unwatch() }
    }
    val device = model.device(host)
    val info = device?.info
    var ask by remember { mutableStateOf<Ask?>(null) }
    var forgetting by remember { mutableStateOf<WifiNetwork?>(null) }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { OneLine(device?.name ?: "Chromecast") },
                    navigationIcon = { IconButton(model::home) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                    actions = { if (info != null) IconButton({ ask = Ask.RENAME }) { Icon(Icons.Rounded.Edit, "Rename") } },
                )
                if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            model.remote?.let { remote -> item(key = "tv") { OnTv(model, remote) } }
            if (info == null) item(key = "gone") {
                Section(null) { Line("Not answering", "It may be restarting, switched off, or on another network.") }
            } else {
                item(key = "settings") { Settings(model, host, info) }
                item(key = "wifi") {
                    Section("Wi-Fi") {
                        val signal = info.signal?.toInt()
                        Line(info.ssid ?: "Wired", listOfNotNull("Connected", signalWords(signal), signal?.let { "$it dBm" }).joinToString(" · ")) {
                            model.details.saved.firstOrNull { it.id == info.wifiId }?.let { n -> TextButton({ forgetting = n }) { Text("Forget") } }
                        }
                        model.details.saved.filter { it.id != info.wifiId }.forEach { n ->
                            Divider()
                            Line(n.ssid, "Saved") { TextButton({ forgetting = n }) { Text("Forget") } }
                        }
                    }
                }
                item(key = "about") {
                    Section("About") {
                        val facts = listOf(
                            "Model" to (device.model ?: info.model), "Firmware" to info.firmware, "IP address" to host,
                            "MAC address" to info.mac, "Running for" to info.uptimeSeconds?.let(::duration),
                        ).filter { it.second != null }
                        facts.forEachIndexed { i, (label, value) -> if (i > 0) Divider(); Line(label, value) }
                    }
                }
                item(key = "power") {
                    Section(null) {
                        Line("Restart", onClick = { ask = Ask.RESTART })
                        Divider()
                        Line("Factory reset", color = MaterialTheme.colorScheme.error, onClick = { ask = Ask.RESET })
                    }
                }
            }
        }
    }

    val name = device?.name ?: "this Chromecast"
    val close = { ask = null }
    when (ask) {
        Ask.RENAME -> TextDialog("Rename", device?.name.orEmpty(), "Save", onDismiss = close) { model.change(host, JSONObject().put("name", it)) }
        Ask.RESTART -> ConfirmDialog("Restart $name?", "Whatever is playing stops.", "Restart", onDismiss = close) { model.restart(host) }
        Ask.RESET -> ConfirmDialog(
            "Factory reset $name?",
            "This erases its name, Wi-Fi and settings. The app remembers them, so you can set it up the same way again right after.",
            "Reset", dangerous = true, onDismiss = close,
        ) { model.factoryReset(host) }
        null -> Unit
    }
    forgetting?.let { n ->
        ConfirmDialog(
            "Forget ${n.ssid}?",
            if (n.id == info?.wifiId) "The Chromecast is using this network now. It will drop off and have to be set up again." else "The Chromecast won't join it by itself any more.",
            "Forget", dangerous = n.id == info?.wifiId, onDismiss = { forgetting = null },
        ) { model.forgetNetwork(host, n) }
    }
}

@Composable
private fun OnTv(model: ManagerModel, remote: CastRemote) {
    val state by remote.state.collectAsState()
    // Follows the finger while dragging, and the device the rest of the time.
    var dragging by remember { mutableStateOf<Float?>(null) }
    Section("On the TV") {
        val s = state
        Line(
            when { s == null -> "Connecting"; s.app == null -> "Nothing playing"; else -> s.app },
            s?.detail,
        ) { if (s?.app != null) TextButton({ model.stopApp() }) { Text("Stop") } }
        if (s?.volume != null) {
            Divider()
            Row(Modifier.padding(start = 4.dp, end = 20.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ model.setMuted(!s.muted) }) {
                    Icon(
                        if (s.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                        if (s.muted) "Unmute" else "Mute", tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Slider(
                    dragging ?: s.volume, { dragging = it }, Modifier.weight(1f).semantics { contentDescription = "Volume" },
                    onValueChangeFinished = { dragging?.let(model::setVolume); dragging = null },
                )
            }
        }
    }
}

@Composable
private fun Settings(model: ManagerModel, host: String, info: DeviceInfo) = Section("Settings") {
    fun set(key: String, value: Any) = model.change(host, JSONObject().put("settings", JSONObject().put(key, value)))
    ChoiceLine("Language", model.details.locales, info.locale) { set("locale", it) }
    Divider()
    ChoiceLine("Time zone", model.details.timezones, info.timezone, unset = "Automatic") { set("timezone", it) }
    Divider()
    SwitchLine("24-hour clock", null, info.use24Hour, !model.busy) { set("time_format", if (it) 2 else 1) }
    Switch.entries.filter { it.capability == null || info.can(it.capability) }.forEach { s ->
        val on = info.optIn(s.key) ?: return@forEach
        Divider()
        SwitchLine(s.label, s.about, on, !model.busy) { model.change(host, JSONObject().put("opt_in", JSONObject().put(s.key, it))) }
    }
}

private fun duration(seconds: Long): String = when {
    seconds < 3600 -> "${seconds / 60} min"
    seconds < 86_400 -> "${seconds / 3600} h ${seconds % 3600 / 60} min"
    else -> "${seconds / 86_400} d ${seconds % 86_400 / 3600} h"
}
