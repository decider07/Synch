package com.synch.remote.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentResolver
import android.content.Intent
import android.content.res.AssetManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.synch.remote.shared.http.ByteRangeResult
import com.synch.remote.shared.http.HttpRangeParser
import com.synch.remote.shared.protocol.CytvConstants
import com.synch.remote.shared.protocol.CytvProtocolCodec
import com.synch.remote.shared.protocol.MediaKind
import com.synch.remote.shared.protocol.WsMessage
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.head
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import io.ktor.websocket.Frame
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

data class HostedMediaEntry(
    val id: String,
    val title: String,
    val mimeType: String,
    val kind: MediaKind,
    val lengthBytes: Long,
    val openStreamAt: (offset: Long) -> InputStream
)

/**
 * Embedded HTTP media server (`0.0.0.0:8080`) supporting full `Range: bytes=start-end` -> `206 Partial Content`
 * seeking for Android ContentResolver URIs and local files.
 */
class LocalMediaHttpServer(
    private val port: Int = CytvConstants.MEDIA_SERVER_PORT
) {
    private val registry = ConcurrentHashMap<String, HostedMediaEntry>()
    private val latestMirrorFrame = AtomicReference<ByteArray?>(null)
    private val mirrorFrameFlow = MutableSharedFlow<ByteArray>(
        replay = 0,
        extraBufferCapacity = 2,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    private val mirrorAudioFlow = MutableSharedFlow<ByteArray>(
        replay = 0,
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    private val wsSessions = ConcurrentHashMap.newKeySet<DefaultWebSocketServerSession>()
    private val _webClientCount = MutableStateFlow(0)
    val webClientCount: StateFlow<Int> = _webClientCount.asStateFlow()
    private val lastStateMessages = ConcurrentHashMap<String, WsMessage>()
    @Volatile
    var assetManager: AssetManager? = null
    private var engine: ApplicationEngine? = null

    val actualPort: Int get() = port

    suspend fun broadcastWs(message: WsMessage) {
        when (message) {
            is WsMessage.OpenOverlay,
            is WsMessage.MediaPlayQueue,
            is WsMessage.MediaSetTransform,
            is WsMessage.MirrorStart -> lastStateMessages[message::class.simpleName ?: "state"] = message
            is WsMessage.MirrorStop -> lastStateMessages.remove("MirrorStart")
            is WsMessage.CloseOverlay -> lastStateMessages.clear()
            else -> {}
        }
        val text = CytvProtocolCodec.encode(message)
        val dead = mutableListOf<DefaultWebSocketServerSession>()
        for (session in wsSessions) {
            val sent = runCatching { session.send(Frame.Text(text)) }
            if (sent.isFailure) dead += session
        }
        if (dead.isNotEmpty()) {
            wsSessions.removeAll(dead.toSet())
            _webClientCount.value = wsSessions.size
        }
    }

    fun publishMirrorFrame(jpegBytes: ByteArray) {
        latestMirrorFrame.set(jpegBytes)
        mirrorFrameFlow.tryEmit(jpegBytes)
    }

    fun publishMirrorAudioChunk(pcmBytes: ByteArray) {
        mirrorAudioFlow.tryEmit(pcmBytes)
    }

    fun clearMirrorFrames() {
        latestMirrorFrame.set(null)
    }

    fun currentMirrorFrame(): ByteArray? = latestMirrorFrame.get()

    fun registerFile(file: File, title: String = file.name, mimeType: String? = null): HostedMediaEntry {
        val resolvedMime = mimeType ?: HttpRangeParser.guessMimeType(file.name)
        val kind = classifyKind(resolvedMime)
        val id = UUID.randomUUID().toString().take(12)
        val entry = HostedMediaEntry(
            id = id,
            title = title,
            mimeType = resolvedMime,
            kind = kind,
            lengthBytes = file.length(),
            openStreamAt = { offset ->
                file.inputStream().apply {
                    if (offset > 0) skipFully(this, offset)
                }
            }
        )
        registry[id] = entry
        return entry
    }

    fun registerContentUri(
        resolver: ContentResolver,
        uri: Uri,
        title: String,
        mimeType: String,
        sizeBytes: Long
    ): HostedMediaEntry {
        val id = UUID.randomUUID().toString().take(12)
        val kind = classifyKind(mimeType)
        val entry = HostedMediaEntry(
            id = id,
            title = title,
            mimeType = mimeType,
            kind = kind,
            lengthBytes = sizeBytes,
            openStreamAt = { offset ->
                val stream = resolver.openInputStream(uri)
                    ?: error("Cannot open ContentResolver stream for $uri")
                if (offset > 0) skipFully(stream, offset)
                stream
            }
        )
        registry[id] = entry
        return entry
    }

    fun getEntry(id: String): HostedMediaEntry? = registry[id]

    fun clear() = registry.clear()

    fun start(wait: Boolean = false) {
        if (engine != null) return
        engine = embeddedServer(CIO, port = port, host = "0.0.0.0") {
            install(WebSockets)
            routing {
                get("/health") {
                    call.respond(HttpStatusCode.OK, "OK")
                }

                webSocket("/ws") {
                    wsSessions += this
                    _webClientCount.value = wsSessions.size
                    try {
                        for (msg in lastStateMessages.values) {
                            runCatching { send(Frame.Text(CytvProtocolCodec.encode(msg))) }
                        }
                        for (frame in incoming) {
                            // Keep connection open; updates are pushed via broadcastWs
                        }
                    } finally {
                        wsSessions -= this
                        _webClientCount.value = wsSessions.size
                    }
                }

                get("/receiver") {
                    val html = readAssetText("web-receiver/index.html")
                    if (html != null) {
                        call.response.header(HttpHeaders.CacheControl, "no-store")
                        call.respondText(html, ContentType.Text.Html)
                    } else {
                        call.respond(HttpStatusCode.NotFound, "Web receiver bundle not found")
                    }
                }

                get("/dist/{file...}") {
                    val rel = call.parameters.getAll("file")?.joinToString("/") ?: ""
                    val bytes = readAssetBytes("web-receiver/dist/$rel")
                    if (bytes != null) {
                        val ct = if (rel.endsWith(".js")) ContentType.Application.JavaScript else ContentType.Text.Plain
                        call.respondBytes(bytes, ct)
                    } else {
                        call.respond(HttpStatusCode.NotFound)
                    }
                }

                get("/receiver/dist/{file...}") {
                    val rel = call.parameters.getAll("file")?.joinToString("/") ?: ""
                    val bytes = readAssetBytes("web-receiver/dist/$rel")
                    if (bytes != null) {
                        val ct = if (rel.endsWith(".js")) ContentType.Application.JavaScript else ContentType.Text.Plain
                        call.respondBytes(bytes, ct)
                    } else {
                        call.respond(HttpStatusCode.NotFound)
                    }
                }

                get("/mirror") {
                    call.respondText(MIRROR_HTML, ContentType.Text.Html)
                }

                get("/mirror-audio") {
                    call.respond(object : OutgoingContent.WriteChannelContent() {
                        override val status = HttpStatusCode.OK
                        override val contentType = ContentType.parse("audio/wav")
                        override val headers = Headers.build {
                            append(HttpHeaders.CacheControl, "no-store, no-cache, must-revalidate")
                            append(HttpHeaders.Pragma, "no-cache")
                        }
                        override suspend fun writeTo(channel: ByteWriteChannel) {
                            val sr = ScreenMirrorForegroundService.AUDIO_SAMPLE_RATE_HZ
                            val ch = ScreenMirrorForegroundService.AUDIO_CHANNELS
                            channel.writeFully(buildStreamingWavHeader(sr, ch, 16))
                            channel.flush()
                            var bytesSent = 0L
                            var lastLogMs = System.currentTimeMillis()
                            mirrorAudioFlow.collect { chunk ->
                                channel.writeFully(chunk)
                                channel.flush()
                                bytesSent += chunk.size
                                val now = System.currentTimeMillis()
                                if (now - lastLogMs >= 2000L) {
                                    Log.d(ScreenMirrorForegroundService.AUDIO_LOG_TAG, "HTTP /mirror-audio bytesSent=$bytesSent")
                                    lastLogMs = now
                                }
                            }
                        }
                    })
                }

                get("/mirror/audio.pcm") {
                    call.respond(object : OutgoingContent.WriteChannelContent() {
                        override val status = HttpStatusCode.OK
                        override val contentType = ContentType.Application.OctetStream
                        override val headers = Headers.build {
                            append(HttpHeaders.CacheControl, "no-store, no-cache, must-revalidate")
                            append(HttpHeaders.AccessControlAllowOrigin, "*")
                            append("X-Audio-Sample-Rate", ScreenMirrorForegroundService.AUDIO_SAMPLE_RATE_HZ.toString())
                            append("X-Audio-Channels", ScreenMirrorForegroundService.AUDIO_CHANNELS.toString())
                            append("X-Audio-Format", "pcm_s16le")
                        }
                        override suspend fun writeTo(channel: ByteWriteChannel) {
                            var bytesSent = 0L
                            var lastLogMs = System.currentTimeMillis()
                            mirrorAudioFlow.collect { chunk ->
                                channel.writeFully(chunk)
                                channel.flush()
                                bytesSent += chunk.size
                                val now = System.currentTimeMillis()
                                if (now - lastLogMs >= 2000L) {
                                    Log.d(ScreenMirrorForegroundService.AUDIO_LOG_TAG, "HTTP /mirror/audio.pcm bytesSent=$bytesSent")
                                    lastLogMs = now
                                }
                            }
                        }
                    })
                }

                get("/mirror/latest.jpg") {
                    val frame = latestMirrorFrame.get()
                    if (frame == null) {
                        call.respond(HttpStatusCode.ServiceUnavailable, "Mirroring not active")
                    } else {
                        call.response.header(HttpHeaders.CacheControl, "no-store, no-cache, must-revalidate")
                        call.respondBytes(frame, ContentType.Image.JPEG)
                    }
                }

                get("/mirror/stream.mjpeg") {
                    call.respond(object : OutgoingContent.WriteChannelContent() {
                        override val status = HttpStatusCode.OK
                        override val contentType = ContentType.parse("multipart/x-mixed-replace; boundary=$MIRROR_BOUNDARY")
                        override val headers = Headers.build {
                            append(HttpHeaders.CacheControl, "no-store, no-cache, must-revalidate")
                            append(HttpHeaders.Pragma, "no-cache")
                        }
                        override suspend fun writeTo(channel: ByteWriteChannel) {
                            suspend fun sendFrame(bytes: ByteArray) {
                                val header = (
                                    "--$MIRROR_BOUNDARY\r\n" +
                                        "Content-Type: image/jpeg\r\n" +
                                        "Content-Length: ${bytes.size}\r\n\r\n"
                                    ).encodeToByteArray()
                                channel.writeFully(header)
                                channel.writeFully(bytes)
                                channel.writeFully("\r\n".encodeToByteArray())
                                channel.flush()
                            }
                            latestMirrorFrame.get()?.let { sendFrame(it) }
                            mirrorFrameFlow.collect { frame ->
                                sendFrame(frame)
                            }
                        }
                    })
                }

                head("/media/{id}") {
                    val id = call.parameters["id"] ?: return@head call.respond(HttpStatusCode.BadRequest)
                    val entry = registry[id] ?: return@head call.respond(HttpStatusCode.NotFound)
                    call.respond(object : OutgoingContent.NoContent() {
                        override val status = HttpStatusCode.OK
                        override val contentType = ContentType.parse(entry.mimeType)
                        override val contentLength = entry.lengthBytes
                        override val headers = Headers.build {
                            append(HttpHeaders.AcceptRanges, "bytes")
                        }
                    })
                }

                get("/media/{id}") {
                    val id = call.parameters["id"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                    val entry = registry[id] ?: return@get call.respond(HttpStatusCode.NotFound)
                    val rangeHeader = call.request.headers[HttpHeaders.Range]

                    when (val range = HttpRangeParser.parseRangeHeader(rangeHeader, entry.lengthBytes)) {
                        is ByteRangeResult.Unsatisfiable -> {
                            call.response.header(HttpHeaders.ContentRange, range.contentRangeHeader)
                            call.respond(HttpStatusCode.RequestedRangeNotSatisfiable)
                        }

                        is ByteRangeResult.FullContent -> {
                            call.respond(object : OutgoingContent.WriteChannelContent() {
                                override val status = HttpStatusCode.OK
                                override val contentType = ContentType.parse(entry.mimeType)
                                override val contentLength = entry.lengthBytes
                                override val headers = Headers.build {
                                    append(HttpHeaders.AcceptRanges, "bytes")
                                }
                                override suspend fun writeTo(channel: ByteWriteChannel) {
                                    entry.openStreamAt(0L).use { stream ->
                                        streamToChannel(stream, entry.lengthBytes, channel)
                                    }
                                }
                            })
                        }

                        is ByteRangeResult.PartialContent -> {
                            call.respond(object : OutgoingContent.WriteChannelContent() {
                                override val status = HttpStatusCode.PartialContent
                                override val contentType = ContentType.parse(entry.mimeType)
                                override val contentLength = range.contentLength
                                override val headers = Headers.build {
                                    append(HttpHeaders.AcceptRanges, "bytes")
                                    append(HttpHeaders.ContentRange, range.contentRangeHeader)
                                }
                                override suspend fun writeTo(channel: ByteWriteChannel) {
                                    entry.openStreamAt(range.start).use { stream ->
                                        streamToChannel(stream, range.contentLength, channel)
                                    }
                                }
                            })
                        }
                    }
                }
            }
        }.start(wait = wait)
    }

    fun stop() {
        engine?.stop(300, 1000)
        engine = null
    }

    private suspend fun streamToChannel(
        input: InputStream,
        bytesToCopy: Long,
        channel: io.ktor.utils.io.ByteWriteChannel
    ) {
        val buf = ByteArray(64 * 1024)
        var remaining = bytesToCopy
        while (remaining > 0L) {
            val toRead = minOf(buf.size.toLong(), remaining).toInt()
            val read = input.read(buf, 0, toRead)
            if (read <= 0) break
            channel.writeFully(buf, 0, read)
            remaining -= read
        }
        channel.flush()
    }

    private fun readAssetText(path: String): String? = runCatching {
        assetManager?.open(path)?.bufferedReader()?.use { it.readText() }
    }.getOrNull()

    private fun readAssetBytes(path: String): ByteArray? = runCatching {
        assetManager?.open(path)?.use { it.readBytes() }
    }.getOrNull()

    private fun buildStreamingWavHeader(sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = (channels * (bitsPerSample / 8)).toShort()
        val maxData = 0x7FFFF000
        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".encodeToByteArray())
            putInt(maxData + 36)
            put("WAVE".encodeToByteArray())
            put("fmt ".encodeToByteArray())
            putInt(16)
            putShort(1)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(bitsPerSample.toShort())
            put("data".encodeToByteArray())
            putInt(maxData)
        }.array()
    }

    private fun skipFully(stream: InputStream, offset: Long) {
        var remaining = offset
        val scratch = ByteArray(8192)
        while (remaining > 0) {
            val skipped = stream.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                val read = stream.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                if (read <= 0) break
                remaining -= read
            }
        }
    }

    private fun classifyKind(mime: String): MediaKind = when {
        mime.startsWith("video/") -> MediaKind.VIDEO
        mime.startsWith("audio/") -> MediaKind.AUDIO
        else -> MediaKind.PHOTO
    }

    companion object {
        private const val MIRROR_BOUNDARY = "cytvframe"
        private val MIRROR_HTML = """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width,initial-scale=1" />
              <title>CYTV Live Screen Mirror</title>
              <style>
                html, body { margin:0; padding:0; width:100vw; height:100vh; background:#000; display:flex; align-items:center; justify-content:center; overflow:hidden; font-family:system-ui,sans-serif; }
                img { max-width:100vw; max-height:100vh; width:100%; height:100%; object-fit:contain; }
                #audioBtn { position:fixed; bottom:18px; right:18px; background:#0284c7; color:#fff; border:none; padding:10px 16px; border-radius:10px; font-weight:600; cursor:pointer; }
              </style>
            </head>
            <body>
              <img src="/mirror/stream.mjpeg" alt="CYTV Screen Mirror" />
              <button id="audioBtn" onclick="startAudio()">Enable Audio</button>
              <script>
                async function startAudio() {
                  document.getElementById('audioBtn').style.display = 'none';
                  const ctx = new (window.AudioContext || window.webkitAudioContext)({ sampleRate: ${ScreenMirrorForegroundService.AUDIO_SAMPLE_RATE_HZ} });
                  const resp = await fetch('/mirror/audio.pcm');
                  const reader = resp.body.getReader();
                  let nextTime = ctx.currentTime + 0.08;
                  let leftover = new Uint8Array(0);
                  while (true) {
                    const { value, done } = await reader.read();
                    if (done) break;
                    const merged = new Uint8Array(leftover.length + value.length);
                    merged.set(leftover); merged.set(value, leftover.length);
                    const usable = merged.length - (merged.length % 4);
                    leftover = merged.slice(usable);
                    if (usable === 0) continue;
                    const view = new DataView(merged.buffer, merged.byteOffset, usable);
                    const frames = usable / 4;
                    const ab = ctx.createBuffer(2, frames, ${ScreenMirrorForegroundService.AUDIO_SAMPLE_RATE_HZ});
                    const l = ab.getChannelData(0), r = ab.getChannelData(1);
                    for (let i = 0; i < frames; i++) {
                      l[i] = view.getInt16(i * 4, true) / 32768.0;
                      r[i] = view.getInt16(i * 4 + 2, true) / 32768.0;
                    }
                    const src = ctx.createBufferSource();
                    src.buffer = ab; src.connect(ctx.destination);
                    if (nextTime < ctx.currentTime) nextTime = ctx.currentTime + 0.04;
                    src.start(nextTime);
                    nextTime += ab.duration;
                  }
                }
              </script>
            </body>
            </html>
        """.trimIndent()
    }
}

object SharedMediaServerHolder {
    val instance: LocalMediaHttpServer by lazy { LocalMediaHttpServer(CytvConstants.MEDIA_SERVER_PORT) }

    fun setAssets(assets: AssetManager) {
        instance.assetManager = assets
    }
}

class MediaServerForegroundService : Service() {

    override fun onCreate() {
        super.onCreate()
        SharedMediaServerHolder.setAssets(applicationContext.assets)
        ensureChannel()
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("CYTV Media Casting Active")
            .setContentText("Serving local media over port ${CytvConstants.MEDIA_SERVER_PORT}")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notification)
        SharedMediaServerHolder.instance.start(wait = false)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        SharedMediaServerHolder.instance.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "CYTV Media Server",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "cytv_media_srv"
        private const val NOTIF_ID = 8080
    }
}
