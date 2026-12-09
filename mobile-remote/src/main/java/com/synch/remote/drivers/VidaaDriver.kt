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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Hisense VIDAA / V Home OS RemoteNow MQTT over TLS/TCP (port 36669) driver with PIN pairing.
 */
class VidaaDriver : TvControlDriver {

    override val platform = TvPlatform.VIDAA
    private val _state = MutableStateFlow(DriverConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<DriverConnectionState> = _state.asStateFlow()

    override val capabilities = DriverCapabilities(
        supportsNativePointer = false,
        supportsDirectAppSearch = false,
        supportsZeroInstallMediaCast = false,
        supportsHardwarePower = true,
        supportsTextInjection = true
    )

    private var socket: Socket? = null
    private var output: DataOutputStream? = null
    private val clientId = "cytv_phone_01"

    override suspend fun connect(host: String, pairingSecret: String?): Result<Unit> = withContext(Dispatchers.IO) {
        _state.value = DriverConnectionState.CONNECTING
        val res = runCatching {
            val sock = openTlsOrPlainSocket(host, CytvConstants.VIDAA_MQTT_PORT)
            socket = sock
            output = DataOutputStream(sock.getOutputStream())
            sendMqttConnect(clientId)
            val input = DataInputStream(sock.getInputStream())
            val connAck = ByteArray(4)
            input.readFully(connAck)
            check(connAck[0].toInt() == 0x20 && connAck[3].toInt() == 0x00) { "VIDAA MQTT CONNACK failed" }

            if (!pairingSecret.isNullOrBlank()) {
                publishMqtt("/remoteapp/tv/ui_service/$clientId/actions/authenticationcode", """{"authNum":$pairingSecret}""")
            }
        }
        if (res.isSuccess) {
            _state.value = DriverConnectionState.CONNECTED
        } else {
            _state.value = DriverConnectionState.ERROR
        }
        res
    }

    private fun openTlsOrPlainSocket(host: String, port: Int): Socket {
        return runCatching {
            val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            })
            val ssl = SSLContext.getInstance("TLSv1.2").apply { init(null, trustAll, null) }
            (ssl.socketFactory.createSocket() as javax.net.ssl.SSLSocket).apply {
                connect(InetSocketAddress(host, port), 2500)
                startHandshake()
            }
        }.getOrElse {
            Socket().apply { connect(InetSocketAddress(host, port), 2500) }
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        runCatching { socket?.close() }
        socket = null
        output = null
        _state.value = DriverConnectionState.DISCONNECTED
    }

    override suspend fun sendKey(key: RemoteKey, isLongPress: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            publishMqtt(
                PlatformTranslators.buildVidaaKeyTopic(clientId),
                PlatformTranslators.toVidaaKeyPayload(key)
            )
        }
    }

    override suspend fun sendPointer(dx: Float, dy: Float, action: PointerAction): Result<Unit> =
        if (action == PointerAction.CLICK) sendKey(RemoteKey.OK, false) else Result.success(Unit)

    override suspend fun sendText(text: String, mode: TextInputMode, activePackage: String?): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                publishMqtt(PlatformTranslators.buildVidaaTextTopic(clientId), text)
                if (mode == TextInputMode.ENTER_SUBMIT) {
                    publishMqtt(
                        PlatformTranslators.buildVidaaKeyTopic(clientId),
                        PlatformTranslators.toVidaaKeyPayload(RemoteKey.OK)
                    )
                }
            }
        }

    override suspend fun sendLiveDiff(previousText: String, nextText: String): Result<Unit> =
        sendText(nextText, TextInputMode.LIVE_DIFF, null)

    override suspend fun launchApp(shortcut: AppShortcut): Result<Unit> = withContext(Dispatchers.IO) {
        val appId = shortcut.targetFor(platform)
            ?: return@withContext Result.failure(IllegalArgumentException("No VIDAA appId for ${shortcut.label}"))
        runCatching {
            publishMqtt(
                "/remoteapp/tv/ui_service/$clientId/actions/launchapp",
                PlatformTranslators.buildVidaaLaunchPayload(appId)
            )
        }
    }

    override suspend fun castMediaUrl(url: String, title: String, mimeType: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Use VIDAA browser /canvas or VIDAA receiver :8765"))

    private fun sendMqttConnect(id: String) {
        val payload = ByteArrayOutputStream().apply {
            writeUtf8("MQTT")
            write(4) // MQTT 3.1.1
            write(0x02) // Clean session
            write(0x00)
            write(60) // Keepalive 60s
            writeUtf8(id)
        }.toByteArray()
        writeMqttPacket(0x10, payload)
    }

    private fun publishMqtt(topic: String, message: String) {
        val body = ByteArrayOutputStream().apply {
            writeUtf8(topic)
            write(message.encodeToByteArray())
        }.toByteArray()
        writeMqttPacket(0x30, body)
    }

    private fun writeMqttPacket(headerByte: Int, body: ByteArray) {
        val out = output ?: error("VIDAA MQTT socket not connected")
        val packet = ByteArrayOutputStream()
        packet.write(headerByte)
        var len = body.size
        do {
            var digit = len % 128
            len /= 128
            if (len > 0) digit = digit or 0x80
            packet.write(digit)
        } while (len > 0)
        packet.write(body)
        out.write(packet.toByteArray())
        out.flush()
    }

    private fun ByteArrayOutputStream.writeUtf8(s: String) {
        val bytes = s.encodeToByteArray()
        write((bytes.size ushr 8) and 0xFF)
        write(bytes.size and 0xFF)
        write(bytes)
    }
}
