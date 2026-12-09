package com.synch.remote.shared.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object CytvConstants {
    const val RECEIVER_PORT: Int = 8765
    const val MEDIA_SERVER_PORT: Int = 8080
    const val UDP_DISCOVERY_MAGIC: String = "CYTV_DISCOVER_V1"
    const val UDP_HELLO_PREFIX: String = "CYTV_HELLO_V1|"

    const val ANDROID_GTV_PAIRING_PORT: Int = 6467
    const val ANDROID_GTV_CONTROL_PORT: Int = 6466
    const val ANDROID_ADB_PORT: Int = 5555
    const val TIZEN_WS_PORT: Int = 8001
    const val TIZEN_WSS_PORT: Int = 8002
    const val WEBOS_WS_PORT: Int = 3000
    const val WEBOS_WSS_PORT: Int = 3001
    const val ROKU_ECP_PORT: Int = 8060
    const val VIDAA_MQTT_PORT: Int = 36669
    const val TVOS_AIRPLAY_PORT: Int = 7000
}

@Serializable
enum class TvPlatform {
    ANDROID_TV,
    GOOGLE_TV,
    FIRE_OS,
    VEGA_OS,
    TIZEN,
    WEBOS,
    ROKU,
    VIDAA,
    TVOS,
    UNKNOWN
}

@Serializable
enum class OverlayMode {
    NONE,
    CANVAS,
    LASER,
    MEDIA,
    MIRROR
}

@Serializable
enum class MediaKind {
    PHOTO,
    VIDEO,
    AUDIO
}

@Serializable
enum class AspectMode {
    FIT,
    FILL,
    STRETCH,
    RATIO_16_9,
    RATIO_4_3,
    RATIO_21_9,
    RATIO_1_1,
    RATIO_9_16;

    fun next(): AspectMode {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

@Serializable
enum class MediaControlAction {
    PLAY_PAUSE,
    NEXT,
    PREV,
    SEEK_FORWARD,
    SEEK_BACK,
    TOGGLE_SLIDESHOW,
    ROTATE_CW,
    CYCLE_ASPECT
}

@Serializable
data class MediaTransform(
    val rotationDegrees: Int = 0,
    val aspectMode: AspectMode = AspectMode.FIT
) {
    fun normalized(): MediaTransform {
        val snapped = when (((rotationDegrees % 360) + 360) % 360) {
            in 45 until 135 -> 90
            in 135 until 225 -> 180
            in 225 until 315 -> 270
            else -> 0
        }
        return copy(rotationDegrees = snapped)
    }

    fun rotateCw(): MediaTransform = copy(rotationDegrees = (normalized().rotationDegrees + 90) % 360)

    fun cycleAspect(): MediaTransform = copy(aspectMode = aspectMode.next())
}

@Serializable
data class MediaQueueItem(
    val url: String,
    val title: String,
    val mimeType: String,
    val kind: MediaKind,
    val durationMs: Long? = null
)

@Serializable
data class ReceiverStatus(
    val deviceName: String,
    val platform: TvPlatform,
    val appVersion: String = "1.0.0",
    val overlayMode: OverlayMode = OverlayMode.NONE,
    val receiverPort: Int = CytvConstants.RECEIVER_PORT,
    val supportsSystemOverlay: Boolean = false,
    val activeQueueSize: Int = 0,
    val activeQueueIndex: Int = 0,
    val transform: MediaTransform = MediaTransform(),
    val isPlaying: Boolean = false
)

@Serializable
sealed class WsMessage {
    @Serializable
    @SerialName("Ping")
    data class Ping(val timestampMs: Long = 0L) : WsMessage()

    @Serializable
    @SerialName("Pong")
    data class Pong(val status: ReceiverStatus) : WsMessage()

    @Serializable
    @SerialName("OpenOverlay")
    data class OpenOverlay(val mode: OverlayMode) : WsMessage()

    @Serializable
    @SerialName("CloseOverlay")
    data object CloseOverlay : WsMessage()

    @Serializable
    @SerialName("DrawStrokeStart")
    data class DrawStrokeStart(
        val strokeId: String,
        val x: Float,
        val y: Float,
        val colorHex: String,
        val widthPx: Float,
        val isEraser: Boolean = false
    ) : WsMessage()

    @Serializable
    @SerialName("DrawStrokeMove")
    data class DrawStrokeMove(
        val strokeId: String,
        val x: Float,
        val y: Float
    ) : WsMessage()

    @Serializable
    @SerialName("DrawStrokeEnd")
    data class DrawStrokeEnd(val strokeId: String) : WsMessage()

    @Serializable
    @SerialName("CanvasUndo")
    data object CanvasUndo : WsMessage()

    @Serializable
    @SerialName("CanvasClear")
    data object CanvasClear : WsMessage()

    @Serializable
    @SerialName("LaserMove")
    data class LaserMove(
        val x: Float,
        val y: Float,
        val visible: Boolean = true,
        val colorHex: String = "#FF2D55"
    ) : WsMessage()

    @Serializable
    @SerialName("MediaShowPhoto")
    data class MediaShowPhoto(
        val urls: List<String>,
        val startIndex: Int = 0,
        val slideshowIntervalSec: Int = 5,
        val kenBurnsEnabled: Boolean = true
    ) : WsMessage()

    @Serializable
    @SerialName("MediaPlayQueue")
    data class MediaPlayQueue(
        val items: List<MediaQueueItem>,
        val startIndex: Int = 0,
        val loopQueue: Boolean = false
    ) : WsMessage()

    @Serializable
    @SerialName("MediaSetTransform")
    data class MediaSetTransform(
        val rotationDegrees: Int = 0,
        val aspectMode: AspectMode = AspectMode.FIT
    ) : WsMessage()

    @Serializable
    @SerialName("MediaControl")
    data class MediaControl(val action: MediaControlAction) : WsMessage()

    @Serializable
    @SerialName("MirrorStart")
    data class MirrorStart(
        val streamUrl: String,
        val width: Int = 1280,
        val height: Int = 720,
        val fps: Int = 20,
        val jpegQuality: Int = 72,
        val audioStreamUrl: String? = null,
        val audioSampleRateHz: Int = 44100,
        val audioChannels: Int = 2
    ) : WsMessage()

    @Serializable
    @SerialName("MirrorStop")
    data object MirrorStop : WsMessage()
}

object CytvProtocolCodec {
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "type"
    }

    fun encode(message: WsMessage): String = json.encodeToString(message)

    fun decode(raw: String): WsMessage = json.decodeFromString(raw)

    fun encodeDiscoveryHello(status: ReceiverStatus): String =
        CytvConstants.UDP_HELLO_PREFIX + json.encodeToString(status)

    fun parseDiscoveryHello(packet: String): ReceiverStatus? {
        if (!packet.startsWith(CytvConstants.UDP_HELLO_PREFIX)) return null
        val payload = packet.removePrefix(CytvConstants.UDP_HELLO_PREFIX).trim()
        return runCatching { json.decodeFromString<ReceiverStatus>(payload) }.getOrNull()
    }
}
