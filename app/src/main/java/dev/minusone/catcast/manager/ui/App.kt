package dev.minusone.catcast.manager.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.minusone.catcast.manager.Device
import dev.minusone.catcast.manager.ManagerModel
import dev.minusone.catcast.manager.R
import dev.minusone.catcast.manager.Screen
import dev.minusone.catcast.manager.device.RememberedDevice

@Composable
fun App(model: ManagerModel = viewModel()) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { model.notices.collect { snackbar.showSnackbar(it) } }
    BackHandler(model.screen != Screen.Home) { model.home() }
    when (val s = model.screen) {
        Screen.Home -> Home(model, snackbar)
        is Screen.Device -> DevicePage(model, s.host, snackbar)
        Screen.Setup -> SetupPage(model, snackbar)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Home(model: ManagerModel, snackbar: SnackbarHostState) {
    LifecycleStartEffect(Unit) {
        model.startSearching()
        onStopOrDispose { model.stopSearching() }
    }
    var menu by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Image(painterResource(R.drawable.logo), null, Modifier.size(32.dp))
                        Text("catcast manager")
                    }
                },
                actions = {
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Add by IP address") }, { menu = false; adding = true })
                        }
                    }
                },
            )
        },
        bottomBar = {
            Button({ model.openSetup() }, Modifier.navigationBarsPadding().padding(16.dp).fillMaxWidth().heightIn(min = 52.dp)) {
                Icon(Icons.Rounded.Add, null, Modifier.size(20.dp))
                Text("Set up a Chromecast", Modifier.padding(start = 8.dp))
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (model.devices.isEmpty() && model.missing.isEmpty()) Nothing(Modifier.padding(padding))
        else LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp, 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (model.devices.isNotEmpty()) item(key = "here") {
                Section("On this network") {
                    model.devices.forEachIndexed { i, d -> if (i > 0) Divider(); DeviceLine(d) { model.open(d.host) } }
                }
            }
            if (model.missing.isNotEmpty()) item(key = "missing") {
                Section("Not found right now") {
                    model.missing.forEachIndexed { i, d ->
                        if (i > 0) Divider()
                        MissingLine(d, setUp = model::openSetup, remove = { model.forgetDevice(d) })
                    }
                }
            }
        }
    }
    if (adding) TextDialog(
        "Add by IP address", "", "Add", "Your router's device list shows it. Useful when the Chromecast isn't found by itself.", "192.168.1.20",
        onDismiss = { adding = false }, onConfirm = model::addByAddress,
    )
}

@Composable
private fun DeviceLine(device: Device, onClick: () -> Unit) {
    val signal = device.info?.signal?.toInt()
    Line(device.name, listOfNotNull(device.model, device.info?.ssid).joinToString(" · ").ifEmpty { device.host }, onClick = onClick) {
        if (device.info?.ssid != null) Icon(wifiIcon(signal), signalWords(signal), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MissingLine(device: RememberedDevice, setUp: () -> Unit, remove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Line(device.name, if (device.ssid.isEmpty()) null else "Last on ${device.ssid}") {
        Box {
            IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "More for ${device.name}") }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Set up again") }, { menu = false; setUp() })
                DropdownMenuItem({ Text("Remove from list") }, { menu = false; remove() })
            }
        }
    }
}

@Composable
private fun Nothing(modifier: Modifier) = Column(
    modifier.fillMaxSize().padding(40.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Image(painterResource(R.drawable.logo), null, Modifier.size(128.dp))
    Text("Looking for Chromecasts", style = MaterialTheme.typography.titleLarge)
    Text(
        "They show up here when they're on the same Wi-Fi as this phone. A new or reset one has to be set up first.",
        textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
