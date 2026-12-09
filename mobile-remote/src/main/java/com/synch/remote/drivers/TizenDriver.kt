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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Samsung Tizen TV (Tizen 5+) driver over ws://8001 or wss://8002 with persisted pairing token.
 */
class TizenDriver(
    private val onTokenReceived: (host: String, token: String) -> Unit = { _, _ -> }
) : TvControlDriver {

    override val platform = TvPlatform.TIZEN
    private val _state = MutableStateFlow(DriverConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<DriverConnectionState> = _state.asStateFlow()

    override val capabilities = DriverCapabilities(
        supportsNativePointer = false,
        supportsDirectAppSearch = false,
        supportsZeroInstallMediaCast = false,
        supportsHardwarePower = true,
        supportsTextInjection = true,
        supportsWakeOnLan = true
    )

    private var webSocket: WebSocket? = null
    private var hostIp = ""
    private var persistedToken: String? = null
    private var pendingAppsRequest: CompletableDeferred<List<AppShortcut>>? = null
    private var pointerAccumX = 0f
    private var pointerAccumY = 0f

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
        persistedToken = pairingSecret

        val appNameB64 = PlatformTranslators.encodeBase64("Synch Remote")
        val tokenParam = if (!pairingSecret.isNullOrBlank()) "&token=$pairingSecret" else ""
        val urls = listOf(
            "wss://$host:${CytvConstants.TIZEN_WSS_PORT}/api/v2/channels/samsung.remote.control?name=$appNameB64$tokenParam",
            "ws://$host:${CytvConstants.TIZEN_WS_PORT}/api/v2/channels/samsung.remote.control?name=$appNameB64$tokenParam"
        )

        var lastError: Throwable? = null
        for (url in urls) {
            val res = runCatching { openSocketAndAwaitChannelConnect(url) }
            if (res.isSuccess) {
                _state.value = DriverConnectionState.CONNECTED
                return@withContext Result.success(Unit)
            }
            lastError = res.exceptionOrNull()
        }
        _state.value = DriverConnectionState.ERROR
        Result.failure(lastError ?: IllegalStateException("Tizen remote WebSocket failed"))
    }

    private suspend fun openSocketAndAwaitChannelConnect(url: String) {
        val ready = CompletableDeferred<Unit>()
        val req = Request.Builder().url(url).build()
        val ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val root = Json.parseToJsonElement(text).jsonObject
                    val event = root["event"]?.jsonPrimitive?.content
                    if (event == "ms.channel.connect") {
                        val token = root["data"]?.jsonObject?.get("token")?.jsonPrimitive?.content
                        if (!token.isNullOrBlank()) {
                            persistedToken = token
                            onTokenReceived(hostIp, token)
                        }
                        if (!ready.isCompleted) ready.complete(Unit)
                    } else if (event == "ms.channel.unauthorized") {
                        _state.value = DriverConnectionState.PAIRING_REQUIRED
                        if (!ready.isCompleted) ready.completeExceptionally(SecurityException("Accept pairing prompt on Samsung TV"))
                    } else if (event == "ed.installedApp.get") {
                        val apps = root["data"]?.jsonObject?.get("data")?.jsonArray
                            ?.mapNotNull { el ->
                                val obj = el.jsonObject
                                val appId = obj["appId"]?.jsonPrimitive?.content?.trim()
                                val name = obj["name"]?.jsonPrimitive?.content?.trim()
                                if (appId.isNullOrBlank() || name.isNullOrBlank()) null
                                else AppShortcut(
                                    id = "tizen_$appId",
                                    label = name,
                                    iconKey = "apps",
                                    tizenAppId = appId
                                )
                            }?.distinctBy { it.tizenAppId } ?: emptyList()
                        pendingAppsRequest?.let { deferred ->
                            if (!deferred.isCompleted) deferred.complete(apps)
                        }
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!ready.isCompleted) ready.completeExceptionally(t)
                _state.value = DriverConnectionState.ERROR
            }
        })
        webSocket = ws
        withTimeout(6000) { ready.await() }
    }

    override suspend fun disconnect() {
        webSocket?.close(1000, "bye")
        webSocket = null
        _state.value = DriverConnectionState.DISCONNECTED
    }

    override suspend fun sendKey(key: RemoteKey, isLongPress: Boolean): Result<Unit> {
        val ws = webSocket ?: return Result.failure(IllegalStateException("Tizen not connected"))
        val sent = ws.send(PlatformTranslators.buildTizenKeyPayload(key, isLongPress))
        return if (sent) Result.success(Unit) else Result.failure(IllegalStateException("Tizen WS send failed"))
    }

    override suspend fun sendPointer(dx: Float, dy: Float, action: PointerAction): Result<Unit> {
        if (webSocket == null) return Result.failure(IllegalStateException("Tizen not connected"))
        return when (action) {
            PointerAction.CLICK -> sendKey(RemoteKey.OK, false)
            PointerAction.RIGHT_CLICK -> sendKey(RemoteKey.BACK, false)
            PointerAction.SCROLL_UP -> sendKey(RemoteKey.UP, false)
            PointerAction.SCROLL_DOWN -> sendKey(RemoteKey.DOWN, false)
            PointerAction.MOVE -> {
                pointerAccumX += dx
                pointerAccumY += dy
                val threshold = 28f
                if (kotlin.math.abs(pointerAccumX) >= threshold || kotlin.math.abs(pointerAccumY) >= threshold) {
                    val key = if (kotlin.math.abs(pointerAccumX) >= kotlin.math.abs(pointerAccumY)) {
                        if (pointerAccumX > 0) RemoteKey.RIGHT else RemoteKey.LEFT
                    } else {
                        if (pointerAccumY > 0) RemoteKey.DOWN else RemoteKey.UP
                    }
                    pointerAccumX = 0f
                    pointerAccumY = 0f
                    sendKey(key, false)
                } else {
                    Result.success(Unit)
                }
            }
        }
    }

    override suspend fun sendText(text: String, mode: TextInputMode, activePackage: String?): Result<Unit> {
        val ws = webSocket ?: return Result.failure(IllegalStateException("Tizen not connected"))
        val ok = ws.send(PlatformTranslators.buildTizenTextPayload(text))
        if (ok && (mode == TextInputMode.ENTER_SUBMIT || mode == TextInputMode.APP_DIRECT_SEARCH)) {
            ws.send(PlatformTranslators.buildTizenKeyPayload(RemoteKey.OK, false))
        }
        return if (ok) Result.success(Unit) else Result.failure(IllegalStateException("Tizen text failed"))
    }

    override suspend fun sendLiveDiff(previousText: String, nextText: String): Result<Unit> {
        val ws = webSocket ?: return Result.failure(IllegalStateException("Tizen not connected"))
        val minLen = minOf(previousText.length, nextText.length)
        var common = 0
        while (common < minLen && previousText[common] == nextText[common]) {
            common++
        }
        val removals = previousText.length - common
        repeat(removals) {
            ws.send(PlatformTranslators.buildTizenKeyPayload(RemoteKey.BACK, false))
        }
        val added = nextText.substring(common)
        if (added.isNotEmpty()) {
            ws.send(PlatformTranslators.buildTizenTextPayload(added))
        }
        return Result.success(Unit)
    }

    override suspend fun openBrowserUrl(url: String): Result<Unit> {
        val ws = webSocket ?: return Result.failure(IllegalStateException("Tizen not connected"))
        val payload = """{"method":"ms.channel.emit","params":{"event":"ed.apps.launch","to":"host","data":{"appId":"org.tizen.browser","action_type":"NATIVE_LAUNCH","metaTag":"$url"}}}"""
        return if (ws.send(payload)) Result.success(Unit) else Result.failure(IllegalStateException("Tizen browser launch failed"))
    }

    override suspend fun launchApp(shortcut: AppShortcut): Result<Unit> {
        val appId = shortcut.targetFor(platform)
            ?: return Result.failure(IllegalArgumentException("No Tizen appId for ${shortcut.label}"))
        val ws = webSocket ?: return Result.failure(IllegalStateException("Tizen not connected"))
        return if (ws.send(PlatformTranslators.buildTizenLaunchPayload(appId))) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException("Tizen launch failed"))
        }
    }

    override suspend fun fetchInstalledApps(): List<AppShortcut> = withContext(Dispatchers.IO) {
        val ws = webSocket ?: return@withContext emptyList()
        val deferred = CompletableDeferred<List<AppShortcut>>()
        pendingAppsRequest = deferred
        val sent = ws.send("""{"method":"ms.channel.emit","params":{"event":"ed.installedApp.get","to":"host"}}""")
        if (!sent) {
            pendingAppsRequest = null
            return@withContext emptyList()
        }
        return@withContext runCatching {
            withTimeout(3000) { deferred.await() }
        }.getOrDefault(emptyList()).also {
            if (pendingAppsRequest === deferred) pendingAppsRequest = null
        }
    }

    override suspend fun fetchMacAddress(): String? = withContext(Dispatchers.IO) {
        if (hostIp.isBlank()) return@withContext null
        runCatching {
            val conn = (java.net.URL("http://$hostIp:${CytvConstants.TIZEN_WS_PORT}/api/v2/").openConnection()
                as java.net.HttpURLConnection).apply {
                connectTimeout = 1000
                readTimeout = 1000
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val dev = Json.parseToJsonElement(body).jsonObject["device"]?.jsonObject
                dev?.get("wifiMac")?.jsonPrimitive?.content?.trim()?.lowercase()
                    ?.takeIf { it.isNotBlank() && it != "00:00:00:00:00:00" }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    override suspend fun castMediaUrl(url: String, title: String, mimeType: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Launch Tizen receiver .wgt and use WS :8765"))
}
