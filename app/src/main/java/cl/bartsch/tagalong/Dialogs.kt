package cl.bartsch.tagalong

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/**
 * Stateless dialogs used by the main screen's overflow menu and the camera switcher.
 * Every row is a full-width touch target (48dp+); each dialog has a @Preview below.
 */

@Composable
fun CameraInfoDialog(text: String, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Camera info") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(text, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
    )
}

@Composable
fun CamerasDialog(
    profiles: List<Profile>,
    activeId: String,
    locked: Boolean,                 // auto-sync running: no switching/adding/deleting
    onSelect: (String) -> Unit,
    onDelete: (String) -> Unit,
    onAdd: () -> Unit,
    onClose: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Cameras") },
        text = {
            Column {
                if (locked) Text("Stop auto-sync to switch cameras.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp))
                profiles.forEach { pr ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .selectable(selected = pr.id == activeId, enabled = !locked,
                                role = Role.RadioButton, onClick = { onSelect(pr.id) }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = pr.id == activeId, onClick = null, enabled = !locked)
                        Column(Modifier.weight(1f).padding(start = 4.dp)) {
                            Text(pr.name, style = MaterialTheme.typography.bodyLarge)
                            Text(pr.btName.ifBlank { "Name not learned yet" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (profiles.size > 1) {
                            IconButton(enabled = !locked, onClick = { onDelete(pr.id) }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete ${pr.name}")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = !locked, onClick = onAdd) { Text("Add camera") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

@Composable
fun AddCameraDialog(onAdd: (name: String, btName: String, mac: String) -> Unit, onCancel: () -> Unit) {
    var n by remember { mutableStateOf("") }
    var bt by remember { mutableStateOf("") }
    var mac by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Add camera") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(n, { n = it }, singleLine = true,
                    label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(bt, { bt = it }, singleLine = true,
                    label = { Text("Bluetooth name (optional)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(mac, { mac = it }, singleLine = true,
                    label = { Text("MAC (optional)") }, modifier = Modifier.fillMaxWidth())
                Text("Leave the Bluetooth name empty to learn it on the first scan. " +
                     "Then put the new camera in pairing mode and tap Pair camera.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(enabled = n.isNotBlank(), onClick = { onAdd(n, bt, mac) }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

@Composable
fun IntervalDialog(current: Int, onSet: (Int) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Auto-sync interval") },
        text = {
            Column {
                SYNC_INTERVALS.forEach { s ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .selectable(selected = s == current, role = Role.RadioButton,
                                onClick = { onSet(s) }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = s == current, onClick = null)
                        Text(fmtInterval(s), modifier = Modifier.padding(start = 4.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
    )
}

@Composable
fun ManualWifiDialog(
    ssid: String, psk: String,
    onSsidChange: (String) -> Unit, onPskChange: (String) -> Unit,
    onJoin: () -> Unit, onCancel: () -> Unit,
) {
    var showPsk by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Manual Wi-Fi") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Only needed when Browse photos can't join the camera's Wi-Fi by itself.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(ssid, onSsidChange, singleLine = true,
                    label = { Text("Camera network name (SSID)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(psk, onPskChange, singleLine = true,
                    label = { Text("Password") },
                    visualTransformation = if (showPsk) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        TextButton(onClick = { showPsk = !showPsk }) { Text(if (showPsk) "Hide" else "Show") }
                    },
                    modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(enabled = ssid.isNotBlank(), onClick = onJoin) { Text("Join & browse") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmDeleteCameraDialog(name: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Delete $name?") },
        text = { Text("Its client id is lost, so the camera must be paired with this phone again.") },
        confirmButton = { TextButton(onClick = onConfirm) {
            Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

// ---- previews ----

private val previewCameras = listOf(
    Profile("1", "D780", "AAAA_0000000", "AA:BB:CC:DD:EE:FF", "a1b2c3d4e5f60718", "11:22:33:44:55:66"),
    Profile("2", "Z6 II", "", "", "0011223344556677"),
)

@Preview(showBackground = true, name = "Camera info")
@Composable
private fun CameraInfoDialogPreview() = TagalongTheme {
    CameraInfoDialog(
        "Build: 2026-11-02 14:30\nProfile: D780\nBluetooth name: AAAA_0000000\nCamera MAC: AA:BB:CC:DD:EE:FF\n" +
            "Last BLE address: 11:22:33:44:55:66\nBonded (classic BT): yes, XX:XX:XX:XX:EE:FF\n" +
            "Client ID: a1b2c3d4e5f60718\nClient name: Android_SM-S721B_3378", onClose = {})
}

@Preview(showBackground = true, name = "Cameras")
@Composable
private fun CamerasDialogPreview() = TagalongTheme {
    CamerasDialog(previewCameras, activeId = "1", locked = false, onSelect = {}, onDelete = {}, onAdd = {}, onClose = {})
}

@Preview(showBackground = true, name = "Cameras (auto-sync running)")
@Composable
private fun CamerasDialogLockedPreview() = TagalongTheme {
    CamerasDialog(previewCameras, activeId = "1", locked = true, onSelect = {}, onDelete = {}, onAdd = {}, onClose = {})
}

@Preview(showBackground = true, name = "Delete camera")
@Composable
private fun ConfirmDeleteCameraDialogPreview() = TagalongTheme { ConfirmDeleteCameraDialog("D780", {}, {}) }

@Preview(showBackground = true, name = "Add camera")
@Composable
private fun AddCameraDialogPreview() = TagalongTheme { AddCameraDialog(onAdd = { _, _, _ -> }, onCancel = {}) }

@Preview(showBackground = true, name = "Auto-sync interval")
@Composable
private fun IntervalDialogPreview() = TagalongTheme { IntervalDialog(current = 10, onSet = {}, onClose = {}) }

@Preview(showBackground = true, name = "Manual Wi-Fi")
@Composable
private fun ManualWifiDialogPreview() = TagalongTheme {
    ManualWifiDialog("AAAA_0000000_SnapBridge", "12345678", {}, {}, onJoin = {}, onCancel = {})
}
