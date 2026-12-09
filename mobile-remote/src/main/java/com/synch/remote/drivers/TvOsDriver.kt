package com.synch.remote.drivers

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
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Apple tvOS (16+) driver:
 * 1. Companion Link / MediaRemote (MRP) encrypted/local TCP session for HID keys, text, and app launch.
 * 2. AirPlay 2 HTTP push (`POST http://<ip>:7000/play`) for zero-install media casting directly from port 8080!
 */
class TvOsDriver : TvControlDriver {

    override val platform = TvPlatform.TVOS
    private val _state = MutableStateFlow(DriverConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<DriverConnectionState> = _state.asStateFlow()

    override val capabilities = DriverCapabilities(
        supportsNativePointer = true,
        supportsDirectAppSearch = false,
        supportsZeroInstallMediaCast = true,
        supportsHardwarePower = true,
        supportsTextInjection = true
    )

    private val httpClient = HttpClient(CIO)
    private var hostIp = ""
    private var companionSocket: Socket? = null
    private var companionOut: DataOutputStream? = null

    override suspend fun connect(host: String, pairingSecret: String?): Result<Unit> = withContext(Dispatchers.IO) {
        _state.value = DriverConnectionState.CONNECTING
        hostIp = host

        // Verify AirPlay 2 HTTP info endpoint on port 7000
        val airplayOk = runCatching {
            val resp = httpClient.get("http://$host:${CytvConstants.TVOS_AIRPLAY_PORT}/info")
            resp.status.isSuccess() || resp.status.value in listOf(401, 403, 453)
        }.getOrDefault(false)

        // Attempt Companion Link TCP session (default 49152 or discovered port)
        runCatching {
            val sock = Socket()
            sock.connect(InetSocketAddress(host, 49152), 1200)
            companionSocket = sock
            companionOut = DataOutputStream(sock.getOutputStream())
        }

        if (airplayOk || companionSocket != null) {
            _state.value = DriverConnectionState.CONNECTED
            Result.success(Unit)
        } else {
            _state.value = DriverConnectionState.ERROR
            Result.failure(IllegalStateException("Apple TV unreachable on AirPlay (:7000) / Companion"))
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        runCatching { companionSocket?.close() }
        companionSocket = null
        companionOut = null
        _state.value = DriverConnectionState.DISCONNECTED
    }

    override suspend fun sendKey(key: RemoteKey, isLongPress: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        val (page, usage) = PlatformTranslators.toTvOsHidUsage(key)
        val out = companionOut
        if (out != null) {
            return@withContext runCatching {
                // Companion OPACK HID command frame header + 4-byte length + HID usage pair
                val frame = ByteBuffer.allocate(12).order(ByteOrder.BIG_ENDIAN)
                    .put(0x04.toByte()) // Companion encrypted/event frame tag
                    .put(0x00.toByte())
                    .putShort(8)
                    .putInt(page)
                    .putInt(usage)
                    .array()
                out.write(frame)
                out.flush()
            }
        }
        // Fallback: AirPlay 2 transport rate control for Play/Pause when casting via AirPlay
        if (key == RemoteKey.PLAY_PAUSE) {
            return@withContext runCatching {
                httpClient.post("http://$hostIp:${CytvConstants.TVOS_AIRPLAY_PORT}/rate?value=0.000000")
                Unit
            }
        }
        Result.failure(IllegalStateException("Companion Link pairing required for Apple TV remote keys"))
    }

    override suspend fun sendPointer(dx: Float, dy: Float, action: PointerAction): Result<Unit> =
        if (action == PointerAction.CLICK) sendKey(RemoteKey.OK, false) else Result.success(Unit)

    override suspend fun sendText(text: String, mode: TextInputMode, activePackage: String?): Result<Unit> =
        withContext(Dispatchers.IO) {
            val out = companionOut ?: return@withContext Result.failure(IllegalStateException("Companion session not open"))
            runCatching {
                val bytes = text.encodeToByteArray()
                out.writeByte(0x06) // RTI / Text input frame
                out.writeInt(bytes.size)
                out.write(bytes)
                out.flush()
            }
        }

    override suspend fun sendLiveDiff(previousText: String, nextText: String): Result<Unit> =
        sendText(nextText, TextInputMode.LIVE_DIFF, null)

    override suspend fun launchApp(shortcut: AppShortcut): Result<Unit> {
        val bundleId = shortcut.targetFor(platform)
            ?: return Result.failure(IllegalArgumentException("No tvOS bundleId for ${shortcut.label}"))
        val out = companionOut ?: return Result.failure(IllegalStateException("Companion Link not paired"))
        return runCatching {
            val bytes = bundleId.encodeToByteArray()
            out.writeByte(0x08) // LaunchApplication OPACK frame
            out.writeInt(bytes.size)
            out.write(bytes)
            out.flush()
        }
    }

    /**
     * Zero-install AirPlay 2 HTTP push straight from phone port 8080.
     */
    override suspend fun castMediaUrl(url: String, title: String, mimeType: String): Result<Unit> = runCatching {
        val body = PlatformTranslators.buildAirPlayPlayBody(url, 0.0)
        val resp = httpClient.post("http://$hostIp:${CytvConstants.TVOS_AIRPLAY_PORT}/play") {
            header("User-Agent", "MediaControl/1.0")
            contentType(ContentType.Text.Plain)
            setBody(body)
        }
        check(resp.status.isSuccess()) { "AirPlay /play returned ${resp.status}" }
    }
}
