package com.cytv.remote.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cytv.remote.shared.driver.AppShortcut
import com.cytv.remote.shared.driver.DiscoveredTv
import com.cytv.remote.shared.protocol.TvPlatform
import com.cytv.remote.ui.PhoneUiState
import com.cytv.remote.ui.theme.MonolithMonoStyle

@Composable
fun TvDiscoveryAndPinDialog(
    state: PhoneUiState,
    onScan: () -> Unit,
    onSelectTv: (DiscoveredTv, String?, String?) -> Unit,
    onAutoConnectManualIp: (String, String?, TvPlatform?, String?) -> Unit,
    onForget: () -> Unit,
    onDismiss: () -> Unit
) {
    var manualIp by remember { mutableStateOf(state.connectedTv?.ip ?: "192.168.43.") }
    var manualOsOverride by remember { mutableStateOf<TvPlatform?>(null) }
    var pairingPin by remember { mutableStateOf("") }
    var manualMac by remember { mutableStateOf(state.connectedTv?.macAddress ?: "") }

    val colors = MaterialTheme.colorScheme
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = colors.surfaceContainerLow,
        unfocusedContainerColor = colors.surfaceContainerLow,
        focusedBorderColor = colors.primary,
        unfocusedBorderColor = colors.outlineVariant,
        focusedTextColor = colors.onSurface,
        unfocusedTextColor = colors.onSurface,
        focusedLabelColor = colors.primary,
        unfocusedLabelColor = colors.onSurfaceVariant
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceContainer,
        titleContentColor = colors.onSurface,
        textContentColor = colors.onSurface,
        shape = MaterialTheme.shapes.large,
        title = {
            Text(
                text = "Connect Smart TV",
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Button(
                    onClick = onScan,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.surfaceContainerHighest,
                        contentColor = colors.onSurface
                    ),
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 44.dp)
                ) {
                    if (state.isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = colors.primary
                        )
                        androidx.compose.foundation.layout.Spacer(modifier = Modifier.size(8.dp))
                        Text(
                            text = "Scanning Hotspot & LAN...",
                            style = MaterialTheme.typography.labelMedium
                        )
                    } else {
                        Text(
                            text = "Scan Hotspot & LAN",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }

                state.discoveredTvs.forEach { tv ->
                    Surface(
                        color = colors.surfaceContainerLow,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectTv(
                                    tv,
                                    pairingPin.ifBlank { null },
                                    manualMac.ifBlank { null }
                                )
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = tv.name,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${tv.ip} · :${tv.controlPort}",
                                    style = MonolithMonoStyle,
                                    color = colors.onSurfaceVariant
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = colors.surfaceContainerHighest,
                                border = BorderStroke(1.dp, colors.outlineVariant)
                            ) {
                                Text(
                                    text = tv.platform.name.replace('_', ' '),
                                    style = MonolithMonoStyle.copy(fontSize = 10.sp),
                                    color = colors.primary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = manualIp,
                    onValueChange = { manualIp = it },
                    label = { Text("Manual TV IP") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = fieldColors,
                    textStyle = MonolithMonoStyle.copy(fontSize = 13.sp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = pairingPin,
                    onValueChange = { pairingPin = it },
                    label = { Text("Pairing PIN / Token (optional)") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = fieldColors,
                    textStyle = MonolithMonoStyle.copy(fontSize = 13.sp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = manualMac,
                    onValueChange = { manualMac = it },
                    label = { Text("MAC Address (optional, for Wake-on-LAN)") },
                    placeholder = { Text("AA:BB:CC:DD:EE:FF") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = fieldColors,
                    textStyle = MonolithMonoStyle.copy(fontSize = 13.sp),
                    modifier = Modifier.fillMaxWidth()
                )

                if (state.manualProbeFailed) {
                    Text(
                        text = "Auto-detection failed. Optional manual OS override:",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TvPlatform.entries.filter { it != TvPlatform.UNKNOWN }.forEach { plat ->
                            FilterChip(
                                selected = manualOsOverride == plat,
                                onClick = {
                                    manualOsOverride = if (manualOsOverride == plat) null else plat
                                },
                                shape = CircleShape,
                                border = BorderStroke(
                                    1.dp,
                                    if (manualOsOverride == plat) colors.primary else colors.outlineVariant
                                ),
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = colors.surfaceContainerLow,
                                    labelColor = colors.onSurfaceVariant,
                                    selectedContainerColor = colors.primary,
                                    selectedLabelColor = colors.onPrimary
                                ),
                                label = { Text(plat.name.replace('_', ' '), fontSize = 10.sp) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onAutoConnectManualIp(
                        manualIp,
                        pairingPin.ifBlank { null },
                        manualOsOverride,
                        manualMac.ifBlank { null }
                    )
                },
                enabled = !state.isProbingManualIp,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primary,
                    contentColor = colors.onPrimary
                )
            ) {
                if (state.isProbingManualIp) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = colors.onPrimary
                    )
                    androidx.compose.foundation.layout.Spacer(modifier = Modifier.size(6.dp))
                    Text("Detecting...", style = MaterialTheme.typography.labelMedium)
                } else {
                    Text("Connect", style = MaterialTheme.typography.labelMedium)
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (state.connectedTv != null) {
                    TextButton(onClick = onForget) {
                        Text("Forget", color = colors.error)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Close", color = colors.onSurfaceVariant)
                }
            }
        }
    )
}

@Composable
fun AddShortcutDialog(
    discoveredApps: List<AppShortcut> = emptyList(),
    isFetchingApps: Boolean = false,
    connectedPlatform: TvPlatform = TvPlatform.ANDROID_TV,
    onRefreshApps: () -> Unit = {},
    onAdd: (AppShortcut) -> Unit,
    onDismiss: () -> Unit
) {
    var tabIndex by remember(discoveredApps) {
        mutableStateOf(if (discoveredApps.isNotEmpty()) 0 else 1)
    }
    var searchQuery by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var androidPkg by remember { mutableStateOf("") }
    var rokuId by remember { mutableStateOf("") }
    var webOsId by remember { mutableStateOf("") }
    var tizenId by remember { mutableStateOf("") }

    val colors = MaterialTheme.colorScheme
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = colors.surfaceContainerLow,
        unfocusedContainerColor = colors.surfaceContainerLow,
        focusedBorderColor = colors.primary,
        unfocusedBorderColor = colors.outlineVariant,
        focusedTextColor = colors.onSurface,
        unfocusedTextColor = colors.onSurface,
        focusedLabelColor = colors.primary,
        unfocusedLabelColor = colors.onSurfaceVariant
    )

    val filteredApps = remember(discoveredApps, searchQuery) {
        if (searchQuery.isBlank()) discoveredApps
        else discoveredApps.filter {
            it.label.contains(searchQuery, ignoreCase = true) ||
                (it.targetFor(connectedPlatform)?.contains(searchQuery, ignoreCase = true) == true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceContainer,
        titleContentColor = colors.onSurface,
        textContentColor = colors.onSurface,
        shape = MaterialTheme.shapes.large,
        title = {
            Text(
                text = "Add App Shortcut",
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Mode toggle: TV Apps vs Custom
                Surface(
                    shape = CircleShape,
                    color = colors.surfaceContainerLow,
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf("TV Apps (${discoveredApps.size})", "Custom ID").forEachIndexed { idx, title ->
                            val selected = tabIndex == idx
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .background(if (selected) colors.primary else Color.Transparent)
                                    .clickable { tabIndex = idx }
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) colors.onPrimary else colors.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                if (tabIndex == 0) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Search installed apps...") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = colors.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            onClick = onRefreshApps,
                            shape = CircleShape,
                            color = colors.surfaceContainerHighest,
                            border = BorderStroke(1.dp, colors.outlineVariant),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (isFetchingApps) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = colors.primary
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = "Refresh TV apps",
                                        tint = colors.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (filteredApps.isEmpty()) {
                        Text(
                            text = if (isFetchingApps) {
                                "Fetching installed apps from TV..."
                            } else if (discoveredApps.isEmpty()) {
                                "No apps fetched yet. Connect to your TV and tap Refresh, or switch to Custom ID."
                            } else {
                                "No apps match \"$searchQuery\"."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 260.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(filteredApps, key = { it.id }) { app ->
                                Surface(
                                    onClick = { onAdd(app) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = colors.surfaceContainerLow,
                                    border = BorderStroke(1.dp, colors.outlineVariant),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = app.label,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = app.targetFor(connectedPlatform) ?: app.id,
                                            style = MonolithMonoStyle,
                                            color = colors.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.verticalScroll(rememberScrollState())
                    ) {
                        OutlinedTextField(
                            value = label,
                            onValueChange = { label = it },
                            label = { Text("Display Name") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors
                        )
                        OutlinedTextField(
                            value = androidPkg,
                            onValueChange = { androidPkg = it },
                            label = { Text("Android / Fire TV Package") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors
                        )
                        OutlinedTextField(
                            value = tizenId,
                            onValueChange = { tizenId = it },
                            label = { Text("Samsung Tizen App ID") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors
                        )
                        OutlinedTextField(
                            value = webOsId,
                            onValueChange = { webOsId = it },
                            label = { Text("LG webOS App ID") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors
                        )
                        OutlinedTextField(
                            value = rokuId,
                            onValueChange = { rokuId = it },
                            label = { Text("Roku Channel ID") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (tabIndex == 1) {
                Button(
                    onClick = {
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
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary
                    )
                ) {
                    Text("Save", style = MaterialTheme.typography.labelMedium)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = colors.onSurfaceVariant)
            }
        }
    )
}
