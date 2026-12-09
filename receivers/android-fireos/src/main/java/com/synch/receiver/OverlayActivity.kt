package com.synch.receiver

import android.content.Intent
import android.graphics.BitmapFactory
import android.media.AudioAttributes as AndroidAudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.synch.remote.shared.protocol.AspectMode
import com.synch.remote.shared.protocol.MediaControlAction
import com.synch.remote.shared.protocol.MediaKind
import com.synch.remote.shared.protocol.OverlayMode
import com.synch.remote.shared.protocol.WsMessage
import com.synch.remote.shared.state.ReceiverUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.HttpURLConnection
import java.net.URL

class OverlayActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val svcIntent = Intent(this, ReceiverService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svcIntent) else startService(svcIntent)

        setContent {
            val state by ReceiverStateBus.state.collectAsState()
            var sawActiveOverlay by remember { mutableStateOf(state.overlayMode != OverlayMode.NONE) }

            BackHandler {
                ReceiverStateBus.applyMessage(WsMessage.CloseOverlay)
                finish()
            }

            LaunchedEffect(state.overlayMode) {
                if (state.overlayMode != OverlayMode.NONE) {
                    sawActiveOverlay = true
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    if (sawActiveOverlay) finish()
                }
            }

            Box(modifier = Modifier.fillMaxSize()) {
                when (state.overlayMode) {
                    OverlayMode.CANVAS, OverlayMode.LASER -> ReceiverCanvasOverlay(state)
                    OverlayMode.MEDIA -> ReceiverMediaPlayerOverlay(state)
                    OverlayMode.MIRROR -> ReceiverMirrorOverlay(state)
                    OverlayMode.NONE -> IdleStandbyOverlay()
                }
            }
        }
    }
}

@Composable
private fun IdleStandbyOverlay() {
    Box(
        modifier = Modifier.fillMaxSize().background(Color(0xCC090D16)),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("CYTV Receiver Ready", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("Waiting on port 8765 • Press Back to return to TV Home", color = Color(0xFF94A3B8), fontSize = 14.sp)
        }
    }
}

@Composable
private fun ReceiverCanvasOverlay(state: ReceiverUiState) {
    Canvas(modifier = Modifier.fillMaxSize().background(Color.Transparent)) {
        for (stroke in state.strokes) {
            if (stroke.points.isEmpty()) continue
            val path = Path().apply {
                val p0 = stroke.points.first()
                moveTo(p0.x * size.width, p0.y * size.height)
                stroke.points.drop(1).forEach { lineTo(it.x * size.width, it.y * size.height) }
            }
            val color = if (stroke.isEraser) Color.Transparent else Color(android.graphics.Color.parseColor(stroke.colorHex))
            drawPath(path, color, style = Stroke(width = stroke.widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        if (state.laser.visible) {
            val c = Offset(state.laser.x * size.width, state.laser.y * size.height)
            drawCircle(Color(0x55FF2D55), radius = 32f, center = c)
            drawCircle(Color(0xFFFF2D55), radius = 12f, center = c)
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun ReceiverMediaPlayerOverlay(state: ReceiverUiState) {
    val ctx = LocalContext.current
    val item = state.currentItem ?: return
    val transform = state.transform.normalized()

    // Slideshow timer for PHOTO items
    LaunchedEffect(item.url, state.slideshowEnabled, state.slideshowIntervalSec, state.queue.size) {
        if (item.kind == MediaKind.PHOTO && state.slideshowEnabled && state.queue.size > 1) {
            delay(state.slideshowIntervalSec * 1000L)
            ReceiverStateBus.applyMessage(WsMessage.MediaControl(MediaControlAction.NEXT))
        }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()
        val rotatedQuarterTurn = transform.rotationDegrees == 90 || transform.rotationDegrees == 270
        val (targetW, targetH) = computeAspectBox(
            parentW = if (rotatedQuarterTurn) boxH else boxW,
            parentH = if (rotatedQuarterTurn) boxW else boxH,
            mode = transform.aspectMode
        )

        when (item.kind) {
            MediaKind.PHOTO -> {
                val kenBurns = rememberInfiniteTransition(label = "kb")
                val scale by kenBurns.animateFloat(
                    initialValue = 1.0f,
                    targetValue = if (state.kenBurnsEnabled) 1.08f else 1.0f,
                    animationSpec = infiniteRepeatable(tween(6000, easing = LinearEasing), RepeatMode.Reverse),
                    label = "kbScale"
                )
                Crossfade(targetState = item.url, label = "photo") { url ->
                    AsyncImage(
                        model = url,
                        contentDescription = item.title,
                        contentScale = if (transform.aspectMode == AspectMode.FILL) ContentScale.Crop else ContentScale.Fit,
                        modifier = Modifier
                            .size((targetW / ctx.resources.displayMetrics.density).dp, (targetH / ctx.resources.displayMetrics.density).dp)
                            .graphicsLayer {
                                rotationZ = transform.rotationDegrees.toFloat()
                                scaleX = scale
                                scaleY = scale
                            }
                    )
                }
            }

            MediaKind.AUDIO -> {
                AudioNowPlayingView(
                    title = item.title,
                    index = state.currentIndex,
                    total = state.queue.size,
                    isPlaying = state.isPlaying,
                    url = item.url
                )
            }

            MediaKind.VIDEO -> {
                val player = remember {
                    ExoPlayer.Builder(ctx).build().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(C.USAGE_MEDIA)
                                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                                .build(),
                            true
                        )
                        addListener(object : Player.Listener {
                            override fun onPlaybackStateChanged(playbackState: Int) {
                                if (playbackState == Player.STATE_ENDED) {
                                    ReceiverStateBus.applyMessage(WsMessage.MediaControl(MediaControlAction.NEXT))
                                }
                            }
                        })
                    }
                }
                DisposableEffect(Unit) { onDispose { player.release() } }

                LaunchedEffect(item.url) {
                    player.setMediaItem(MediaItem.fromUri(item.url))
                    player.prepare()
                    player.playWhenReady = true
                }
                LaunchedEffect(state.isPlaying) {
                    player.playWhenReady = state.isPlaying
                }

                // TextureView with layout-swap sizing avoids SurfaceView clipping at 90/270 deg
                AndroidView(
                    factory = { context ->
                        PlayerView(context).apply {
                            useController = false
                            // TextureView supports arbitrary View.setRotation without SurfaceView clipping
                            val textureView = android.view.TextureView(context)
                            layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            this.player = player
                            resizeMode = when (transform.aspectMode) {
                                AspectMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                AspectMode.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                            }
                            textureView.keepScreenOn = true
                        }
                    },
                    update = { pv ->
                        pv.layoutParams = FrameLayout.LayoutParams(targetW.toInt(), targetH.toInt())
                        pv.rotation = transform.rotationDegrees.toFloat()
                        pv.resizeMode = when (transform.aspectMode) {
                            AspectMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            AspectMode.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun AudioNowPlayingView(
    title: String,
    index: Int,
    total: Int,
    isPlaying: Boolean,
    url: String
) {
    val ctx = LocalContext.current
    val player = remember {
        ExoPlayer.Builder(ctx).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) {
                        ReceiverStateBus.applyMessage(WsMessage.MediaControl(MediaControlAction.NEXT))
                    }
                }
            })
        }
    }
    DisposableEffect(Unit) { onDispose { player.release() } }
    LaunchedEffect(url) {
        player.setMediaItem(MediaItem.fromUri(url))
        player.prepare()
        player.playWhenReady = true
    }
    LaunchedEffect(isPlaying) { player.playWhenReady = isPlaying }

    Column(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0A0F1A)).padding(48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("NOW PLAYING • ${index + 1} OF $total", color = Color(0xFF38BDF8), fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))
        Text(title, color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text(if (isPlaying) "Playing" else "Paused", color = Color(0xFF94A3B8), fontSize = 16.sp)
    }
}

@Composable
private fun ReceiverMirrorOverlay(state: ReceiverUiState) {
    val streamUrl = state.mirrorStreamUrl ?: return
    val audioUrl = state.mirrorAudioUrl
    val ctx = LocalContext.current
    val transform = state.transform.normalized()
    var frameBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(audioUrl, state.mirrorAudioSampleRateHz, state.mirrorAudioChannels) {
        if (audioUrl.isNullOrBlank()) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val sampleRate = state.mirrorAudioSampleRateHz.coerceIn(16000, 48000)
            val channelOut = if (state.mirrorAudioChannels <= 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                channelOut,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(32768)

            while (isActive) {
                var conn: HttpURLConnection? = null
                var track: AudioTrack? = null
                try {
                    conn = (URL(audioUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 3000
                        readTimeout = 5000
                        doInput = true
                    }
                    track = AudioTrack.Builder()
                        .setAudioAttributes(
                            AndroidAudioAttributes.Builder()
                                .setUsage(AndroidAudioAttributes.USAGE_MEDIA)
                                .setContentType(AndroidAudioAttributes.CONTENT_TYPE_MOVIE)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sampleRate)
                                .setChannelMask(channelOut)
                                .build()
                        )
                        .setBufferSizeInBytes(minBuf * 2)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build()

                    val input = BufferedInputStream(conn.inputStream, 32 * 1024)
                    val buf = ByteArray(8192)
                    val frameRemainder = ByteArray(4)
                    var remainderLen = 0
                    var bytesReceived = 0L
                    var bytesWritten = 0L
                    var started = false
                    var lastDiagMs = System.currentTimeMillis()
                    while (isActive) {
                        val read = input.read(buf, remainderLen, buf.size - remainderLen)
                        if (read <= 0) break
                        if (remainderLen > 0) {
                            System.arraycopy(frameRemainder, 0, buf, 0, remainderLen)
                        }
                        val total = remainderLen + read
                        val aligned = total - (total % 4)
                        remainderLen = total - aligned
                        if (remainderLen > 0) {
                            System.arraycopy(buf, aligned, frameRemainder, 0, remainderLen)
                        }
                        bytesReceived += read
                        if (aligned == 0) continue

                        var offset = 0
                        while (offset < aligned && isActive) {
                            val written = track.write(buf, offset, aligned - offset, AudioTrack.WRITE_BLOCKING)
                            if (written < 0) {
                                Log.w("SynchMirrorAudio", "TV AudioTrack.write error=$written")
                                break
                            }
                            offset += written
                            bytesWritten += written
                        }
                        if (!started && bytesWritten >= 16384) {
                            track.play()
                            started = true
                            Log.d("SynchMirrorAudio", "TV AudioTrack started: rate=$sampleRate, ch=${state.mirrorAudioChannels}, playState=${track.playState}, url=$audioUrl")
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastDiagMs >= 2000L) {
                            Log.d(
                                "SynchMirrorAudio",
                                "TV playback: playState=${track.playState}, bytesReceived=$bytesReceived, bytesWritten=$bytesWritten"
                            )
                            lastDiagMs = now
                        }
                    }
                } catch (t: Throwable) {
                    Log.w("SynchMirrorAudio", "TV audio stream error: ${t.message}")
                    delay(400)
                } finally {
                    runCatching { track?.stop() }
                    runCatching { track?.release() }
                    runCatching { conn?.disconnect() }
                }
            }
        }
    }

    LaunchedEffect(streamUrl) {
        withContext(Dispatchers.IO) {
            while (isActive) {
                var conn: HttpURLConnection? = null
                try {
                    conn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 3000
                        readTimeout = 5000
                        doInput = true
                    }
                    val input = DataInputStream(BufferedInputStream(conn.inputStream, 64 * 1024))
                    while (isActive) {
                        var contentLength = -1
                        while (true) {
                            val line = readAsciiLine(input) ?: throw java.io.EOFException()
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = line.substringAfter(':').trim().toIntOrNull() ?: -1
                            }
                        }
                        if (contentLength > 0) {
                            val bytes = ByteArray(contentLength)
                            input.readFully(bytes)
                            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            if (bmp != null) {
                                frameBitmap = bmp.asImageBitmap()
                            }
                        }
                    }
                } catch (_: Throwable) {
                    delay(400)
                } finally {
                    runCatching { conn?.disconnect() }
                }
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()
        val quarterTurn = transform.rotationDegrees == 90 || transform.rotationDegrees == 270
        val (targetW, targetH) = computeAspectBox(
            parentW = if (quarterTurn) boxH else boxW,
            parentH = if (quarterTurn) boxW else boxH,
            mode = transform.aspectMode
        )

        val bmp = frameBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = "Live Screen Mirror",
                contentScale = when (transform.aspectMode) {
                    AspectMode.FILL -> ContentScale.Crop
                    AspectMode.STRETCH -> ContentScale.FillBounds
                    else -> ContentScale.Fit
                },
                modifier = Modifier
                    .size(
                        (targetW / ctx.resources.displayMetrics.density).dp,
                        (targetH / ctx.resources.displayMetrics.density).dp
                    )
                    .graphicsLayer { rotationZ = transform.rotationDegrees.toFloat() }
            )
        } else {
            Text("Connecting to phone screen mirror...", color = Color(0xFF94A3B8), fontSize = 18.sp)
        }
    }
}

private fun readAsciiLine(input: DataInputStream): String? {
    val sb = StringBuilder()
    while (true) {
        val b = input.read()
        if (b == -1) return if (sb.isEmpty()) null else sb.toString()
        if (b == '\n'.code) {
            if (sb.isNotEmpty() && sb.last() == '\r') sb.deleteCharAt(sb.length - 1)
            return sb.toString()
        }
        sb.append(b.toChar())
    }
}

private fun computeAspectBox(parentW: Float, parentH: Float, mode: AspectMode): Pair<Float, Float> {
    val ratio = when (mode) {
        AspectMode.FIT, AspectMode.FILL, AspectMode.STRETCH -> return parentW to parentH
        AspectMode.RATIO_16_9 -> 16f / 9f
        AspectMode.RATIO_4_3 -> 4f / 3f
        AspectMode.RATIO_21_9 -> 21f / 9f
        AspectMode.RATIO_1_1 -> 1f
        AspectMode.RATIO_9_16 -> 9f / 16f
    }
    val parentRatio = parentW / parentH.coerceAtLeast(1f)
    return if (parentRatio > ratio) {
        (parentH * ratio) to parentH
    } else {
        parentW to (parentW / ratio)
    }
}
