package dev.minusone.catcast.manager.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.minusone.catcast.manager.ManagerModel
import dev.minusone.catcast.manager.R
import dev.minusone.catcast.manager.SetupFlow
import dev.minusone.catcast.manager.SetupStep
import dev.minusone.catcast.manager.Stage
import dev.minusone.catcast.manager.device.WifiNetwork

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupPage(model: ManagerModel, snackbar: SnackbarHostState) {
    val flow = model.setup
    val step = flow.step
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Set up a Chromecast") },
                navigationIcon = { IconButton(model::home) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            )
        },
        bottomBar = {
            Column(Modifier.navigationBarsPadding().imePadding().padding(16.dp, 8.dp, 16.dp, 16.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                when (step) {
                    SetupStep.Prepare -> {
                        BigButton("Find my Chromecast") { flow.connect(ask = true) }
                        TextButton({ flow.connect(ask = false) }) { Text("This phone is already on its Wi-Fi") }
                    }
                    SetupStep.Choose -> BigButton("Set up", flow.plan.ready, flow::finish)
                    is SetupStep.Done -> BigButton(if (step.device != null) "Open ${step.device.name}" else "Done") {
                        step.device?.let { model.open(it.host) } ?: model.home()
                    }
                    else -> Unit
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        // A fresh scroll position for every step
        key(step::class) {
            Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp, 8.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                flow.error?.let { Problem(it) }
                when (step) {
                    SetupStep.Prepare -> Prepare()
                    SetupStep.Connecting -> Waiting("Connecting to the Chromecast", "Pick it in the list Android shows. This can take a few seconds.")
                    SetupStep.Choose -> Choose(flow)
                    is SetupStep.Working -> Working(step.stage, flow.plan.network?.ssid.orEmpty())
                    is SetupStep.Done -> Done(step, flow)
                }
            }
        }
    }
}

@Composable
private fun BigButton(text: String, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled) { Text(text) }

@Composable
private fun Problem(text: String) = Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.large) {
    Text(text, Modifier.fillMaxWidth().padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer)
}

@Composable
private fun Prepare() {
    Section("Get it ready") {
        Line("Plug it into the TV and power", "Switch the TV to that input. A new Chromecast shows a welcome screen.")
        Divider()
        Line("Used before? Reset it", "With the power on, hold its button for about 25 seconds, until the light flashes and the welcome screen comes back.")
        Divider()
        Line("Stay close to it", "It opens its own Wi-Fi, with a name like Chromecast1234.b. Android will ask to connect to that one.")
    }
}

@Composable
private fun Waiting(title: String, about: String) = Column(
    Modifier.fillMaxWidth().padding(top = 96.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    CircularProgressIndicator()
    Text(title, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
    Text(about, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Choose(flow: SetupFlow) {
    val plan = flow.plan
    var other by remember { mutableStateOf(false) }
    flow.knownAs?.let {
        val missing = plan.network?.let { n -> plan.password.length < n.minPassword } == true
        Text(
            if (missing) "Welcome back, $it. Only the Wi-Fi password is missing." else "Welcome back, $it. Everything is filled in the way it was.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    OutlinedTextField(plan.name, { flow.update(plan.copy(name = it)) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)

    Section("Wi-Fi") {
        if (flow.networks.isEmpty()) Line(
            if (flow.scanning) "Looking for networks" else "No networks found",
            if (flow.scanning) null else "Move the Chromecast closer to the router, or type the name yourself.",
        ) { if (flow.scanning) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp) }
        flow.networks.forEach { n ->
            NetworkLine(n.ssid, n, !other && plan.network?.ssid == n.ssid) { other = false; flow.pick(n) }
        }
        NetworkLine("Other network", null, other) { other = true; flow.pick(WifiNetwork("", WifiNetwork.WPA2, WifiNetwork.AES)) }
        if (flow.networks.isNotEmpty() || !flow.scanning) {
            Divider()
            TextButton(flow::rescan, Modifier.padding(horizontal = 4.dp), enabled = !flow.scanning) {
                Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
                Text(if (flow.scanning) "Scanning" else "Scan again", Modifier.padding(start = 8.dp))
            }
        }
    }
    val network = plan.network
    if (other && network != null) OutlinedTextField(
        network.ssid, { flow.pick(network.copy(ssid = it)) }, Modifier.fillMaxWidth(), label = { Text("Network name") }, singleLine = true,
    )
    if (network != null && !network.open) Column {
        Password(plan.password, network.ssid) { flow.update(plan.copy(password = it)) }
        Row(
            Modifier.fillMaxWidth().selectable(plan.rememberPassword, role = Role.Checkbox) { flow.update(plan.copy(rememberPassword = !plan.rememberPassword)) }.heightIn(min = 48.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Checkbox(plan.rememberPassword, null)
            Text("Remember for the next reset", style = MaterialTheme.typography.bodyMedium)
        }
    }
    Text(
        "First-generation Chromecasts only see 2.4 GHz networks, and need WPA2 rather than WPA3.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Section("Language and time") {
        ChoiceLine("Language", flow.locales, plan.locale) { flow.update(plan.copy(locale = it)) }
        Divider()
        ChoiceLine("Time zone", flow.timezones, plan.timezone, unset = "Automatic") { flow.update(plan.copy(timezone = it)) }
        Divider()
        SwitchLine("24-hour clock", null, plan.use24Hour) { flow.update(plan.copy(use24Hour = it)) }
    }
}

@Composable
private fun NetworkLine(label: String, network: WifiNetwork?, selected: Boolean, onPick: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onPick).heightIn(min = 52.dp).padding(horizontal = 16.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    RadioButton(selected, null)
    OneLine(label, Modifier.weight(1f))
    if (network?.open == true) Text("Open", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (network != null) Icon(wifiIcon(network.signal), signalWords(network.signal), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Password(value: String, ssid: String, onChange: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(), singleLine = true,
        label = { OneLine(if (ssid.isEmpty()) "Password" else "Password for $ssid") },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton({ visible = !visible }) {
                Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (visible) "Hide password" else "Show password")
            }
        },
    )
}

@Composable
private fun Working(stage: Stage, ssid: String) = Section("Setting up") {
    val lines = listOf(Stage.SEND to "Sending settings", Stage.JOIN to "Joining $ssid", Stage.FIND to "Finding it on your network")
    lines.forEachIndexed { i, (s, label) ->
        if (i > 0) Divider()
        Line(label, color = if (s <= stage) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant) {
            Box(Modifier.width(24.dp), Alignment.Center) {
                when {
                    s < stage -> Icon(Icons.Rounded.Check, "Done", tint = MaterialTheme.colorScheme.primary)
                    s == stage -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                }
            }
        }
    }
}

@Composable
private fun Done(step: SetupStep.Done, flow: SetupFlow) = Column(
    Modifier.fillMaxWidth().padding(top = 64.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Image(painterResource(R.drawable.logo), null, Modifier.size(128.dp))
    val ssid = flow.plan.network?.ssid
    if (step.device != null) {
        Text("${step.device.name} is ready", style = MaterialTheme.typography.titleLarge)
        Text("It's on $ssid. You can cast to it now.", textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        Text("Almost certainly done", style = MaterialTheme.typography.titleLarge)
        Text(
            "The Chromecast left its setup Wi-Fi, which it does once it's on $ssid, but this phone can't see it there. " +
                "Check that the phone is on the same network and look at the TV.",
            textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
