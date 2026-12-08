package com.cytv.remote.shared.driver

import com.cytv.remote.shared.protocol.TvPlatform
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

enum class RemoteKey {
    POWER,
    UP,
    DOWN,
    LEFT,
    RIGHT,
    OK,
    BACK,
    HOME,
    MENU,
    VOL_UP,
    VOL_DOWN,
    MUTE,
    REWIND,
    PLAY_PAUSE,
    FAST_FORWARD,
    CHANNEL_UP,
    CHANNEL_DOWN,
    SEARCH,
    VOICE
}

enum class PointerAction {
    MOVE,
    CLICK,
    RIGHT_CLICK,
    SCROLL_UP,
    SCROLL_DOWN
}

enum class VoiceTargetMode {
    ACTIVE_APP,
    SMARTTUBE_DIRECT,
    PLATFORM_VOICE
}

enum class TextInputMode {
    TYPE_ONLY,
    ENTER_SUBMIT,
    APP_DIRECT_SEARCH,
    LIVE_DIFF
}

enum class DriverConnectionState {
    DISCONNECTED,
    CONNECTING,
    PAIRING_REQUIRED,
    CONNECTED,
    ERROR
}

@Serializable
data class DriverCapabilities(
    val supportsNativePointer: Boolean = false,
    val supportsDirectAppSearch: Boolean = false,
    val supportsZeroInstallMediaCast: Boolean = false,
    val supportsHardwarePower: Boolean = true,
    val supportsTextInjection: Boolean = true,
    val supportsWakeOnLan: Boolean = false
)

@Serializable
data class AppShortcut(
    val id: String,
    val label: String,
    val iconKey: String,
    val androidPackage: String? = null,
    val tizenAppId: String? = null,
    val webOsAppId: String? = null,
    val rokuChannelId: String? = null,
    val vidaaAppId: String? = null,
    val tvOsBundleId: String? = null,
    val vegaAppId: String? = null
) {
    fun targetFor(platform: TvPlatform): String? = when (platform) {
        TvPlatform.ANDROID_TV, TvPlatform.GOOGLE_TV, TvPlatform.FIRE_OS -> androidPackage
        TvPlatform.VEGA_OS -> vegaAppId ?: androidPackage
        TvPlatform.TIZEN -> tizenAppId
        TvPlatform.WEBOS -> webOsAppId
        TvPlatform.ROKU -> rokuChannelId
        TvPlatform.VIDAA -> vidaaAppId
        TvPlatform.TVOS -> tvOsBundleId
        TvPlatform.UNKNOWN -> null
    }
}

object DefaultAppShortcuts {
    val defaults: List<AppShortcut> = listOf(
        AppShortcut(
            id = "youtube",
            label = "YouTube",
            iconKey = "play_circle",
            androidPackage = "com.google.android.youtube.tv",
            tizenAppId = "111299001912",
            webOsAppId = "youtube.leanback.v4",
            rokuChannelId = "837",
            vidaaAppId = "youtube",
            tvOsBundleId = "com.google.ios.youtube",
            vegaAppId = "com.amazon.kepler.youtube"
        ),
        AppShortcut(
            id = "smarttube",
            label = "SmartTube",
            iconKey = "smart_display",
            androidPackage = "com.teamsmart.videomanager.tv"
        ),
        AppShortcut(
            id = "netflix",
            label = "Netflix",
            iconKey = "movie",
            androidPackage = "com.netflix.ninja",
            tizenAppId = "3201907018807",
            webOsAppId = "netflix",
            rokuChannelId = "12",
            vidaaAppId = "netflix",
            tvOsBundleId = "com.netflix.Netflix",
            vegaAppId = "com.netflix.kepler"
        ),
        AppShortcut(
            id = "prime",
            label = "Prime Video",
            iconKey = "ondemand_video",
            androidPackage = "com.amazon.amazonvideo.livingroom",
            tizenAppId = "3201910019365",
            webOsAppId = "amazon",
            rokuChannelId = "13",
            vidaaAppId = "amazon",
            tvOsBundleId = "com.amazon.aiv.AIVApp",
            vegaAppId = "com.amazon.firebat"
        ),
        AppShortcut(
            id = "hotstar",
            label = "JioHotstar",
            iconKey = "live_tv",
            androidPackage = "in.startv.hotstar",
            tizenAppId = "3202006020991",
            webOsAppId = "hotstar",
            rokuChannelId = "593099",
            vidaaAppId = "hotstar",
            tvOsBundleId = "in.startv.hotstar.tv"
        ),
        AppShortcut(
            id = "settings",
            label = "Settings",
            iconKey = "settings",
            androidPackage = "com.android.tv.settings",
            tizenAppId = "org.tizen.tv.settings",
            webOsAppId = "com.palm.app.settings",
            rokuChannelId = "settings",
            vidaaAppId = "settings",
            tvOsBundleId = "com.apple.TVSettings",
            vegaAppId = "com.amazon.kepler.settings"
        )
    )

    fun forPlatform(platform: TvPlatform): List<AppShortcut> {
        if (platform == TvPlatform.UNKNOWN) return defaults
        return defaults.filter { it.targetFor(platform) != null }
    }
}

@Serializable
data class DiscoveredTv(
    val id: String,
    val name: String,
    val ip: String,
    val platform: TvPlatform,
    val controlPort: Int,
    val receiverPort: Int? = null,
    val macAddress: String? = null,
    val supportsReceiver8765: Boolean = false,
    val rawFingerprint: String = ""
)

interface TvControlDriver {
    val platform: TvPlatform
    val connectionState: StateFlow<DriverConnectionState>
    val capabilities: DriverCapabilities

    suspend fun connect(host: String, pairingSecret: String? = null): Result<Unit>
    suspend fun disconnect()
    suspend fun sendKey(key: RemoteKey, isLongPress: Boolean = false): Result<Unit>
    suspend fun sendPointer(dx: Float, dy: Float, action: PointerAction): Result<Unit>
    suspend fun sendText(
        text: String,
        mode: TextInputMode,
        activePackage: String? = null
    ): Result<Unit>

    suspend fun sendLiveDiff(previousText: String, nextText: String): Result<Unit>
    suspend fun launchApp(shortcut: AppShortcut): Result<Unit>
    suspend fun fetchInstalledApps(): List<AppShortcut> = emptyList()
    suspend fun fetchMacAddress(): String? = null
    suspend fun castMediaUrl(url: String, title: String, mimeType: String): Result<Unit>
}
