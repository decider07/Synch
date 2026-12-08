package com.cytv.remote.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cytv.remote.ui.PhoneUiState
import com.cytv.remote.ui.RemoteViewModel
import com.cytv.remote.ui.theme.LocalCytvAccents

@Composable
fun CanvasAndLaserScreen(state: PhoneUiState, viewModel: RemoteViewModel) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val accents = LocalCytvAccents.current
    val haptic = LocalHapticFeedback.current
    val swatches = listOf("#38BDF8", "#F43F5E", "#22C55E", "#FACC15", "#FFFFFF")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    swatches.forEach { hex ->
                        val selected = state.brushColorHex == hex && !state.isEraser
                        Box(
                            modifier = Modifier
                                .size(if (selected) 34.dp else 28.dp)
                                .clip(CircleShape)
                                .background(Color(android.graphics.Color.parseColor(hex)))
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.setBrushColor(hex)
                                }
                        )
                    }
                }
                FilterChip(
                    selected = state.laserEnabled,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        viewModel.toggleLaser(!state.laserEnabled)
                    },
                    border = null,
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = colors.surfaceContainerHigh,
                        selectedContainerColor = colors.errorContainer,
                        selectedLabelColor = colors.onErrorContainer
                    ),
                    label = { Text("Laser", fontSize = 12.sp) }
                )
            }
        }

        // 16:9 Normalized [0f..1f] Interactive Canvas
        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.surfaceContainerLowest)
                    .pointerInput(state.laserEnabled) {
                        detectDragGestures(
                            onDragStart = { pos ->
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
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
                        val color = if (stroke.isEraser) colors.surfaceContainerLowest else Color(android.graphics.Color.parseColor(stroke.colorHex))
                        drawPath(
                            path = path,
                            color = color,
                            style = Stroke(width = stroke.widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }
                    if (state.receiverState.laser.visible) {
                        val lx = state.receiverState.laser.x * size.width
                        val ly = state.receiverState.laser.y * size.height
                        drawCircle(accents.laser.copy(alpha = 0.35f), radius = 28f, center = Offset(lx, ly))
                        drawCircle(accents.laser, radius = 10f, center = Offset(lx, ly))
                    }
                }
            }
        }

        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Brush ${state.brushWidthPx.toInt()}px", fontSize = 12.sp, color = colors.onSurfaceVariant)
                    Spacer(Modifier.width(10.dp))
                    Slider(value = state.brushWidthPx, onValueChange = viewModel::setBrushWidth, valueRange = 4f..32f, modifier = Modifier.weight(1f))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val btnPad = PaddingValues(horizontal = 6.dp, vertical = 10.dp)
                    Button(
                        onClick = viewModel::toggleEraser,
                        contentPadding = btnPad,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isEraser) colors.primaryContainer else colors.surfaceContainerHigh,
                            contentColor = if (state.isEraser) colors.onPrimaryContainer else colors.onSurface
                        ),
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 46.dp)
                    ) { Text(if (state.isEraser) "Pen" else "Eraser", fontSize = 12.sp, maxLines = 1, softWrap = false) }
                    Button(
                        onClick = viewModel::canvasUndo,
                        contentPadding = btnPad,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.surfaceContainerHigh, contentColor = colors.onSurface),
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 46.dp)
                    ) { Text("Undo", fontSize = 12.sp, maxLines = 1, softWrap = false) }
                    Button(
                        onClick = viewModel::canvasClear,
                        contentPadding = btnPad,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.surfaceContainerHigh, contentColor = colors.onSurface),
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 46.dp)
                    ) { Text("Clear", fontSize = 12.sp, maxLines = 1, softWrap = false) }
                    Button(
                        onClick = viewModel::closeTvOverlay,
                        contentPadding = btnPad,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.errorContainer, contentColor = colors.onErrorContainer),
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 46.dp)
                    ) { Text("Close", fontSize = 12.sp, maxLines = 1, softWrap = false) }
                }
            }
        }

        val fallbackUrl = viewModel.html5FallbackUrl()
        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth().clickable {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("CYTV Canvas URL", fallbackUrl))
            }
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("HTML5 Browser Fallback (tap to copy)", fontSize = 11.sp, color = colors.onSurfaceVariant)
                Text(fallbackUrl, fontSize = 13.sp, color = colors.primary, fontWeight = FontWeight.Medium)
            }
        }
    }
}
