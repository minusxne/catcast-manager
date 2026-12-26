package dev.minusone.catcast.manager.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NetworkWifi
import androidx.compose.material.icons.rounded.NetworkWifi1Bar
import androidx.compose.material.icons.rounded.NetworkWifi2Bar
import androidx.compose.material.icons.rounded.NetworkWifi3Bar
import androidx.compose.material.icons.rounded.SignalWifi4Bar
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.minusone.catcast.manager.device.Choice

/** A titled group of rows. */
@Composable
fun Section(title: String?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(modifier.fillMaxWidth()) {
    if (title != null) Text(
        title, Modifier.padding(start = 4.dp, bottom = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
        content = content,
    )
}

@Composable
fun Divider() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)

/** Label on top, value below, an optional control at the end. */
@Composable
fun Line(
    label: String,
    value: String? = null,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null,
    end: @Composable () -> Unit = {},
) = Row(
    modifier.fillMaxWidth()
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = color)
        if (value != null) Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    end()
}

@Composable
fun SwitchLine(label: String, about: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    Line(label, about, Modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)) {
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }

/** A setting picked from a long list. */
@Composable
fun ChoiceLine(label: String, choices: List<Choice>, selected: String?, unset: String = "Not set", onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val shown = choices.firstOrNull { it.value == selected }?.label ?: selected ?: unset
    Line(label, shown, onClick = if (choices.isEmpty()) null else ({ open = true }))
    if (open) ChoiceDialog(label, choices, selected, onDismiss = { open = false }) { open = false; onPick(it) }
}

@Composable
private fun ChoiceDialog(title: String, choices: List<Choice>, selected: String?, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var filter by remember { mutableStateOf("") }
    val shown = remember(filter, choices) { choices.filter { filter.isBlank() || it.label.contains(filter.trim(), true) || it.value.contains(filter.trim(), true) } }
    val list = rememberLazyListState(choices.indexOfFirst { it.value == selected }.coerceAtLeast(0))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search") })
                LazyColumn(Modifier.padding(top = 8.dp).heightIn(max = 360.dp), list) {
                    items(shown, key = { it.value }) { c ->
                        Row(
                            Modifier.fillMaxWidth().clickable(role = Role.RadioButton) { onPick(c.value) }.heightIn(min = 48.dp),
                            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                        ) {
                            RadioButton(c.value == selected, onClick = null)
                            Text(c.label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/** Asks for one short text. */
@Composable
fun TextDialog(title: String, initial: String, confirm: String, about: String? = null, placeholder: String = "", onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (about != null) Text(about)
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, placeholder = { Text(placeholder) })
            }
        },
        confirmButton = { TextButton({ onDismiss(); onConfirm(text.text.trim()) }, enabled = text.text.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, dangerous: Boolean = false, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = {
        TextButton({ onDismiss(); onConfirm() }) {
            Text(confirm, color = if (dangerous) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        }
    },
    dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
)

fun wifiIcon(signal: Int?): ImageVector = when {
    signal == null -> Icons.Rounded.NetworkWifi
    signal >= -55 -> Icons.Rounded.SignalWifi4Bar
    signal >= -67 -> Icons.Rounded.NetworkWifi3Bar
    signal >= -78 -> Icons.Rounded.NetworkWifi2Bar
    else -> Icons.Rounded.NetworkWifi1Bar
}

fun signalWords(signal: Int?): String? = when {
    signal == null -> null
    signal >= -55 -> "Strong signal"
    signal >= -67 -> "Good signal"
    signal >= -78 -> "Weak signal"
    else -> "Very weak signal"
}

@Composable
fun OneLine(text: String, modifier: Modifier = Modifier) = Text(text, modifier, maxLines = 1, overflow = TextOverflow.Ellipsis)
