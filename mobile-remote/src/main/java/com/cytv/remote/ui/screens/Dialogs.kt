package com.cytv.remote.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cytv.remote.shared.driver.AppShortcut
import com.cytv.remote.shared.driver.DiscoveredTv
import com.cytv.remote.shared.protocol.TvPlatform
import com.cytv.remote.ui.PhoneUiState

@Composable
fun TvDiscoveryAndPinDialog(
    state: PhoneUiState,
    onScan: () -> Unit,
    onSelectTv: (DiscoveredTv, String?) -> Unit,
    onManualPin: (String, TvPlatform, String?) -> Unit,
    onDismiss: () -> Unit
) {
    var manualIp by remember { mutableStateOf(state.connectedTv?.ip ?: "192.168.43.") }
    var manualPlatform by remember { mutableStateOf(state.connectedTv?.platform ?: TvPlatform.ANDROID_TV) }
    var pairingPin by remember { mutableStateOf("") }

    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceContainer,
        title = { Text("Connect Smart TV") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                Button(
                    onClick = onScan,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer),
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 46.dp)
                ) {
                    Text(if (state.isScanning) "Scanning Hotspot..." else "Scan Hotspot & LAN")
                }
                state.discoveredTvs.forEach { tv ->
                    Surface(
                        color = colors.surfaceContainerHigh,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().clickable { onSelectTv(tv, pairingPin.ifBlank { null }) }
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(tv.name, fontWeight = FontWeight.SemiBold)
                            Text("${tv.ip} • ${tv.platform.name} • :${tv.controlPort}", fontSize = 11.sp, color = colors.onSurfaceVariant)
                        }
                    }
                }
                OutlinedTextField(value = manualIp, onValueChange = { manualIp = it }, label = { Text("Manual TV IP") }, singleLine = true)
                OutlinedTextField(value = pairingPin, onValueChange = { pairingPin = it }, label = { Text("Pairing PIN / Token (optional)") }, singleLine = true)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TvPlatform.entries.filter { it != TvPlatform.UNKNOWN }.forEach { plat ->
                        FilterChip(
                            selected = manualPlatform == plat,
                            onClick = { manualPlatform = plat },
                            border = null,
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = colors.surfaceContainerHigh,
                                selectedContainerColor = colors.primaryContainer,
                                selectedLabelColor = colors.onPrimaryContainer
                            ),
                            label = { Text(plat.name, fontSize = 10.sp) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onManualPin(manualIp, manualPlatform, pairingPin.ifBlank { null }) }) {
                Text("Pin & Connect")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
fun AddShortcutDialog(onAdd: (AppShortcut) -> Unit, onDismiss: () -> Unit) {
    var label by remember { mutableStateOf("") }
    var androidPkg by remember { mutableStateOf("") }
    var rokuId by remember { mutableStateOf("") }
    var webOsId by remember { mutableStateOf("") }
    var tizenId by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Custom Shortcut") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Display Name") }, singleLine = true)
                OutlinedTextField(value = androidPkg, onValueChange = { androidPkg = it }, label = { Text("Android Package") }, singleLine = true)
                OutlinedTextField(value = rokuId, onValueChange = { rokuId = it }, label = { Text("Roku Channel ID") }, singleLine = true)
                OutlinedTextField(value = webOsId, onValueChange = { webOsId = it }, label = { Text("webOS App ID") }, singleLine = true)
                OutlinedTextField(value = tizenId, onValueChange = { tizenId = it }, label = { Text("Tizen App ID") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(onClick = {
                if (label.isNotBlank()) {
                    onAdd(
                        AppShortcut(
                            id = label.lowercase().replace(' ', '_'),
                            label = label,
                            iconKey = "apps",
                            androidPackage = androidPkg.ifBlank { null },
                            rokuChannelId = rokuId.ifBlank { null },
                            webOsAppId = webOsId.ifBlank { null },
                            tizenAppId = tizenId.ifBlank { null }
                        )
                    )
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
