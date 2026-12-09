package com.synch.remote.drivers

import android.content.Context
import com.synch.remote.shared.driver.AppShortcut
import com.synch.remote.shared.driver.DriverCapabilities
import com.synch.remote.shared.driver.DriverConnectionState
import com.synch.remote.shared.driver.PointerAction
import com.synch.remote.shared.driver.RemoteKey
import com.synch.remote.shared.driver.TextInputMode
import com.synch.remote.shared.driver.TvControlDriver
import com.synch.remote.shared.protocol.CytvConstants
import com.synch.remote.shared.protocol.TvPlatform
import com.synch.remote.shared.translators.PlatformTranslators
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Amazon Vega OS (Kepler) driver:
 * 1. Vega WebSocket receiver control channel on port 8765
 * 2. DIAL REST app launch (`http://<ip>:8008/apps/<appId>`)
 * 3. `kdb` developer bridge HTTP/bridge relay when enabled
 * 4. Bluetooth HID Consumer Control fallback
 */
class VegaOsDriver(
    private val context: Context? = null
) : TvControlDriver {

    override val platform = TvPlatform.VEGA_OS
    private val _state = MutableStateFlow(DriverConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<DriverConnectionState> = _state.asStateFlow()

    override val capabilities = DriverCapabilities(
        supportsNativePointer = true,
        supportsDirectAppSearch = true,
        supportsZeroInstallMediaCast = false,
        supportsHardwarePower = true,
        supportsTextInjection = true
    )

    private val client = HttpClient(CIO) { install(WebSockets) }
    private var hostIp = ""
    private var wsSession: WebSocketSession? = null
    private var btHid: BluetoothHidFallback? = null

    override suspend fun connect(host: String, pairingSecret: String?): Result<Unit> {
        _state.value = DriverConnectionState.CONNECTING
        hostIp = host
        val wsAttempt = runCatching {
            wsSession = client.webSocketSession("ws://$host:${CytvConstants.RECEIVER_PORT}/ws")
        }
        if (wsAttempt.isSuccess) {
            _state.value = DriverConnectionState.CONNECTED
            return Result.success(Unit)
        }
        if (context != null) {
            val hid = BluetoothHidFallback(context).also { btHid = it }
            if (hid.registerAndConnect()) {
                _state.value = DriverConnectionState.CONNECTED
                return Result.success(Unit)
            }
        }
        _state.value = DriverConnectionState.ERROR
        return Result.failure(wsAttempt.exceptionOrNull() ?: IllegalStateException("Vega OS receiver unreachable"))
    }

    override suspend fun disconnect() {
        runCatching { wsSession?.close() }
        wsSession = null
        btHid?.release()
        btHid = null
        _state.value = DriverConnectionState.DISCONNECTED
    }

    override suspend fun sendKey(key: RemoteKey, isLongPress: Boolean): Result<Unit> {
        val payload = buildJsonObject {
            put("type", "VegaKey")
            put("key", key.name)
            put("longPress", isLongPress)
            put("kdbFallback", PlatformTranslators.buildVegaKdbKeyCommand(key))
        }.toString()
        val ws = wsSession
        if (ws != null) {
            return runCatching { ws.send(Frame.Text(payload)) }
        }
        val hid = btHid
        if (hid != null && hid.sendConsumerKey(PlatformTranslators.toTvOsHidUsage(key).second)) {
            return Result.success(Unit)
        }
        return Result.failure(IllegalStateException("Vega OS not connected"))
    }

    override suspend fun sendPointer(dx: Float, dy: Float, action: PointerAction): Result<Unit> {
        val ws = wsSession ?: return Result.failure(IllegalStateException("Vega WS not connected"))
        val payload = buildJsonObject {
            put("type", "VegaPointer")
            put("dx", dx)
            put("dy", dy)
            put("action", action.name)
        }.toString()
        return runCatching { ws.send(Frame.Text(payload)) }
    }

    override suspend fun sendText(text: String, mode: TextInputMode, activePackage: String?): Result<Unit> {
        val ws = wsSession ?: return Result.failure(IllegalStateException("Vega WS not connected"))
        val payload = buildJsonObject {
            put("type", "VegaText")
            put("text", text)
            put("submit", mode == TextInputMode.ENTER_SUBMIT || mode == TextInputMode.APP_DIRECT_SEARCH)
        }.toString()
        return runCatching { ws.send(Frame.Text(payload)) }
    }

    override suspend fun sendLiveDiff(previousText: String, nextText: String): Result<Unit> =
        sendText(nextText, TextInputMode.LIVE_DIFF, null)

    override suspend fun launchApp(shortcut: AppShortcut): Result<Unit> {
        val appId = shortcut.targetFor(platform)
            ?: return Result.failure(IllegalArgumentException("No Vega app ID for ${shortcut.label}"))
        // DIAL launch attempt on port 8008
        return runCatching {
            client.post("http://$hostIp:8008/apps/${PlatformTranslators.urlEncode(appId)}") {
                setBody("")
            }
            Unit
        }
    }

    override suspend fun castMediaUrl(url: String, title: String, mimeType: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Use ReceiverWsClient(:8765) MediaPlayQueue for Vega OS"))
}
