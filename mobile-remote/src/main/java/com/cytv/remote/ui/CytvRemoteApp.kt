package com.cytv.remote.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.speech.RecognizerIntent
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.StopScreenShare
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cytv.remote.media.MirrorPreset
import com.cytv.remote.shared.driver.AppShortcut
import com.cytv.remote.shared.driver.PointerAction
import com.cytv.remote.shared.driver.RemoteKey
import com.cytv.remote.shared.driver.TextInputMode
import com.cytv.remote.shared.driver.VoiceTargetMode
import com.cytv.remote.shared.protocol.AspectMode
import com.cytv.remote.shared.protocol.MediaControlAction
import com.cytv.remote.shared.protocol.TvPlatform
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val DarkPalette = darkColorScheme(
    primary = Color(0xFF38BDF8),
    secondary = Color(0xFF818CF8),
    background = Color(0xFF0B0F17),
    surface = Color(0xFF141B26),
    surfaceVariant = Color(0xFF1E2736),
    onBackground = Color(0xFFF1F5F9),
    onSurface = Color(0xFFF1F5F9)
)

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

    MaterialTheme(colorScheme = DarkPalette) {
        Scaffold(
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF111827)),
                    title = {
                        Column {
                            Text(
                                text = state.connectedTv?.name ?: "CYTV Universal Remote",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = state.statusMessage,
                                fontSize = 11.sp,
                                color = if (state.receiverConnected) Color(0xFF34D399) else Color(0xFF94A3B8),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = { viewModel.scanForTvs() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Scan TVs")
                        }
                        TextButton(onClick = { showConnectDialog = true }) {
                            Text(state.connectedTv?.ip ?: "Connect")
                        }
                    }
                )
            },
            bottomBar = {
                NavigationBar(containerColor = Color(0xFF111827)) {
                    NavigationBarItem(
                        selected = state.activeTab == RemoteTab.REMOTE,
                        onClick = { viewModel.selectTab(RemoteTab.REMOTE) },
                        icon = { Icon(Icons.Default.SettingsRemote, null) },
                        label = { Text("Remote") }
                    )
                    NavigationBarItem(
                        selected = state.activeTab == RemoteTab.CANVAS,
                        onClick = { viewModel.selectTab(RemoteTab.CANVAS) },
                        icon = { Icon(Icons.Default.Brush, null) },
                        label = { Text("Canvas/Laser") }
                    )
                    NavigationBarItem(
                        selected = state.activeTab == RemoteTab.MEDIA,
                        onClick = { viewModel.selectTab(RemoteTab.MEDIA) },
                        icon = { Icon(Icons.Default.Cast, null) },
                        label = { Text("Media Drop") }
                    )
                }
            }
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(padding)
            ) {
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

/**
 * Fires immediately on ACTION_DOWN with haptic feedback and clean throttled hold-to-repeat.
 */
@Composable
fun OnPressRemoteButton(
    label: String? = null,
    icon: ImageVector? = null,
    containerColor: Color = Color(0xFF1E2736),
    repeatable: Boolean = false,
    modifier: Modifier = Modifier,
    onFire: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(containerColor)
            .pointerInput(repeatable) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onFire()
                    val repeatJob = if (repeatable) {
                        scope.launch {
                            delay(340L)
                            while (true) {
                                onFire()
                                delay(110L)
                            }
                        }
                    } else null
                    waitForUpOrCancellation()
                    repeatJob?.cancel()
                }
            }
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(22.dp))
        } else if (label != null) {
            Text(label, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RemoteAndTrackpadScreen(
    state: PhoneUiState,
    viewModel: RemoteViewModel,
    onLaunchVoiceFallback: () -> Unit
) {
    var trackpadMode by remember { mutableStateOf(false) }
    var showShortcutDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Top Utility Row
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            OnPressRemoteButton(icon = Icons.Default.PowerSettingsNew, containerColor = Color(0xFF991B1B)) {
                viewModel.sendKey(RemoteKey.POWER)
            }
            OnPressRemoteButton(icon = Icons.Default.ArrowBack) { viewModel.sendKey(RemoteKey.BACK) }
            OnPressRemoteButton(icon = Icons.Default.Home) { viewModel.sendKey(RemoteKey.HOME) }
            OnPressRemoteButton(icon = Icons.Default.Menu) { viewModel.sendKey(RemoteKey.MENU) }
            FilterChip(
                selected = trackpadMode,
                onClick = { trackpadMode = !trackpadMode },
                label = { Text(if (trackpadMode) "Trackpad" else "D-Pad") }
            )
        }

        // D-Pad OR Gesture Trackpad
        if (!trackpadMode) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF141B26)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OnPressRemoteButton(icon = Icons.Default.ArrowUpward, repeatable = true, modifier = Modifier.size(64.dp, 48.dp)) {
                        viewModel.sendKey(RemoteKey.UP)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        OnPressRemoteButton(icon = Icons.Default.ArrowBack, repeatable = true, modifier = Modifier.size(64.dp, 54.dp)) {
                            viewModel.sendKey(RemoteKey.LEFT)
                        }
                        OnPressRemoteButton(label = "OK", containerColor = Color(0xFF0284C7), modifier = Modifier.size(72.dp, 64.dp)) {
                            viewModel.sendKey(RemoteKey.OK)
                        }
                        OnPressRemoteButton(icon = Icons.Default.ArrowForward, repeatable = true, modifier = Modifier.size(64.dp, 54.dp)) {
                            viewModel.sendKey(RemoteKey.RIGHT)
                        }
                    }
                    OnPressRemoteButton(icon = Icons.Default.ArrowDownward, repeatable = true, modifier = Modifier.size(64.dp, 48.dp)) {
                        viewModel.sendKey(RemoteKey.DOWN)
                    }
                }
            }
        } else {
            GestureTrackpadBox(
                sensitivity = state.trackpadSensitivity,
                onSensitivityChange = viewModel::setTrackpadSensitivity,
                onSwipeStep = { key -> viewModel.sendKey(key) },
                onPointerMove = { dx, dy -> viewModel.sendPointer(dx, dy, PointerAction.MOVE) },
                onSingleTap = { viewModel.sendKey(RemoteKey.OK) },
                onTwoFingerTap = { viewModel.sendKey(RemoteKey.BACK) },
                supportsNativePointer = state.connectedTv?.platform in setOf(TvPlatform.WEBOS, TvPlatform.ANDROID_TV, TvPlatform.GOOGLE_TV)
            )
        }

        // Volume & Transport Row
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            OnPressRemoteButton(icon = Icons.Default.VolumeDown, repeatable = true) { viewModel.sendKey(RemoteKey.VOL_DOWN) }
            OnPressRemoteButton(icon = Icons.Default.VolumeOff) { viewModel.sendKey(RemoteKey.MUTE) }
            OnPressRemoteButton(icon = Icons.Default.VolumeUp, repeatable = true) { viewModel.sendKey(RemoteKey.VOL_UP) }
            OnPressRemoteButton(icon = Icons.Default.FastRewind) { viewModel.sendKey(RemoteKey.REWIND) }
            OnPressRemoteButton(icon = Icons.Default.PlayArrow, containerColor = Color(0xFF0369A1)) { viewModel.sendKey(RemoteKey.PLAY_PAUSE) }
            OnPressRemoteButton(icon = Icons.Default.FastForward) { viewModel.sendKey(RemoteKey.FAST_FORWARD) }
        }

        // Voice-to-TV & Keyboard Bridge
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF141B26))) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Voice & Keyboard Bridge", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Live Type", fontSize = 12.sp)
                        Spacer(Modifier.width(6.dp))
                        Switch(checked = state.liveTypeEnabled, onCheckedChange = viewModel::setLiveTypeEnabled)
                    }
                }

                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    VoiceTargetMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.voiceMode == mode,
                            onClick = { viewModel.setVoiceMode(mode) },
                            label = {
                                Text(
                                    when (mode) {
                                        VoiceTargetMode.ACTIVE_APP -> "Active App"
                                        VoiceTargetMode.SMARTTUBE_DIRECT -> "SmartTube Direct"
                                        VoiceTargetMode.PLATFORM_VOICE -> "Alexa/Google/Siri"
                                    },
                                    fontSize = 11.sp
                                )
                            }
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = state.textDraft,
                        onValueChange = viewModel::onTextDraftChanged,
                        placeholder = { Text("Type or speak to TV...") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { viewModel.startVoiceRecognition(onLaunchVoiceFallback) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isListeningVoice) Color(0xFFDC2626) else Color(0xFF0284C7)
                        )
                    ) {
                        Icon(Icons.Default.Mic, contentDescription = "Voice")
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { viewModel.sendTextAction(TextInputMode.TYPE_ONLY) }, modifier = Modifier.weight(1f)) {
                        Text("Type Only", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { viewModel.sendTextAction(TextInputMode.ENTER_SUBMIT) }, modifier = Modifier.weight(1f)) {
                        Text("Enter", fontSize = 12.sp)
                    }
                    Button(onClick = { viewModel.sendTextAction(TextInputMode.APP_DIRECT_SEARCH) }, modifier = Modifier.weight(1.2f)) {
                        Icon(Icons.Default.Search, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("App Search", fontSize = 12.sp)
                    }
                }
            }
        }

        // Editable App Shortcuts Grid
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF141B26))) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("App Shortcuts", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    TextButton(onClick = { showShortcutDialog = true }) { Text("+ Add") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.shortcuts.forEach { shortcut ->
                        AssistChip(
                            onClick = { viewModel.launchApp(shortcut) },
                            label = { Text(shortcut.label) }
                        )
                    }
                }
            }
        }
    }

    if (showShortcutDialog) {
        AddShortcutDialog(
            onAdd = { viewModel.addOrUpdateShortcut(it); showShortcutDialog = false },
            onDismiss = { showShortcutDialog = false }
        )
    }
}

@Composable
private fun GestureTrackpadBox(
    sensitivity: Float,
    onSensitivityChange: (Float) -> Unit,
    onSwipeStep: (RemoteKey) -> Unit,
    onPointerMove: (Float, Float) -> Unit,
    onSingleTap: () -> Unit,
    onTwoFingerTap: () -> Unit,
    supportsNativePointer: Boolean
) {
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF141B26))) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF0F172A))
                    .border(1.dp, Color(0xFF334155), RoundedCornerShape(16.dp))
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
                                    if (accumX > threshold) { onSwipeStep(RemoteKey.RIGHT); accumX = 0f }
                                    if (accumX < -threshold) { onSwipeStep(RemoteKey.LEFT); accumX = 0f }
                                    if (accumY > threshold) { onSwipeStep(RemoteKey.DOWN); accumY = 0f }
                                    if (accumY < -threshold) { onSwipeStep(RemoteKey.UP); accumY = 0f }
                                }
                            }
                            if (!moved) {
                                if (maxPointers >= 2) onTwoFingerTap() else onSingleTap()
                            }
                        }
                    }
            ) {
                Text(
                    text = "Swipe: Navigate / Pointer\n1-Finger Tap: Select   •   2-Finger Tap: Back",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Sensitivity ${"%.1f".format(sensitivity)}x", fontSize = 12.sp)
                Spacer(Modifier.width(8.dp))
                Slider(value = sensitivity, onValueChange = onSensitivityChange, valueRange = 0.5f..3.0f, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun CanvasAndLaserScreen(state: PhoneUiState, viewModel: RemoteViewModel) {
    val ctx = LocalContext.current
    val swatches = listOf("#38BDF8", "#F43F5E", "#22C55E", "#FACC15", "#FFFFFF")

    Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                swatches.forEach { hex ->
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color(android.graphics.Color.parseColor(hex)))
                            .border(
                                width = if (state.brushColorHex == hex && !state.isEraser) 3.dp else 1.dp,
                                color = Color.White,
                                shape = CircleShape
                            )
                            .clickable { viewModel.setBrushColor(hex) }
                    )
                }
            }
            FilterChip(selected = state.laserEnabled, onClick = { viewModel.toggleLaser(!state.laserEnabled) }, label = { Text("Laser") })
        }

        // 16:9 Normalized [0f..1f] Interactive Canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF090D16))
                .border(1.dp, Color(0xFF334155), RoundedCornerShape(14.dp))
                .pointerInput(state.laserEnabled) {
                    detectDragGestures(
                        onDragStart = { pos ->
                            viewModel.onCanvasDown((pos.x / size.width).coerceIn(0f, 1f), (pos.y / size.height).coerceIn(0f, 1f))
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            viewModel.onCanvasMove((change.position.x / size.width).coerceIn(0f, 1f), (change.position.y / size.height).coerceIn(0f, 1f))
                        },
                        onDragEnd = { viewModel.onCanvasUp() },
                        onDragCancel = { viewModel.onCanvasUp() }
                    )
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                for (stroke in state.receiverState.strokes) {
                    if (stroke.points.isEmpty()) continue
                    val path = Path().apply {
                        val first = stroke.points.first()
                        moveTo(first.x * size.width, first.y * size.height)
                        stroke.points.drop(1).forEach { pt -> lineTo(pt.x * size.width, pt.y * size.height) }
                    }
                    val color = if (stroke.isEraser) Color(0xFF090D16) else Color(android.graphics.Color.parseColor(stroke.colorHex))
                    drawPath(
                        path = path,
                        color = color,
                        style = Stroke(width = stroke.widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }
                if (state.receiverState.laser.visible) {
                    val lx = state.receiverState.laser.x * size.width
                    val ly = state.receiverState.laser.y * size.height
                    drawCircle(Color(0x55FF2D55), radius = 26f, center = Offset(lx, ly))
                    drawCircle(Color(0xFFFF2D55), radius = 10f, center = Offset(lx, ly))
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Brush ${state.brushWidthPx.toInt()}px", fontSize = 12.sp)
            Slider(value = state.brushWidthPx, onValueChange = viewModel::setBrushWidth, valueRange = 4f..32f, modifier = Modifier.weight(1f))
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = viewModel::toggleEraser, modifier = Modifier.weight(1f)) {
                Text(if (state.isEraser) "Pen" else "Eraser")
            }
            OutlinedButton(onClick = viewModel::canvasUndo, modifier = Modifier.weight(1f)) { Text("Undo") }
            OutlinedButton(onClick = viewModel::canvasClear, modifier = Modifier.weight(1f)) { Text("Clear") }
            OutlinedButton(onClick = viewModel::closeTvOverlay, modifier = Modifier.weight(1f)) { Text("Close TV") }
        }

        // Copyable HTML5 Browser Fallback URL
        val fallbackUrl = viewModel.html5FallbackUrl()
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF141B26)),
            modifier = Modifier.fillMaxWidth().clickable {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("CYTV Canvas URL", fallbackUrl))
            }
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                Text("HTML5 Browser Fallback (tap to copy):", fontSize = 11.sp, color = Color(0xFF94A3B8))
                Text(fallbackUrl, fontSize = 13.sp, color = Color(0xFF38BDF8), fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun MediaDropScreen(state: PhoneUiState, viewModel: RemoteViewModel) {
    val ctx = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.enqueuePickedUris(uris)
    }
    val screenCaptureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        viewModel.onScreenCaptureResult(res.resultCode, res.data)
    }
    val audioPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) viewModel.setMirrorAudioEnabled(false)
        val mgr = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        screenCaptureLauncher.launch(mgr.createScreenCaptureIntent())
    }
    val isMirroring = state.mirrorStatus.isMirroring

    Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Screen Mirroring / Live Screen Cast Card
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (isMirroring) Color(0xFF172554) else Color(0xFF141B26)
            )
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isMirroring) "Screen Mirroring Active" else "Screen Mirror / Cast",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        Text(
                            text = if (isMirroring) {
                                val audTag = if (state.mirrorStatus.audioActive) "Audio ON" else "Video only"
                                "Live ${state.mirrorStatus.width}x${state.mirrorStatus.height} • $audTag • ${state.mirrorStatus.framesSent} frames"
                            } else {
                                "Mirror phone screen + audio over hotspot/LAN to TV"
                            },
                            fontSize = 11.sp,
                            color = if (isMirroring) Color(0xFF34D399) else Color(0xFF94A3B8)
                        )
                    }
                    Button(
                        onClick = {
                            if (isMirroring) {
                                viewModel.stopScreenMirror()
                            } else if (state.mirrorAudioEnabled &&
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                                ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
                            ) {
                                audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                val mgr = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                screenCaptureLauncher.launch(mgr.createScreenCaptureIntent())
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isMirroring) Color(0xFFDC2626) else Color(0xFF0284C7)
                        )
                    ) {
                        Icon(
                            imageVector = if (isMirroring) Icons.Default.StopScreenShare else Icons.Default.ScreenShare,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (isMirroring) "Stop" else "Mirror Screen", fontSize = 12.sp)
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = state.mirrorAudioEnabled,
                        onClick = { viewModel.setMirrorAudioEnabled(!state.mirrorAudioEnabled) },
                        enabled = !isMirroring,
                        label = { Text(if (state.mirrorAudioEnabled) "Audio: ON" else "Audio: OFF", fontSize = 11.sp) }
                    )
                    MirrorPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = state.mirrorPreset == preset,
                            onClick = { viewModel.setMirrorPreset(preset) },
                            enabled = !isMirroring,
                            label = { Text(preset.label, fontSize = 11.sp) }
                        )
                    }
                }

                val mirrorUrl = viewModel.mirrorBrowserUrl()
                Text(
                    text = "TV Browser URL (tap to copy): $mirrorUrl",
                    fontSize = 11.sp,
                    color = Color(0xFF38BDF8),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("CYTV Mirror URL", mirrorUrl))
                    }
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { picker.launch(arrayOf("video/*", "audio/*", "image/*")) },
                modifier = Modifier.weight(1f)
            ) {
                Text("Pick Media (Ordered)")
            }
            OutlinedButton(onClick = viewModel::castCurrentQueue) {
                Text("Cast Queue")
            }
        }

        // Playback + Transform Controls
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF141B26))) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    IconButton(onClick = { viewModel.sendMediaControl(MediaControlAction.PREV) }) { Icon(Icons.Default.SkipPrevious, "Prev") }
                    IconButton(onClick = { viewModel.sendMediaControl(MediaControlAction.SEEK_BACK) }) { Icon(Icons.Default.FastRewind, "Back") }
                    IconButton(onClick = { viewModel.sendMediaControl(MediaControlAction.PLAY_PAUSE) }) { Icon(Icons.Default.PlayArrow, "Play/Pause") }
                    IconButton(onClick = { viewModel.sendMediaControl(MediaControlAction.SEEK_FORWARD) }) { Icon(Icons.Default.FastForward, "Fwd") }
                    IconButton(onClick = { viewModel.sendMediaControl(MediaControlAction.NEXT) }) { Icon(Icons.Default.SkipNext, "Next") }
                    IconButton(onClick = viewModel::rotateCw) { Icon(Icons.Default.RotateRight, "Rotate 90°") }
                }
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AspectMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.receiverState.transform.aspectMode == mode,
                            onClick = { viewModel.setTransform(state.receiverState.transform.rotationDegrees, mode) },
                            label = { Text(mode.name.removePrefix("RATIO_").replace('_', ':'), fontSize = 11.sp) }
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Rotation: ${state.receiverState.transform.rotationDegrees}°", fontSize = 12.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Loop Queue", fontSize = 12.sp)
                        Spacer(Modifier.width(6.dp))
                        Switch(checked = state.receiverState.loopQueue, onCheckedChange = { viewModel.toggleLoopQueue() })
                    }
                }
            }
        }

        // Ordered Queue List
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(state.receiverState.queue) { index, item ->
                val isCurrent = index == state.receiverState.currentIndex
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (isCurrent) Color(0xFF1E3A5F) else Color(0xFF141B26)
                    ),
                    modifier = Modifier.fillMaxWidth().clickable { viewModel.jumpToQueueIndex(index) }
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${index + 1}.", fontWeight = FontWeight.Bold, modifier = Modifier.width(24.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                            Text("${item.kind.name} • ${item.mimeType}", fontSize = 11.sp, color = Color(0xFF94A3B8))
                        }
                        IconButton(onClick = { viewModel.moveQueueItem(index, -1) }) { Icon(Icons.Default.ArrowUpward, "Move Up") }
                        IconButton(onClick = { viewModel.moveQueueItem(index, 1) }) { Icon(Icons.Default.ArrowDownward, "Move Down") }
                        IconButton(onClick = { viewModel.removeQueueItem(index) }) { Icon(Icons.Default.Delete, "Remove") }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvDiscoveryAndPinDialog(
    state: PhoneUiState,
    onScan: () -> Unit,
    onSelectTv: (com.cytv.remote.shared.driver.DiscoveredTv, String?) -> Unit,
    onManualPin: (String, TvPlatform, String?) -> Unit,
    onDismiss: () -> Unit
) {
    var manualIp by remember { mutableStateOf(state.connectedTv?.ip ?: "192.168.43.") }
    var manualPlatform by remember { mutableStateOf(state.connectedTv?.platform ?: TvPlatform.ANDROID_TV) }
    var pairingPin by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connect Smart TV") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                Button(onClick = onScan, modifier = Modifier.fillMaxWidth()) {
                    Text(if (state.isScanning) "Scanning Hotspot..." else "Scan Hotspot & LAN")
                }
                state.discoveredTvs.forEach { tv ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onSelectTv(tv, pairingPin.ifBlank { null }) },
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E2736))
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(tv.name, fontWeight = FontWeight.Bold)
                            Text("${tv.ip} • ${tv.platform.name} • :${tv.controlPort}", fontSize = 11.sp, color = Color(0xFF94A3B8))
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
private fun AddShortcutDialog(onAdd: (AppShortcut) -> Unit, onDismiss: () -> Unit) {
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
