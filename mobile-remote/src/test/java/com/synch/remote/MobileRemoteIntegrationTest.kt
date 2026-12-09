package com.synch.remote

import com.synch.remote.drivers.DriverFactory
import com.synch.remote.drivers.RokuEcpDriver
import com.synch.remote.media.LocalMediaHttpServer
import com.synch.remote.shared.driver.DefaultAppShortcuts
import com.synch.remote.shared.driver.RemoteKey
import com.synch.remote.shared.driver.TextInputMode
import com.synch.remote.shared.protocol.TvPlatform
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.ServerSocket

class MobileRemoteIntegrationTest {

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    @Test
    fun localMediaServerServes206PartialContentAnd416() {
        val port = freePort()
        val tempFile = File.createTempFile("cytv-range-test", ".mp4").apply {
            writeText("ABCDEFGHIJKLMNOPQRSTUVWXYZ")
            deleteOnExit()
        }

        val server = LocalMediaHttpServer(port = port)
        val entry = server.registerFile(tempFile, title = "Alphabet Clip", mimeType = "video/mp4")
        server.start(wait = false)

        try {
            val client = OkHttpClient()
            val url = "http://127.0.0.1:$port/media/${entry.id}"

            // 1. HEAD request checks Accept-Ranges
            client.newCall(Request.Builder().url(url).head().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("bytes", resp.header("Accept-Ranges"))
                assertEquals("26", resp.header("Content-Length"))
            }

            // 2. Partial byte range request -> 206 Partial Content
            client.newCall(
                Request.Builder().url(url).header("Range", "bytes=5-14").build()
            ).execute().use { resp ->
                assertEquals(206, resp.code)
                assertEquals("bytes 5-14/26", resp.header("Content-Range"))
                assertEquals("10", resp.header("Content-Length"))
                assertEquals("FGHIJKLMNO", resp.body?.string())
            }

            // 3. Full request -> 200 OK
            client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("ABCDEFGHIJKLMNOPQRSTUVWXYZ", resp.body?.string())
            }

            // 4. Out-of-bounds range -> 416 Range Not Satisfiable
            client.newCall(
                Request.Builder().url(url).header("Range", "bytes=500-600").build()
            ).execute().use { resp ->
                assertEquals(416, resp.code)
                assertEquals("bytes */26", resp.header("Content-Range"))
            }

            // 5. Screen Mirror endpoints (/mirror, /mirror/latest.jpg, /mirror/audio.pcm)
            client.newCall(Request.Builder().url("http://127.0.0.1:$port/mirror").build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val html = resp.body?.string().orEmpty()
                assertTrue(html.contains("/mirror/stream.mjpeg"))
                assertTrue(html.contains("/mirror/audio.pcm"))
            }
            val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x41, 0x42, 0xFF.toByte(), 0xD9.toByte())
            server.publishMirrorFrame(fakeJpeg)
            client.newCall(Request.Builder().url("http://127.0.0.1:$port/mirror/latest.jpg").build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("image/jpeg", resp.header("Content-Type")?.substringBefore(';'))
                assertEquals(fakeJpeg.size, resp.body?.bytes()?.size)
            }

            val audioSample = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
            val audioReader = Thread {
                val conn = java.net.URL("http://127.0.0.1:$port/mirror/audio.pcm").openConnection() as java.net.HttpURLConnection
                conn.readTimeout = 2000
                conn.inputStream.use { stream ->
                    val buf = ByteArray(8)
                    var total = 0
                    while (total < 8) {
                        val n = stream.read(buf, total, 8 - total)
                        if (n <= 0) break
                        total += n
                    }
                    assertEquals(8, total)
                    assertEquals(audioSample.toList(), buf.toList())
                }
            }
            audioReader.start()
            Thread.sleep(150)
            server.publishMirrorAudioChunk(audioSample)
            audioReader.join(2500)
        } finally {
            server.stop()
        }
    }

    @Test
    fun driverFactoryInstantiatesAll7Platforms() {
        val platforms = listOf(
            TvPlatform.ANDROID_TV,
            TvPlatform.GOOGLE_TV,
            TvPlatform.FIRE_OS,
            TvPlatform.VEGA_OS,
            TvPlatform.TIZEN,
            TvPlatform.WEBOS,
            TvPlatform.ROKU,
            TvPlatform.VIDAA,
            TvPlatform.TVOS
        )
        for (p in platforms) {
            val d = DriverFactory.create(p)
            assertEquals(p, d.platform)
        }
    }

    @Test
    fun rokuEcpDriverFormatsAndPostsRealHttpRequests() = runBlocking {
        val recordedPaths = mutableListOf<String>()
        val mockServer = embeddedServer(CIO, port = 8060, host = "127.0.0.1") {
            routing {
                get("/query/device-info") {
                    recordedPaths += "GET /query/device-info"
                    call.respondText("<device-info/>")
                }
                post("/keypress/{key}") {
                    recordedPaths += "POST /keypress/${call.parameters["key"]}"
                    call.respondText("", status = HttpStatusCode.OK)
                }
                post("/search/browse") {
                    recordedPaths += "POST /search/browse?keyword=${call.request.queryParameters["keyword"]}"
                    call.respondText("", status = HttpStatusCode.OK)
                }
                post("/launch/{id}") {
                    recordedPaths += "POST /launch/${call.parameters["id"]}"
                    call.respondText("", status = HttpStatusCode.OK)
                }
            }
        }

        // Only run if 8060 is free on test host
        val portAvailable = runCatching { ServerSocket(8060).close() }.isSuccess
        if (!portAvailable) return@runBlocking

        mockServer.start(wait = false)
        try {
            val roku = RokuEcpDriver()
            assertTrue(roku.connect("127.0.0.1").isSuccess)
            assertTrue(roku.sendKey(RemoteKey.OK).isSuccess)
            assertTrue(roku.sendText("ab", TextInputMode.TYPE_ONLY).isSuccess)
            assertTrue(roku.sendText("dune", TextInputMode.APP_DIRECT_SEARCH).isSuccess)
            val yt = DefaultAppShortcuts.defaults.first { it.id == "youtube" }
            assertTrue(roku.launchApp(yt).isSuccess)

            assertTrue("GET /query/device-info" in recordedPaths)
            assertTrue("POST /keypress/Select" in recordedPaths)
            assertTrue("POST /keypress/Lit_a" in recordedPaths)
            assertTrue("POST /keypress/Lit_b" in recordedPaths)
            assertTrue("POST /search/browse?keyword=dune" in recordedPaths)
            assertTrue("POST /launch/837" in recordedPaths)
        } finally {
            mockServer.stop(100, 300)
        }
    }
}
