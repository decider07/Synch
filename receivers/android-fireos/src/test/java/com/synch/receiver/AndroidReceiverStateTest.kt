package com.synch.receiver

import com.synch.remote.shared.protocol.AspectMode
import com.synch.remote.shared.protocol.MediaControlAction
import com.synch.remote.shared.protocol.MediaKind
import com.synch.remote.shared.protocol.MediaQueueItem
import com.synch.remote.shared.protocol.OverlayMode
import com.synch.remote.shared.protocol.WsMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidReceiverStateTest {

    @Test
    fun receiverStateBusHandlesQueueRotationAndCanvasFallback() {
        ReceiverStateBus.applyMessage(WsMessage.CloseOverlay)
        val queue = listOf(
            MediaQueueItem("http://192.168.43.1:8080/media/1", "Video 1", "video/mp4", MediaKind.VIDEO),
            MediaQueueItem("http://192.168.43.1:8080/media/2", "Track 2", "audio/mp3", MediaKind.AUDIO)
        )
        val st1 = ReceiverStateBus.applyMessage(WsMessage.MediaPlayQueue(queue, startIndex = 0, loopQueue = false))
        assertEquals(OverlayMode.MEDIA, st1.overlayMode)
        assertEquals("Video 1", st1.currentItem?.title)

        val st2 = ReceiverStateBus.applyMessage(WsMessage.MediaSetTransform(270, AspectMode.RATIO_21_9))
        assertEquals(270, st2.transform.rotationDegrees)
        assertEquals(AspectMode.RATIO_21_9, st2.transform.aspectMode)

        val st3 = ReceiverStateBus.applyMessage(WsMessage.MediaControl(MediaControlAction.NEXT))
        assertEquals(1, st3.currentIndex)
        assertEquals("Track 2", st3.currentItem?.title)

        assertTrue(Html5CanvasFallback.HTML.contains("DrawStrokeStart"))
        assertTrue(Html5CanvasFallback.HTML.contains("LaserMove"))

        val mirrorStart = ReceiverStateBus.applyMessage(
            WsMessage.MirrorStart(
                streamUrl = "http://192.168.43.1:8080/mirror/stream.mjpeg",
                audioStreamUrl = "http://192.168.43.1:8080/mirror/audio.pcm"
            )
        )
        assertEquals(OverlayMode.MIRROR, mirrorStart.overlayMode)
        assertEquals("http://192.168.43.1:8080/mirror/stream.mjpeg", mirrorStart.mirrorStreamUrl)
        assertEquals("http://192.168.43.1:8080/mirror/audio.pcm", mirrorStart.mirrorAudioUrl)

        val mirrorStop = ReceiverStateBus.applyMessage(WsMessage.MirrorStop)
        assertEquals(OverlayMode.NONE, mirrorStop.overlayMode)
        assertEquals(null, mirrorStop.mirrorStreamUrl)
        assertEquals(null, mirrorStop.mirrorAudioUrl)
    }
}
