package com.synch.receiver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.synch.remote.shared.protocol.CytvConstants
import com.synch.remote.shared.protocol.CytvProtocolCodec
import com.synch.remote.shared.protocol.OverlayMode
import com.synch.remote.shared.protocol.ReceiverStatus
import com.synch.remote.shared.protocol.TvPlatform
import com.synch.remote.shared.protocol.WsMessage
import com.synch.remote.shared.state.LaserState
import com.synch.remote.shared.state.OverlayQueueTransformReducer
import com.synch.remote.shared.state.ReceiverUiState
import io.ktor.http.ContentType
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket

object ReceiverStateBus {
    private val reducer = OverlayQueueTransformReducer()
    private val _state = MutableStateFlow(ReceiverUiState())
    val state: StateFlow<ReceiverUiState> = _state.asStateFlow()

    fun applyMessage(msg: WsMessage): ReceiverUiState {
        val next = reducer.reduce(_state.value, msg)
        _state.value = next
        return next
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val serviceIntent = Intent(context, ReceiverService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(serviceIntent)
        } else {
            context.startService(serviceIntent)
        }
    }
}

/**
 * Non-focusable, non-touchable floating laser dot rendered via SYSTEM_ALERT_WINDOW / TYPE_APPLICATION_OVERLAY
 * so it floats cleanly over YouTube, SmartTube, Netflix, or the TV launcher.
 */
class LaserDotView(context: Context) : View(context) {
    private var laserState = LaserState()
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 255, 45, 85)
        style = Paint.Style.FILL
    }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 45, 85)
        style = Paint.Style.FILL
    }

    fun updateLaser(state: LaserState) {
        laserState = state
        visibility = if (state.visible) VISIBLE else GONE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!laserState.visible) return
        val cx = laserState.x * width
        val cy = laserState.y * height
        canvas.drawCircle(cx, cy, 26f, glowPaint)
        canvas.drawCircle(cx, cy, 10f, corePaint)
    }
}

class ReceiverService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var server: ApplicationEngine? = null
    private var udpSocket: DatagramSocket? = null
    private var windowManager: WindowManager? = null
    private var laserDotView: LaserDotView? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        attachSystemOverlayLaserIfPermitted()
        startHttpAndWsServer()
        startUdpDiscoveryResponder()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        runCatching { server?.stop(200, 500) }
        runCatching { udpSocket?.close() }
        laserDotView?.let { v -> runCatching { windowManager?.removeView(v) } }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun currentStatus(): ReceiverStatus {
        val ui = ReceiverStateBus.state.value
        val isFire = Build.MANUFACTURER.equals("Amazon", ignoreCase = true)
        return ReceiverStatus(
            deviceName = "${Build.MANUFACTURER} ${Build.MODEL}",
            platform = if (isFire) TvPlatform.FIRE_OS else TvPlatform.ANDROID_TV,
            overlayMode = ui.overlayMode,
            supportsSystemOverlay = Settings.canDrawOverlays(this),
            activeQueueSize = ui.queue.size,
            activeQueueIndex = ui.currentIndex,
            transform = ui.transform,
            isPlaying = ui.isPlaying
        )
    }

    private fun startHttpAndWsServer() {
        scope.launch {
            server = embeddedServer(CIO, port = CytvConstants.RECEIVER_PORT, host = "0.0.0.0") {
                install(WebSockets)
                routing {
                    get("/ping") {
                        call.respondText(
                            CytvProtocolCodec.json.encodeToString(ReceiverStatus.serializer(), currentStatus()),
                            ContentType.Application.Json
                        )
                    }

                    get("/canvas") {
                        call.respondText(Html5CanvasFallback.HTML, ContentType.Text.Html)
                    }

                    webSocket("/ws") {
                        send(Frame.Text(CytvProtocolCodec.encode(WsMessage.Pong(currentStatus()))))
                        for (frame in incoming) {
                            if (frame !is Frame.Text) continue
                            val msg = runCatching { CytvProtocolCodec.decode(frame.readText()) }.getOrNull() ?: continue
                            if (msg is WsMessage.Ping) {
                                send(Frame.Text(CytvProtocolCodec.encode(WsMessage.Pong(currentStatus()))))
                                continue
                            }
                            val nextState = ReceiverStateBus.applyMessage(msg)
                            mainHandler.post {
                                laserDotView?.updateLaser(nextState.laser)
                                if (nextState.overlayMode == OverlayMode.CANVAS ||
                                    nextState.overlayMode == OverlayMode.MEDIA ||
                                    nextState.overlayMode == OverlayMode.MIRROR
                                ) {
                                    val intent = Intent(this@ReceiverService, OverlayActivity::class.java).apply {
                                        addFlags(
                                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                                Intent.FLAG_ACTIVITY_NO_ANIMATION
                                        )
                                    }
                                    startActivity(intent)
                                }
                            }
                        }
                    }
                }
            }.start(wait = false)
        }
    }

    private fun startUdpDiscoveryResponder() {
        scope.launch {
            runCatching {
                val sock = DatagramSocket(CytvConstants.RECEIVER_PORT).also { udpSocket = it }
                val buf = ByteArray(1024)
                while (isActive) {
                    val pkt = DatagramPacket(buf, buf.size)
                    sock.receive(pkt)
                    val text = pkt.data.decodeToString(0, pkt.length).trim()
                    if (text == CytvConstants.UDP_DISCOVERY_MAGIC) {
                        val reply = CytvProtocolCodec.encodeDiscoveryHello(currentStatus()).encodeToByteArray()
                        sock.send(DatagramPacket(reply, reply.size, pkt.address, pkt.port))
                    }
                }
            }
        }
    }

    private fun attachSystemOverlayLaserIfPermitted() {
        if (!Settings.canDrawOverlays(this)) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm
        val view = LaserDotView(this).apply { visibility = View.GONE }
        laserDotView = view
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        mainHandler.post { runCatching { wm.addView(view, params) } }
    }

    private fun startAsForeground() {
        val channelId = "cytv_receiver_svc"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(channelId, "CYTV TV Receiver", NotificationManager.IMPORTANCE_LOW))
        }
        val notif = Notification.Builder(this, channelId)
            .setContentTitle("CYTV Receiver Listening")
            .setContentText("Port ${CytvConstants.RECEIVER_PORT} ready for hotspot remote & cast")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
        startForeground(8765, notif)
    }
}
