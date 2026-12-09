package com.synch.remote.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.synch.remote.shared.driver.DriverConnectionState
import com.synch.remote.ui.screens.CanvasAndLaserScreen
import com.synch.remote.ui.screens.MediaDropScreen
import com.synch.remote.ui.screens.PairingPinDialog
import com.synch.remote.ui.screens.RemoteAndTrackpadScreen
import com.synch.remote.ui.screens.TvDiscoveryAndPinDialog
import com.synch.remote.ui.theme.LocalSynchAccents
import com.synch.remote.ui.theme.MonolithMonoStyle
import com.synch.remote.ui.theme.SynchTheme
import kotlinx.coroutines.delay

@Composable
fun SynchRemoteApp(viewModel: RemoteViewModel) {
    SynchTheme {
        val state by viewModel.uiState.collectAsState()
        val context = LocalContext.current
        var showConnectDialog by remember { mutableStateOf(false) }

        val voiceLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val spoken = result.data
                    ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()
                    ?.trim()
                if (!spoken.isNullOrBlank()) {
                    viewModel.handleSpokenVoiceQuery(spoken)
                }
            }
        }

        val mediaPickerLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenMultipleDocuments()
        ) { uris ->
            if (uris.isNotEmpty()) {
                viewModel.enqueuePickedUris(uris)
            }
        }

        val projectionLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.StartActivityForResult()
        ) { result ->
            viewModel.onScreenCaptureResult(result.resultCode, result.data)
        }

        val launchMediaProjection = {
            val mpm = context.getSystemService(MediaProjectionManager::class.java)
            if (mpm != null) {
                projectionLauncher.launch(mpm.createScreenCaptureIntent())
            }
        }

        val audioPermissionLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission()
        ) { _ ->
            launchMediaProjection()
        }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                MonolithTopHeader(
                    tvName = state.connectedTv?.name ?: "No TV Pinned",
                    statusMessage = state.statusMessage,
                    connectionState = state.driverState,
                    connectedIp = state.connectedTv?.ip,
                    isScanning = state.isScanning,
                    onScan = { viewModel.scanForTvs() },
                    onOpenConnectDialog = { showConnectDialog = true }
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding())
            ) {
                when (state.activeTab) {
                    RemoteTab.REMOTE -> RemoteAndTrackpadScreen(
                        state = state,
                        viewModel = viewModel,
                        onLaunchVoiceFallback = {
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(
                                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                                )
                                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to TV")
                            }
                            voiceLauncher.launch(intent)
                        }
                    )

                    RemoteTab.CANVAS -> CanvasAndLaserScreen(state = state, viewModel = viewModel)

                    RemoteTab.MEDIA -> MediaDropScreen(
                        state = state,
                        viewModel = viewModel,
                        onPickMedia = {
                            mediaPickerLauncher.launch(arrayOf("video/*", "image/*", "audio/*"))
                        },
                        onRequestScreenMirror = {
                            val needsAudioPerm = state.mirrorAudioEnabled &&
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) != PackageManager.PERMISSION_GRANTED
                            if (needsAudioPerm) {
                                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                launchMediaProjection()
                            }
                        }
                    )
                }

                MonolithFloatingNavBar(
                    activeTab = state.activeTab,
                    onSelectTab = { viewModel.selectTab(it) },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }

        if (showConnectDialog) {
            TvDiscoveryAndPinDialog(
                state = state,
                onDismiss = { showConnectDialog = false },
                onScan = { viewModel.scanForTvs() },
                onSelectTv = { tv, mac ->
                    viewModel.connectToTv(tv, manualMac = mac)
                    showConnectDialog = false
                },
                onAutoConnectManualIp = { ip, manualOs, mac ->
                    viewModel.probeAndConnectManualIp(
                        ip = ip,
                        pairingSecret = null,
                        manualOsOverride = manualOs,
                        manualMac = mac,
                        onConnected = { showConnectDialog = false }
                    )
                },
                onForget = {
                    viewModel.forgetConnection()
                    showConnectDialog = false
                }
            )
        }

        state.pendingPinChallenge?.let { challenge ->
            PairingPinDialog(
                tvName = challenge.tv.name,
                onPair = { pin -> viewModel.submitPairingPin(pin) },
                onDismiss = { viewModel.dismissPairingPin() }
            )
        }
    }
}

@Composable
private fun MonolithTopHeader(
    tvName: String,
    statusMessage: String,
    connectionState: DriverConnectionState,
    connectedIp: String?,
    isScanning: Boolean,
    onScan: () -> Unit,
    onOpenConnectDialog: () -> Unit
) {
    val accents = LocalSynchAccents.current
    val dotColor by animateColorAsState(
        targetValue = when (connectionState) {
            DriverConnectionState.CONNECTED -> accents.connected
            DriverConnectionState.CONNECTING, DriverConnectionState.PAIRING_REQUIRED -> accents.warning
            DriverConnectionState.DISCONNECTED, DriverConnectionState.ERROR -> MaterialTheme.colorScheme.outline
        },
        animationSpec = tween(220),
        label = "statusDot"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = tvName,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }
            Text(
                text = statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                onClick = onScan,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Scan for TVs",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Surface(
                onClick = onOpenConnectDialog,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Text(
                    text = connectedIp ?: "Pin TV",
                    style = MonolithMonoStyle,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun MonolithFloatingNavBar(
    activeTab: RemoteTab,
    onSelectTab: (RemoteTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 8.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MonolithNavPillItem(
                label = "Remote",
                icon = Icons.Rounded.SettingsRemote,
                selected = activeTab == RemoteTab.REMOTE,
                onClick = { onSelectTab(RemoteTab.REMOTE) },
                modifier = Modifier.weight(1f)
            )
            MonolithNavPillItem(
                label = "Canvas",
                icon = Icons.Rounded.Brush,
                selected = activeTab == RemoteTab.CANVAS,
                onClick = { onSelectTab(RemoteTab.CANVAS) },
                modifier = Modifier.weight(1f)
            )
            MonolithNavPillItem(
                label = "Media",
                icon = Icons.Rounded.Cast,
                selected = activeTab == RemoteTab.MEDIA,
                onClick = { onSelectTab(RemoteTab.MEDIA) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun MonolithNavPillItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        animationSpec = tween(160),
        label = "navBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(160),
        label = "navFg"
    )

    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(containerColor)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = contentColor,
            modifier = Modifier.size(17.dp)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun OnPressRemoteButton(
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    borderColor: Color? = MaterialTheme.colorScheme.outlineVariant,
    shape: Shape = CircleShape,
    contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
    repeatable: Boolean = false,
    content: @Composable () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val latestOnPress by rememberUpdatedState(onPress)
    var isPressed by remember { mutableStateOf(false) }

    val animatedBg by animateColorAsState(
        targetValue = if (isPressed) {
            if (containerColor == MaterialTheme.colorScheme.primary) {
                MaterialTheme.colorScheme.inverseSurface
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest
            }
        } else {
            containerColor
        },
        animationSpec = tween(80),
        label = "remoteButtonBg"
    )

    Surface(
        modifier = modifier
            .clip(shape)
            .then(
                if (borderColor != null) Modifier.border(1.dp, borderColor, shape) else Modifier
            )
            .pointerInput(repeatable) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    isPressed = true
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    latestOnPress()
                    if (repeatable) {
                        var released = false
                        var elapsed = 0L
                        while (!released) {
                            val up = withTimeoutOrNull(if (elapsed == 0L) 320L else 95L) {
                                waitForUpOrCancellation()
                            }
                            if (up != null) {
                                released = true
                            } else {
                                elapsed += 95L
                                latestOnPress()
                            }
                        }
                    } else {
                        waitForUpOrCancellation()
                    }
                    isPressed = false
                }
            },
        color = animatedBg,
        contentColor = contentColor,
        shape = shape,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding),
            contentAlignment = Alignment.Center
        ) {
            content()
        }
    }
}
