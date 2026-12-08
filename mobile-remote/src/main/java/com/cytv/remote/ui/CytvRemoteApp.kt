package com.cytv.remote.ui

import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cytv.remote.shared.driver.DriverConnectionState
import com.cytv.remote.ui.screens.CanvasAndLaserScreen
import com.cytv.remote.ui.screens.MediaDropScreen
import com.cytv.remote.ui.screens.RemoteAndTrackpadScreen
import com.cytv.remote.ui.screens.TvDiscoveryAndPinDialog
import com.cytv.remote.ui.theme.CytvTheme
import com.cytv.remote.ui.theme.LocalCytvAccents
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CytvRemoteApp(viewModel: RemoteViewModel) {
    val state by viewModel.uiState.collectAsState()
    var showConnectDialog by remember { mutableStateOf(false) }

    val voiceFallbackLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) viewModel.handleSpokenVoiceQuery(spoken)
    }

    CytvTheme {
        val colors = MaterialTheme.colorScheme
        Scaffold(
            containerColor = colors.background,
            contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = colors.surface,
                        titleContentColor = colors.onSurface
                    ),
                    title = {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = state.connectedTv?.name ?: "CYTV Remote",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = state.statusMessage,
                                fontSize = 11.sp,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { viewModel.scanForTvs() },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = "Scan TVs",
                                tint = colors.onSurfaceVariant
                            )
                        }
                        ConnectionStatusPill(
                            state = state,
                            onClick = { showConnectDialog = true }
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                )
            },
            bottomBar = {
                NavigationBar(
                    containerColor = colors.surfaceContainerLow,
                    windowInsets = NavigationBarDefaults.windowInsets
                ) {
                    val itemColors = NavigationBarItemDefaults.colors(
                        selectedIconColor = colors.onPrimaryContainer,
                        selectedTextColor = colors.primary,
                        indicatorColor = colors.primaryContainer,
                        unselectedIconColor = colors.onSurfaceVariant,
                        unselectedTextColor = colors.onSurfaceVariant
                    )
                    NavigationBarItem(
                        selected = state.activeTab == RemoteTab.REMOTE,
                        onClick = { viewModel.selectTab(RemoteTab.REMOTE) },
                        icon = { Icon(Icons.Default.SettingsRemote, null) },
                        label = { Text("Remote") },
                        colors = itemColors
                    )
                    NavigationBarItem(
                        selected = state.activeTab == RemoteTab.CANVAS,
                        onClick = { viewModel.selectTab(RemoteTab.CANVAS) },
                        icon = { Icon(Icons.Default.Brush, null) },
                        label = { Text("Canvas/Laser") },
                        colors = itemColors
                    )
                    NavigationBarItem(
                        selected = state.activeTab == RemoteTab.MEDIA,
                        onClick = { viewModel.selectTab(RemoteTab.MEDIA) },
                        icon = { Icon(Icons.Default.Cast, null) },
                        label = { Text("Media Drop") },
                        colors = itemColors
                    )
                }
            }
        ) { padding ->
            Box(
                contentAlignment = Alignment.TopCenter,
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.background)
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding()
            ) {
                Box(modifier = Modifier.fillMaxSize().widthIn(max = 580.dp)) {
                    when (state.activeTab) {
                        RemoteTab.REMOTE -> RemoteAndTrackpadScreen(
                            state = state,
                            viewModel = viewModel,
                            onLaunchVoiceFallback = {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                }
                                voiceFallbackLauncher.launch(intent)
                            }
                        )
                        RemoteTab.CANVAS -> CanvasAndLaserScreen(state, viewModel)
                        RemoteTab.MEDIA -> MediaDropScreen(state, viewModel)
                    }
                }
            }
        }

        if (showConnectDialog) {
            TvDiscoveryAndPinDialog(
                state = state,
                onScan = { viewModel.scanForTvs() },
                onSelectTv = { tv, pin ->
                    viewModel.connectToTv(tv, pin)
                    showConnectDialog = false
                },
                onManualPin = { ip, platform, pin ->
                    viewModel.pinManualIp(ip, platform, pin)
                    showConnectDialog = false
                },
                onDismiss = { showConnectDialog = false }
            )
        }
    }
}

@Composable
private fun ConnectionStatusPill(state: PhoneUiState, onClick: () -> Unit) {
    val accents = LocalCytvAccents.current
    val colors = MaterialTheme.colorScheme
    val dotColor = when {
        state.isScanning -> accents.warning
        state.receiverConnected -> accents.connected
        state.driverState == DriverConnectionState.CONNECTED -> colors.primary
        state.driverState == DriverConnectionState.CONNECTING -> accents.warning
        else -> colors.onSurfaceVariant
    }
    val pillText = when {
        state.isScanning -> "Scanning"
        state.receiverConnected -> state.connectedTv?.ip ?: "Live"
        state.driverState == DriverConnectionState.CONNECTED -> state.connectedTv?.ip ?: "Control"
        state.connectedTv != null -> state.connectedTv.ip
        else -> "Connect"
    }

    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = colors.surfaceContainerHigh,
        modifier = Modifier.defaultMinSize(minHeight = 36.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = pillText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
                maxLines = 1
            )
        }
    }
}

/**
 * Fires immediately on ACTION_DOWN with subtle haptic feedback and throttled hold-to-repeat.
 */
@Composable
fun OnPressRemoteButton(
    label: String? = null,
    icon: ImageVector? = null,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    repeatable: Boolean = false,
    shape: RoundedCornerShape = RoundedCornerShape(16.dp),
    modifier: Modifier = Modifier,
    onFire: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var isPressed by remember { mutableStateOf(false) }
    val activeBg = if (isPressed) MaterialTheme.colorScheme.surfaceContainerHighest else containerColor

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minWidth = 52.dp, minHeight = 52.dp)
            .clip(shape)
            .background(activeBg)
            .pointerInput(repeatable) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    isPressed = true
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onFire()
                    val repeatJob = if (repeatable) {
                        scope.launch {
                            delay(340L)
                            while (true) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onFire()
                                delay(110L)
                            }
                        }
                    } else null
                    waitForUpOrCancellation()
                    isPressed = false
                    repeatJob?.cancel()
                }
            }
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = label, tint = contentColor, modifier = Modifier.size(24.dp))
        } else if (label != null) {
            Text(label, color = contentColor, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        }
    }
}
