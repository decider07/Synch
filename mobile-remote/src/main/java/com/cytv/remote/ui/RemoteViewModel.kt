package com.cytv.remote.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cytv.remote.drivers.DriverFactory
import com.cytv.remote.drivers.HotspotTvDiscoveryEngine
import com.cytv.remote.drivers.ReceiverWsClient
import com.cytv.remote.drivers.RokuEcpDriver
import com.cytv.remote.media.MediaServerForegroundService
import com.cytv.remote.media.MirrorControllerHolder
import com.cytv.remote.media.MirrorPreset
import com.cytv.remote.media.MirrorSessionStatus
import com.cytv.remote.media.ScreenMirrorForegroundService
import com.cytv.remote.media.SharedMediaServerHolder
import com.cytv.remote.shared.discovery.PlatformNetworkProbe
import com.cytv.remote.shared.driver.AppShortcut
import com.cytv.remote.shared.driver.DiscoveredTv
import com.cytv.remote.shared.driver.DriverConnectionState
import com.cytv.remote.shared.driver.PointerAction
import com.cytv.remote.shared.driver.RemoteKey
import com.cytv.remote.shared.driver.TextInputMode
import com.cytv.remote.shared.driver.TvControlDriver
import com.cytv.remote.shared.driver.VoiceTargetMode
import com.cytv.remote.shared.http.HttpRangeParser
import com.cytv.remote.shared.protocol.AspectMode
import com.cytv.remote.shared.protocol.CytvConstants
import com.cytv.remote.shared.protocol.MediaControlAction
import com.cytv.remote.shared.protocol.MediaKind
import com.cytv.remote.shared.protocol.MediaQueueItem
import com.cytv.remote.shared.protocol.MediaTransform
import com.cytv.remote.shared.protocol.OverlayMode
import com.cytv.remote.shared.protocol.TvPlatform
import com.cytv.remote.shared.protocol.WsMessage
import com.cytv.remote.shared.state.CanvasPoint
import com.cytv.remote.shared.state.CanvasStroke
import com.cytv.remote.shared.state.OverlayQueueTransformReducer
import com.cytv.remote.shared.state.ReceiverUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

enum class RemoteTab {
    REMOTE,
    CANVAS,
    MEDIA
}

data class PhoneUiState(
    val activeTab: RemoteTab = RemoteTab.REMOTE,
    val discoveredTvs: List<DiscoveredTv> = emptyList(),
    val isScanning: Boolean = false,
    val connectedTv: DiscoveredTv? = null,
    val driverState: DriverConnectionState = DriverConnectionState.DISCONNECTED,
    val receiverConnected: Boolean = false,
    val statusMessage: String = "Tap Scan to find TVs on hotspot or LAN",
    val trackpadSensitivity: Float = 1.4f,
    val voiceMode: VoiceTargetMode = VoiceTargetMode.ACTIVE_APP,
    val isListeningVoice: Boolean = false,
    val liveTypeEnabled: Boolean = false,
    val textDraft: String = "",
    val shortcuts: List<AppShortcut> = emptyList(),
    val receiverState: ReceiverUiState = ReceiverUiState(),
    val brushColorHex: String = "#38BDF8",
    val brushWidthPx: Float = 10f,
    val isEraser: Boolean = false,
    val laserEnabled: Boolean = false,
    val localPhoneIp: String = "192.168.43.1",
    val mirrorPreset: MirrorPreset = MirrorPreset.BALANCED_720P,
    val mirrorAudioEnabled: Boolean = true,
    val mirrorStatus: MirrorSessionStatus = MirrorSessionStatus()
)

class RemoteViewModel(application: Application) : AndroidViewModel(application) {

    private val store = PinnedTvStore(application)
    private val probe = PlatformNetworkProbe()
    private val discoveryEngine = HotspotTvDiscoveryEngine(probe)
    private val receiverWs = ReceiverWsClient()
    private val reducer = OverlayQueueTransformReducer()

    private var activeDriver: TvControlDriver? = null
    private var previousLiveText = ""
    private var activeStrokeId: String? = null
    private var speechRecognizer: SpeechRecognizer? = null

    private val _uiState = MutableStateFlow(
        PhoneUiState(
            shortcuts = store.getShortcuts(),
            connectedTv = if (store.pinnedIp.isNotBlank()) {
                DiscoveredTv(
                    id = "${store.pinnedIp}:${store.pinnedPlatform}",
                    name = store.pinnedName,
                    ip = store.pinnedIp,
                    platform = store.pinnedPlatform,
                    controlPort = CytvConstants.RECEIVER_PORT
                )
            } else null
        )
    )
    val uiState: StateFlow<PhoneUiState> = _uiState.asStateFlow()

    init {
        refreshLocalIp()
        viewModelScope.launch {
            receiverWs.connected.collect { ok ->
                _uiState.update { it.copy(receiverConnected = ok) }
            }
        }
        viewModelScope.launch {
            var wasMirroring = false
            MirrorControllerHolder.status.collect { ms ->
                _uiState.update { it.copy(mirrorStatus = ms) }
                if (wasMirroring && !ms.isMirroring && _uiState.value.receiverState.overlayMode == OverlayMode.MIRROR) {
                    dispatchWs(WsMessage.MirrorStop)
                }
                wasMirroring = ms.isMirroring
            }
        }
    }

    fun selectTab(tab: RemoteTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun refreshLocalIp() {
        viewModelScope.launch {
            val subnets = probe.listHotspotAndLanSubnets()
            val best = subnets.firstOrNull { it.isLikelyHotspot } ?: subnets.firstOrNull()
            if (best != null) {
                _uiState.update { it.copy(localPhoneIp = best.ipAddress) }
            }
        }
    }

    fun scanForTvs() {
        viewModelScope.launch {
            _uiState.update { it.copy(isScanning = true, statusMessage = "Scanning hotspot & ARP peers...") }
            val found = runCatching { discoveryEngine.scan() }.getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    isScanning = false,
                    discoveredTvs = found,
                    statusMessage = if (found.isEmpty()) "No TVs auto-detected; pin IP manually" else "Found ${found.size} TV(s)"
                )
            }
        }
    }

    fun connectToTv(tv: DiscoveredTv, pairingSecret: String? = null) {
        viewModelScope.launch {
            activeDriver?.disconnect()
            receiverWs.disconnect()

            store.pinnedIp = tv.ip
            store.pinnedPlatform = tv.platform
            store.pinnedName = tv.name
            if (!pairingSecret.isNullOrBlank()) {
                store.savePairingSecret(tv.ip, pairingSecret)
            }

            val driver = DriverFactory.create(
                platform = tv.platform,
                context = getApplication(),
                onPairingSecret = { host, secret -> store.savePairingSecret(host, secret) }
            )
            activeDriver = driver

            _uiState.update {
                it.copy(
                    connectedTv = tv,
                    driverState = DriverConnectionState.CONNECTING,
                    statusMessage = "Connecting ${tv.platform.name} @ ${tv.ip}..."
                )
            }

            val secret = pairingSecret ?: store.getPairingSecret(tv.ip)
            val driverRes = driver.connect(tv.ip, secret)
            val wsRes = receiverWs.connect(tv.ip, tv.receiverPort ?: CytvConstants.RECEIVER_PORT)

            _uiState.update {
                it.copy(
                    driverState = driver.connectionState.value,
                    receiverConnected = wsRes.isSuccess,
                    statusMessage = when {
                        driverRes.isSuccess && wsRes.isSuccess -> "Connected (Control + Receiver :8765)"
                        driverRes.isSuccess -> "Connected (${tv.platform.name} native control)"
                        wsRes.isSuccess -> "Receiver :8765 connected (native control offline)"
                        else -> "Connection failed: ${driverRes.exceptionOrNull()?.message ?: "unreachable"}"
                    }
                )
            }
        }
    }

    fun pinManualIp(ip: String, platform: TvPlatform, pairingSecret: String?) {
        val tv = DiscoveredTv(
            id = "$ip:$platform",
            name = "Pinned ${platform.name}",
            ip = ip.trim(),
            platform = platform,
            controlPort = CytvConstants.RECEIVER_PORT,
            receiverPort = CytvConstants.RECEIVER_PORT
        )
        connectToTv(tv, pairingSecret)
    }

    fun sendKey(key: RemoteKey, isLongPress: Boolean = false) {
        viewModelScope.launch {
            activeDriver?.sendKey(key, isLongPress)?.onFailure { err ->
                _uiState.update { it.copy(statusMessage = err.message ?: "Key send failed") }
            }
        }
    }

    fun sendPointer(dx: Float, dy: Float, action: PointerAction) {
        viewModelScope.launch {
            val scaledDx = dx * _uiState.value.trackpadSensitivity
            val scaledDy = dy * _uiState.value.trackpadSensitivity
            activeDriver?.sendPointer(scaledDx, scaledDy, action)
        }
    }

    fun setTrackpadSensitivity(value: Float) {
        _uiState.update { it.copy(trackpadSensitivity = value.coerceIn(0.4f, 3.5f)) }
    }

    fun setVoiceMode(mode: VoiceTargetMode) {
        _uiState.update { it.copy(voiceMode = mode) }
    }

    fun setLiveTypeEnabled(enabled: Boolean) {
        previousLiveText = _uiState.value.textDraft
        _uiState.update { it.copy(liveTypeEnabled = enabled) }
    }

    fun onTextDraftChanged(next: String) {
        val prev = previousLiveText
        _uiState.update { it.copy(textDraft = next) }
        if (_uiState.value.liveTypeEnabled) {
            previousLiveText = next
            viewModelScope.launch {
                activeDriver?.sendLiveDiff(prev, next)
            }
        }
    }

    fun sendTextAction(mode: TextInputMode) {
        val text = _uiState.value.textDraft
        if (text.isBlank()) return
        val pkgHint = if (_uiState.value.voiceMode == VoiceTargetMode.SMARTTUBE_DIRECT) {
            "com.teamsmart.videomanager.tv"
        } else null
        viewModelScope.launch {
            activeDriver?.sendText(text, mode, pkgHint)
        }
    }

    fun startVoiceRecognition(onNeedSystemFallback: () -> Unit) {
        val ctx = getApplication<Application>()
        if (_uiState.value.voiceMode == VoiceTargetMode.PLATFORM_VOICE) {
            sendKey(RemoteKey.VOICE, false)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            onNeedSystemFallback()
            return
        }
        speechRecognizer?.destroy()
        val recognizer = SpeechRecognizer.createSpeechRecognizer(ctx).also { speechRecognizer = it }
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _uiState.update { it.copy(isListeningVoice = true) }
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                _uiState.update { it.copy(isListeningVoice = false) }
            }
            override fun onError(error: Int) {
                _uiState.update { it.copy(isListeningVoice = false, statusMessage = "Voice error $error") }
                onNeedSystemFallback()
            }
            override fun onResults(results: Bundle?) {
                _uiState.update { it.copy(isListeningVoice = false) }
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!spoken.isNullOrBlank()) {
                    handleSpokenVoiceQuery(spoken)
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        recognizer.startListening(intent)
    }

    fun handleSpokenVoiceQuery(query: String) {
        _uiState.update { it.copy(textDraft = query) }
        val pkgHint = when (_uiState.value.voiceMode) {
            VoiceTargetMode.SMARTTUBE_DIRECT -> "com.teamsmart.videomanager.tv"
            VoiceTargetMode.ACTIVE_APP -> null
            VoiceTargetMode.PLATFORM_VOICE -> null
        }
        viewModelScope.launch {
            activeDriver?.sendText(query, TextInputMode.APP_DIRECT_SEARCH, pkgHint)
        }
    }

    fun launchApp(shortcut: AppShortcut) {
        viewModelScope.launch {
            activeDriver?.launchApp(shortcut)?.onFailure { err ->
                _uiState.update { it.copy(statusMessage = err.message ?: "App launch failed") }
            }
        }
    }

    fun addOrUpdateShortcut(shortcut: AppShortcut) {
        val updated = (_uiState.value.shortcuts.filterNot { it.id == shortcut.id } + shortcut)
        store.saveShortcuts(updated)
        _uiState.update { it.copy(shortcuts = updated) }
    }

    fun removeShortcut(id: String) {
        val updated = _uiState.value.shortcuts.filterNot { it.id == id }
        store.saveShortcuts(updated)
        _uiState.update { it.copy(shortcuts = updated) }
    }

    // --- Drawing Canvas & Laser Pointer ---

    fun setBrushColor(hex: String) = _uiState.update { it.copy(brushColorHex = hex, isEraser = false) }
    fun setBrushWidth(width: Float) = _uiState.update { it.copy(brushWidthPx = width) }
    fun toggleEraser() = _uiState.update { it.copy(isEraser = !it.isEraser) }

    fun toggleLaser(enabled: Boolean) {
        _uiState.update { it.copy(laserEnabled = enabled) }
        dispatchWs(
            if (enabled) WsMessage.OpenOverlay(OverlayMode.LASER)
            else WsMessage.LaserMove(0.5f, 0.5f, visible = false)
        )
    }

    fun onCanvasDown(nx: Float, ny: Float) {
        val state = _uiState.value
        if (state.laserEnabled) {
            dispatchWs(WsMessage.LaserMove(nx, ny, visible = true))
            return
        }
        val strokeId = UUID.randomUUID().toString().take(8)
        activeStrokeId = strokeId
        dispatchWs(
            WsMessage.DrawStrokeStart(
                strokeId = strokeId,
                x = nx,
                y = ny,
                colorHex = state.brushColorHex,
                widthPx = state.brushWidthPx,
                isEraser = state.isEraser
            )
        )
    }

    fun onCanvasMove(nx: Float, ny: Float) {
        if (_uiState.value.laserEnabled) {
            dispatchWs(WsMessage.LaserMove(nx, ny, visible = true))
            return
        }
        val strokeId = activeStrokeId ?: return
        dispatchWs(WsMessage.DrawStrokeMove(strokeId, nx, ny))
    }

    fun onCanvasUp() {
        if (_uiState.value.laserEnabled) {
            dispatchWs(WsMessage.LaserMove(0.5f, 0.5f, visible = false))
            return
        }
        val strokeId = activeStrokeId ?: return
        activeStrokeId = null
        dispatchWs(WsMessage.DrawStrokeEnd(strokeId))
    }

    fun canvasUndo() = dispatchWs(WsMessage.CanvasUndo)
    fun canvasClear() = dispatchWs(WsMessage.CanvasClear)
    fun closeTvOverlay() = dispatchWs(WsMessage.CloseOverlay)

    fun html5FallbackUrl(): String {
        val tvIp = _uiState.value.connectedTv?.ip ?: "<tv-ip>"
        return "http://$tvIp:${CytvConstants.RECEIVER_PORT}/canvas"
    }

    // --- Ordered Media Drop & Transforms ---

    fun enqueuePickedUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        ensureMediaServerStarted()
        val ctx = getApplication<Application>()
        val resolver = ctx.contentResolver
        val phoneIp = _uiState.value.localPhoneIp

        val newItems = uris.mapNotNull { uri ->
            val (name, size) = queryDisplayNameAndSize(resolver, uri)
            val mime = resolver.getType(uri) ?: HttpRangeParser.guessMimeType(name)
            val entry = SharedMediaServerHolder.instance.registerContentUri(resolver, uri, name, mime, size)
            val url = "http://$phoneIp:${CytvConstants.MEDIA_SERVER_PORT}/media/${entry.id}"
            MediaQueueItem(url = url, title = name, mimeType = mime, kind = entry.kind)
        }

        val currentQueue = _uiState.value.receiverState.queue + newItems
        val msg = WsMessage.MediaPlayQueue(
            items = currentQueue,
            startIndex = _uiState.value.receiverState.currentIndex.coerceIn(0, (currentQueue.size - 1).coerceAtLeast(0)),
            loopQueue = _uiState.value.receiverState.loopQueue
        )
        dispatchWs(msg)
    }

    fun castCurrentQueue() {
        ensureMediaServerStarted()
        val st = _uiState.value.receiverState
        if (st.queue.isEmpty()) return
        val driver = activeDriver
        if (driver?.capabilities?.supportsZeroInstallMediaCast == true && !_uiState.value.receiverConnected) {
            val item = st.currentItem ?: return
            viewModelScope.launch { driver.castMediaUrl(item.url, item.title, item.mimeType) }
            return
        }
        if (driver is RokuEcpDriver && !_uiState.value.receiverConnected) {
            viewModelScope.launch { driver.launchDevReceiver() }
        }
        dispatchWs(WsMessage.MediaPlayQueue(st.queue, st.currentIndex, st.loopQueue))
    }

    fun moveQueueItem(index: Int, delta: Int) {
        val target = index + delta
        val updated = reducer.reorderQueue(_uiState.value.receiverState, index, target)
        _uiState.update { it.copy(receiverState = updated) }
        dispatchWs(WsMessage.MediaPlayQueue(updated.queue, updated.currentIndex, updated.loopQueue))
    }

    fun removeQueueItem(index: Int) {
        val updated = reducer.removeFromQueue(_uiState.value.receiverState, index)
        _uiState.update { it.copy(receiverState = updated) }
        if (updated.queue.isNotEmpty()) {
            dispatchWs(WsMessage.MediaPlayQueue(updated.queue, updated.currentIndex, updated.loopQueue))
        } else {
            dispatchWs(WsMessage.CloseOverlay)
        }
    }

    fun jumpToQueueIndex(index: Int) {
        val st = _uiState.value.receiverState
        if (index !in st.queue.indices) return
        dispatchWs(WsMessage.MediaPlayQueue(st.queue, index, st.loopQueue))
    }

    fun toggleLoopQueue() {
        val st = _uiState.value.receiverState
        dispatchWs(WsMessage.MediaPlayQueue(st.queue, st.currentIndex, !st.loopQueue))
    }

    fun setTransform(rotationDegrees: Int, aspectMode: AspectMode) {
        dispatchWs(WsMessage.MediaSetTransform(rotationDegrees, aspectMode))
    }

    fun rotateCw() {
        val next = _uiState.value.receiverState.transform.rotateCw()
        setTransform(next.rotationDegrees, next.aspectMode)
    }

    fun sendMediaControl(action: MediaControlAction) {
        dispatchWs(WsMessage.MediaControl(action))
    }

    // --- Screen Mirroring / Live Screen Cast ---

    fun setMirrorPreset(preset: MirrorPreset) {
        _uiState.update { it.copy(mirrorPreset = preset) }
    }

    fun setMirrorAudioEnabled(enabled: Boolean) {
        _uiState.update { it.copy(mirrorAudioEnabled = enabled) }
    }

    fun mirrorStreamUrl(): String =
        "http://${_uiState.value.localPhoneIp}:${CytvConstants.MEDIA_SERVER_PORT}/mirror/stream.mjpeg"

    fun mirrorAudioUrl(): String =
        "http://${_uiState.value.localPhoneIp}:${CytvConstants.MEDIA_SERVER_PORT}/mirror/audio.pcm"

    fun mirrorBrowserUrl(): String =
        "http://${_uiState.value.localPhoneIp}:${CytvConstants.MEDIA_SERVER_PORT}/mirror"

    fun onScreenCaptureResult(resultCode: Int, data: Intent?) {
        if (resultCode != android.app.Activity.RESULT_OK || data == null) {
            _uiState.update { it.copy(statusMessage = "Screen capture permission cancelled") }
            return
        }
        ensureMediaServerStarted()
        val preset = _uiState.value.mirrorPreset
        val wantAudio = _uiState.value.mirrorAudioEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        MirrorControllerHolder.setPendingProjection(resultCode, data, preset, wantAudio)

        val ctx = getApplication<Application>()
        val svcIntent = Intent(ctx, ScreenMirrorForegroundService::class.java).apply {
            action = ScreenMirrorForegroundService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(svcIntent)
        } else {
            ctx.startService(svcIntent)
        }

        val streamUrl = mirrorStreamUrl()
        val audioUrl = if (wantAudio) mirrorAudioUrl() else null
        val driver = activeDriver
        if (driver is RokuEcpDriver && !_uiState.value.receiverConnected) {
            viewModelScope.launch { driver.launchDevReceiver() }
        }
        dispatchWs(
            WsMessage.MirrorStart(
                streamUrl = streamUrl,
                width = preset.maxLongEdge,
                height = (preset.maxLongEdge * 9) / 16,
                fps = preset.fps,
                jpegQuality = preset.jpegQuality,
                audioStreamUrl = audioUrl,
                audioSampleRateHz = ScreenMirrorForegroundService.AUDIO_SAMPLE_RATE_HZ,
                audioChannels = ScreenMirrorForegroundService.AUDIO_CHANNELS
            )
        )
        _uiState.update { it.copy(statusMessage = "Mirroring screen${if (audioUrl != null) " + audio" else ""} -> $streamUrl") }
    }

    fun stopScreenMirror() {
        ScreenMirrorForegroundService.stop(getApplication())
        dispatchWs(WsMessage.MirrorStop)
        _uiState.update { it.copy(statusMessage = "Screen mirroring stopped") }
    }

    private fun dispatchWs(msg: WsMessage) {
        _uiState.update { it.copy(receiverState = reducer.reduce(it.receiverState, msg)) }
        viewModelScope.launch {
            receiverWs.send(msg)
        }
    }

    private fun ensureMediaServerStarted() {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, MediaServerForegroundService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(intent)
        } else {
            ctx.startService(intent)
        }
    }

    private fun queryDisplayNameAndSize(resolver: android.content.ContentResolver, uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment ?: "media_${System.currentTimeMillis()}"
        var size = 0L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nIdx >= 0 && !c.isNull(nIdx)) name = c.getString(nIdx)
                if (sIdx >= 0 && !c.isNull(sIdx)) size = c.getLong(sIdx)
            }
        }
        if (size <= 0L) {
            size = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length }?.takeIf { it > 0 } ?: 0L
        }
        return name to size
    }

    override fun onCleared() {
        speechRecognizer?.destroy()
        super.onCleared()
    }
}
