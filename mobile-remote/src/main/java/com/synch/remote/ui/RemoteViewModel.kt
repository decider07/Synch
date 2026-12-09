package com.synch.remote.ui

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
import android.widget.Toast
import com.synch.remote.drivers.DriverFactory
import com.synch.remote.drivers.HotspotTvDiscoveryEngine
import com.synch.remote.drivers.ReceiverWsClient
import com.synch.remote.drivers.RokuEcpDriver
import com.synch.remote.drivers.TvFingerprintProber
import com.synch.remote.drivers.WakeOnLanSender
import com.synch.remote.media.MediaServerForegroundService
import com.synch.remote.media.MirrorControllerHolder
import com.synch.remote.media.MirrorPreset
import com.synch.remote.media.MirrorSessionStatus
import com.synch.remote.media.ScreenMirrorForegroundService
import com.synch.remote.media.SharedMediaServerHolder
import com.synch.remote.shared.discovery.PlatformNetworkProbe
import com.synch.remote.shared.driver.AppShortcut
import com.synch.remote.shared.driver.DiscoveredTv
import com.synch.remote.shared.driver.DriverConnectionState
import com.synch.remote.shared.driver.PointerAction
import com.synch.remote.shared.driver.RemoteKey
import com.synch.remote.shared.driver.TextInputMode
import com.synch.remote.shared.driver.TvControlDriver
import com.synch.remote.shared.http.HttpRangeParser
import com.synch.remote.shared.protocol.AspectMode
import com.synch.remote.shared.protocol.CytvConstants
import com.synch.remote.shared.protocol.MediaControlAction
import com.synch.remote.shared.protocol.MediaKind
import com.synch.remote.shared.protocol.MediaQueueItem
import com.synch.remote.shared.protocol.MediaTransform
import com.synch.remote.shared.protocol.OverlayMode
import com.synch.remote.shared.protocol.TvPlatform
import com.synch.remote.shared.protocol.WsMessage
import com.synch.remote.shared.state.CanvasPoint
import com.synch.remote.shared.state.CanvasStroke
import com.synch.remote.shared.state.OverlayQueueTransformReducer
import com.synch.remote.shared.state.ReceiverUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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

data class PendingPinChallenge(
    val tv: DiscoveredTv,
    val manualMac: String? = null
)

data class PhoneUiState(
    val activeTab: RemoteTab = RemoteTab.REMOTE,
    val discoveredTvs: List<DiscoveredTv> = emptyList(),
    val isScanning: Boolean = false,
    val isProbingManualIp: Boolean = false,
    val manualProbeFailed: Boolean = false,
    val pendingPinChallenge: PendingPinChallenge? = null,
    val connectedTv: DiscoveredTv? = null,
    val driverState: DriverConnectionState = DriverConnectionState.DISCONNECTED,
    val receiverConnected: Boolean = false,
    val statusMessage: String = "Tap Scan to find TVs on hotspot or LAN",
    val trackpadSensitivity: Float = 1.4f,
    val isListeningVoice: Boolean = false,
    val liveTypeEnabled: Boolean = false,
    val textDraft: String = "",
    val shortcuts: List<AppShortcut> = emptyList(),
    val discoveredApps: List<AppShortcut> = emptyList(),
    val isFetchingApps: Boolean = false,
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
    private val prober = TvFingerprintProber(probe)
    private val discoveryEngine = HotspotTvDiscoveryEngine(probe, application, prober)
    private val receiverWs = ReceiverWsClient()
    private val reducer = OverlayQueueTransformReducer()

    private var activeDriver: TvControlDriver? = null
    private var connectJob: Job? = null
    private var heartbeatJob: Job? = null
    private var wakeJob: Job? = null
    private var liveTypeJob: Job? = null
    private var webBrowserLaunchedForSession = false
    private var previousLiveText = ""
    private var activeStrokeId: String? = null
    private var speechRecognizer: SpeechRecognizer? = null

    private val initialPinnedTv: DiscoveredTv? = if (store.pinnedIp.isNotBlank()) {
        DiscoveredTv(
            id = "${store.pinnedIp}:${store.pinnedPlatform}",
            name = store.pinnedName,
            ip = store.pinnedIp,
            platform = store.pinnedPlatform,
            controlPort = store.pinnedControlPort,
            receiverPort = if (store.pinnedSupportsReceiver) CytvConstants.RECEIVER_PORT else null,
            macAddress = store.pinnedMac,
            supportsReceiver8765 = store.pinnedSupportsReceiver
        )
    } else null

    private val _uiState = MutableStateFlow(
        PhoneUiState(
            shortcuts = store.getShortcuts(
                initialPinnedTv?.let { store.tvKey(it) },
                initialPinnedTv?.platform ?: TvPlatform.ANDROID_TV
            ),
            discoveredApps = store.getDiscoveredApps(initialPinnedTv?.let { store.tvKey(it) }),
            connectedTv = initialPinnedTv
        )
    )
    val uiState: StateFlow<PhoneUiState> = _uiState.asStateFlow()

    init {
        SharedMediaServerHolder.setAssets(application.assets)
        refreshLocalIp()
        initialPinnedTv?.let { cachedTv ->
            connectToTv(cachedTv, silent = true)
        }
        viewModelScope.launch {
            receiverWs.connected.collect { ok ->
                val webOk = SharedMediaServerHolder.instance.webClientCount.value > 0
                _uiState.update { it.copy(receiverConnected = ok || webOk) }
            }
        }
        viewModelScope.launch {
            SharedMediaServerHolder.instance.webClientCount.collect { count ->
                val wsOk = receiverWs.connected.value
                _uiState.update { it.copy(receiverConnected = wsOk || count > 0) }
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
            _uiState.update {
                it.copy(
                    isScanning = true,
                    discoveredTvs = emptyList(),
                    manualProbeFailed = false,
                    statusMessage = "Scanning hotspot & LAN..."
                )
            }
            val found = runCatching {
                discoveryEngine.scan { tv ->
                    _uiState.update { cur ->
                        val next = (cur.discoveredTvs.filterNot { it.ip == tv.ip } + tv)
                            .sortedByDescending { it.supportsReceiver8765 }
                        cur.copy(discoveredTvs = next)
                    }
                }
            }.getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    isScanning = false,
                    discoveredTvs = found,
                    statusMessage = if (found.isEmpty()) "No TVs auto-detected; enter IP manually" else "Found ${found.size} TV(s)"
                )
            }
        }
    }

    fun reconnectIfNeeded() {
        val tv = _uiState.value.connectedTv ?: initialPinnedTv ?: return
        if (connectJob?.isActive == true || wakeJob?.isActive == true) return
        if (activeDriver?.connectionState?.value == DriverConnectionState.CONNECTED) return
        connectToTv(tv, silent = true)
    }

    fun connectToTv(
        tv: DiscoveredTv,
        pairingSecret: String? = null,
        manualMac: String? = null,
        silent: Boolean = false
    ) {
        connectJob?.cancel()
        connectJob = viewModelScope.launch {
            wakeJob?.cancel()
            heartbeatJob?.cancel()
            webBrowserLaunchedForSession = false
            activeDriver?.disconnect()
            receiverWs.disconnect()

            val resolvedMac = manualMac?.trim()?.takeIf { it.isNotBlank() }?.lowercase()
                ?: tv.macAddress?.takeIf { it.isNotBlank() }?.lowercase()
                ?: store.getMacAddress(tv.ip)
                ?: if (store.pinnedIp == tv.ip) store.pinnedMac else null

            val tvWithMac = tv.copy(macAddress = resolvedMac)

            store.pinnedIp = tvWithMac.ip
            store.pinnedPlatform = tvWithMac.platform
            store.pinnedName = tvWithMac.name
            store.pinnedMac = resolvedMac
            if (resolvedMac != null) store.saveMacAddress(tvWithMac.ip, resolvedMac)
            store.pinnedControlPort = tvWithMac.controlPort
            store.pinnedSupportsReceiver = tvWithMac.supportsReceiver8765
            if (!pairingSecret.isNullOrBlank()) {
                store.savePairingSecret(tvWithMac.ip, pairingSecret)
            }

            val driver = DriverFactory.create(
                platform = tvWithMac.platform,
                context = getApplication(),
                onPairingSecret = { host, secret -> store.savePairingSecret(host, secret) },
                onModelNameReceived = { host, modelName ->
                    val display = if (modelName.startsWith("LG", ignoreCase = true)) {
                        modelName
                    } else {
                        "LG $modelName"
                    }
                    store.pinnedName = display
                    _uiState.update { cur ->
                        val curTv = cur.connectedTv
                        if (curTv?.ip == host) {
                            cur.copy(connectedTv = curTv.copy(name = display))
                        } else cur
                    }
                }
            )
            activeDriver = driver

            val tvKey = store.tvKey(tvWithMac)
            _uiState.update {
                it.copy(
                    connectedTv = tvWithMac,
                    manualProbeFailed = false,
                    shortcuts = store.getShortcuts(tvKey, tvWithMac.platform),
                    discoveredApps = store.getDiscoveredApps(tvKey),
                    driverState = DriverConnectionState.CONNECTING,
                    statusMessage = "Connecting ${tvWithMac.name} (${tvWithMac.platform.name})..."
                )
            }

            val secret = pairingSecret ?: store.getPairingSecret(tvWithMac.ip)
            val driverRes = driver.connect(tvWithMac.ip, secret)
            val wsRes = receiverWs.connect(tvWithMac.ip, tvWithMac.receiverPort ?: CytvConstants.RECEIVER_PORT)

            val needsPin = driver.connectionState.value == DriverConnectionState.PAIRING_REQUIRED &&
                pairingSecret.isNullOrBlank() &&
                tvWithMac.platform in setOf(TvPlatform.ANDROID_TV, TvPlatform.GOOGLE_TV, TvPlatform.VIDAA)

            _uiState.update {
                it.copy(
                    driverState = driver.connectionState.value,
                    receiverConnected = wsRes.isSuccess || SharedMediaServerHolder.instance.webClientCount.value > 0,
                    pendingPinChallenge = if (needsPin && !silent) PendingPinChallenge(tvWithMac, manualMac) else null,
                    statusMessage = when {
                        driverRes.isSuccess && wsRes.isSuccess -> "Connected (Control + Receiver :8765)"
                        driverRes.isSuccess -> "Connected (${tvWithMac.platform.name} native control)"
                        wsRes.isSuccess -> "Receiver :8765 connected (native control offline)"
                        needsPin -> "Enter pairing PIN shown on ${tvWithMac.name}"
                        silent -> if (!tvWithMac.macAddress.isNullOrBlank()) {
                            "${tvWithMac.name} offline (tap Power to wake)"
                        } else {
                            "${tvWithMac.name} offline"
                        }
                        else -> "Connection failed: ${driverRes.exceptionOrNull()?.message ?: "unreachable"}"
                    }
                )
            }

            if (driverRes.isSuccess) {
                if (!store.hasCachedApps(tvKey)) {
                    refreshInstalledApps(manual = false)
                }
                launch {
                    val capturedMac = runCatching { driver.fetchMacAddress() }.getOrNull()
                    if (!capturedMac.isNullOrBlank()) {
                        store.saveMacAddress(tvWithMac.ip, capturedMac)
                        store.pinnedMac = capturedMac
                        _uiState.update { cur ->
                            val curTv = cur.connectedTv
                            if (curTv?.ip == tvWithMac.ip) {
                                cur.copy(connectedTv = curTv.copy(macAddress = capturedMac))
                            } else cur
                        }
                    }
                }
            }
            startHeartbeatLoop(tvWithMac)
        }
    }

    private fun startHeartbeatLoop(tv: DiscoveredTv) {
        heartbeatJob?.cancel()
        heartbeatJob = viewModelScope.launch {
            while (true) {
                delay(12_000)
                if (_uiState.value.connectedTv?.ip != tv.ip) break
                if (receiverWs.connected.value) {
                    receiverWs.send(WsMessage.Ping(System.currentTimeMillis()))
                } else if (tv.supportsReceiver8765) {
                    receiverWs.connect(tv.ip, tv.receiverPort ?: CytvConstants.RECEIVER_PORT)
                }
                if (activeDriver?.connectionState?.value != DriverConnectionState.CONNECTED) {
                    val secret = store.getPairingSecret(tv.ip)
                    activeDriver?.connect(tv.ip, secret)?.onSuccess {
                        _uiState.update {
                            val wsUp = receiverWs.connected.value || SharedMediaServerHolder.instance.webClientCount.value > 0
                            it.copy(
                                driverState = DriverConnectionState.CONNECTED,
                                receiverConnected = wsUp,
                                statusMessage = if (wsUp) {
                                    "Connected (Control + Receiver :8765)"
                                } else {
                                    "Connected (${tv.platform.name} native control)"
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    fun probeAndConnectManualIp(
        ip: String,
        pairingSecret: String?,
        manualOsOverride: TvPlatform? = null,
        manualMac: String? = null,
        onConnected: () -> Unit = {}
    ) {
        val cleanIp = ip.trim()
        if (cleanIp.isBlank()) return
        viewModelScope.launch {
            if (manualOsOverride != null) {
                val tv = DiscoveredTv(
                    id = "$cleanIp:$manualOsOverride",
                    name = "${manualOsOverride.name.replace('_', ' ')} ($cleanIp)",
                    ip = cleanIp,
                    platform = manualOsOverride,
                    controlPort = CytvConstants.RECEIVER_PORT,
                    receiverPort = CytvConstants.RECEIVER_PORT,
                    macAddress = manualMac?.trim()?.takeIf { it.isNotBlank() }
                )
                connectToTv(tv, pairingSecret, manualMac)
                onConnected()
                return@launch
            }

            _uiState.update {
                it.copy(
                    isProbingManualIp = true,
                    manualProbeFailed = false,
                    statusMessage = "Auto-detecting TV OS @ $cleanIp..."
                )
            }
            val detected = prober.probeIp(cleanIp)
            _uiState.update { it.copy(isProbingManualIp = false) }
            if (detected != null) {
                connectToTv(detected, pairingSecret, manualMac)
                onConnected()
            } else {
                _uiState.update {
                    it.copy(
                        manualProbeFailed = true,
                        statusMessage = "Could not auto-detect OS at $cleanIp; choose OS override"
                    )
                }
            }
        }
    }

    fun pinManualIp(ip: String, platform: TvPlatform, pairingSecret: String?) {
        probeAndConnectManualIp(ip, pairingSecret, platform)
    }

    fun submitPairingPin(pin: String) {
        val challenge = _uiState.value.pendingPinChallenge ?: return
        _uiState.update { it.copy(pendingPinChallenge = null) }
        val cleanPin = pin.trim()
        if (cleanPin.isNotBlank()) {
            connectToTv(challenge.tv, pairingSecret = cleanPin, manualMac = challenge.manualMac)
        }
    }

    fun dismissPairingPin() {
        _uiState.update { it.copy(pendingPinChallenge = null) }
    }

    fun forgetConnection() {
        val currentIp = _uiState.value.connectedTv?.ip
        wakeJob?.cancel()
        heartbeatJob?.cancel()
        viewModelScope.launch {
            runCatching { activeDriver?.disconnect() }
            runCatching { receiverWs.disconnect() }
            activeDriver = null
            store.forgetConnection(currentIp)
            _uiState.update {
                it.copy(
                    connectedTv = null,
                    driverState = DriverConnectionState.DISCONNECTED,
                    receiverConnected = false,
                    manualProbeFailed = false,
                    discoveredApps = emptyList(),
                    shortcuts = com.synch.remote.shared.driver.DefaultAppShortcuts.forPlatform(TvPlatform.ANDROID_TV),
                    statusMessage = "Tap Scan to find TVs on hotspot or LAN"
                )
            }
        }
    }

    fun sendKey(key: RemoteKey, isLongPress: Boolean = false) {
        if (key == RemoteKey.POWER && _uiState.value.driverState != DriverConnectionState.CONNECTED) {
            handleOfflinePowerWake()
            return
        }
        viewModelScope.launch {
            activeDriver?.sendKey(key, isLongPress)?.onFailure { err ->
                _uiState.update { it.copy(statusMessage = err.message ?: "Key send failed") }
            }
        }
    }

    private fun handleOfflinePowerWake() {
        val tv = _uiState.value.connectedTv
        val mac = tv?.macAddress
            ?: tv?.let { store.getMacAddress(it.ip) }
            ?: store.pinnedMac

        if (tv == null || mac.isNullOrBlank()) {
            val msg = "Connect once while TV is on (or enter MAC) to enable Wake-on-LAN"
            _uiState.update { it.copy(statusMessage = msg) }
            Toast.makeText(getApplication(), msg, Toast.LENGTH_SHORT).show()
            return
        }

        wakeJob?.cancel()
        wakeJob = viewModelScope.launch {
            _uiState.update { it.copy(statusMessage = "Waking ${tv.name}...") }
            val wolRes = WakeOnLanSender.sendWakeOnLan(mac)
            if (wolRes.isFailure) {
                _uiState.update {
                    it.copy(statusMessage = "WoL failed: ${wolRes.exceptionOrNull()?.message ?: "invalid MAC"}")
                }
                return@launch
            }

            val secret = store.getPairingSecret(tv.ip)
            val driver = activeDriver ?: DriverFactory.create(
                platform = tv.platform,
                context = getApplication(),
                onPairingSecret = { host, s -> store.savePairingSecret(host, s) }
            ).also { activeDriver = it }

            var reconnected = false
            for (attempt in 1..10) {
                delay(1500)
                val res = driver.connect(tv.ip, secret)
                if (res.isSuccess) {
                    reconnected = true
                    val wsRes = receiverWs.connect(tv.ip, tv.receiverPort ?: CytvConstants.RECEIVER_PORT)
                    _uiState.update {
                        it.copy(
                            driverState = driver.connectionState.value,
                            receiverConnected = wsRes.isSuccess,
                            statusMessage = "Connected (${tv.name} woke up)"
                        )
                    }
                    if (!store.hasCachedApps(store.tvKey(tv))) {
                        refreshInstalledApps(manual = false)
                    }
                    startHeartbeatLoop(tv)
                    break
                }
            }
            if (!reconnected) {
                _uiState.update {
                    it.copy(statusMessage = "${tv.name} did not respond after WoL")
                }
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

    fun setLiveTypeEnabled(enabled: Boolean) {
        liveTypeJob?.cancel()
        previousLiveText = _uiState.value.textDraft
        _uiState.update { it.copy(liveTypeEnabled = enabled) }
    }

    fun onTextDraftChanged(next: String) {
        _uiState.update { it.copy(textDraft = next) }
        if (_uiState.value.liveTypeEnabled) {
            liveTypeJob?.cancel()
            liveTypeJob = viewModelScope.launch {
                delay(70)
                val prev = previousLiveText
                if (prev != next) {
                    previousLiveText = next
                    activeDriver?.sendLiveDiff(prev, next)
                }
            }
        }
    }

    fun clearTextDraft() {
        val prev = previousLiveText
        liveTypeJob?.cancel()
        previousLiveText = ""
        _uiState.update { it.copy(textDraft = "") }
        if (_uiState.value.liveTypeEnabled && prev.isNotEmpty()) {
            viewModelScope.launch {
                activeDriver?.sendLiveDiff(prev, "")
            }
        }
    }

    fun submitText() {
        val text = _uiState.value.textDraft
        if (text.isBlank()) {
            sendKey(RemoteKey.OK, false)
            return
        }
        viewModelScope.launch {
            if (_uiState.value.liveTypeEnabled) {
                liveTypeJob?.cancel()
                val prev = previousLiveText
                if (prev != text) {
                    previousLiveText = text
                    activeDriver?.sendLiveDiff(prev, text)
                }
                activeDriver?.sendKey(RemoteKey.OK, false)
            } else {
                activeDriver?.sendText(text, TextInputMode.ENTER_SUBMIT, null)
            }
        }
    }

    fun sendTvVoiceKey() {
        sendKey(RemoteKey.VOICE, false)
    }

    fun sendTextAction(mode: TextInputMode) {
        val text = _uiState.value.textDraft
        if (text.isBlank()) return
        viewModelScope.launch {
            activeDriver?.sendText(text, mode, null)
        }
    }

    fun startVoiceRecognition(onNeedSystemFallback: () -> Unit) {
        val ctx = getApplication<Application>()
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
        viewModelScope.launch {
            if (_uiState.value.liveTypeEnabled) {
                val prev = previousLiveText
                previousLiveText = query
                activeDriver?.sendLiveDiff(prev, query)
                activeDriver?.sendKey(RemoteKey.OK, false)
            } else {
                activeDriver?.sendText(query, TextInputMode.ENTER_SUBMIT, null)
            }
        }
    }

    fun launchApp(shortcut: AppShortcut) {
        viewModelScope.launch {
            activeDriver?.launchApp(shortcut)?.onFailure { err ->
                _uiState.update { it.copy(statusMessage = err.message ?: "App launch failed") }
            }
        }
    }

    private fun currentTvKey(): String? = _uiState.value.connectedTv?.let { store.tvKey(it) }

    fun refreshInstalledApps(manual: Boolean = true) {
        val driver = activeDriver ?: return
        val tv = _uiState.value.connectedTv ?: return
        val tvKey = store.tvKey(tv)
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isFetchingApps = true,
                    statusMessage = if (manual) "Refreshing installed apps on ${tv.name}..." else it.statusMessage
                )
            }
            val fetched = runCatching { driver.fetchInstalledApps() }.getOrDefault(emptyList())
            if (fetched.isNotEmpty()) {
                val previousApps = store.getDiscoveredApps(tvKey)
                val prevIds = previousApps.map { it.id }.toSet()
                val fetchedIds = fetched.map { it.id }.toSet()
                val addedCount = (fetchedIds - prevIds).size
                val removedCount = (prevIds - fetchedIds).size

                store.saveDiscoveredApps(tvKey, fetched)

                val nextShortcuts = if (store.hasCustomShortcuts(tvKey)) {
                    // Preserve user-pinned order & explicit deletions; prune uninstalled discovered apps, keep custom manual IDs
                    _uiState.value.shortcuts.filter { sc ->
                        sc.id in fetchedIds || !sc.id.startsWith("${tv.platform.name.lowercase()}_") &&
                            !sc.id.startsWith("android_") && !sc.id.startsWith("tizen_") &&
                            !sc.id.startsWith("webos_") && !sc.id.startsWith("roku_")
                    }
                } else {
                    pickTopShortcuts(fetched)
                }
                store.saveShortcuts(tvKey, nextShortcuts)

                val feedback = when {
                    !manual -> _uiState.value.statusMessage
                    addedCount > 0 || removedCount > 0 -> "Updated apps (${fetched.size} installed)"
                    else -> "No new apps found (${fetched.size} installed)"
                }
                _uiState.update {
                    it.copy(
                        discoveredApps = fetched,
                        shortcuts = nextShortcuts,
                        isFetchingApps = false,
                        statusMessage = feedback
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isFetchingApps = false,
                        statusMessage = if (manual) "TV did not return installed apps" else it.statusMessage
                    )
                }
            }
        }
    }

    private fun pickTopShortcuts(apps: List<AppShortcut>): List<AppShortcut> {
        val preferred = listOf("YouTube", "Netflix", "Prime Video", "JioHotstar", "Disney+", "Settings")
        val ordered = mutableListOf<AppShortcut>()
        preferred.forEach { name ->
            apps.firstOrNull { it.label.equals(name, ignoreCase = true) }?.let { ordered += it }
        }
        apps.forEach { app ->
            if (ordered.size < 6 && ordered.none { it.id == app.id }) ordered += app
        }
        return ordered.take(6)
    }

    fun addOrUpdateShortcut(shortcut: AppShortcut) {
        val tvKey = currentTvKey()
        val updated = (_uiState.value.shortcuts.filterNot { it.id == shortcut.id } + shortcut)
        store.saveShortcuts(tvKey, updated)
        _uiState.update { it.copy(shortcuts = updated) }
    }

    fun toggleShortcut(shortcut: AppShortcut) {
        val current = _uiState.value.shortcuts
        if (current.any { it.id == shortcut.id }) {
            removeShortcut(shortcut.id)
        } else {
            addOrUpdateShortcut(shortcut)
        }
    }

    fun removeShortcut(id: String) {
        val tvKey = currentTvKey()
        val updated = _uiState.value.shortcuts.filterNot { it.id == id }
        store.saveShortcuts(tvKey, updated)
        _uiState.update { it.copy(shortcuts = updated) }
    }

    // --- Drawing Canvas & Laser Pointer ---

    fun setBrushColor(hex: String) = _uiState.update { it.copy(brushColorHex = hex, isEraser = false) }
    fun setBrushWidth(width: Float) = _uiState.update { it.copy(brushWidthPx = width) }
    fun toggleEraser() = _uiState.update { it.copy(isEraser = !it.isEraser) }

    fun toggleLaser(enabled: Boolean) {
        if (enabled) ensureWebReceiverReadyIfNeeded()
        _uiState.update { it.copy(laserEnabled = enabled) }
        dispatchWs(
            if (enabled) WsMessage.OpenOverlay(OverlayMode.LASER)
            else WsMessage.LaserMove(0.5f, 0.5f, visible = false)
        )
    }

    fun onCanvasDown(nx: Float, ny: Float) {
        ensureWebReceiverReadyIfNeeded()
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
        ensureWebReceiverReadyIfNeeded()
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
        ensureWebReceiverReadyIfNeeded()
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

    private fun ensureWebReceiverReadyIfNeeded() {
        val tv = _uiState.value.connectedTv ?: return
        if (tv.platform != TvPlatform.TIZEN && tv.platform != TvPlatform.WEBOS) return
        ensureMediaServerStarted()
        if (SharedMediaServerHolder.instance.webClientCount.value == 0 && !webBrowserLaunchedForSession) {
            webBrowserLaunchedForSession = true
            val receiverUrl = "http://${_uiState.value.localPhoneIp}:${CytvConstants.MEDIA_SERVER_PORT}/receiver"
            viewModelScope.launch {
                activeDriver?.openBrowserUrl(receiverUrl)
            }
        }
    }

    private fun dispatchWs(msg: WsMessage) {
        _uiState.update { it.copy(receiverState = reducer.reduce(it.receiverState, msg)) }
        viewModelScope.launch {
            receiverWs.send(msg)
            SharedMediaServerHolder.instance.broadcastWs(msg)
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
