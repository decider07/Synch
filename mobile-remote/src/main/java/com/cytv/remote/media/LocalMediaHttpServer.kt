package com.cytv.remote.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.IBinder
import com.cytv.remote.shared.http.ByteRangeResult
import com.cytv.remote.shared.http.HttpRangeParser
import com.cytv.remote.shared.protocol.CytvConstants
import com.cytv.remote.shared.protocol.MediaKind
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.head
import io.ktor.server.routing.routing
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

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
    private var engine: ApplicationEngine? = null

    val actualPort: Int get() = port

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
            routing {
                get("/health") {
                    call.respond(HttpStatusCode.OK, "OK")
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
}

object SharedMediaServerHolder {
    val instance: LocalMediaHttpServer by lazy { LocalMediaHttpServer(CytvConstants.MEDIA_SERVER_PORT) }
}

class MediaServerForegroundService : Service() {

    override fun onCreate() {
        super.onCreate()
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
