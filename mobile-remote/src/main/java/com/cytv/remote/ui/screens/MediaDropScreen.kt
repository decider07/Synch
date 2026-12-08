package com.cytv.remote.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.automirrored.filled.ScreenShare
import androidx.compose.material.icons.automirrored.filled.StopScreenShare
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.cytv.remote.media.MirrorPreset
import com.cytv.remote.shared.protocol.AspectMode
import com.cytv.remote.shared.protocol.MediaControlAction
import com.cytv.remote.ui.PhoneUiState
import com.cytv.remote.ui.RemoteViewModel
import com.cytv.remote.ui.theme.LocalCytvAccents

@Composable
fun MediaDropScreen(state: PhoneUiState, viewModel: RemoteViewModel) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val accents = LocalCytvAccents.current
    val haptic = LocalHapticFeedback.current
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Screen Mirroring / Live Screen + Audio Cast Card
        Surface(
            color = if (isMirroring) accents.mirrorLive else colors.surfaceContainerLow,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (isMirroring) "Screen Mirroring Active" else "Screen Mirror / Cast",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            color = colors.onSurface
                        )
                        Text(
                            text = if (isMirroring) {
                                val audTag = if (state.mirrorStatus.audioActive) "Audio ON" else "Video only"
                                "Live ${state.mirrorStatus.width}x${state.mirrorStatus.height} • $audTag • ${state.mirrorStatus.framesSent} frames"
                            } else {
                                "Mirror phone screen + audio over hotspot or LAN"
                            },
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = if (isMirroring) accents.connected else colors.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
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
                            containerColor = if (isMirroring) colors.errorContainer else colors.primaryContainer,
                            contentColor = if (isMirroring) colors.onErrorContainer else colors.onPrimaryContainer
                        ),
                        modifier = Modifier.defaultMinSize(minHeight = 46.dp)
                    ) {
                        Icon(
                            imageVector = if (isMirroring) Icons.AutoMirrored.Filled.StopScreenShare else Icons.AutoMirrored.Filled.ScreenShare,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (isMirroring) "Stop" else "Mirror", fontSize = 13.sp)
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = state.mirrorAudioEnabled,
                        onClick = { viewModel.setMirrorAudioEnabled(!state.mirrorAudioEnabled) },
                        enabled = !isMirroring,
                        border = null,
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = colors.surfaceContainerHigh,
                            selectedContainerColor = colors.primaryContainer,
                            selectedLabelColor = colors.onPrimaryContainer
                        ),
                        label = { Text(if (state.mirrorAudioEnabled) "Audio: ON" else "Audio: OFF", fontSize = 11.sp) }
                    )
                    MirrorPreset.entries.forEach { preset ->
                        val shortLabel = when (preset) {
                            MirrorPreset.FAST_540P -> "540p"
                            MirrorPreset.BALANCED_720P -> "720p"
                            MirrorPreset.CRISP_1080P -> "1080p"
                        }
                        FilterChip(
                            selected = state.mirrorPreset == preset,
                            onClick = { viewModel.setMirrorPreset(preset) },
                            enabled = !isMirroring,
                            border = null,
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = colors.surfaceContainerHigh,
                                selectedContainerColor = colors.primaryContainer,
                                selectedLabelColor = colors.onPrimaryContainer
                            ),
                            label = { Text(shortLabel, fontSize = 11.sp) }
                        )
                    }
                }

                val mirrorUrl = viewModel.mirrorBrowserUrl()
                Text(
                    text = "TV Browser URL (tap to copy): $mirrorUrl",
                    fontSize = 11.sp,
                    color = colors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("CYTV Mirror URL", mirrorUrl))
                    }
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { picker.launch(arrayOf("video/*", "audio/*", "image/*")) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primaryContainer,
                    contentColor = colors.onPrimaryContainer
                ),
                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
            ) {
                Text("Pick Media (Ordered)")
            }
            Button(
                onClick = viewModel::castCurrentQueue,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.surfaceContainerHigh,
                    contentColor = colors.onSurface
                ),
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text("Cast Queue")
            }
        }

        // Playback + Transform Controls
        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    IconButton(onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); viewModel.sendMediaControl(MediaControlAction.PREV) }) { Icon(Icons.Default.SkipPrevious, "Prev") }
                    IconButton(onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); viewModel.sendMediaControl(MediaControlAction.SEEK_BACK) }) { Icon(Icons.Default.FastRewind, "Back") }
                    IconButton(onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); viewModel.sendMediaControl(MediaControlAction.PLAY_PAUSE) }) { Icon(Icons.Default.PlayArrow, "Play/Pause", tint = colors.primary) }
                    IconButton(onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); viewModel.sendMediaControl(MediaControlAction.SEEK_FORWARD) }) { Icon(Icons.Default.FastForward, "Fwd") }
                    IconButton(onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); viewModel.sendMediaControl(MediaControlAction.NEXT) }) { Icon(Icons.Default.SkipNext, "Next") }
                    IconButton(onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); viewModel.rotateCw() }) { Icon(Icons.AutoMirrored.Filled.RotateRight, "Rotate 90°") }
                }
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AspectMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.receiverState.transform.aspectMode == mode,
                            onClick = { viewModel.setTransform(state.receiverState.transform.rotationDegrees, mode) },
                            border = null,
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = colors.surfaceContainerHigh,
                                selectedContainerColor = colors.primaryContainer,
                                selectedLabelColor = colors.onPrimaryContainer
                            ),
                            label = { Text(mode.name.removePrefix("RATIO_").replace('_', ':'), fontSize = 11.sp) }
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Rotation: ${state.receiverState.transform.rotationDegrees}°", fontSize = 12.sp, color = colors.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Loop Queue", fontSize = 12.sp, color = colors.onSurfaceVariant)
                        Spacer(Modifier.width(8.dp))
                        Switch(checked = state.receiverState.loopQueue, onCheckedChange = { viewModel.toggleLoopQueue() })
                    }
                }
            }
        }

        // Ordered Queue List
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(state.receiverState.queue) { index, item ->
                val isCurrent = index == state.receiverState.currentIndex
                Surface(
                    color = if (isCurrent) colors.primaryContainer.copy(alpha = 0.45f) else colors.surfaceContainerLow,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().clickable { viewModel.jumpToQueueIndex(index) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${index + 1}.", fontWeight = FontWeight.Bold, color = colors.primary, modifier = Modifier.width(26.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                            Text("${item.kind.name} • ${item.mimeType}", fontSize = 11.sp, color = colors.onSurfaceVariant)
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
