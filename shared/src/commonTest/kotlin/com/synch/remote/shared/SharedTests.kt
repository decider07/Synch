package com.synch.remote.shared

import com.synch.remote.shared.discovery.HotspotSubnetScanner
import com.synch.remote.shared.driver.PointerAction
import com.synch.remote.shared.driver.RemoteKey
import com.synch.remote.shared.http.ByteRangeResult
import com.synch.remote.shared.http.HttpRangeParser
import com.synch.remote.shared.protocol.AspectMode
import com.synch.remote.shared.protocol.CytvProtocolCodec
import com.synch.remote.shared.protocol.MediaControlAction
import com.synch.remote.shared.protocol.MediaKind
import com.synch.remote.shared.protocol.MediaQueueItem
import com.synch.remote.shared.protocol.MediaTransform
import com.synch.remote.shared.protocol.OverlayMode
import com.synch.remote.shared.protocol.ReceiverStatus
import com.synch.remote.shared.protocol.TvPlatform
import com.synch.remote.shared.protocol.WsMessage
import com.synch.remote.shared.state.OverlayQueueTransformReducer
import com.synch.remote.shared.state.ReceiverUiState
import com.synch.remote.shared.translators.LiveDiffOp
import com.synch.remote.shared.translators.PlatformTranslators
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProtocolAndStateTests {

    @Test
    fun wsMessageRoundTripAllVariants() {
        val status = ReceiverStatus(
            deviceName = "Living Room Shield",
            platform = TvPlatform.ANDROID_TV,
            overlayMode = OverlayMode.MEDIA,
            supportsSystemOverlay = true,
            activeQueueSize = 3,
            activeQueueIndex = 1,
            transform = MediaTransform(90, AspectMode.RATIO_16_9),
            isPlaying = true
        )
        val messages: List<WsMessage> = listOf(
            WsMessage.Ping(123456L),
            WsMessage.Pong(status),
            WsMessage.OpenOverlay(OverlayMode.CANVAS),
            WsMessage.CloseOverlay,
            WsMessage.DrawStrokeStart("s1", 0.1f, 0.2f, "#00FFAA", 8f, isEraser = false),
            WsMessage.DrawStrokeMove("s1", 0.3f, 0.4f),
            WsMessage.DrawStrokeEnd("s1"),
            WsMessage.CanvasUndo,
            WsMessage.CanvasClear,
            WsMessage.LaserMove(0.5f, 0.6f, visible = true, colorHex = "#FF2D55"),
            WsMessage.MediaShowPhoto(listOf("http://192.168.43.1:8080/media/1"), 0, 7, true),
            WsMessage.MediaPlayQueue(
                items = listOf(
                    MediaQueueItem("http://192.168.43.1:8080/media/1", "Clip", "video/mp4", MediaKind.VIDEO, 42000L),
                    MediaQueueItem("http://192.168.43.1:8080/media/2", "Song", "audio/flac", MediaKind.AUDIO)
                ),
                startIndex = 0,
                loopQueue = true
            ),
            WsMessage.MediaSetTransform(270, AspectMode.RATIO_21_9),
            WsMessage.MediaControl(MediaControlAction.ROTATE_CW),
            WsMessage.MirrorStart(
                streamUrl = "http://192.168.43.1:8080/mirror/stream.mjpeg",
                width = 1280,
                height = 720,
                fps = 20,
                jpegQuality = 72,
                audioStreamUrl = "http://192.168.43.1:8080/mirror/audio.pcm"
            ),
            WsMessage.MirrorStop
        )

        for (msg in messages) {
            val encoded = CytvProtocolCodec.encode(msg)
            val decoded = CytvProtocolCodec.decode(encoded)
            assertEquals(msg, decoded)
        }
    }

    @Test
    fun discoveryHelloEncodeAndParse() {
        val status = ReceiverStatus("LG C3", TvPlatform.WEBOS, supportsSystemOverlay = false)
        val packet = CytvProtocolCodec.encodeDiscoveryHello(status)
        assertTrue(packet.startsWith("CYTV_HELLO_V1|"))
        assertEquals(status, CytvProtocolCodec.parseDiscoveryHello(packet))
        assertNull(CytvProtocolCodec.parseDiscoveryHello("OTHER_PROTOCOL|{}"))
    }

    @Test
    fun mediaTransformNormalizationAndRotation() {
        assertEquals(0, MediaTransform(360).normalized().rotationDegrees)
        assertEquals(90, MediaTransform(-270).normalized().rotationDegrees)
        assertEquals(180, MediaTransform(90).rotateCw().rotationDegrees)
        assertEquals(0, MediaTransform(270).rotateCw().rotationDegrees)
        assertEquals(AspectMode.FILL, MediaTransform(0, AspectMode.FIT).cycleAspect().aspectMode)
    }

    @Test
    fun overlayQueueAndTransformReducerStateTransitions() {
        val reducer = OverlayQueueTransformReducer()
        var state = ReceiverUiState()

        state = reducer.reduce(state, WsMessage.DrawStrokeStart("s1", -0.5f, 1.5f, "#FFF", 4f))
        assertEquals(OverlayMode.CANVAS, state.overlayMode)
        assertEquals(1, state.strokes.size)
        assertEquals(0f, state.strokes[0].points[0].x)
        assertEquals(1f, state.strokes[0].points[0].y)

        state = reducer.reduce(state, WsMessage.DrawStrokeMove("s1", 0.4f, 0.8f))
        assertEquals(2, state.strokes[0].points.size)

        state = reducer.reduce(state, WsMessage.CanvasUndo)
        assertTrue(state.strokes.isEmpty())

        val queue = listOf(
            MediaQueueItem("http://h/1", "First", "video/mp4", MediaKind.VIDEO),
            MediaQueueItem("http://h/2", "Second", "audio/mp3", MediaKind.AUDIO),
            MediaQueueItem("http://h/3", "Third", "image/jpeg", MediaKind.PHOTO)
        )
        state = reducer.reduce(state, WsMessage.MediaPlayQueue(queue, startIndex = 0, loopQueue = true))
        assertEquals(OverlayMode.MEDIA, state.overlayMode)
        assertEquals("First", state.currentItem?.title)

        state = reducer.reorderQueue(state, fromIndex = 0, toIndex = 2)
        assertEquals(2, state.currentIndex)
        assertEquals("First", state.currentItem?.title)

        state = reducer.reduce(state, WsMessage.MediaControl(MediaControlAction.NEXT))
        assertEquals(0, state.currentIndex) // wrapped around due to loopQueue=true

        state = reducer.reduce(state, WsMessage.MediaControl(MediaControlAction.ROTATE_CW))
        state = reducer.reduce(state, WsMessage.MediaControl(MediaControlAction.CYCLE_ASPECT))
        assertEquals(90, state.transform.rotationDegrees)
        assertEquals(AspectMode.FILL, state.transform.aspectMode)

        state = reducer.reduce(
            state,
            WsMessage.MirrorStart(
                streamUrl = "http://192.168.43.1:8080/mirror/stream.mjpeg",
                audioStreamUrl = "http://192.168.43.1:8080/mirror/audio.pcm"
            )
        )
        assertEquals(OverlayMode.MIRROR, state.overlayMode)
        assertEquals("http://192.168.43.1:8080/mirror/stream.mjpeg", state.mirrorStreamUrl)
        assertEquals("http://192.168.43.1:8080/mirror/audio.pcm", state.mirrorAudioUrl)
        assertTrue(state.isPlaying)

        state = reducer.reduce(state, WsMessage.MirrorStop)
        assertEquals(OverlayMode.NONE, state.overlayMode)
        assertNull(state.mirrorStreamUrl)
        assertNull(state.mirrorAudioUrl)
        assertFalse(state.isPlaying)
    }

    @Test
    fun httpByteRangeParserCases() {
        assertIs<ByteRangeResult.FullContent>(HttpRangeParser.parseRangeHeader(null, 1000))
        val p1 = HttpRangeParser.parseRangeHeader("bytes=0-99", 1000) as ByteRangeResult.PartialContent
        assertEquals(0L, p1.start)
        assertEquals(99L, p1.endInclusive)
        assertEquals(100L, p1.contentLength)
        assertEquals("bytes 0-99/1000", p1.contentRangeHeader)

        val p2 = HttpRangeParser.parseRangeHeader("bytes=900-", 1000) as ByteRangeResult.PartialContent
        assertEquals(900L, p2.start)
        assertEquals(999L, p2.endInclusive)

        val p3 = HttpRangeParser.parseRangeHeader("bytes=-128", 1000) as ByteRangeResult.PartialContent
        assertEquals(872L, p3.start)
        assertEquals(999L, p3.endInclusive)

        val bad = HttpRangeParser.parseRangeHeader("bytes=2000-2500", 1000)
        assertIs<ByteRangeResult.Unsatisfiable>(bad)
        assertEquals("bytes */1000", bad.contentRangeHeader)

        assertEquals("video/mp4", HttpRangeParser.guessMimeType("clip.MP4"))
        assertEquals("audio/flac", HttpRangeParser.guessMimeType("song.flac"))
    }
}

class TranslatorsAndDiscoveryTests {

    @Test
    fun adbShellAndGlobalSearchEscaping() {
        val escaped = PlatformTranslators.escapePosixShellArg("bob's \"tv\" & search")
        assertEquals("'bob'\"'\"'s \"tv\" & search'", escaped)

        val inputEscaped = PlatformTranslators.escapeAdbInputText("hello world & more")
        assertEquals("hello%sworld%s\\&%smore", inputEscaped)

        val globalCmd = PlatformTranslators.buildGlobalSearchCommand("lofi beats")
        assertTrue(globalCmd.contains("android.intent.action.SEARCH"))
        assertTrue(globalCmd.contains("'lofi beats'"))
    }

    @Test
    fun liveDiffComputesMinimalBackspaceAndInsert() {
        val ops = PlatformTranslators.computeLiveDiff("matrix", "mathematic")
        assertEquals(listOf(LiveDiffOp.Backspace(3), LiveDiffOp.Insert("hematic")), ops)
    }

    @Test
    fun perPlatformTranslatorsFormatting() {
        assertEquals("/keypress/Select", PlatformTranslators.toRokuKeypressPath(RemoteKey.OK))
        assertEquals(
            listOf("/keypress/Lit_a", "/keypress/Lit_%20", "/keypress/Lit_b"),
            PlatformTranslators.encodeRokuLiteralPaths("a b")
        )
        assertEquals("/search/browse?keyword=dune%202", PlatformTranslators.buildRokuSearchBrowsePath("dune 2"))

        val tizenText = PlatformTranslators.buildTizenTextPayload("hi")
        assertTrue(tizenText.contains("aGk=")) // base64("hi")
        assertTrue(PlatformTranslators.buildTizenKeyPayload(RemoteKey.OK).contains("KEY_ENTER"))

        val webOsPtr = PlatformTranslators.buildWebOsPointerCommand(12.4f, -8.9f, PointerAction.MOVE)
        assertTrue(webOsPtr.contains("dx:12\ndy:-8"))

        assertEquals("/remoteapp/tv/remote_service/c1/actions/sendkey", PlatformTranslators.buildVidaaKeyTopic("c1"))
        assertEquals("KEY_RETURNS", PlatformTranslators.toVidaaKeyPayload(RemoteKey.BACK))

        val airplay = PlatformTranslators.buildAirPlayPlayBody("http://172.20.10.1:8080/media/1", 12.5)
        assertTrue(airplay.contains("Content-Location: http://172.20.10.1:8080/media/1"))

        assertEquals("kdb shell input keyevent 23", PlatformTranslators.buildVegaKdbKeyCommand(RemoteKey.OK))
    }

    @Test
    fun hotspotSubnetAndArpParsing() {
        val arp = """
            IP address       HW type     Flags       HW address            Mask     Device
            192.168.43.18    0x1         0x2         aa:bb:cc:dd:ee:ff     *        ap0
            192.168.43.99    0x1         0x0         00:00:00:00:00:00     *        ap0
            172.20.10.4      0x1         0x6         11:22:33:44:55:66     *        bridge100
        """.trimIndent()
        val entries = HotspotSubnetScanner.parseProcNetArp(arp)
        assertEquals(2, entries.size)
        assertEquals("192.168.43.18", entries[0].ipAddress)
        assertEquals("172.20.10.4", entries[1].ipAddress)

        // iOS Personal Hotspot 172.20.10.0/28 excludes .0, .15, and self (.1) -> 13 candidates
        val iosHosts = HotspotSubnetScanner.enumerateIpv4SubnetCandidates("172.20.10.1", 28)
        assertEquals(13, iosHosts.size)
        assertTrue("172.20.10.2" in iosHosts)
        assertTrue("172.20.10.14" in iosHosts)
        assertFalse("172.20.10.1" in iosHosts)

        val androidHosts = HotspotSubnetScanner.enumerateIpv4SubnetCandidates("192.168.43.1", 24)
        assertEquals(253, androidHosts.size)

        val (plat, port) = HotspotSubnetScanner.inferPlatform(setOf(8060, 8765))
        assertEquals(TvPlatform.ROKU, plat)
        assertNotNull(port)
        assertEquals(8060, port)
    }
}
