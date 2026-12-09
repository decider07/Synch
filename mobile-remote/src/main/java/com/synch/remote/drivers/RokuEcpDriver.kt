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
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Roku OS (Roku 10+) External Control Protocol (ECP) HTTP driver on port 8060.
 */
class RokuEcpDriver : TvControlDriver {

    override val platform = TvPlatform.ROKU
    private val _state = MutableStateFlow(DriverConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<DriverConnectionState> = _state.asStateFlow()

    override val capabilities = DriverCapabilities(
        supportsNativePointer = false,
        supportsDirectAppSearch = true,
        supportsZeroInstallMediaCast = false,
        supportsHardwarePower = true,
        supportsTextInjection = true
    )

    private val client = HttpClient(CIO)
    private var baseUrl = ""

    override suspend fun connect(host: String, pairingSecret: String?): Result<Unit> {
        _state.value = DriverConnectionState.CONNECTING
        baseUrl = "http://$host:${CytvConstants.ROKU_ECP_PORT}"
        return runCatching {
            val resp = client.get("$baseUrl/query/device-info")
            check(resp.status.isSuccess()) { "Roku ECP returned ${resp.status}" }
            _state.value = DriverConnectionState.CONNECTED
        }.onFailure {
            _state.value = DriverConnectionState.ERROR
        }
    }

    override suspend fun disconnect() {
        _state.value = DriverConnectionState.DISCONNECTED
    }

    override suspend fun sendKey(key: RemoteKey, isLongPress: Boolean): Result<Unit> = runCatching {
        val path = PlatformTranslators.toRokuKeypressPath(key, isLongPress)
        val resp = client.post("$baseUrl$path") { setBody("") }
        check(resp.status.isSuccess()) { "Roku ECP $path -> ${resp.status}" }
    }

    override suspend fun sendPointer(dx: Float, dy: Float, action: PointerAction): Result<Unit> =
        when (action) {
            PointerAction.CLICK -> sendKey(RemoteKey.OK, false)
            PointerAction.RIGHT_CLICK -> sendKey(RemoteKey.BACK, false)
            PointerAction.SCROLL_UP -> sendKey(RemoteKey.UP, false)
            PointerAction.SCROLL_DOWN -> sendKey(RemoteKey.DOWN, false)
            PointerAction.MOVE -> Result.success(Unit)
        }

    override suspend fun sendText(text: String, mode: TextInputMode, activePackage: String?): Result<Unit> = runCatching {
        if (mode == TextInputMode.APP_DIRECT_SEARCH) {
            val path = PlatformTranslators.buildRokuSearchBrowsePath(text)
            val resp = client.post("$baseUrl$path") { setBody("") }
            check(resp.status.isSuccess())
        } else {
            for (litPath in PlatformTranslators.encodeRokuLiteralPaths(text)) {
                client.post("$baseUrl$litPath") { setBody("") }
            }
            if (mode == TextInputMode.ENTER_SUBMIT) {
                sendKey(RemoteKey.OK, false).getOrThrow()
            }
        }
    }

    override suspend fun sendLiveDiff(previousText: String, nextText: String): Result<Unit> = runCatching {
        val ops = PlatformTranslators.computeLiveDiff(previousText, nextText)
        for (op in ops) {
            when (op) {
                is com.synch.remote.shared.translators.LiveDiffOp.Backspace ->
                    repeat(op.count) { client.post("$baseUrl/keypress/Backspace") { setBody("") } }
                is com.synch.remote.shared.translators.LiveDiffOp.Insert ->
                    for (p in PlatformTranslators.encodeRokuLiteralPaths(op.text)) {
                        client.post("$baseUrl$p") { setBody("") }
                    }
            }
        }
    }

    override suspend fun launchApp(shortcut: AppShortcut): Result<Unit> = runCatching {
        val channelId = shortcut.targetFor(platform)
            ?: error("No Roku channelId for ${shortcut.label}")
        val resp = client.post("$baseUrl${PlatformTranslators.buildRokuLaunchPath(channelId)}") { setBody("") }
        check(resp.status.isSuccess())
    }

    suspend fun launchDevReceiver(): Result<Unit> = runCatching {
        val resp = client.post("$baseUrl/launch/dev") { setBody("") }
        check(resp.status.isSuccess())
    }

    override suspend fun castMediaUrl(url: String, title: String, mimeType: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Use launchDevReceiver() + WS :8765"))

    override suspend fun fetchInstalledApps(): List<AppShortcut> = runCatching {
        val resp = client.get("$baseUrl/query/apps")
        check(resp.status.isSuccess()) { "Roku /query/apps returned ${resp.status}" }
        val xml = resp.bodyAsText()
        val regex = Regex("""<app\b[^>]*\bid="([^"]+)"[^>]*>([^<]+)</app>""")
        regex.findAll(xml).mapNotNull { match ->
            val id = match.groupValues[1].trim()
            val name = match.groupValues[2].trim()
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
            if (id.isBlank() || name.isBlank()) null
            else AppShortcut(
                id = "roku_$id",
                label = name,
                iconKey = "apps",
                rokuChannelId = id
            )
        }.distinctBy { it.rokuChannelId }.toList()
    }.getOrDefault(emptyList())

    override suspend fun fetchMacAddress(): String? = runCatching {
        val resp = client.get("$baseUrl/query/device-info")
        if (!resp.status.isSuccess()) return@runCatching null
        val xml = resp.bodyAsText()
        val mac = Regex("""<(?:wifi-mac|ethernet-mac)>([^<]+)</(?:wifi-mac|ethernet-mac)>""", RegexOption.IGNORE_CASE)
            .find(xml)?.groupValues?.getOrNull(1)?.trim()?.lowercase()
        mac?.takeIf { it.isNotBlank() && it != "00:00:00:00:00:00" }
    }.getOrNull()
}
