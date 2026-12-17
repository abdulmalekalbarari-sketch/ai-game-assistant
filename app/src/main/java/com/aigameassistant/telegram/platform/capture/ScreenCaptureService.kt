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
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.aigameassistant.telegram.MainActivity
import com.aigameassistant.telegram.R
import com.aigameassistant.telegram.platform.automation.TouchAutomationService
import com.aigameassistant.telegram.vision.ComputerVisionEngine
import com.aigameassistant.telegram.vision.FrameData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground MediaProjection service with an EMBEDDED draggable Glassmorphism Floating Control Bar.
 * Drawing the floating bar directly from this active Foreground Service guarantees visibility over Telegram
 * on Android 10 (Galaxy Note 9) without background-service restrictions.
 *
 * Safety-first default: ALWAYS starts PAUSED (isPaused = true) until the user taps ▶ or 🤖 inside the game.
 */
class ScreenCaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var statusJob: Job? = null

    private val visionEngine = ComputerVisionEngine()
    private var lastEmittedFrame: FrameData? = null
    private var lastRawFrame: FrameData? = null
    private var lastCaptureTimestampMs: Long = 0L

    @Volatile
    private var captureIntervalMs: Long = 450L

    @Volatile
    private var scaleFactor: Float = 0.50f

    // CRITICAL SAFETY: Always starts PAUSED so nothing taps while user switches to Telegram!
    @Volatile
    private var isPaused: Boolean = true

    @Volatile
    private var pendingSingleCloudShot: Boolean = false

    private var captureWidth: Int = 540
    private var captureHeight: Int = 1110
    private var currentGameTitle: String = "مساعد الألعاب"

    // Embedded Floating Control Bar views
    private var windowManager: WindowManager? = null
    private var overlayRoot: View? = null
    private var playPauseBtnRef: TextView? = null
    private var statusTextRef: TextView? = null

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
                currentGameTitle = intent.getStringExtra(EXTRA_GAME_TITLE) ?: "مساعد الألعاب"
                isPaused = true // Always start paused!

                if (resultCode == Activity.RESULT_OK && resultData != null) {
                    startForegroundWithNotification()
                    startProjection(resultCode, resultData)
                    mainHandler.post { showEmbeddedFloatingBar() }
                } else {
                    ScreenCaptureManager.updateStatus {
                        it.copy(isCapturing = false, isPaused = true, lastError = "MediaProjection consent not granted")
                    }
                    stopSelf()
                }
            }
            ACTION_PAUSE -> {
                isPaused = true
                TouchAutomationService.getInstance()?.requestEmergencyStop()
                ScreenCaptureManager.updateStatus { it.copy(isPaused = true) }
                ScreenCaptureManager.updateFloatingStatus("متوقف مؤقتاً")
                mainHandler.post { updatePlayPauseVisual() }
            }
            ACTION_RESUME -> {
                isPaused = false
                TouchAutomationService.getInstance()?.clearEmergencyStop()
                ScreenCaptureManager.updateStatus { it.copy(isPaused = false) }
                ScreenCaptureManager.updateFloatingStatus("يعمل تلقائياً الآن...")
                mainHandler.post { updatePlayPauseVisual() }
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
        serviceScope.cancel()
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
        stopProjectionOnly()
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = mgr.getMediaProjection(resultCode, data)

        captureThread = HandlerThread("ScreenCaptureWorker").apply { start() }
        captureHandler = Handler(captureThread!!.looper)
        mediaProjection?.registerCallback(projectionCallback, captureHandler)

        recreateVirtualDisplay()
        ScreenCaptureManager.updateStatus {
            it.copy(isCapturing = true, isPaused = true, width = captureWidth, height = captureHeight, lastError = null)
        }
        ScreenCaptureManager.updateFloatingStatus("جاهز — افتح اللعبة واضغط ▶ أو 🤖")
    }

    private fun recreateVirtualDisplay() {
        virtualDisplay?.release()
        imageReader?.close()

        val metrics = DisplayMetrics()
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)

        captureWidth = (metrics.widthPixels * scaleFactor).toInt().coerceAtLeast(360)
        captureHeight = (metrics.heightPixels * scaleFactor).toInt().coerceAtLeast(640)

        imageReader = ImageReader.newInstance(captureWidth, captureHeight, PixelFormat.RGBA_8888, 2)
        imageReader?.setOnImageAvailableListener({ reader ->
            handleLatestImage(reader)
        }, captureHandler)

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "AIGameAssistantCapture",
            captureWidth,
            captureHeight,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            captureHandler
        )
    }

    private fun handleLatestImage(reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (_: Throwable) {
            null
        } ?: return

        try {
            val now = System.currentTimeMillis()
            val wantCloudShot = pendingSingleCloudShot

            // If paused AND no single cloud shot requested, still refresh lastRawFrame every 600ms lightly
            if (isPaused && !wantCloudShot && (now - lastCaptureTimestampMs < 600L)) return
            if (!isPaused && !wantCloudShot && (now - lastCaptureTimestampMs < captureIntervalMs)) return
            lastCaptureTimestampMs = now

            val plane = image.planes.firstOrNull() ?: return
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * captureWidth

            val bitmapWidth = captureWidth + rowPadding / pixelStride
            val rawBitmap = Bitmap.createBitmap(bitmapWidth, captureHeight, Bitmap.Config.ARGB_8888)
            rawBitmap.copyPixelsFromBuffer(buffer)

            val croppedBitmap = if (bitmapWidth != captureWidth) {
                Bitmap.createBitmap(rawBitmap, 0, 0, captureWidth, captureHeight).also { rawBitmap.recycle() }
            } else {
                rawBitmap
            }

            val pixels = IntArray(captureWidth * captureHeight)
            croppedBitmap.getPixels(pixels, 0, captureWidth, 0, 0, captureWidth, captureHeight)
            croppedBitmap.recycle()

            val frame = FrameData(
                width = captureWidth,
                height = captureHeight,
                pixels = pixels,
                timestampMs = now
            )
            lastRawFrame = frame

            if (wantCloudShot) {
                pendingSingleCloudShot = false
                ScreenCaptureManager.emitCloudFrame(frame)
                return
            }

            if (isPaused) return

            val prev = lastEmittedFrame
            if (prev != null && visionEngine.computeFrameDifference(prev, frame) < 0.003f) {
                ScreenCaptureManager.updateStatus { it.copy(framesSkippedStatic = it.framesSkippedStatic + 1) }
                // Still emit every ~1.2s so active games don't stall
                if (now - prev.timestampMs < 1200L) return
            }

            lastEmittedFrame = frame
            ScreenCaptureManager.updateStatus {
                it.copy(framesProcessed = it.framesProcessed + 1, width = captureWidth, height = captureHeight)
            }
            ScreenCaptureManager.emitFrame(frame)
        } finally {
            image.close()
        }
    }

    private fun showEmbeddedFloatingBar() {
        if (!Settings.canDrawOverlays(this)) return
        if (overlayRoot != null) {
            updatePlayPauseVisual()
            return
        }
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 140
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 14, 22, 14)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#DD0F172A"))
                cornerRadius = 36f
                setStroke(2, Color.parseColor("#AA38BDF8"))
            }
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val playPauseBtn = TextView(this).apply {
            text = "▶ تشغيل"
            setTextColor(Color.parseColor("#10B981"))
            textSize = 13f
            setPadding(14, 8, 14, 8)
            setOnClickListener {
                isPaused = !isPaused
                if (isPaused) {
                    TouchAutomationService.getInstance()?.requestEmergencyStop()
                    ScreenCaptureManager.updateStatus { it.copy(isPaused = true) }
                    ScreenCaptureManager.updateFloatingStatus("متوقف مؤقتاً")
                } else {
                    TouchAutomationService.getInstance()?.clearEmergencyStop()
                    ScreenCaptureManager.updateStatus { it.copy(isPaused = false) }
                    ScreenCaptureManager.updateFloatingStatus("يعمل تلقائياً الآن...")
                }
                updatePlayPauseVisual()
            }
        }
        playPauseBtnRef = playPauseBtn

        val cloudBtn = TextView(this).apply {
            text = "🤖 ذكاء"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 13f
            setPadding(14, 8, 14, 8)
            setOnClickListener {
                ScreenCaptureManager.updateFloatingStatus("جاري سؤال Gemini...")
                val cached = lastRawFrame
                if (cached != null) {
                    ScreenCaptureManager.emitCloudFrame(cached)
                } else {
                    pendingSingleCloudShot = true
                }
            }
        }

        val stopBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#F43F5E"))
            textSize = 14f
            setPadding(14, 8, 8, 8)
            setOnClickListener {
                TouchAutomationService.getInstance()?.requestEmergencyStop()
                stopCaptureInternal()
                stopSelf()
            }
        }

        topRow.addView(playPauseBtn)
        topRow.addView(cloudBtn)
        topRow.addView(stopBtn)

        val statusTv = TextView(this).apply {
            text = "جاهز — افتح اللعبة واضغط ▶ أو 🤖"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 11f
            setPadding(8, 4, 8, 0)
            maxLines = 2
        }
        statusTextRef = statusTv

        root.addView(topRow)
        root.addView(statusTv)

        // Smooth dragging anywhere on the screen
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        root.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    runCatching { windowManager?.updateViewLayout(root, params) }
                    true
                }
                else -> false
            }
        }

        runCatching {
            windowManager?.addView(root, params)
            overlayRoot = root
        }

        statusJob?.cancel()
        statusJob = serviceScope.launch {
            ScreenCaptureManager.floatingStatusText.collect { msg ->
                statusTextRef?.text = msg
            }
        }
    }

    private fun updatePlayPauseVisual() {
        playPauseBtnRef?.apply {
            if (isPaused) {
                text = "▶ تشغيل"
                setTextColor(Color.parseColor("#10B981"))
            } else {
                text = "⏸ إيقاف"
                setTextColor(Color.parseColor("#F59E0B"))
            }
        }
    }

    private fun removeEmbeddedFloatingBar() {
        statusJob?.cancel()
        statusJob = null
        mainHandler.post {
            overlayRoot?.let { v ->
                runCatching { windowManager?.removeView(v) }
            }
            overlayRoot = null
            playPauseBtnRef = null
            statusTextRef = null
        }
    }

    private fun stopProjectionOnly() {
        isPaused = true
        lastEmittedFrame = null
        lastRawFrame = null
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
    }

    private fun stopCaptureInternal() {
        stopProjectionOnly()
        removeEmbeddedFloatingBar()
        ScreenCaptureManager.updateStatus { it.copy(isCapturing = false, isPaused = true) }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "مساعد الألعاب الذكي",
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
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ScreenCaptureService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("مساعد الألعاب الذكي جاهز")
            .setContentText("افتح تيليجرام واستخدم الاختصار العائم للتحكم")
            .setContentIntent(openAppIntent)
            .addAction(0, "إيقاف", stopIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "ai_game_assistant_capture"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.aigameassistant.telegram.action.START_CAPTURE"
        const val ACTION_PAUSE = "com.aigameassistant.telegram.action.PAUSE_CAPTURE"
        const val ACTION_RESUME = "com.aigameassistant.telegram.action.RESUME_CAPTURE"
        const val ACTION_STOP = "com.aigameassistant.telegram.action.STOP_CAPTURE"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_INTERVAL_MS = "extra_interval_ms"
        const val EXTRA_SCALE_FACTOR = "extra_scale_factor"
        const val EXTRA_GAME_TITLE = "extra_game_title"
    }
}
