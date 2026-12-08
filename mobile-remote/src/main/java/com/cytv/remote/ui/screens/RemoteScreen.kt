package com.cytv.remote.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cytv.remote.shared.driver.AppShortcut
import com.cytv.remote.shared.driver.PointerAction
import com.cytv.remote.shared.driver.RemoteKey
import com.cytv.remote.shared.driver.TextInputMode
import com.cytv.remote.shared.driver.VoiceTargetMode
import com.cytv.remote.shared.protocol.TvPlatform
import com.cytv.remote.ui.OnPressRemoteButton
import com.cytv.remote.ui.PhoneUiState
import com.cytv.remote.ui.RemoteViewModel
import com.cytv.remote.ui.theme.SynchTheme
import kotlin.math.roundToInt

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
        onAddShortcut = viewModel::addOrUpdateShortcut,
        onRefreshApps = viewModel::refreshInstalledApps
    )
}

@Composable
fun RemoteScreenContent(
    state: PhoneUiState,
    onSendKey: (RemoteKey) -> Unit,
    onSendPointer: (Float, Float, PointerAction) -> Unit,
    onSensitivityChange: (Float) -> Unit,
    onLiveTypeChange: (Boolean) -> Unit,
    onVoiceModeChange: (VoiceTargetMode) -> Unit,
    onTextDraftChange: (String) -> Unit,
    onStartVoice: () -> Unit,
    onSendTextAction: (TextInputMode) -> Unit,
    onLaunchApp: (AppShortcut) -> Unit,
    onAddShortcut: (AppShortcut) -> Unit,
    onRefreshApps: () -> Unit = {}
) {
    var trackpadMode by remember { mutableStateOf(false) }
    var trackpadFullscreen by remember { mutableStateOf(false) }
    var showAddShortcut by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // System Navigation Row (5 items)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OnPressRemoteButton(
                onPress = { onSendKey(RemoteKey.POWER) },
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                borderColor = null,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.PowerSettingsNew,
                    contentDescription = "Power",
                    modifier = Modifier.size(20.dp)
                )
            }
            SystemIconPill(
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                onClick = { onSendKey(RemoteKey.BACK) },
                modifier = Modifier.weight(1f)
            )
            SystemIconPill(
                icon = Icons.Rounded.Home,
                contentDescription = "Home",
                onClick = { onSendKey(RemoteKey.HOME) },
                modifier = Modifier.weight(1f)
            )
            SystemIconPill(
                icon = Icons.Rounded.Menu,
                contentDescription = "Menu",
                onClick = { onSendKey(RemoteKey.MENU) },
                modifier = Modifier.weight(1f)
            )
            Surface(
                onClick = { trackpadMode = !trackpadMode },
                shape = CircleShape,
                color = if (trackpadMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                contentColor = if (trackpadMode) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 4.dp)
                ) {
                    Icon(
                        imageVector = if (trackpadMode) Icons.Rounded.Gamepad else Icons.Rounded.TouchApp,
                        contentDescription = null,
                        tint = if (trackpadMode) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = if (trackpadMode) "D-Pad" else "Pad",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // Navigation, Volume, and Playback Row: [56dp | 1fr | 56dp]
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Volume Pill
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .width(56.dp)
                    .height(196.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    OnPressRemoteButton(
                        onPress = { onSendKey(RemoteKey.VOL_UP) },
                        containerColor = Color.Transparent,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        borderColor = null,
                        repeatable = true,
                        modifier = Modifier.size(width = 44.dp, height = 52.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = "Volume up",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    OnPressRemoteButton(
                        onPress = { onSendKey(RemoteKey.MUTE) },
                        containerColor = Color.Transparent,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        borderColor = null,
                        modifier = Modifier.size(width = 44.dp, height = 48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.VolumeOff,
                            contentDescription = "Mute",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    OnPressRemoteButton(
                        onPress = { onSendKey(RemoteKey.VOL_DOWN) },
                        containerColor = Color.Transparent,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        borderColor = null,
                        repeatable = true,
                        modifier = Modifier.size(width = 44.dp, height = 52.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.VolumeDown,
                            contentDescription = "Volume down",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Center Circular D-Pad or Trackpad
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center
            ) {
                if (trackpadMode) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GestureTrackpadBox(
                            sensitivity = state.trackpadSensitivity,
                            onPointerMove = { dx, dy -> onSendPointer(dx, dy, PointerAction.MOVE) },
                            onTapClick = { onSendPointer(0f, 0f, PointerAction.CLICK) },
                            onBackTwoFinger = { onSendKey(RemoteKey.BACK) },
                            onToggleFullscreen = { trackpadFullscreen = true }
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Speed",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Slider(
                                value = state.trackpadSensitivity,
                                onValueChange = onSensitivityChange,
                                valueRange = 0.6f..2.5f,
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    activeTrackColor = MaterialTheme.colorScheme.primary,
                                    inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(24.dp)
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.size(196.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(8.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            DpadDirectionButton(
                                icon = Icons.Rounded.KeyboardArrowUp,
                                contentDescription = "Up",
                                onPress = { onSendKey(RemoteKey.UP) }
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                DpadDirectionButton(
                                    icon = Icons.Rounded.KeyboardArrowLeft,
                                    contentDescription = "Left",
                                    onPress = { onSendKey(RemoteKey.LEFT) }
                                )
                                OnPressRemoteButton(
                                    onPress = { onSendKey(RemoteKey.OK) },
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                    borderColor = null,
                                    modifier = Modifier.size(64.dp)
                                ) {
                                    Text(
                                        text = "OK",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                                DpadDirectionButton(
                                    icon = Icons.Rounded.KeyboardArrowRight,
                                    contentDescription = "Right",
                                    onPress = { onSendKey(RemoteKey.RIGHT) }
                                )
                            }
                            DpadDirectionButton(
                                icon = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "Down",
                                onPress = { onSendKey(RemoteKey.DOWN) }
                            )
                        }
                    }
                }
            }

            // Playback Pill
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .width(56.dp)
                    .height(196.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    OnPressRemoteButton(
                        onPress = { onSendKey(RemoteKey.FAST_FORWARD) },
                        containerColor = Color.Transparent,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        borderColor = null,
                        repeatable = true,
                        modifier = Modifier.size(width = 44.dp, height = 52.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FastForward,
                            contentDescription = "Fast forward",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    OnPressRemoteButton(
                        onPress = { onSendKey(RemoteKey.PLAY_PAUSE) },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        borderColor = null,
                        modifier = Modifier.size(46.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Play or pause",
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    OnPressRemoteButton(
                        onPress = { onSendKey(RemoteKey.REWIND) },
                        containerColor = Color.Transparent,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        borderColor = null,
                        repeatable = true,
                        modifier = Modifier.size(width = 44.dp, height = 52.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FastRewind,
                            contentDescription = "Rewind",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        // Voice & Keyboard Card
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Voice & Keyboard",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Live Type",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Switch(
                            checked = state.liveTypeEnabled,
                            onCheckedChange = onLiveTypeChange,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                checkedTrackColor = MaterialTheme.colorScheme.primary,
                                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                uncheckedBorderColor = MaterialTheme.colorScheme.outlineVariant
                            )
                        )
                    }
                }

                // 3-way Segmented Pill
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        VoiceTargetSegment(
                            label = "Active App",
                            selected = state.voiceMode == VoiceTargetMode.ACTIVE_APP,
                            onClick = { onVoiceModeChange(VoiceTargetMode.ACTIVE_APP) },
                            modifier = Modifier.weight(1f)
                        )
                        VoiceTargetSegment(
                            label = "SmartTube",
                            selected = state.voiceMode == VoiceTargetMode.SMARTTUBE_DIRECT,
                            onClick = { onVoiceModeChange(VoiceTargetMode.SMARTTUBE_DIRECT) },
                            modifier = Modifier.weight(1f)
                        )
                        VoiceTargetSegment(
                            label = "TV Voice",
                            selected = state.voiceMode == VoiceTargetMode.PLATFORM_VOICE,
                            onClick = { onVoiceModeChange(VoiceTargetMode.PLATFORM_VOICE) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Input Row + Mic
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.CenterStart,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        ) {
                            if (state.textDraft.isEmpty()) {
                                Text(
                                    text = "Type or speak to TV...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            BasicTextField(
                                value = state.textDraft,
                                onValueChange = onTextDraftChange,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    Surface(
                        onClick = onStartVoice,
                        shape = CircleShape,
                        color = if (state.isListeningVoice) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        contentColor = if (state.isListeningVoice) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimary
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Mic,
                                contentDescription = "Voice input",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                // Footer Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        onClick = { onSendTextAction(TextInputMode.TYPE_ONLY) },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "Type",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    Surface(
                        onClick = { onSendTextAction(TextInputMode.ENTER_SUBMIT) },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "Enter",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    Button(
                        onClick = { onSendTextAction(TextInputMode.APP_DIRECT_SEARCH) },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .weight(1.4f)
                            .height(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "App Search",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        // App Shortcuts Card
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "App Shortcuts",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            onClick = onRefreshApps,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.size(28.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (state.isFetchingApps) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = "Refresh TV apps",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                        Surface(
                            onClick = { showAddShortcut = true },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Text(
                                text = "+ Add",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                state.shortcuts.chunked(3).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        row.forEach { shortcut ->
                            Surface(
                                onClick = { onLaunchApp(shortcut) },
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(38.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 6.dp)
                                ) {
                                    Text(
                                        text = shortcut.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        repeat(3 - row.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        Spacer(
            modifier = Modifier
                .height(84.dp)
                .navigationBarsPadding()
        )
    }

    if (trackpadFullscreen) {
        Dialog(
            onDismissRequest = { trackpadFullscreen = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false
            )
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .systemBarsPadding()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Fullscreen Trackpad",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Speed ${(state.trackpadSensitivity * 100).roundToInt()}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Surface(
                            onClick = { trackpadFullscreen = false },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CloseFullscreen,
                                    contentDescription = "Exit fullscreen",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Exit",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Speed",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Slider(
                            value = state.trackpadSensitivity,
                            onValueChange = onSensitivityChange,
                            valueRange = 0.6f..2.5f,
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(24.dp)
                        )
                    }

                    GestureTrackpadBox(
                        sensitivity = state.trackpadSensitivity,
                        onPointerMove = { dx, dy -> onSendPointer(dx, dy, PointerAction.MOVE) },
                        onTapClick = { onSendPointer(0f, 0f, PointerAction.CLICK) },
                        onBackTwoFinger = { onSendKey(RemoteKey.BACK) },
                        isFullscreen = true,
                        onToggleFullscreen = { trackpadFullscreen = false },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OnPressRemoteButton(
                            onPress = { onSendKey(RemoteKey.BACK) },
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            borderColor = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        ) {
                            Text("Back", style = MaterialTheme.typography.labelMedium)
                        }
                        OnPressRemoteButton(
                            onPress = { onSendPointer(0f, 0f, PointerAction.CLICK) },
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            borderColor = null,
                            modifier = Modifier
                                .weight(1.2f)
                                .height(46.dp)
                        ) {
                            Text("Click / OK", style = MaterialTheme.typography.labelMedium)
                        }
                        OnPressRemoteButton(
                            onPress = { onSendKey(RemoteKey.HOME) },
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            borderColor = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        ) {
                            Text("Home", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }

    if (showAddShortcut) {
        AddShortcutDialog(
            discoveredApps = state.discoveredApps,
            isFetchingApps = state.isFetchingApps,
            connectedPlatform = state.connectedTv?.platform ?: TvPlatform.ANDROID_TV,
            onRefreshApps = onRefreshApps,
            onDismiss = { showAddShortcut = false },
            onAdd = {
                onAddShortcut(it)
                showAddShortcut = false
            }
        )
    }
}

@Composable
private fun SystemIconPill(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    OnPressRemoteButton(
        onPress = onClick,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        borderColor = MaterialTheme.colorScheme.outlineVariant,
        modifier = modifier.height(44.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun DpadDirectionButton(
    icon: ImageVector,
    contentDescription: String,
    onPress: () -> Unit
) {
    OnPressRemoteButton(
        onPress = onPress,
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        borderColor = null,
        repeatable = true,
        modifier = Modifier.size(48.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(24.dp)
        )
    }
}

@Composable
private fun VoiceTargetSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(
                if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
            )
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp, horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun GestureTrackpadBox(
    sensitivity: Float,
    onPointerMove: (Float, Float) -> Unit,
    onTapClick: () -> Unit,
    onBackTwoFinger: () -> Unit,
    modifier: Modifier = Modifier
        .fillMaxWidth()
        .height(164.dp),
    isFullscreen: Boolean = false,
    onToggleFullscreen: (() -> Unit)? = null
) {
    val latestSensitivity by rememberUpdatedState(sensitivity)
    val latestOnPointerMove by rememberUpdatedState(onPointerMove)
    val latestOnTapClick by rememberUpdatedState(onTapClick)
    val latestOnBackTwoFinger by rememberUpdatedState(onBackTwoFinger)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(24.dp))
            .pointerInput(Unit) {
                detectTapGestures(onTap = { latestOnTapClick() })
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDrag = { change, dragAmount ->
                        change.consume()
                        latestOnPointerMove(
                            dragAmount.x * latestSensitivity,
                            dragAmount.y * latestSensitivity
                        )
                    }
                )
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var twoFingerWasDown = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val activeCount = event.changes.count { it.pressed }
                        if (activeCount >= 2) {
                            twoFingerWasDown = true
                        } else if (twoFingerWasDown && activeCount == 0) {
                            twoFingerWasDown = false
                            latestOnBackTwoFinger()
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Rounded.TouchApp,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Swipe to move · Tap to click",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Two-finger tap = Back (${(sensitivity * 100).roundToInt()}%)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (onToggleFullscreen != null) {
            Surface(
                onClick = onToggleFullscreen,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .size(32.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isFullscreen) {
                            Icons.Rounded.CloseFullscreen
                        } else {
                            Icons.Rounded.OpenInFull
                        },
                        contentDescription = if (isFullscreen) "Exit fullscreen" else "Fullscreen trackpad",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0E0E0F)
@Composable
fun RemoteScreenPreview() {
    SynchTheme {
        RemoteScreenContent(
            state = PhoneUiState(
                statusMessage = "Tap Scan to find TVs on hotspot or LAN",
                shortcuts = listOf(
                    AppShortcut("yt", "YouTube", "yt", androidPackage = "com.google.android.youtube.tv"),
                    AppShortcut("st", "SmartTube", "st", androidPackage = "com.liskovsoft.smarttubetv.beta"),
                    AppShortcut("nf", "Netflix", "nf", androidPackage = "com.netflix.ninja"),
                    AppShortcut("pv", "Prime Video", "pv", androidPackage = "com.amazon.avod"),
                    AppShortcut("jh", "JioHotstar", "jh", androidPackage = "in.startv.hotstar"),
                    AppShortcut("set", "Settings", "set", androidPackage = "com.android.tv.settings")
                )
            ),
            onSendKey = {},
            onSendPointer = { _, _, _ -> },
            onSensitivityChange = {},
            onLiveTypeChange = {},
            onVoiceModeChange = {},
            onTextDraftChange = {},
            onStartVoice = {},
            onSendTextAction = {},
            onLaunchApp = {},
            onAddShortcut = {}
        )
    }
}
