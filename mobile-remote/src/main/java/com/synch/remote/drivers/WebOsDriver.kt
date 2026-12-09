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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * LG webOS (4-24) SSAP driver (ws://3000 / wss://3001) + dedicated PointerInputSocket for real trackpad cursor control.
 */
class WebOsDriver(
    private val onClientKeyReceived: (host: String, clientKey: String) -> Unit = { _, _ -> },
    private val onModelNameReceived: (host: String, modelName: String) -> Unit = { _, _ -> }
) : TvControlDriver {

    override val platform = TvPlatform.WEBOS
    private val _state = MutableStateFlow(DriverConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<DriverConnectionState> = _state.asStateFlow()

    override val capabilities = DriverCapabilities(
        supportsNativePointer = true,
        supportsDirectAppSearch = false,
        supportsZeroInstallMediaCast = false,
        supportsHardwarePower = true,
        supportsTextInjection = true,
        supportsWakeOnLan = true
    )

    private var ssapSocket: WebSocket? = null
    private var pointerSocket: WebSocket? = null
    private var hostIp = ""
    private var isMuted = false
    private val reqCounter = AtomicInteger(1)
    private var pendingLaunchPointsId: String? = null
    private var pendingLaunchPoints: CompletableDeferred<List<AppShortcut>>? = null
    private var pendingConnStatusId: String? = null
    private var pendingConnStatus: CompletableDeferred<String?>? = null

    private val client: OkHttpClient by lazy {
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        val ssl = SSLContext.getInstance("TLSv1.2").apply { init(null, trustAll, null) }
        OkHttpClient.Builder()
            .sslSocketFactory(ssl.socketFactory, trustAll[0] as X509TrustManager)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(3, TimeUnit.SECONDS)
            .build()
    }

    override suspend fun connect(host: String, pairingSecret: String?): Result<Unit> = withContext(Dispatchers.IO) {
        _state.value = DriverConnectionState.CONNECTING
        hostIp = host
        val urls = listOf(
            "ws://$host:${CytvConstants.WEBOS_WS_PORT}",
            "wss://$host:${CytvConstants.WEBOS_WSS_PORT}"
        )

        var lastError: Throwable? = null
        for (url in urls) {
            val res = runCatching { connectAndRegister(url, pairingSecret) }
            if (res.isSuccess) {
                _state.value = DriverConnectionState.CONNECTED
                return@withContext Result.success(Unit)
            }
            lastError = res.exceptionOrNull()
        }
        _state.value = DriverConnectionState.ERROR
        Result.failure(lastError ?: IllegalStateException("LG webOS SSAP failed"))
    }

    private suspend fun connectAndRegister(url: String, clientKey: String?) {
        val registered = CompletableDeferred<Unit>()
        val pointerPathReady = CompletableDeferred<String?>()

        val ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(PlatformTranslators.buildWebOsRegisterPayload(clientKey))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val root = Json.parseToJsonElement(text).jsonObject
                    val type = root["type"]?.jsonPrimitive?.content
                    val id = root["id"]?.jsonPrimitive?.content
                    val payload = root["payload"]?.jsonObject

                    if (type == "registered") {
                        val newKey = payload?.get("client-key")?.jsonPrimitive?.content
                        if (!newKey.isNullOrBlank()) {
                            onClientKeyReceived(hostIp, newKey)
                        }
                        if (!registered.isCompleted) registered.complete(Unit)
                        // Request dedicated pointer input socket
                        webSocket.send(
                            PlatformTranslators.buildWebOsRequest(
                                id = "ptr_sock",
                                uri = "ssap://com.webos.service.networkinput/getPointerInputSocket"
                            )
                        )
                        // Query modelName and subscribe to volume/mute state
                        webSocket.send(
                            PlatformTranslators.buildWebOsRequest(
                                id = "sys_info",
                                uri = "ssap://system/getSystemInfo"
                            )
                        )
                        webSocket.send(
                            """{"id":"vol_sub","type":"subscribe","uri":"ssap://audio/getVolume"}"""
                        )
                    } else if (id == "sys_info" && payload != null) {
                        val model = payload["modelName"]?.jsonPrimitive?.content?.trim()
                        if (!model.isNullOrBlank()) {
                            onModelNameReceived(hostIp, model)
                        }
                    } else if (id == "vol_sub" && payload != null) {
                        val muted = payload["muted"]?.jsonPrimitive?.booleanOrNull
                            ?: payload["volumeStatus"]?.jsonObject?.get("muteStatus")?.jsonPrimitive?.booleanOrNull
                        if (muted != null) isMuted = muted
                    } else if (id == "ptr_sock" && payload != null) {
                        val socketPath = payload["socketPath"]?.jsonPrimitive?.content
                        if (!pointerPathReady.isCompleted) pointerPathReady.complete(socketPath)
                    } else if (id != null && id == pendingLaunchPointsId && payload != null) {
                        val apps = payload["launchPoints"]?.jsonArray?.mapNotNull { el ->
                            val obj = el.jsonObject
                            val appId = obj["id"]?.jsonPrimitive?.content?.trim()
                            val title = obj["title"]?.jsonPrimitive?.content?.trim()
                            if (appId.isNullOrBlank() || title.isNullOrBlank()) null
                            else AppShortcut(
                                id = "webos_$appId",
                                label = title,
                                iconKey = "apps",
                                webOsAppId = appId
                            )
                        }?.distinctBy { it.webOsAppId } ?: emptyList()
                        pendingLaunchPoints?.let { deferred ->
                            if (!deferred.isCompleted) deferred.complete(apps)
                        }
                    } else if (id != null && id == pendingConnStatusId && payload != null) {
                        val wifiMac = payload["wifi"]?.jsonObject?.get("macAddress")?.jsonPrimitive?.content?.trim()
                        val wiredMac = payload["wired"]?.jsonObject?.get("macAddress")?.jsonPrimitive?.content?.trim()
                        val mac = (wifiMac?.takeIf { it.isNotBlank() } ?: wiredMac?.takeIf { it.isNotBlank() })?.lowercase()
                        pendingConnStatus?.let { deferred ->
                            if (!deferred.isCompleted) deferred.complete(mac)
                        }
                    } else if (type == "response" && payload?.get("pairingType")?.jsonPrimitive?.content == "PROMPT") {
                        _state.value = DriverConnectionState.PAIRING_REQUIRED
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!registered.isCompleted) registered.completeExceptionally(t)
                _state.value = DriverConnectionState.ERROR
            }
        })
        ssapSocket = ws
        withTimeout(8000) { registered.await() }

        runCatching {
            val socketPath = withTimeout(1500) { pointerPathReady.await() }
            if (!socketPath.isNullOrBlank()) {
                pointerSocket = client.newWebSocket(Request.Builder().url(socketPath).build(), object : WebSocketListener() {})
            }
        }
    }

    override suspend fun disconnect() {
        pointerSocket?.close(1000, "bye")
        pointerSocket = null
        ssapSocket?.close(1000, "bye")
        ssapSocket = null
        _state.value = DriverConnectionState.DISCONNECTED
    }

    override suspend fun sendKey(key: RemoteKey, isLongPress: Boolean): Result<Unit> {
        val ssap = ssapSocket ?: return Result.failure(IllegalStateException("webOS not connected"))
        val id = "k_${reqCounter.getAndIncrement()}"
        when (key) {
            RemoteKey.VOL_UP -> ssap.send(PlatformTranslators.buildWebOsRequest(id, "ssap://audio/volumeUp"))
            RemoteKey.VOL_DOWN -> ssap.send(PlatformTranslators.buildWebOsRequest(id, "ssap://audio/volumeDown"))
            RemoteKey.MUTE -> {
                val nextMute = !isMuted
                isMuted = nextMute
                ssap.send(
                    PlatformTranslators.buildWebOsRequest(id, "ssap://audio/setMute", buildJsonObject { put("mute", nextMute) })
                )
            }
            RemoteKey.POWER -> ssap.send(PlatformTranslators.buildWebOsRequest(id, "ssap://system/turnOff"))
            RemoteKey.HOME -> ssap.send(
                PlatformTranslators.buildWebOsRequest(
                    id,
                    "ssap://system.launcher/launch",
                    buildJsonObject { put("id", "com.webos.app.home") }
                )
            )
            RemoteKey.PLAY_PAUSE -> ssap.send(PlatformTranslators.buildWebOsRequest(id, "ssap://media.controls/play"))
            RemoteKey.REWIND -> ssap.send(PlatformTranslators.buildWebOsRequest(id, "ssap://media.controls/rewind"))
            RemoteKey.FAST_FORWARD -> ssap.send(PlatformTranslators.buildWebOsRequest(id, "ssap://media.controls/fastForward"))
            else -> {
                val ptr = pointerSocket
                val btnName = PlatformTranslators.toWebOsButtonName(key)
                if (ptr != null) {
                    ptr.send("type:button\nname:$btnName\n\n")
                } else {
                    return Result.failure(IllegalStateException("PointerInputSocket unavailable for $btnName"))
                }
            }
        }
        return Result.success(Unit)
    }

    override suspend fun sendPointer(dx: Float, dy: Float, action: PointerAction): Result<Unit> {
        val ptr = pointerSocket ?: return Result.failure(IllegalStateException("webOS PointerInputSocket not open"))
        val cmd = PlatformTranslators.buildWebOsPointerCommand(dx, dy, action)
        return if (ptr.send(cmd)) Result.success(Unit) else Result.failure(IllegalStateException("Pointer send failed"))
    }

    override suspend fun sendText(text: String, mode: TextInputMode, activePackage: String?): Result<Unit> {
        val ssap = ssapSocket ?: return Result.failure(IllegalStateException("webOS not connected"))
        val id = "txt_${reqCounter.getAndIncrement()}"
        ssap.send(
            PlatformTranslators.buildWebOsRequest(
                id = id,
                uri = "ssap://com.webos.service.ime/insertText",
                payload = buildJsonObject {
                    put("text", text)
                    put("replace", 0)
                }
            )
        )
        if (mode == TextInputMode.ENTER_SUBMIT || mode == TextInputMode.APP_DIRECT_SEARCH) {
            ssap.send(PlatformTranslators.buildWebOsRequest("enter_${reqCounter.getAndIncrement()}", "ssap://com.webos.service.ime/sendEnterKey"))
        }
        return Result.success(Unit)
    }

    override suspend fun sendLiveDiff(previousText: String, nextText: String): Result<Unit> {
        val ssap = ssapSocket ?: return Result.failure(IllegalStateException("webOS not connected"))
        ssap.send(
            PlatformTranslators.buildWebOsRequest(
                id = "txt_${reqCounter.getAndIncrement()}",
                uri = "ssap://com.webos.service.ime/insertText",
                payload = buildJsonObject {
                    put("text", nextText)
                    put("replace", 1)
                }
            )
        )
        return Result.success(Unit)
    }

    override suspend fun launchApp(shortcut: AppShortcut): Result<Unit> {
        val appId = shortcut.targetFor(platform)
            ?: return Result.failure(IllegalArgumentException("No webOS appId for ${shortcut.label}"))
        val ssap = ssapSocket ?: return Result.failure(IllegalStateException("webOS not connected"))
        val sent = ssap.send(
            PlatformTranslators.buildWebOsRequest(
                id = "launch_${reqCounter.getAndIncrement()}",
                uri = "ssap://system.launcher/launch",
                payload = buildJsonObject { put("id", appId) }
            )
        )
        return if (sent) Result.success(Unit) else Result.failure(IllegalStateException("webOS launch failed"))
    }

    override suspend fun fetchInstalledApps(): List<AppShortcut> = withContext(Dispatchers.IO) {
        val ssap = ssapSocket ?: return@withContext emptyList()
        val reqId = "lp_${reqCounter.getAndIncrement()}"
        val deferred = CompletableDeferred<List<AppShortcut>>()
        pendingLaunchPointsId = reqId
        pendingLaunchPoints = deferred
        val sent = ssap.send(
            PlatformTranslators.buildWebOsRequest(
                id = reqId,
                uri = "ssap://com.webos.applicationManager/listLaunchPoints"
            )
        )
        if (!sent) {
            pendingLaunchPoints = null
            return@withContext emptyList()
        }
        return@withContext runCatching {
            withTimeout(3000) { deferred.await() }
        }.getOrDefault(emptyList()).also {
            if (pendingLaunchPoints === deferred) {
                pendingLaunchPoints = null
                pendingLaunchPointsId = null
            }
        }
    }

    override suspend fun fetchMacAddress(): String? = withContext(Dispatchers.IO) {
        val ssap = ssapSocket ?: return@withContext null
        val reqId = "conn_${reqCounter.getAndIncrement()}"
        val deferred = CompletableDeferred<String?>()
        pendingConnStatusId = reqId
        pendingConnStatus = deferred
        val sent = ssap.send(
            PlatformTranslators.buildWebOsRequest(
                id = reqId,
                uri = "ssap://com.webos.service.connectionmanager/getStatus"
            )
        )
        if (!sent) {
            pendingConnStatus = null
            return@withContext null
        }
        return@withContext runCatching {
            withTimeout(2500) { deferred.await() }
        }.getOrNull().also {
            if (pendingConnStatus === deferred) {
                pendingConnStatus = null
                pendingConnStatusId = null
            }
        }?.takeIf { it != "00:00:00:00:00:00" }
    }

    override suspend fun openBrowserUrl(url: String): Result<Unit> {
        val ssap = ssapSocket ?: return Result.failure(IllegalStateException("webOS not connected"))
        val sent = ssap.send(
            PlatformTranslators.buildWebOsRequest(
                id = "open_${reqCounter.getAndIncrement()}",
                uri = "ssap://system.launcher/open",
                payload = buildJsonObject { put("target", url) }
            )
        )
        return if (sent) Result.success(Unit) else Result.failure(IllegalStateException("webOS browser open failed"))
    }

    override suspend fun castMediaUrl(url: String, title: String, mimeType: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Launch webOS receiver .ipk and use WS :8765"))
}
