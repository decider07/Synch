package com.synch.remote.ui.screens

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.synch.remote.ui.PhoneUiState
import com.synch.remote.ui.RemoteViewModel
import com.synch.remote.ui.theme.LocalSynchAccents
import com.synch.remote.ui.theme.MonolithMonoStyle
import java.util.Locale
import kotlin.math.roundToInt

private data class LocalStroke(
    val color: Color,
    val widthPx: Float,
    val isEraser: Boolean,
    val points: MutableList<Offset>
)

private fun parseHexColor(hex: String, fallback: Color = Color(0xFF38BDF8)): Color {
    return runCatching { Color(AndroidColor.parseColor(hex)) }.getOrDefault(fallback)
}

@Composable
fun CanvasAndLaserScreen(state: PhoneUiState, viewModel: RemoteViewModel) {
    val accents = LocalSynchAccents.current
    val palette = remember {
        listOf(
            "#38BDF8" to Color(0xFF38BDF8),
            "#F43F5E" to Color(0xFFF43F5E),
            "#22C55E" to Color(0xFF22C55E),
            "#FACC15" to Color(0xFFFACC15),
            "#F8FAFC" to Color(0xFFF8FAFC)
        )
    }

    val strokes = remember { mutableStateListOf<LocalStroke>() }
    var activeStroke by remember { mutableStateOf<LocalStroke?>(null) }
    var laserPos by remember { mutableStateOf<Offset?>(null) }
    var drawTick by remember { mutableIntStateOf(0) }
    var showRgbPicker by remember { mutableStateOf(false) }

    val latestState by rememberUpdatedState(state)
    val isPresetSelected = palette.any { it.first.equals(state.brushColorHex, ignoreCase = true) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Ink Color, RGB Palette & Laser Pill
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    palette.forEach { (hex, color) ->
                        val selected = state.brushColorHex.equals(hex, ignoreCase = true) &&
                            !state.isEraser && !state.laserEnabled
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .then(
                                    if (selected) {
                                        Modifier.border(
                                            2.dp,
                                            MaterialTheme.colorScheme.primary,
                                            CircleShape
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                                .padding(3.dp)
                                .clip(CircleShape)
                                .background(color)
                                .clickable { viewModel.setBrushColor(hex) }
                        )
                    }

                    // Custom RGB Color Palette Picker Button
                    val customSelected = !isPresetSelected && !state.isEraser && !state.laserEnabled
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(28.dp)
                            .then(
                                if (customSelected) {
                                    Modifier.border(
                                        2.dp,
                                        MaterialTheme.colorScheme.primary,
                                        CircleShape
                                    )
                                } else {
                                    Modifier
                                }
                            )
                            .padding(3.dp)
                            .clip(CircleShape)
                            .background(
                                if (customSelected) {
                                    Brush.linearGradient(
                                        listOf(
                                            parseHexColor(state.brushColorHex),
                                            parseHexColor(state.brushColorHex)
                                        )
                                    )
                                } else {
                                    Brush.sweepGradient(
                                        listOf(
                                            Color(0xFFFF3B30),
                                            Color(0xFFFFCC00),
                                            Color(0xFF34C759),
                                            Color(0xFF38BDF8),
                                            Color(0xFFAF52DE),
                                            Color(0xFFFF3B30)
                                        )
                                    )
                                }
                            )
                            .clickable { showRgbPicker = true }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Palette,
                            contentDescription = "Custom RGB color",
                            tint = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }

                Surface(
                    onClick = { viewModel.toggleLaser(!state.laserEnabled) },
                    shape = CircleShape,
                    color = if (state.laserEnabled) {
                        accents.laser
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    contentColor = if (state.laserEnabled) {
                        Color.White
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    border = if (state.laserEnabled) {
                        null
                    } else {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    }
                ) {
                    Text(
                        text = if (state.laserEnabled) "Laser ON" else "Laser",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
            }
        }

        // Drawing Canvas (zero-slop immediate pointer tracking)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val cur = latestState

                        val startOffset = down.position
                        var lastOffset = startOffset
                        val nx0 = (startOffset.x / w).coerceIn(0f, 1f)
                        val ny0 = (startOffset.y / h).coerceIn(0f, 1f)

                        if (cur.laserEnabled) {
                            laserPos = startOffset
                        } else {
                            val parsedColor = parseHexColor(cur.brushColorHex)
                            activeStroke = LocalStroke(
                                color = if (cur.isEraser) Color(0xFF000000) else parsedColor,
                                widthPx = cur.brushWidthPx,
                                isEraser = cur.isEraser,
                                points = mutableListOf(startOffset)
                            )
                        }
                        drawTick++
                        viewModel.onCanvasDown(nx0, ny0)

                        while (true) {
                            val event = awaitPointerEvent()
                            val pointer = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                            if (pointer == null || !pointer.pressed) {
                                pointer?.consume()
                                break
                            }
                            val pos = pointer.position
                            pointer.consume()
                            if ((pos - lastOffset).getDistanceSquared() >= 1.5f) {
                                lastOffset = pos
                                val nx = (pos.x / w).coerceIn(0f, 1f)
                                val ny = (pos.y / h).coerceIn(0f, 1f)
                                if (latestState.laserEnabled) {
                                    laserPos = pos
                                } else {
                                    activeStroke?.points?.add(pos)
                                }
                                drawTick++
                                viewModel.onCanvasMove(nx, ny)
                            }
                        }

                        if (latestState.laserEnabled) {
                            laserPos = null
                        } else {
                            activeStroke?.let { strokes.add(it) }
                            activeStroke = null
                        }
                        drawTick++
                        viewModel.onCanvasUp()
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                @Suppress("UNUSED_VARIABLE")
                val tick = drawTick
                val allStrokes = strokes + listOfNotNull(activeStroke)
                allStrokes.forEach { stroke ->
                    if (stroke.points.size == 1) {
                        drawCircle(
                            color = stroke.color,
                            radius = stroke.widthPx / 2f,
                            center = stroke.points.first()
                        )
                    } else if (stroke.points.size > 1) {
                        val path = Path().apply {
                            moveTo(stroke.points.first().x, stroke.points.first().y)
                            stroke.points.drop(1).forEach { lineTo(it.x, it.y) }
                        }
                        drawPath(
                            path = path,
                            color = stroke.color,
                            style = Stroke(
                                width = stroke.widthPx,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        )
                    }
                }
                laserPos?.let { pos ->
                    drawCircle(
                        color = accents.laser.copy(alpha = 0.25f),
                        radius = 22f,
                        center = pos
                    )
                    drawCircle(
                        color = accents.laser,
                        radius = 9f,
                        center = pos
                    )
                }
            }

            if (strokes.isEmpty() && activeStroke == null) {
                Text(
                    text = if (state.laserEnabled) {
                        "Drag to aim red laser on TV"
                    } else {
                        "Draw or point to cast onto TV"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }

        // Brush Controls Card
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Brush ${state.brushWidthPx.roundToInt()}px",
                        style = MonolithMonoStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = state.brushWidthPx,
                        onValueChange = { viewModel.setBrushWidth(it) },
                        valueRange = 4f..32f,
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CanvasActionPill(
                        label = "Eraser",
                        selected = state.isEraser,
                        onClick = { viewModel.toggleEraser() },
                        modifier = Modifier.weight(1f)
                    )
                    CanvasActionPill(
                        label = "Undo",
                        selected = false,
                        onClick = {
                            if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex)
                            drawTick++
                            viewModel.canvasUndo()
                        },
                        modifier = Modifier.weight(1f)
                    )
                    CanvasActionPill(
                        label = "Clear",
                        selected = false,
                        onClick = {
                            strokes.clear()
                            drawTick++
                            viewModel.canvasClear()
                        },
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        onClick = { viewModel.closeTvOverlay() },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "Close",
                                style = MaterialTheme.typography.labelMedium
                            )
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

    if (showRgbPicker) {
        HsvColorPickerDialog(
            initialHex = state.brushColorHex,
            onDismiss = { showRgbPicker = false },
            onApply = { hex ->
                viewModel.setBrushColor(hex)
                showRgbPicker = false
            }
        )
    }
}

@Composable
private fun HsvColorPickerDialog(
    initialHex: String,
    onDismiss: () -> Unit,
    onApply: (String) -> Unit
) {
    val initialHsv = remember(initialHex) {
        val colorInt = runCatching { AndroidColor.parseColor(initialHex) }
            .getOrDefault(0xFF38BDF8.toInt())
        FloatArray(3).also { AndroidColor.colorToHSV(colorInt, it) }
    }
    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember { mutableFloatStateOf(initialHsv[1]) }
    var value by remember { mutableFloatStateOf(initialHsv[2]) }

    val selectedInt = AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))
    val previewColor = Color(selectedInt)
    val hexString = String.format(
        Locale.US,
        "#%02X%02X%02X",
        AndroidColor.red(selectedInt),
        AndroidColor.green(selectedInt),
        AndroidColor.blue(selectedInt)
    )
    val pureHueColor = Color(AndroidColor.HSVToColor(floatArrayOf(hue, 1f, 1f)))
    val colors = MaterialTheme.colorScheme

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceContainer,
        titleContentColor = colors.onSurface,
        textContentColor = colors.onSurface,
        shape = MaterialTheme.shapes.large,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Color Palette",
                    style = MaterialTheme.typography.titleMedium
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = hexString,
                        style = MonolithMonoStyle,
                        color = colors.onSurfaceVariant
                    )
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(previewColor)
                            .border(1.dp, colors.outlineVariant, CircleShape)
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                // 2D Saturation / Value Plane
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, colors.outlineVariant, RoundedCornerShape(14.dp))
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                down.consume()
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                saturation = (down.position.x / w).coerceIn(0f, 1f)
                                value = 1f - (down.position.y / h).coerceIn(0f, 1f)

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val ptr = event.changes.firstOrNull { it.id == down.id }
                                        ?: event.changes.firstOrNull()
                                    if (ptr == null || !ptr.pressed) {
                                        ptr?.consume()
                                        break
                                    }
                                    ptr.consume()
                                    saturation = (ptr.position.x / w).coerceIn(0f, 1f)
                                    value = 1f - (ptr.position.y / h).coerceIn(0f, 1f)
                                }
                            }
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(Color.White, pureHueColor)
                            )
                        )
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black)
                            )
                        )
                        val cx = saturation * size.width
                        val cy = (1f - value) * size.height
                        drawCircle(
                            color = Color.Black.copy(alpha = 0.35f),
                            radius = 12.dp.toPx(),
                            center = Offset(cx, cy)
                        )
                        drawCircle(
                            color = previewColor,
                            radius = 9.dp.toPx(),
                            center = Offset(cx, cy)
                        )
                        drawCircle(
                            color = Color.White,
                            radius = 9.dp.toPx(),
                            center = Offset(cx, cy),
                            style = Stroke(width = 2.5.dp.toPx())
                        )
                    }
                }

                // Hue Slider
                GradientBarSlider(
                    fraction = (hue / 360f).coerceIn(0f, 1f),
                    gradientColors = listOf(
                        Color(0xFFFF0000),
                        Color(0xFFFFFF00),
                        Color(0xFF00FF00),
                        Color(0xFF00FFFF),
                        Color(0xFF0000FF),
                        Color(0xFFFF00FF),
                        Color(0xFFFF0000)
                    ),
                    thumbColor = pureHueColor,
                    onFractionChange = { hue = (it * 360f).coerceIn(0f, 360f) }
                )

                // Saturation Slider
                GradientBarSlider(
                    fraction = saturation,
                    gradientColors = listOf(
                        Color(AndroidColor.HSVToColor(floatArrayOf(hue, 0f, value))),
                        Color(AndroidColor.HSVToColor(floatArrayOf(hue, 1f, value)))
                    ),
                    thumbColor = previewColor,
                    onFractionChange = { saturation = it }
                )

                // Value / Brightness Slider
                GradientBarSlider(
                    fraction = value,
                    gradientColors = listOf(
                        Color.Black,
                        Color(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, 1f)))
                    ),
                    thumbColor = Color(
                        AndroidColor.HSVToColor(floatArrayOf(0f, 0f, value))
                    ),
                    onFractionChange = { value = it }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onApply(hexString) },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primary,
                    contentColor = colors.onPrimary
                )
            ) {
                Text("Use Color", style = MaterialTheme.typography.labelMedium)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.onSurfaceVariant)
            }
        }
    )
}

@Composable
private fun GradientBarSlider(
    fraction: Float,
    gradientColors: List<Color>,
    thumbColor: Color,
    onFractionChange: (Float) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(26.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    onFractionChange((down.position.x / w).coerceIn(0f, 1f))
                    while (true) {
                        val event = awaitPointerEvent()
                        val ptr = event.changes.firstOrNull { it.id == down.id }
                            ?: event.changes.firstOrNull()
                        if (ptr == null || !ptr.pressed) {
                            ptr?.consume()
                            break
                        }
                        ptr.consume()
                        onFractionChange((ptr.position.x / w).coerceIn(0f, 1f))
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val trackH = 6.dp.toPx()
            val top = (size.height - trackH) / 2f
            val corner = androidx.compose.ui.geometry.CornerRadius(trackH / 2f, trackH / 2f)
            drawRoundRect(
                brush = Brush.horizontalGradient(colors = gradientColors),
                topLeft = Offset(0f, top),
                size = androidx.compose.ui.geometry.Size(size.width, trackH),
                cornerRadius = corner
            )
            val thumbR = 9.dp.toPx()
            val cx = (fraction * size.width).coerceIn(thumbR, size.width - thumbR)
            val cy = size.height / 2f
            drawCircle(
                color = Color.Black.copy(alpha = 0.35f),
                radius = thumbR + 1.5.dp.toPx(),
                center = Offset(cx, cy)
            )
            drawCircle(
                color = thumbColor,
                radius = thumbR,
                center = Offset(cx, cy)
            )
        }
    }
}

@Composable
private fun CanvasActionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        border = if (selected) {
            null
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        modifier = modifier.height(40.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1
            )
        }
    }
}
