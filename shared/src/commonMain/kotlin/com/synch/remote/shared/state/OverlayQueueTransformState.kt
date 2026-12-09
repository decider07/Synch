package com.synch.remote.shared.state

import com.synch.remote.shared.protocol.AspectMode
import com.synch.remote.shared.protocol.MediaControlAction
import com.synch.remote.shared.protocol.MediaKind
import com.synch.remote.shared.protocol.MediaQueueItem
import com.synch.remote.shared.protocol.MediaTransform
import com.synch.remote.shared.protocol.OverlayMode
import com.synch.remote.shared.protocol.WsMessage

data class CanvasPoint(val x: Float, val y: Float)

data class CanvasStroke(
    val strokeId: String,
    val colorHex: String,
    val widthPx: Float,
    val isEraser: Boolean,
    val points: List<CanvasPoint>
)

data class LaserState(
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val visible: Boolean = false,
    val colorHex: String = "#FF2D55"
)

data class ReceiverUiState(
    val overlayMode: OverlayMode = OverlayMode.NONE,
    val strokes: List<CanvasStroke> = emptyList(),
    val laser: LaserState = LaserState(),
    val queue: List<MediaQueueItem> = emptyList(),
    val currentIndex: Int = 0,
    val loopQueue: Boolean = false,
    val isPlaying: Boolean = false,
    val slideshowEnabled: Boolean = false,
    val slideshowIntervalSec: Int = 5,
    val kenBurnsEnabled: Boolean = true,
    val transform: MediaTransform = MediaTransform(),
    val mirrorStreamUrl: String? = null,
    val mirrorAudioUrl: String? = null,
    val mirrorAudioSampleRateHz: Int = 44100,
    val mirrorAudioChannels: Int = 2
) {
    val currentItem: MediaQueueItem?
        get() = queue.getOrNull(currentIndex)
}

class OverlayQueueTransformReducer {

    fun reduce(state: ReceiverUiState, msg: WsMessage): ReceiverUiState = when (msg) {
        is WsMessage.OpenOverlay -> state.copy(
            overlayMode = msg.mode,
            laser = if (msg.mode == OverlayMode.LASER) state.laser else state.laser.copy(visible = false)
        )

        WsMessage.CloseOverlay -> state.copy(
            overlayMode = OverlayMode.NONE,
            laser = state.laser.copy(visible = false),
            isPlaying = false,
            mirrorStreamUrl = null,
            mirrorAudioUrl = null
        )

        is WsMessage.DrawStrokeStart -> {
            val newStroke = CanvasStroke(
                strokeId = msg.strokeId,
                colorHex = msg.colorHex,
                widthPx = msg.widthPx,
                isEraser = msg.isEraser,
                points = listOf(CanvasPoint(msg.x.coerceIn(0f, 1f), msg.y.coerceIn(0f, 1f)))
            )
            state.copy(
                overlayMode = OverlayMode.CANVAS,
                strokes = state.strokes + newStroke
            )
        }

        is WsMessage.DrawStrokeMove -> {
            val updated = state.strokes.map { stroke ->
                if (stroke.strokeId == msg.strokeId) {
                    stroke.copy(points = stroke.points + CanvasPoint(msg.x.coerceIn(0f, 1f), msg.y.coerceIn(0f, 1f)))
                } else stroke
            }
            state.copy(strokes = updated)
        }

        is WsMessage.DrawStrokeEnd -> state

        WsMessage.CanvasUndo -> state.copy(
            strokes = if (state.strokes.isNotEmpty()) state.strokes.dropLast(1) else emptyList()
        )

        WsMessage.CanvasClear -> state.copy(strokes = emptyList())

        is WsMessage.LaserMove -> state.copy(
            overlayMode = if (state.overlayMode == OverlayMode.NONE && msg.visible) OverlayMode.LASER else state.overlayMode,
            laser = LaserState(
                x = msg.x.coerceIn(0f, 1f),
                y = msg.y.coerceIn(0f, 1f),
                visible = msg.visible,
                colorHex = msg.colorHex
            )
        )

        is WsMessage.MediaShowPhoto -> {
            val items = msg.urls.mapIndexed { idx, url ->
                MediaQueueItem(
                    url = url,
                    title = "Photo ${idx + 1}",
                    mimeType = "image/*",
                    kind = MediaKind.PHOTO
                )
            }
            val safeIndex = if (items.isEmpty()) 0 else msg.startIndex.coerceIn(0, items.lastIndex)
            state.copy(
                overlayMode = OverlayMode.MEDIA,
                queue = items,
                currentIndex = safeIndex,
                slideshowEnabled = items.size > 1,
                slideshowIntervalSec = msg.slideshowIntervalSec.coerceAtLeast(1),
                kenBurnsEnabled = msg.kenBurnsEnabled,
                isPlaying = items.isNotEmpty()
            )
        }

        is WsMessage.MediaPlayQueue -> {
            val safeIndex = if (msg.items.isEmpty()) 0 else msg.startIndex.coerceIn(0, msg.items.lastIndex)
            state.copy(
                overlayMode = OverlayMode.MEDIA,
                queue = msg.items,
                currentIndex = safeIndex,
                loopQueue = msg.loopQueue,
                slideshowEnabled = msg.items.getOrNull(safeIndex)?.kind == MediaKind.PHOTO && msg.items.size > 1,
                isPlaying = msg.items.isNotEmpty()
            )
        }

        is WsMessage.MediaSetTransform -> state.copy(
            transform = MediaTransform(msg.rotationDegrees, msg.aspectMode).normalized()
        )

        is WsMessage.MediaControl -> applyMediaControl(state, msg.action)

        is WsMessage.MirrorStart -> state.copy(
            overlayMode = OverlayMode.MIRROR,
            mirrorStreamUrl = msg.streamUrl,
            mirrorAudioUrl = msg.audioStreamUrl,
            mirrorAudioSampleRateHz = msg.audioSampleRateHz,
            mirrorAudioChannels = msg.audioChannels,
            isPlaying = true
        )

        WsMessage.MirrorStop -> state.copy(
            overlayMode = if (state.overlayMode == OverlayMode.MIRROR) OverlayMode.NONE else state.overlayMode,
            mirrorStreamUrl = null,
            mirrorAudioUrl = null,
            isPlaying = if (state.overlayMode == OverlayMode.MIRROR) false else state.isPlaying
        )

        is WsMessage.Ping, is WsMessage.Pong -> state
    }

    private fun applyMediaControl(state: ReceiverUiState, action: MediaControlAction): ReceiverUiState =
        when (action) {
            MediaControlAction.PLAY_PAUSE -> state.copy(isPlaying = !state.isPlaying)
            MediaControlAction.NEXT -> advanceQueue(state, delta = 1)
            MediaControlAction.PREV -> advanceQueue(state, delta = -1)
            MediaControlAction.TOGGLE_SLIDESHOW -> state.copy(slideshowEnabled = !state.slideshowEnabled)
            MediaControlAction.ROTATE_CW -> state.copy(transform = state.transform.rotateCw())
            MediaControlAction.CYCLE_ASPECT -> state.copy(transform = state.transform.cycleAspect())
            MediaControlAction.SEEK_FORWARD, MediaControlAction.SEEK_BACK -> state
        }

    fun advanceQueue(state: ReceiverUiState, delta: Int): ReceiverUiState {
        if (state.queue.isEmpty()) return state
        val size = state.queue.size
        val target = state.currentIndex + delta
        val nextIndex = when {
            target in 0 until size -> target
            state.loopQueue -> ((target % size) + size) % size
            target >= size -> size - 1
            else -> 0
        }
        return state.copy(currentIndex = nextIndex, isPlaying = true)
    }

    fun reorderQueue(state: ReceiverUiState, fromIndex: Int, toIndex: Int): ReceiverUiState {
        if (fromIndex !in state.queue.indices || toIndex !in state.queue.indices || fromIndex == toIndex) {
            return state
        }
        val currentItem = state.queue[state.currentIndex]
        val mutable = state.queue.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        val newCurrent = mutable.indexOf(currentItem).coerceAtLeast(0)
        return state.copy(queue = mutable, currentIndex = newCurrent)
    }

    fun removeFromQueue(state: ReceiverUiState, index: Int): ReceiverUiState {
        if (index !in state.queue.indices) return state
        val mutable = state.queue.toMutableList()
        mutable.removeAt(index)
        val newIndex = when {
            mutable.isEmpty() -> 0
            index < state.currentIndex -> state.currentIndex - 1
            state.currentIndex >= mutable.size -> mutable.lastIndex
            else -> state.currentIndex
        }
        return state.copy(queue = mutable, currentIndex = newIndex)
    }
}
