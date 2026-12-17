package com.aigameassistant.telegram.platform.capture

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.aigameassistant.telegram.MainActivity
import com.aigameassistant.telegram.R
import com.aigameassistant.telegram.platform.overlay.FloatingControlService
import com.aigameassistant.telegram.vision.ComputerVisionEngine
import com.aigameassistant.telegram.vision.FrameData

/**
 * Android 10 (API 29) compatible Foreground Service for user-authorized MediaProjection screen capture.
 * - Shows a persistent transparent notification with an immediate Stop action.
 * - Handles screen rotation & resolution changes cleanly.
 * - Skips redundant static frames to conserve Samsung Galaxy Note 9 CPU & battery.
 */
class ScreenCaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    private val visionEngine = ComputerVisionEngine()
    private var lastEmittedFrame: FrameData? = null
    private var lastCaptureTimeMs: Long = 0L
    private var captureIntervalMs: Long = 450L
    private var scaleFactor: Float = 0.50f
    private var isPaused: Boolean = false
    private var captureWidth: Int = 540
    private var captureHeight: Int = 1110

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopCaptureInternal()
            stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                captureIntervalMs = intent.getLongExtra(EXTRA_INTERVAL_MS, 450L).coerceAtLeast(50L)
                scaleFactor = intent.getFloatExtra(EXTRA_SCALE_FACTOR, 0.50f).coerceIn(0.25f, 1.0f)

                if (resultCode == Activity.RESULT_OK && resultData != null) {
                    startForegroundWithNotification()
                    startProjection(resultCode, resultData)
                    FloatingControlService.show(this, "مساعد الألعاب")
                } else {
                    ScreenCaptureManager.updateStatus {
                        it.copy(isCapturing = false, lastError = "MediaProjection consent not granted")
                    }
                    stopSelf()
                }
            }
            ACTION_PAUSE -> {
                isPaused = true
                ScreenCaptureManager.updateStatus { it.copy(isPaused = true) }
            }
            ACTION_RESUME -> {
                isPaused = false
                ScreenCaptureManager.updateStatus { it.copy(isPaused = false) }
            }
            ACTION_STOP -> {
                stopCaptureInternal()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (mediaProjection != null) {
            recreateVirtualDisplay()
        }
    }

    override fun onDestroy() {
        stopCaptureInternal()
        super.onDestroy()
    }

    private fun startForegroundWithNotification() {
        ensureNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        stopCaptureInternal()
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = mgr.getMediaProjection(resultCode, data)

        captureThread = HandlerThread("ScreenCaptureWorker").apply { start() }
        captureHandler = Handler(captureThread!!.looper)

        mediaProjection?.registerCallback(projectionCallback, captureHandler)
        recreateVirtualDisplay()

        ScreenCaptureManager.updateStatus {
            it.copy(
                isCapturing = true,
                isPaused = false,
                width = captureWidth,
                height = captureHeight,
                lastError = null
            )
        }
    }

    private fun recreateVirtualDisplay() {
        virtualDisplay?.release()
        imageReader?.close()

        val metrics = DisplayMetrics()
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)

        captureWidth = (metrics.widthPixels * scaleFactor).toInt().coerceAtLeast(240)
        captureHeight = (metrics.heightPixels * scaleFactor).toInt().coerceAtLeast(320)

        imageReader = ImageReader.newInstance(captureWidth, captureHeight, PixelFormat.RGBA_8888, 2)
        imageReader?.setOnImageAvailableListener({ reader ->
            processAvailableImage(reader)
        }, captureHandler)

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "AIGameAssistantDisplay",
            captureWidth,
            captureHeight,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            captureHandler
        )
    }

    private fun processAvailableImage(reader: ImageReader) {
        val image = reader.acquireLatestImage() ?: return
        try {
            val now = System.currentTimeMillis()
            if (isPaused || (now - lastCaptureTimeMs) < captureIntervalMs) {
                return
            }
            lastCaptureTimeMs = now

            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * captureWidth

            val rawBitmap = Bitmap.createBitmap(
                captureWidth + rowPadding / pixelStride,
                captureHeight,
                Bitmap.Config.ARGB_8888
            )
            rawBitmap.copyPixelsFromBuffer(buffer)

            val croppedBitmap = if (rawBitmap.width != captureWidth) {
                Bitmap.createBitmap(rawBitmap, 0, 0, captureWidth, captureHeight).also {
                    rawBitmap.recycle()
                }
            } else {
                rawBitmap
            }

            val frame = try {
                FrameData.fromBitmap(croppedBitmap, now)
            } finally {
                croppedBitmap.recycle()
            }

            // Skip static frames to save CPU/battery on Galaxy Note 9
            val prev = lastEmittedFrame
            if (prev != null && visionEngine.computeFrameDifference(prev, frame) < 0.008f) {
                ScreenCaptureManager.updateStatus {
                    it.copy(framesSkippedStatic = it.framesSkippedStatic + 1)
                }
                return
            }

            lastEmittedFrame = frame
            ScreenCaptureManager.updateStatus {
                it.copy(framesProcessed = it.framesProcessed + 1, width = frame.width, height = frame.height)
            }
            ScreenCaptureManager.emitFrame(frame)
        } catch (t: Throwable) {
            ScreenCaptureManager.updateStatus { it.copy(lastError = t.localizedMessage) }
        } finally {
            image.close()
        }
    }

    private fun stopCaptureInternal() {
        isPaused = false
        lastEmittedFrame = null
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        mediaProjection?.unregisterCallback(projectionCallback)
        mediaProjection?.stop()
        mediaProjection = null
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        ScreenCaptureManager.updateStatus { it.copy(isCapturing = false, isPaused = false) }
        FloatingControlService.hide(this)
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_capture),
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ScreenCaptureService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_capture_title))
            .setContentText(getString(R.string.notification_capture_text))
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .setContentIntent(openAppIntent)
            .addAction(android.R.drawable.ic_media_pause, getString(R.string.action_stop), stopIntent)
            .build()
    }

    companion object {
        const val ACTION_START = "com.aigameassistant.telegram.action.START_CAPTURE"
        const val ACTION_PAUSE = "com.aigameassistant.telegram.action.PAUSE_CAPTURE"
        const val ACTION_RESUME = "com.aigameassistant.telegram.action.RESUME_CAPTURE"
        const val ACTION_STOP = "com.aigameassistant.telegram.action.STOP_CAPTURE"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_INTERVAL_MS = "extra_interval_ms"
        const val EXTRA_SCALE_FACTOR = "extra_scale_factor"
        private const val CHANNEL_ID = "ai_game_assistant_capture_channel"
        private const val NOTIFICATION_ID = 1001
    }
}
