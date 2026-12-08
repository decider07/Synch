package com.cytv.remote.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cytv.remote.shared.driver.AppShortcut
import com.cytv.remote.shared.driver.DefaultAppShortcuts
import com.cytv.remote.shared.driver.DiscoveredTv
import com.cytv.remote.shared.driver.DriverConnectionState
import com.cytv.remote.shared.driver.PointerAction
import com.cytv.remote.shared.driver.RemoteKey
import com.cytv.remote.shared.driver.TextInputMode
import com.cytv.remote.shared.driver.VoiceTargetMode
import com.cytv.remote.shared.protocol.TvPlatform
import com.cytv.remote.ui.OnPressRemoteButton
import com.cytv.remote.ui.PhoneUiState
import com.cytv.remote.ui.RemoteViewModel
import com.cytv.remote.ui.theme.CytvTheme

@Composable
fun RemoteAndTrackpadScreen(
    state: PhoneUiState,
    viewModel: RemoteViewModel,
    onLaunchVoiceFallback: () -> Unit
) {
    RemoteScreenContent(
        state = state,
        onSendKey = { viewModel.sendKey(it) },
        onSendPointer = { dx, dy, action -> viewModel.sendPointer(dx, dy, action) },
        onSensitivityChange = viewModel::setTrackpadSensitivity,
        onLiveTypeChange = viewModel::setLiveTypeEnabled,
        onVoiceModeChange = viewModel::setVoiceMode,
        onTextDraftChange = viewModel::onTextDraftChanged,
        onStartVoice = { viewModel.startVoiceRecognition(onLaunchVoiceFallback) },
        onSendTextAction = viewModel::sendTextAction,
        onLaunchApp = viewModel::launchApp,
        onAddShortcut = viewModel::addOrUpdateShortcut
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RemoteScreenContent(
    state: PhoneUiState,
    onSendKey: (RemoteKey) -> Unit = {},
    onSendPointer: (Float, Float, PointerAction) -> Unit = { _, _, _ -> },
    onSensitivityChange: (Float) -> Unit = {},
    onLiveTypeChange: (Boolean) -> Unit = {},
    onVoiceModeChange: (VoiceTargetMode) -> Unit = {},
    onTextDraftChange: (String) -> Unit = {},
    onStartVoice: () -> Unit = {},
    onSendTextAction: (TextInputMode) -> Unit = {},
    onLaunchApp: (AppShortcut) -> Unit = {},
    onAddShortcut: (AppShortcut) -> Unit = {}
) {
    val colors = MaterialTheme.colorScheme
    var trackpadMode by remember { mutableStateOf(false) }
    var showShortcutDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Primary System Navigation Bar
        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OnPressRemoteButton(
                    icon = Icons.Default.PowerSettingsNew,
                    label = "Power",
                    containerColor = colors.errorContainer,
                    contentColor = colors.onErrorContainer,
                    modifier = Modifier.weight(1f)
                ) { onSendKey(RemoteKey.POWER) }
                OnPressRemoteButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    label = "Back",
                    modifier = Modifier.weight(1f)
                ) { onSendKey(RemoteKey.BACK) }
                OnPressRemoteButton(
                    icon = Icons.Default.Home,
                    label = "Home",
                    modifier = Modifier.weight(1f)
                ) { onSendKey(RemoteKey.HOME) }
                OnPressRemoteButton(
                    icon = Icons.Default.Menu,
                    label = "Menu",
                    modifier = Modifier.weight(1f)
                ) { onSendKey(RemoteKey.MENU) }
                FilterChip(
                    selected = trackpadMode,
                    onClick = { trackpadMode = !trackpadMode },
                    leadingIcon = {
                        Icon(
                            Icons.Default.TouchApp,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text(if (trackpadMode) "D-Pad" else "Pad", fontSize = 12.sp) },
                    shape = RoundedCornerShape(16.dp),
                    border = null,
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = colors.surfaceContainerHigh,
                        selectedContainerColor = colors.primaryContainer,
                        selectedLabelColor = colors.onPrimaryContainer,
                        selectedLeadingIconColor = colors.onPrimaryContainer
                    ),
                    modifier = Modifier.height(52.dp)
                )
            }
        }

        // Thumb-Friendly D-Pad Cluster OR Gesture Trackpad
        if (!trackpadMode) {
            Surface(
                color = colors.surfaceContainerLow,
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp, horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OnPressRemoteButton(
                        icon = Icons.Default.ArrowUpward,
                        label = "Up",
                        repeatable = true,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.size(width = 84.dp, height = 56.dp)
                    ) { onSendKey(RemoteKey.UP) }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OnPressRemoteButton(
                            icon = Icons.AutoMirrored.Filled.ArrowBack,
                            label = "Left",
                            repeatable = true,
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.size(width = 68.dp, height = 68.dp)
                        ) { onSendKey(RemoteKey.LEFT) }

                        OnPressRemoteButton(
                            label = "OK",
                            containerColor = colors.primaryContainer,
                            contentColor = colors.onPrimaryContainer,
                            shape = RoundedCornerShape(26.dp),
                            modifier = Modifier.size(width = 92.dp, height = 76.dp)
                        ) { onSendKey(RemoteKey.OK) }

                        OnPressRemoteButton(
                            icon = Icons.AutoMirrored.Filled.ArrowForward,
                            label = "Right",
                            repeatable = true,
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.size(width = 68.dp, height = 68.dp)
                        ) { onSendKey(RemoteKey.RIGHT) }
                    }

                    OnPressRemoteButton(
                        icon = Icons.Default.ArrowDownward,
                        label = "Down",
                        repeatable = true,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.size(width = 84.dp, height = 56.dp)
                    ) { onSendKey(RemoteKey.DOWN) }
                }
            }
        } else {
            GestureTrackpadBox(
                sensitivity = state.trackpadSensitivity,
                onSensitivityChange = onSensitivityChange,
                onSwipeStep = onSendKey,
                onPointerMove = { dx, dy -> onSendPointer(dx, dy, PointerAction.MOVE) },
                onSingleTap = { onSendKey(RemoteKey.OK) },
                onTwoFingerTap = { onSendKey(RemoteKey.BACK) },
                supportsNativePointer = state.connectedTv?.platform in setOf(TvPlatform.WEBOS, TvPlatform.ANDROID_TV, TvPlatform.GOOGLE_TV)
            )
        }

        // Volume & Transport Controls (two generous thumb-friendly rows)
        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OnPressRemoteButton(
                        icon = Icons.AutoMirrored.Filled.VolumeDown,
                        label = "Vol-",
                        repeatable = true,
                        modifier = Modifier.weight(1f)
                    ) { onSendKey(RemoteKey.VOL_DOWN) }
                    OnPressRemoteButton(
                        icon = Icons.AutoMirrored.Filled.VolumeOff,
                        label = "Mute",
                        modifier = Modifier.weight(1f)
                    ) { onSendKey(RemoteKey.MUTE) }
                    OnPressRemoteButton(
                        icon = Icons.AutoMirrored.Filled.VolumeUp,
                        label = "Vol+",
                        repeatable = true,
                        modifier = Modifier.weight(1f)
                    ) { onSendKey(RemoteKey.VOL_UP) }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OnPressRemoteButton(
                        icon = Icons.Default.FastRewind,
                        label = "Rewind",
                        modifier = Modifier.weight(1f)
                    ) { onSendKey(RemoteKey.REWIND) }
                    OnPressRemoteButton(
                        icon = Icons.Default.PlayArrow,
                        label = "Play/Pause",
                        containerColor = colors.primaryContainer,
                        contentColor = colors.onPrimaryContainer,
                        modifier = Modifier.weight(1.3f)
                    ) { onSendKey(RemoteKey.PLAY_PAUSE) }
                    OnPressRemoteButton(
                        icon = Icons.Default.FastForward,
                        label = "Fast Forward",
                        modifier = Modifier.weight(1f)
                    ) { onSendKey(RemoteKey.FAST_FORWARD) }
                }
            }
        }

        // Voice-to-TV & Keyboard Bridge
        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Voice & Keyboard", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = colors.onSurface)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Live Type", fontSize = 12.sp, color = colors.onSurfaceVariant)
                        Spacer(Modifier.width(8.dp))
                        Switch(checked = state.liveTypeEnabled, onCheckedChange = onLiveTypeChange)
                    }
                }

                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VoiceTargetMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.voiceMode == mode,
                            onClick = { onVoiceModeChange(mode) },
                            border = null,
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = colors.surfaceContainerHigh,
                                selectedContainerColor = colors.primaryContainer,
                                selectedLabelColor = colors.onPrimaryContainer
                            ),
                            label = {
                                Text(
                                    when (mode) {
                                        VoiceTargetMode.ACTIVE_APP -> "Active App"
                                        VoiceTargetMode.SMARTTUBE_DIRECT -> "SmartTube"
                                        VoiceTargetMode.PLATFORM_VOICE -> "TV Voice"
                                    },
                                    fontSize = 11.sp
                                )
                            }
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = state.textDraft,
                        onValueChange = onTextDraftChange,
                        placeholder = { Text("Type or speak to TV...") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = colors.surfaceContainer,
                            unfocusedContainerColor = colors.surfaceContainer,
                            focusedBorderColor = colors.primary,
                            unfocusedBorderColor = Color.Transparent
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = onStartVoice,
                        shape = CircleShape,
                        contentPadding = PaddingValues(0.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isListeningVoice) colors.error else colors.primaryContainer,
                            contentColor = if (state.isListeningVoice) colors.onError else colors.onPrimaryContainer
                        ),
                        modifier = Modifier.size(52.dp)
                    ) {
                        Icon(Icons.Default.Mic, contentDescription = "Voice")
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onSendTextAction(TextInputMode.TYPE_ONLY) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.surfaceContainerHigh,
                            contentColor = colors.onSurface
                        ),
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp)
                    ) {
                        Text("Type", fontSize = 12.sp)
                    }
                    Button(
                        onClick = { onSendTextAction(TextInputMode.ENTER_SUBMIT) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.surfaceContainerHigh,
                            contentColor = colors.onSurface
                        ),
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp)
                    ) {
                        Text("Enter", fontSize = 12.sp)
                    }
                    Button(
                        onClick = { onSendTextAction(TextInputMode.APP_DIRECT_SEARCH) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primaryContainer,
                            contentColor = colors.onPrimaryContainer
                        ),
                        modifier = Modifier.weight(1.3f).defaultMinSize(minHeight = 44.dp)
                    ) {
                        Icon(Icons.Default.Search, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("App Search", fontSize = 12.sp)
                    }
                }
            }
        }

        // Editable App Shortcuts Grid
        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("App Shortcuts", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = colors.onSurface)
                    TextButton(onClick = { showShortcutDialog = true }) { Text("+ Add") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.shortcuts.forEach { shortcut ->
                        AssistChip(
                            onClick = { onLaunchApp(shortcut) },
                            border = null,
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = colors.surfaceContainerHigh,
                                labelColor = colors.onSurface
                            ),
                            label = { Text(shortcut.label, modifier = Modifier.padding(vertical = 4.dp)) }
                        )
                    }
                }
            }
        }
    }

    if (showShortcutDialog) {
        AddShortcutDialog(
            onAdd = { onAddShortcut(it); showShortcutDialog = false },
            onDismiss = { showShortcutDialog = false }
        )
    }
}

@Composable
fun GestureTrackpadBox(
    sensitivity: Float,
    onSensitivityChange: (Float) -> Unit,
    onSwipeStep: (RemoteKey) -> Unit,
    onPointerMove: (Float, Float) -> Unit,
    onSingleTap: () -> Unit,
    onTwoFingerTap: () -> Unit,
    supportsNativePointer: Boolean
) {
    val colors = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    Surface(
        color = colors.surfaceContainerLow,
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.surfaceContainerLowest)
                    .pointerInput(supportsNativePointer, sensitivity) {
                        var accumX = 0f
                        var accumY = 0f
                        var maxPointers = 0
                        var moved = false
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            accumX = 0f
                            accumY = 0f
                            maxPointers = 1
                            moved = false
                            var prev = down.position
                            while (true) {
                                val event = awaitPointerEvent()
                                maxPointers = maxOf(maxPointers, event.changes.size)
                                val active = event.changes.firstOrNull { it.pressed } ?: break
                                val delta = active.position - prev
                                prev = active.position
                                if (delta.getDistance() > 2f) moved = true
                                if (supportsNativePointer) {
                                    onPointerMove(delta.x, delta.y)
                                } else {
                                    accumX += delta.x * sensitivity
                                    accumY += delta.y * sensitivity
                                    val threshold = 48f
                                    if (accumX > threshold) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onSwipeStep(RemoteKey.RIGHT); accumX = 0f }
                                    if (accumX < -threshold) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onSwipeStep(RemoteKey.LEFT); accumX = 0f }
                                    if (accumY > threshold) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onSwipeStep(RemoteKey.DOWN); accumY = 0f }
                                    if (accumY < -threshold) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onSwipeStep(RemoteKey.UP); accumY = 0f }
                                }
                            }
                            if (!moved) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (maxPointers >= 2) onTwoFingerTap() else onSingleTap()
                            }
                        }
                    }
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.TouchApp, contentDescription = null, tint = colors.onSurfaceVariant.copy(alpha = 0.5f), modifier = Modifier.size(28.dp))
                    Text(
                        text = "Swipe to Navigate   •   1-Tap: OK   •   2-Tap: Back",
                        color = colors.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                Text("Sensitivity ${"%.1f".format(sensitivity)}×", fontSize = 12.sp, color = colors.onSurfaceVariant)
                Spacer(Modifier.width(10.dp))
                Slider(value = sensitivity, onValueChange = onSensitivityChange, valueRange = 0.5f..3.0f, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF070A10)
@Composable
private fun RemoteScreenPreview() {
    CytvTheme {
        RemoteScreenContent(
            state = PhoneUiState(
                connectedTv = DiscoveredTv(
                    id = "preview",
                    name = "Amazon AFTMV00",
                    ip = "10.236.245.109",
                    platform = TvPlatform.FIRE_OS,
                    controlPort = 5555,
                    receiverPort = 8765,
                    supportsReceiver8765 = true
                ),
                driverState = DriverConnectionState.CONNECTED,
                receiverConnected = true,
                shortcuts = DefaultAppShortcuts.defaults
            )
        )
    }
}
