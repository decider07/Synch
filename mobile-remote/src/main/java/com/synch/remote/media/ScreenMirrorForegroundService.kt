package com.synch.remote.media

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Process
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

enum class MirrorPreset(val label: String, val maxLongEdge: Int, val fps: Int, val jpegQuality: Int) {
    FAST_540P("540p Fast", 960, 18, 62),
    BALANCED_720P("720p HD", 1280, 20, 72),
    CRISP_1080P("1080p Crisp", 1920, 24, 80)
}

data class MirrorSessionStatus(
    val isMirroring: Boolean = false,
    val audioActive: Boolean = false,
    val width: Int = 1280,
    val height: Int = 720,
    val fps: Int = 20,
    val framesSent: Long = 0L,
    val error: String? = null
)

object MirrorControllerHolder {
    private val _status = MutableStateFlow(MirrorSessionStatus())
    val status: StateFlow<MirrorSessionStatus> = _status.asStateFlow()

    internal var pendingResultCode: Int = Activity.RESULT_CANCELED
    internal var pendingResultData: Intent? = null
    internal var pendingPreset: MirrorPreset = MirrorPreset.BALANCED_720P
    internal var pendingAudioEnabled: Boolean = true

    fun setPendingProjection(resultCode: Int, data: Intent, preset: MirrorPreset, audioEnabled: Boolean) {
        pendingResultCode = resultCode
        pendingResultData = data
        pendingPreset = preset
        pendingAudioEnabled = audioEnabled
    }

    internal fun updateStatus(status: MirrorSessionStatus) {
        _status.value = status
    }
}

/**
 * Captures the Android screen (`MediaProjection` + `ImageReader` + `VirtualDisplay`) AND internal
 * system playback audio (`AudioPlaybackCaptureConfiguration` + `AudioRecord` on Android 10+)
 * inside a `mediaProjection` ForegroundService, publishing live JPEG frames (`/mirror/stream.mjpeg`)
 * and 44.1kHz stereo 16-bit PCM audio chunks (`/mirror/audio.pcm`) to `SharedMediaServerHolder.instance`.
 */
class ScreenMirrorForegroundService : Service() {

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var audioRecord: AudioRecord? = null
    private var audioThread: Thread? = null
    private val audioRunning = AtomicBoolean(false)
    private val isEncoding = AtomicBoolean(false)
    private var lastFrameAtMs = 0L
    private var framesSent = 0L
    private var audioActive = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCaptureAndSelf()
            return START_NOT_STICKY
        }

        ensureChannel()
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("CYTV Screen Mirroring")
            .setContentText("Casting phone screen & audio over local hotspot (:8080)")
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notification)
        }

        val data = MirrorControllerHolder.pendingResultData
        val resultCode = MirrorControllerHolder.pendingResultCode
        val preset = MirrorControllerHolder.pendingPreset
        val enableAudio = MirrorControllerHolder.pendingAudioEnabled
        MirrorControllerHolder.pendingResultData = null

        if (resultCode != Activity.RESULT_OK || data == null) {
            MirrorControllerHolder.updateStatus(
                MirrorSessionStatus(isMirroring = false, error = "Screen capture permission not granted")
            )
            stopSelf()
            return START_NOT_STICKY
        }

        startCapture(resultCode, data, preset, enableAudio)
        return START_NOT_STICKY
    }

    private fun startCapture(resultCode: Int, data: Intent, preset: MirrorPreset, enableAudio: Boolean) {
        tearDownProjection()
        SharedMediaServerHolder.instance.start(wait = false)

        val (capW, capH, densityDpi) = computeCaptureDimensions(preset.maxLongEdge)
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = mgr.getMediaProjection(resultCode, data) ?: run {
            MirrorControllerHolder.updateStatus(MirrorSessionStatus(error = "MediaProjection unavailable"))
            stopSelf()
            return
        }
        projection = mp

        val thread = HandlerThread("CytvMirrorCapture").apply { start() }
        captureThread = thread
        val handler = Handler(thread.looper)
        captureHandler = handler

        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopCaptureAndSelf()
            }
        }, handler)

        audioActive = if (enableAudio) startAudioCapture(mp) else false

        val reader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        val minIntervalMs = (1000L / preset.fps.coerceIn(5, 30))
        val jpegOut = ByteArrayOutputStream(128 * 1024)
        framesSent = 0L

        reader.setOnImageAvailableListener({ r ->
            val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            val now = System.currentTimeMillis()
            if (now - lastFrameAtMs < minIntervalMs || !isEncoding.compareAndSet(false, true)) {
                image.close()
                return@setOnImageAvailableListener
            }
            lastFrameAtMs = now
            try {
                val plane = image.planes[0]
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * capW
                val paddedW = capW + rowPadding / pixelStride

                val paddedBmp = Bitmap.createBitmap(paddedW, capH, Bitmap.Config.ARGB_8888)
                paddedBmp.copyPixelsFromBuffer(plane.buffer)
                val cleanBmp = if (rowPadding == 0) {
                    paddedBmp
                } else {
                    Bitmap.createBitmap(paddedBmp, 0, 0, capW, capH).also { paddedBmp.recycle() }
                }

                jpegOut.reset()
                cleanBmp.compress(Bitmap.CompressFormat.JPEG, preset.jpegQuality, jpegOut)
                cleanBmp.recycle()

                SharedMediaServerHolder.instance.publishMirrorFrame(jpegOut.toByteArray())
                framesSent++
                MirrorControllerHolder.updateStatus(
                    MirrorSessionStatus(
                        isMirroring = true,
                        audioActive = audioActive,
                        width = capW,
                        height = capH,
                        fps = preset.fps,
                        framesSent = framesSent
                    )
                )
            } catch (t: Throwable) {
                MirrorControllerHolder.updateStatus(
                    MirrorSessionStatus(isMirroring = true, audioActive = audioActive, width = capW, height = capH, error = t.message)
                )
            } finally {
                image.close()
                isEncoding.set(false)
            }
        }, handler)

        virtualDisplay = mp.createVirtualDisplay(
            "CYTV-Mirror",
            capW,
            capH,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )

        MirrorControllerHolder.updateStatus(
            MirrorSessionStatus(
                isMirroring = true,
                audioActive = audioActive,
                width = capW,
                height = capH,
                fps = preset.fps
            )
        )
    }

    @SuppressLint("MissingPermission")
    private fun startAudioCapture(mp: MediaProjection): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        Log.d(AUDIO_LOG_TAG, "startAudioCapture: RECORD_AUDIO granted=$granted, sampleRate=$AUDIO_SAMPLE_RATE_HZ")
        if (!granted) return false

        return runCatching {
            val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mp)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(AUDIO_SAMPLE_RATE_HZ)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()

            val minBuf = AudioRecord.getMinBufferSize(
                AUDIO_SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val record = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuf * 2)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()

            Log.d(AUDIO_LOG_TAG, "AudioRecord state=${record.state} (expected=${AudioRecord.STATE_INITIALIZED}), minBuf=$minBuf")
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                return false
            }

            audioRecord = record
            audioRunning.set(true)
            record.startRecording()

            audioThread = Thread {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                val chunkBuf = ByteArray(4096)
                var totalRead = 0L
                var peakSample = 0
                var nonZeroSamples = 0L
                var lastDiagMs = System.currentTimeMillis()
                while (audioRunning.get()) {
                    val read = record.read(chunkBuf, 0, chunkBuf.size)
                    val alignedRead = read - (read % 4)
                    if (alignedRead > 0) {
                        totalRead += alignedRead
                        var i = 0
                        while (i + 1 < alignedRead) {
                            val sample = ((chunkBuf[i + 1].toInt() shl 8) or (chunkBuf[i].toInt() and 0xFF)).toShort().toInt()
                            val absSample = kotlin.math.abs(sample)
                            if (absSample > 0) nonZeroSamples++
                            if (absSample > peakSample) peakSample = absSample
                            i += 2
                        }
                        SharedMediaServerHolder.instance.publishMirrorAudioChunk(chunkBuf.copyOf(alignedRead))
                        val now = System.currentTimeMillis()
                        if (now - lastDiagMs >= 2000L) {
                            Log.d(
                                AUDIO_LOG_TAG,
                                "Phone capture: recordState=${record.recordingState}, bytesRead=$totalRead, nonZeroSamples=$nonZeroSamples, peak=$peakSample"
                            )
                            lastDiagMs = now
                            peakSample = 0
                        }
                    } else if (read < 0) {
                        Log.w(AUDIO_LOG_TAG, "AudioRecord.read returned error=$read")
                        break
                    }
                }
            }.apply {
                name = "CytvMirrorAudio"
                start()
            }
            true
        }.onFailure { err ->
            Log.e(AUDIO_LOG_TAG, "startAudioCapture failed: ${err.message}", err)
        }.getOrDefault(false)
    }

    private fun computeCaptureDimensions(maxLongEdge: Int): Triple<Int, Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        val rawW = metrics.widthPixels.coerceAtLeast(360)
        val rawH = metrics.heightPixels.coerceAtLeast(640)
        val longEdge = maxOf(rawW, rawH)
        val scale = if (longEdge > maxLongEdge) maxLongEdge.toFloat() / longEdge.toFloat() else 1f
        val outW = ((rawW * scale).toInt() and 1.inv()).coerceAtLeast(320)
        val outH = ((rawH * scale).toInt() and 1.inv()).coerceAtLeast(320)
        return Triple(outW, outH, metrics.densityDpi)
    }

    private fun stopCaptureAndSelf() {
        tearDownProjection()
        SharedMediaServerHolder.instance.clearMirrorFrames()
        MirrorControllerHolder.updateStatus(MirrorSessionStatus(isMirroring = false))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun tearDownProjection() {
        audioRunning.set(false)
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        runCatching { audioThread?.join(250) }
        audioThread = null
        audioActive = false

        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { projection?.stop() }
        projection = null
        runCatching { captureThread?.quitSafely() }
        captureThread = null
        captureHandler = null
    }

    override fun onDestroy() {
        tearDownProjection()
        SharedMediaServerHolder.instance.clearMirrorFrames()
        MirrorControllerHolder.updateStatus(MirrorSessionStatus(isMirroring = false))
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "CYTV Screen Mirror", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    companion object {
        const val AUDIO_LOG_TAG = "SynchMirrorAudio"
        const val AUDIO_SAMPLE_RATE_HZ = 48000
        const val AUDIO_CHANNELS = 2
        const val ACTION_START = "com.synch.remote.MIRROR_START"
        const val ACTION_STOP = "com.synch.remote.MIRROR_STOP"
        private const val CHANNEL_ID = "cytv_screen_mirror"
        private const val NOTIF_ID = 8081

        fun stop(context: Context) {
            val intent = Intent(context, ScreenMirrorForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
