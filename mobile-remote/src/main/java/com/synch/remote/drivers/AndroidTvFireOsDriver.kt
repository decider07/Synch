package com.synch.remote.drivers

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.util.Base64
import android.util.Log
import com.synch.remote.shared.driver.AppShortcut
import com.synch.remote.shared.driver.DriverCapabilities
import com.synch.remote.shared.driver.DriverConnectionState
import com.synch.remote.shared.driver.PointerAction
import com.synch.remote.shared.driver.RemoteKey
import com.synch.remote.shared.driver.TextInputMode
import com.synch.remote.shared.driver.TvControlDriver
import com.synch.remote.shared.protocol.CytvConstants
import com.synch.remote.shared.protocol.TvPlatform
import com.synch.remote.shared.translators.LiveDiffOp
import com.synch.remote.shared.translators.PlatformTranslators
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Dual-path Android TV / Google TV / Fire OS driver:
 * 1. Google TV Remote Protocol v2 (TLS TCP 6466 control / 6467 pairing, varint protobuf frames)
 * 2. Dual-Stream ADB over TCP (5555 RSA auth):
 *    - Stream 1: `shell:` for app intents, SmartTube SearchableActivity/SplashActivity, YouTube deep links, global search.
 *    - Stream 2: Persistent `FastInputDaemon` (`app_process` + `InputManager.injectInputEvent(..., ASYNC)`) over local TCP/stdio
 *      so D-Pad/OK/Volume presses register in <5ms instead of spawning `input keyevent` per tap.
 * 3. Bluetooth HID (`BluetoothHidDevice`) Consumer Control + Boot Keyboard fallback when IP control is unavailable.
 */
class AndroidTvFireOsDriver(
    private val context: Context? = null,
    override val platform: TvPlatform = TvPlatform.ANDROID_TV
) : TvControlDriver {

    private val _state = MutableStateFlow(DriverConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<DriverConnectionState> = _state.asStateFlow()

    override val capabilities = DriverCapabilities(
        supportsNativePointer = true,
        supportsDirectAppSearch = true,
        supportsZeroInstallMediaCast = false,
        supportsHardwarePower = true,
        supportsTextInjection = true,
        supportsWakeOnLan = true
    )

    private var hostIp: String = ""
    private var gtvControlSocket: SSLSocket? = null
    private var adbConnection: AdbTcpSession? = null
    private var fastDaemonWriter: DataOutputStream? = null
    private var btHidFallback: BluetoothHidFallback? = null

    override suspend fun connect(host: String, pairingSecret: String?): Result<Unit> = withContext(Dispatchers.IO) {
        _state.value = DriverConnectionState.CONNECTING
        hostIp = host

        // 1. Try Google TV Remote v2 (port 6466)
        val gtvResult = runCatching { connectGoogleTvV2(host, pairingSecret) }
        if (gtvResult.isSuccess) {
            _state.value = DriverConnectionState.CONNECTED
            // Opportunistically bring up ADB FastInputDaemon for app direct search + intents
            runCatching { connectAdbDualStream(host) }
            return@withContext Result.success(Unit)
        }

        // 2. Try Dual-Stream ADB over TCP (port 5555)
        val adbResult = runCatching { connectAdbDualStream(host) }
            .onFailure { Log.w("SynchAdb", "ADB connect failed for $host: ${it.message}", it) }
        if (adbResult.isSuccess) {
            _state.value = DriverConnectionState.CONNECTED
            return@withContext Result.success(Unit)
        }

        // 3. Fallback to Bluetooth HID if paired
        if (context != null) {
            val hid = BluetoothHidFallback(context).also { btHidFallback = it }
            if (hid.registerAndConnect()) {
                _state.value = DriverConnectionState.CONNECTED
                return@withContext Result.success(Unit)
            }
        }

        // If GTV v2 pairing port (6467) is reachable and no PIN was provided yet, signal PAIRING_REQUIRED
        val pairingPortOpen = pairingSecret.isNullOrBlank() && runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, CytvConstants.ANDROID_GTV_PAIRING_PORT), 600)
                true
            }
        }.getOrDefault(false)

        _state.value = if (pairingPortOpen) {
            DriverConnectionState.PAIRING_REQUIRED
        } else {
            DriverConnectionState.ERROR
        }
        Result.failure(adbResult.exceptionOrNull() ?: gtvResult.exceptionOrNull() ?: IllegalStateException("Android TV unreachable"))
    }

    private fun connectGoogleTvV2(host: String, pairingPin: String?) {
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        val ssl = SSLContext.getInstance("TLSv1.2").apply { init(null, trustAll, null) }
        val sock = ssl.socketFactory.createSocket() as SSLSocket
        sock.connect(InetSocketAddress(host, CytvConstants.ANDROID_GTV_CONTROL_PORT), 2000)
        sock.soTimeout = 4000
        sock.startHandshake()
        gtvControlSocket = sock

        // RemoteConfigure protobuf message (field 1: code1=622, device_info)
        val configPayload = encodeGtvConfigureFrame("CYTV Universal Remote")
        sendLengthPrefixedFrame(sock, configPayload)
        if (!pairingPin.isNullOrBlank()) {
            // Optional pairing confirmation frame on 6467 handled before 6466 reconnect
            val pairSock = ssl.socketFactory.createSocket() as SSLSocket
            pairSock.use { ps ->
                ps.connect(InetSocketAddress(host, CytvConstants.ANDROID_GTV_PAIRING_PORT), 2000)
                ps.startHandshake()
                sendLengthPrefixedFrame(ps, encodeGtvSecretFrame(pairingPin))
            }
        }
    }

    private fun connectAdbDualStream(host: String) {
        val keyPair = AdbKeyStore.getOrCreateKeyPair(context)
        val session = AdbTcpSession(host, CytvConstants.ANDROID_ADB_PORT, keyPair)
        session.connectAndAuth()
        adbConnection = session

        // Stream 2: only start FastInputDaemon if Synch/CYTV Receiver APK is actually installed on the TV
        runCatching {
            val synchPath = session.execShell("pm path com.synch.receiver 2>/dev/null")
                .lineSequence()
                .firstOrNull { it.startsWith("package:") }
                ?.removePrefix("package:")
                ?.trim()
            val legacyPath = if (synchPath.isNullOrBlank()) {
                session.execShell("pm path com.cytv.receiver 2>/dev/null")
                    .lineSequence()
                    .firstOrNull { it.startsWith("package:") }
                    ?.removePrefix("package:")
                    ?.trim()
            } else null

            val (apkPath, daemonClass) = when {
                !synchPath.isNullOrBlank() -> synchPath to "com.synch.receiver.daemon.FastInputDaemon"
                !legacyPath.isNullOrBlank() -> legacyPath to "com.cytv.receiver.daemon.FastInputDaemon"
                else -> null to null
            }

            if (apkPath != null && daemonClass != null) {
                val daemonCmd = "shell:CLASSPATH=$apkPath app_process /system/bin $daemonClass"
                val stream = session.openStream(daemonCmd)
                fastDaemonWriter = DataOutputStream(stream.output)
            }
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        runCatching { gtvControlSocket?.close() }
        gtvControlSocket = null
        runCatching { fastDaemonWriter?.close() }
        fastDaemonWriter = null
        runCatching { adbConnection?.close() }
        adbConnection = null
        btHidFallback?.release()
        btHidFallback = null
        _state.value = DriverConnectionState.DISCONNECTED
    }

    override suspend fun sendKey(key: RemoteKey, isLongPress: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        val androidCode = PlatformTranslators.toAndroidKeyCode(key)

        // Path A: <5ms FastInputDaemon binary frame (opcode 1 = KEY, int32 keyCode, byte longPress)
        fastDaemonWriter?.let { writer ->
            val sent = runCatching {
                val frame = ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN)
                    .put(1.toByte())
                    .putInt(androidCode)
                    .put(if (isLongPress) 1.toByte() else 0.toByte())
                    .array()
                writer.write(frame)
                writer.flush()
            }
            if (sent.isSuccess) return@withContext Result.success(Unit)
        }

        // Path B: Google TV Remote v2 protobuf RemoteKeyInject
        gtvControlSocket?.let { sock ->
            val sent = runCatching {
                val direction = if (isLongPress) 1 else 3 // SHORT=3, START_LONG=1
                val frame = encodeGtvKeyInjectFrame(androidCode, direction)
                sendLengthPrefixedFrame(sock, frame)
            }
            if (sent.isSuccess) return@withContext Result.success(Unit)
        }

        // Path C: ADB shell fallback
        adbConnection?.let { adb ->
            val cmd = if (isLongPress) {
                "input keyevent --longpress $androidCode"
            } else {
                "input keyevent $androidCode"
            }
            return@withContext runCatching { adb.execShell(cmd); Unit }
        }

        // Path D: Bluetooth HID Consumer Control fallback
        btHidFallback?.let { hid ->
            val usage = PlatformTranslators.toTvOsHidUsage(key).second
            if (hid.sendConsumerKey(usage)) return@withContext Result.success(Unit)
        }

        Result.failure(IllegalStateException("No active transport for Android TV key injection"))
    }

    override suspend fun sendPointer(dx: Float, dy: Float, action: PointerAction): Result<Unit> =
        withContext(Dispatchers.IO) {
            fastDaemonWriter?.let { writer ->
                return@withContext runCatching {
                    // Opcode 2 = POINTER: float dx, float dy, byte actionOrdinal
                    val frame = ByteBuffer.allocate(10).order(ByteOrder.BIG_ENDIAN)
                        .put(2.toByte())
                        .putFloat(dx)
                        .putFloat(dy)
                        .put(action.ordinal.toByte())
                        .array()
                    writer.write(frame)
                    writer.flush()
                }
            }
            adbConnection?.let { adb ->
                val cmd = when (action) {
                    PointerAction.CLICK -> "input tap 960 540"
                    PointerAction.MOVE -> "input touchscreen swipe 960 540 ${(960 + dx).toInt()} ${(540 + dy).toInt()} 50"
                    else -> "input keyevent 4"
                }
                return@withContext runCatching { adb.execShell(cmd); Unit }
            }
            Result.failure(IllegalStateException("Pointer requires FastInputDaemon or ADB"))
        }

    override suspend fun sendText(
        text: String,
        mode: TextInputMode,
        activePackage: String?
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val adb = adbConnection
        if (adb != null) {
            return@withContext runCatching {
                when (mode) {
                    TextInputMode.APP_DIRECT_SEARCH -> {
                        val cmd = when {
                            activePackage?.contains("youtube") == true ->
                                PlatformTranslators.buildYouTubeSearchCommand(text)
                            else -> PlatformTranslators.buildGlobalSearchCommand(text)
                        }
                        adb.execShell(cmd)
                    }
                    TextInputMode.TYPE_ONLY -> {
                        adb.execShell("input text ${PlatformTranslators.escapeAdbInputText(text)}")
                    }
                    TextInputMode.ENTER_SUBMIT -> {
                        adb.execShell("input text ${PlatformTranslators.escapeAdbInputText(text)} && input keyevent 66")
                    }
                    TextInputMode.LIVE_DIFF -> {
                        adb.execShell("input text ${PlatformTranslators.escapeAdbInputText(text)}")
                    }
                }
                Unit
            }
        }

        // GTV v2 IME text fallback
        gtvControlSocket?.let { sock ->
            return@withContext runCatching {
                sendLengthPrefixedFrame(sock, encodeGtvImeTextFrame(text))
                if (mode == TextInputMode.ENTER_SUBMIT) {
                    sendLengthPrefixedFrame(sock, encodeGtvKeyInjectFrame(66, 3))
                }
            }
        }

        Result.failure(IllegalStateException("Text input requires ADB or Google TV v2 connection"))
    }

    override suspend fun sendLiveDiff(previousText: String, nextText: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val adb = adbConnection ?: return@withContext Result.failure(IllegalStateException("ADB not connected"))
            runCatching {
                val ops = PlatformTranslators.computeLiveDiff(previousText, nextText)
                for (op in ops) {
                    when (op) {
                        is LiveDiffOp.Backspace -> repeat(op.count) { adb.execShell("input keyevent 67") }
                        is LiveDiffOp.Insert -> adb.execShell("input text ${PlatformTranslators.escapeAdbInputText(op.text)}")
                    }
                }
            }
        }

    override suspend fun launchApp(shortcut: AppShortcut): Result<Unit> = withContext(Dispatchers.IO) {
        val pkg = shortcut.targetFor(platform)
            ?: return@withContext Result.failure(IllegalArgumentException("No Android package for ${shortcut.label}"))
        val adb = adbConnection
        if (adb != null) {
            return@withContext runCatching {
                adb.execShell("monkey -p $pkg -c android.intent.category.LEANBACK_LAUNCHER 1 || monkey -p $pkg 1")
                Unit
            }
        }
        gtvControlSocket?.let { sock ->
            return@withContext runCatching {
                sendLengthPrefixedFrame(sock, encodeGtvAppLaunchFrame("market://launch?id=$pkg"))
            }
        }
        Result.failure(IllegalStateException("App launch requires ADB or GTV v2"))
    }

    override suspend fun fetchInstalledApps(): List<AppShortcut> = withContext(Dispatchers.IO) {
        val adb = adbConnection ?: return@withContext emptyList()
        val raw = runCatching {
            val leanback = adb.execShell(
                "cmd package query-activities -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER 2>/dev/null | grep -E 'packageName=' | sort -u"
            )
            if (leanback.isNotBlank()) leanback else adb.execShell("pm list packages -3")
        }.getOrDefault("")
        if (raw.isBlank()) return@withContext emptyList()

        val pkgs = raw.lineSequence()
            .mapNotNull { line ->
                val trimmed = line.trim()
                when {
                    trimmed.startsWith("package:") -> trimmed.removePrefix("package:").trim()
                    trimmed.contains("packageName=") ->
                        trimmed.substringAfter("packageName=").trim().takeWhile { !it.isWhitespace() }
                    else -> null
                }
            }
            .filter { it.isNotBlank() && it.contains('.') }
            .distinct()
            .toList()

        pkgs.map { pkg ->
            AppShortcut(
                id = "android_$pkg",
                label = friendlyAndroidAppLabel(pkg),
                iconKey = "apps",
                androidPackage = pkg
            )
        }.sortedBy { it.label.lowercase() }
    }

    private fun friendlyAndroidAppLabel(pkg: String): String {
        val known = mapOf(
            "com.google.android.youtube.tv" to "YouTube",
            "com.amazon.firetv.youtube" to "YouTube",
            "com.teamsmart.videomanager.tv" to "SmartTube",
            "com.liskovsoft.smarttubetv.beta" to "SmartTube",
            "com.netflix.ninja" to "Netflix",
            "com.amazon.amazonvideo.livingroom" to "Prime Video",
            "com.amazon.avod" to "Prime Video",
            "in.startv.hotstar" to "JioHotstar",
            "com.disney.disneyplus" to "Disney+",
            "com.plexapp.android" to "Plex",
            "org.xbmc.kodi" to "Kodi",
            "com.spotify.tv.android" to "Spotify",
            "org.videolan.vlc" to "VLC",
            "tv.twitch.android.app" to "Twitch",
            "com.android.tv.settings" to "Settings",
            "com.amazon.tv.settings.v2" to "Settings"
        )
        known[pkg]?.let { return it }
        val noise = setOf("com", "org", "net", "tv", "android", "app", "client", "livingroom", "beta", "v2")
        val segment = pkg.split('.').lastOrNull { it.lowercase() !in noise }
            ?: pkg.substringAfterLast('.')
        return segment.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }

    override suspend fun fetchMacAddress(): String? = withContext(Dispatchers.IO) {
        val adb = adbConnection ?: return@withContext null
        val out = runCatching {
            adb.execShell("cat /sys/class/net/wlan0/address 2>/dev/null || cat /sys/class/net/eth0/address 2>/dev/null || ip link 2>/dev/null")
        }.getOrDefault("")
        val macRegex = Regex("""([0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}""")
        macRegex.findAll(out)
            .map { it.value.lowercase() }
            .firstOrNull { it != "00:00:00:00:00:00" && it != "ff:ff:ff:ff:ff:ff" }
    }

    override suspend fun castMediaUrl(url: String, title: String, mimeType: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Use ReceiverWsClient(:8765) MediaPlayQueue for Android TV"))

    companion object {
        private fun sendLengthPrefixedFrame(sock: SSLSocket, payload: ByteArray) {
            val out = sock.outputStream
            out.write(encodeVarint(payload.size))
            out.write(payload)
            out.flush()
        }

        private fun encodeVarint(value: Int): ByteArray {
            var v = value
            val bytes = mutableListOf<Byte>()
            while ((v and 0x7F.inv()) != 0) {
                bytes += ((v and 0x7F) or 0x80).toByte()
                v = v ushr 7
            }
            bytes += (v and 0x7F).toByte()
            return bytes.toByteArray()
        }

        private fun encodeGtvConfigureFrame(clientName: String): ByteArray {
            val nameBytes = clientName.encodeToByteArray()
            // RemoteMessage { remote_configure(1): RemoteConfigure { code1(1)=622, device_info(2) { app_name(5) } } }
            val devInfo = byteArrayOf(0x2A, nameBytes.size.toByte()) + nameBytes
            val configure = byteArrayOf(0x08) + encodeVarint(622) + byteArrayOf(0x12, devInfo.size.toByte()) + devInfo
            return byteArrayOf(0x0A, configure.size.toByte()) + configure
        }

        private fun encodeGtvKeyInjectFrame(keyCode: Int, direction: Int): ByteArray {
            val inner = byteArrayOf(0x08) + encodeVarint(keyCode) + byteArrayOf(0x10) + encodeVarint(direction)
            // RemoteMessage.remote_key_inject = field 10 (tag 0x52)
            return byteArrayOf(0x52, inner.size.toByte()) + inner
        }

        private fun encodeGtvImeTextFrame(text: String): ByteArray {
            val bytes = text.encodeToByteArray()
            val inner = byteArrayOf(0x0A) + encodeVarint(bytes.size) + bytes
            return byteArrayOf(0x62, inner.size.toByte()) + inner
        }

        private fun encodeGtvAppLaunchFrame(deepLink: String): ByteArray {
            val bytes = deepLink.encodeToByteArray()
            val inner = byteArrayOf(0x0A) + encodeVarint(bytes.size) + bytes
            return byteArrayOf(0x72, inner.size.toByte()) + inner
        }

        private fun encodeGtvSecretFrame(secret: String): ByteArray {
            val bytes = secret.encodeToByteArray()
            return byteArrayOf(0x1A) + encodeVarint(bytes.size) + bytes
        }
    }
}

/**
 * Persists a single 2048-bit RSA keypair in app-private SharedPreferences so Fire TV / Android TV
 * recognizes this phone across reconnects and app restarts without re-prompting for ADB permission.
 */
private object AdbKeyStore {
    private const val PREFS_NAME = "synch_adb_keys"
    private const val KEY_PRIV = "adb_priv_pkcs8"
    private const val KEY_PUB = "adb_pub_x509"

    @Volatile
    private var cached: KeyPair? = null

    fun getOrCreateKeyPair(context: Context?): KeyPair {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            if (context != null) {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val privB64 = prefs.getString(KEY_PRIV, null)
                val pubB64 = prefs.getString(KEY_PUB, null)
                if (!privB64.isNullOrBlank() && !pubB64.isNullOrBlank()) {
                    val loaded = runCatching {
                        val kf = KeyFactory.getInstance("RSA")
                        val priv = kf.generatePrivate(PKCS8EncodedKeySpec(Base64.decode(privB64, Base64.NO_WRAP)))
                        val pub = kf.generatePublic(X509EncodedKeySpec(Base64.decode(pubB64, Base64.NO_WRAP)))
                        KeyPair(pub, priv)
                    }.getOrNull()
                    if (loaded != null) {
                        cached = loaded
                        return loaded
                    }
                }
                val generated = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
                prefs.edit()
                    .putString(KEY_PRIV, Base64.encodeToString(generated.private.encoded, Base64.NO_WRAP))
                    .putString(KEY_PUB, Base64.encodeToString(generated.public.encoded, Base64.NO_WRAP))
                    .apply()
                cached = generated
                return generated
            }
            return KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().also {
                cached = it
            }
        }
    }
}

/**
 * Lightweight ADB-over-TCP client implementing CNXN / AUTH (TOKEN -> SIGNATURE -> RSAPUBLICKEY) / OPEN / WRTE / OKAY.
 */
class AdbTcpSession(
    private val host: String,
    private val port: Int = 5555,
    private val keyPair: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
) {
    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var output: DataOutputStream? = null
    private var nextLocalId = 1

    data class AdbStream(val localId: Int, val remoteId: Int, val output: java.io.OutputStream)

    fun connectAndAuth() {
        val sock = Socket()
        sock.connect(InetSocketAddress(host, port), 2500)
        sock.soTimeout = 30_000 // Allow time for TV "Allow USB debugging?" dialog if first time
        socket = sock
        input = DataInputStream(sock.getInputStream())
        output = DataOutputStream(sock.getOutputStream())

        sendPacket(CMD_CNXN, 0x01000001, 256 * 1024, "host::synch-remote\u0000".encodeToByteArray())
        var msg = readPacket()
        if (msg.command == CMD_AUTH && msg.arg0 == 1) {
            Log.d("SynchAdb", "Received AUTH_TOKEN (${msg.payload.size}B), sending signature")
            val signed = signToken(keyPair.private, msg.payload)
            sendPacket(CMD_AUTH, 2, 0, signed)
            msg = readPacket()
            if (msg.command == CMD_AUTH) {
                Log.d("SynchAdb", "Signature not yet trusted, sending 524B ADB RSAPublicKey")
                val adbPubBytes = encodeAdbPublicKey(keyPair.public as RSAPublicKey)
                val pub = Base64.encodeToString(adbPubBytes, Base64.NO_WRAP) + " synch@remote\u0000"
                sendPacket(CMD_AUTH, 3, 0, pub.encodeToByteArray())
                msg = readPacket()
            }
        }
        check(msg.command == CMD_CNXN) { "ADB handshake failed: cmd=0x${msg.command.toString(16)}" }
        sock.soTimeout = 5_000
        Log.d("SynchAdb", "ADB connected to $host:$port")
    }

    @Synchronized
    fun openStream(destination: String): AdbStream {
        val localId = nextLocalId++
        sendPacket(CMD_OPEN, localId, 0, (destination + "\u0000").encodeToByteArray())
        while (true) {
            val resp = readPacket()
            if (resp.arg1 == localId && resp.command == CMD_OKAY) {
                val remoteId = resp.arg0
                val pipeOut = object : java.io.OutputStream() {
                    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        sendPacket(CMD_WRTE, localId, remoteId, b.copyOfRange(off, off + len))
                    }
                }
                return AdbStream(localId, remoteId, pipeOut)
            } else if (resp.arg1 == localId && resp.command == CMD_CLSE) {
                error("ADB OPEN closed for $destination")
            }
        }
    }

    @Synchronized
    fun execShell(command: String): String {
        val localId = nextLocalId++
        sendPacket(CMD_OPEN, localId, 0, "shell:$command\u0000".encodeToByteArray())
        val sb = StringBuilder()
        while (true) {
            val pkt = readPacket()
            if (pkt.arg1 != localId) continue
            when (pkt.command) {
                CMD_WRTE -> {
                    sb.append(pkt.payload.decodeToString())
                    sendPacket(CMD_OKAY, localId, pkt.arg0, ByteArray(0))
                }
                CMD_CLSE -> {
                    sendPacket(CMD_CLSE, localId, pkt.arg0, ByteArray(0))
                    break
                }
            }
        }
        return sb.toString()
    }

    fun close() {
        runCatching { socket?.close() }
    }

    private data class AdbPacket(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray)

    @Synchronized
    private fun sendPacket(command: Int, arg0: Int, arg1: Int, payload: ByteArray) {
        val checksum = payload.sumOf { it.toInt() and 0xFF }
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command)
            .putInt(arg0)
            .putInt(arg1)
            .putInt(payload.size)
            .putInt(checksum)
            .putInt(command xor -1)
            .array()
        output?.write(header)
        if (payload.isNotEmpty()) output?.write(payload)
        output?.flush()
    }

    private fun readPacket(): AdbPacket {
        val headerBytes = ByteArray(24)
        input!!.readFully(headerBytes)
        val buf = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = buf.int
        val arg0 = buf.int
        val arg1 = buf.int
        val len = buf.int
        buf.int // crc
        buf.int // magic
        val payload = ByteArray(len.coerceIn(0, 1024 * 1024))
        if (payload.isNotEmpty()) input!!.readFully(payload)
        return AdbPacket(cmd, arg0, arg1, payload)
    }

    private fun signToken(privateKey: PrivateKey, token: ByteArray): ByteArray {
        // adbd passes the 20-byte token as a pre-computed SHA-1 digest to RSA_verify(NID_sha1, ...).
        // Using SHA1withRSA would hash it a second time, so we prepend the SHA-1 DigestInfo ASN.1 prefix
        // and apply RSA PKCS#1 v1.5 private encryption directly.
        val digestInfo = ByteArray(SHA1_DIGEST_INFO_PREFIX.size + token.size)
        System.arraycopy(SHA1_DIGEST_INFO_PREFIX, 0, digestInfo, 0, SHA1_DIGEST_INFO_PREFIX.size)
        System.arraycopy(token, 0, digestInfo, SHA1_DIGEST_INFO_PREFIX.size, token.size)
        return Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
            init(Cipher.ENCRYPT_MODE, privateKey)
            doFinal(digestInfo)
        }
    }

    companion object {
        private val SHA1_DIGEST_INFO_PREFIX = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
        )

        /**
         * Encodes a 2048-bit [RSAPublicKey] into Android's 524-byte `RSAPublicKey` struct expected by `adbd`
         * (`len=64`, `n0inv`, `n[64]` LE, `rr[64]` LE, `exponent`).
         */
        fun encodeAdbPublicKey(publicKey: RSAPublicKey): ByteArray {
            val words = 64 // 2048 / 32
            val n = publicKey.modulus
            val r32 = BigInteger.ONE.shiftLeft(32)
            val n0inv = r32.subtract(n.modInverse(r32)).toInt()
            val rr = BigInteger.ONE.shiftLeft(4096).mod(n)
            val mask32 = BigInteger.valueOf(0xFFFFFFFFL)

            val buf = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(words)
            buf.putInt(n0inv)

            var remN = n
            for (i in 0 until words) {
                buf.putInt(remN.and(mask32).toInt())
                remN = remN.shiftRight(32)
            }

            var remRR = rr
            for (i in 0 until words) {
                buf.putInt(remRR.and(mask32).toInt())
                remRR = remRR.shiftRight(32)
            }

            buf.putInt(publicKey.publicExponent.toInt())
            return buf.array()
        }

        private const val CMD_CNXN = 0x4E584E43
        private const val CMD_AUTH = 0x48545541
        private const val CMD_OPEN = 0x4E45504F
        private const val CMD_OKAY = 0x59414B4F
        private const val CMD_CLSE = 0x45534C43
        private const val CMD_WRTE = 0x45545257
    }
}

@SuppressLint("MissingPermission")
class BluetoothHidFallback(private val context: Context) {
    private var hidDevice: BluetoothHidDevice? = null
    private var connectedDevice: BluetoothDevice? = null

    private val consumerDescriptor = byteArrayOf(
        0x05, 0x0C, // Usage Page (Consumer)
        0x09, 0x01, // Usage (Consumer Control)
        0xA1.toByte(), 0x01, // Collection (Application)
        0x85.toByte(), 0x01, // Report ID 1
        0x19, 0x00,
        0x2A, 0x9C.toByte(), 0x02,
        0x15, 0x00,
        0x26, 0x9C.toByte(), 0x02,
        0x95.toByte(), 0x01,
        0x75, 0x10,
        0x81.toByte(), 0x00,
        0xC0.toByte()
    )

    fun registerAndConnect(): Boolean {
        val manager = context.getSystemService(BluetoothManager::class.java) ?: return false
        val adapter: BluetoothAdapter = manager.adapter ?: return false
        if (!adapter.isEnabled) return false

        var registered = false
        adapter.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
                val hid = proxy as? BluetoothHidDevice ?: return
                hidDevice = hid
                val sdp = BluetoothHidDeviceAppSdpSettings(
                    "Synch Remote",
                    "Universal TV HID Controller",
                    "Synch",
                    BluetoothHidDevice.SUBCLASS1_COMBO,
                    consumerDescriptor
                )
                hid.registerApp(sdp, null, null, Executors.newSingleThreadExecutor(), object : BluetoothHidDevice.Callback() {
                    override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
                        if (state == BluetoothProfile.STATE_CONNECTED) {
                            connectedDevice = device
                        }
                    }
                })
                registered = true
            }

            override fun onServiceDisconnected(profile: Int) {
                hidDevice = null
            }
        }, BluetoothProfile.HID_DEVICE)
        return registered
    }

    fun sendConsumerKey(usageId: Int): Boolean {
        val hid = hidDevice ?: return false
        val dev = connectedDevice ?: return false
        val press = byteArrayOf((usageId and 0xFF).toByte(), ((usageId ushr 8) and 0xFF).toByte())
        val release = byteArrayOf(0, 0)
        val ok = hid.sendReport(dev, 1, press)
        hid.sendReport(dev, 1, release)
        return ok
    }

    fun release() {
        runCatching { hidDevice?.unregisterApp() }
        hidDevice = null
        connectedDevice = null
    }
}
