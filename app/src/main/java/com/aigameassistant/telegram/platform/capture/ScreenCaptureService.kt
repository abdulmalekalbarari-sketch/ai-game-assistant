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
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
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
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.aigameassistant.telegram.MainActivity
import com.aigameassistant.telegram.R
import com.aigameassistant.telegram.ai.CloudAIRepository
import com.aigameassistant.telegram.domain.model.GameId
import com.aigameassistant.telegram.data.repository.SettingsRepository
import com.aigameassistant.telegram.platform.automation.TouchAutomationService
import com.aigameassistant.telegram.vision.ComputerVisionEngine
import com.aigameassistant.telegram.vision.FrameData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Foreground MediaProjection service with:
 * 1. Embedded draggable Glassmorphism Floating Control Bar (guaranteed visible over Telegram on Android 10).
 * 2. Transparent non-touchable Memory X-Ray Overlay (draws real miniature thumbnails over closed Memory cards).
 * 3. Direct Foreground-Service Gemini Cloud Advisor (never frozen by Samsung background limits).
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
    private var gameNameJob: Job? = null
    private var xrayJob: Job? = null
    private var cloudRequestJob: Job? = null

    private val visionEngine = ComputerVisionEngine()
    private val cloudRepo = CloudAIRepository()
    private lateinit var settingsRepository: SettingsRepository

    private var lastEmittedFrame: FrameData? = null
    private var lastRawFrame: FrameData? = null
    private var lastCaptureTimestampMs: Long = 0L

    @Volatile
    private var captureIntervalMs: Long = 450L

    @Volatile
    private var scaleFactor: Float = 0.50f

    // Always starts PAUSED so nothing taps while switching to Telegram
    @Volatile
    private var isPaused: Boolean = true

    @Volatile
    private var pendingSingleCloudShot: Boolean = false

    private var captureWidth: Int = 540
    private var captureHeight: Int = 1110
    private var currentGameTitle: String = "مساعد الألعاب"

    // Embedded Floating Control Bar + Transparent X-Ray Overlay views
    private var windowManager: WindowManager? = null
    private var overlayRoot: View? = null
    private var xrayOverlayView: MemoryXRayOverlayView? = null
    private var playPauseBtnRef: TextView? = null
    private var statusTextRef: TextView? = null
    private var gamePickerBtnRef: TextView? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopCaptureInternal()
            stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(applicationContext)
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
                captureIntervalMs = intent.getLongExtra(EXTRA_INTERVAL_MS, 450L).coerceAtLeast(30L)
                scaleFactor = intent.getFloatExtra(EXTRA_SCALE_FACTOR, 0.50f).coerceIn(0.25f, 1.0f)
                currentGameTitle = intent.getStringExtra(EXTRA_GAME_TITLE) ?: "مساعد الألعاب"
                isPaused = true

                if (resultCode == Activity.RESULT_OK && resultData != null) {
                    startForegroundWithNotification()
                    startProjection(resultCode, resultData)
                    mainHandler.post {
                        showMemoryXRayOverlay()
                        showEmbeddedFloatingBar()
                    }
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
                lastEmittedFrame = null
                TouchAutomationService.getInstance()?.clearEmergencyStop()
                ScreenCaptureManager.updateStatus { it.copy(isPaused = false) }
                ScreenCaptureManager.updateFloatingStatus("يعمل الآن...")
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

            if (isPaused && !wantCloudShot && (now - lastCaptureTimestampMs < 500L)) return
            val effectiveInterval = when (ScreenCaptureManager.activeGameId) {
                GameId.TOWER -> 45L
                GameId.THORNS, GameId.CLIMB -> 65L
                GameId.LUMBERJACK, GameId.KUNG_FU -> 75L
                GameId.NUMBERS -> 75L
                GameId.SIMILARITY, GameId.NINJA -> 85L
                GameId.MEMORY -> 95L
                GameId.ROPE_PULL -> 115L
                else -> captureIntervalMs
            }
            if (!isPaused && !wantCloudShot && (now - lastCaptureTimestampMs < effectiveInterval)) return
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
                triggerForegroundCloudAdvisor(frame)
                return
            }

            if (isPaused) return

            val prev = lastEmittedFrame
            if (prev != null && visionEngine.computeFrameDifference(prev, frame) < 0.002f) {
                ScreenCaptureManager.updateStatus { it.copy(framesSkippedStatic = it.framesSkippedStatic + 1) }
                if (now - prev.timestampMs < 900L) return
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

    /**
     * Executes Gemini Vision directly inside this Foreground Service so Samsung Android 10
     * NEVER pauses or kills the request when the user is inside Telegram!
     */
    private fun triggerForegroundCloudAdvisor(frame: FrameData) {
        cloudRequestJob?.cancel()
        cloudRequestJob = serviceScope.launch(Dispatchers.IO) {
            val nameAr = ScreenCaptureManager.activeGameNameAr
            val nameEn = ScreenCaptureManager.activeGameNameEn
            ScreenCaptureManager.updateFloatingStatus("🤖 جاري تحليل $nameAr عبر Gemini...")
            val settings = runCatching { settingsRepository.settingsFlow.first() }.getOrNull()
            val apiKey = settings?.cloudApiKey.orEmpty()
            val decision = cloudRepo.analyzeGameScreenshot(
                apiKey = apiKey,
                gameNameAr = nameAr,
                gameNameEn = nameEn,
                frame = frame
            )
            if (decision.success) {
                ScreenCaptureManager.updateFloatingStatus("🤖 ${decision.labelAr}")
            } else {
                ScreenCaptureManager.updateFloatingStatus("⚠️ ${decision.labelAr}")
            }
        }
    }

    private fun showMemoryXRayOverlay() {
        if (!Settings.canDrawOverlays(this)) return
        if (xrayOverlayView != null) return
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )

        val view = MemoryXRayOverlayView(this)
        runCatching {
            windowManager?.addView(view, params)
            xrayOverlayView = view
        }

        xrayJob?.cancel()
        xrayJob = serviceScope.launch {
            ScreenCaptureManager.memoryXRay.collect { state ->
                xrayOverlayView?.updateState(state)
            }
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
            x = 20
            y = 120
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 14, 22, 14)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E60F172A"))
                cornerRadius = 34f
                setStroke(2, Color.parseColor("#CC38BDF8"))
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
            setPadding(12, 8, 12, 8)
            setOnClickListener {
                isPaused = !isPaused
                if (isPaused) {
                    TouchAutomationService.getInstance()?.requestEmergencyStop()
                    ScreenCaptureManager.updateStatus { it.copy(isPaused = true) }
                    ScreenCaptureManager.updateFloatingStatus("متوقف مؤقتاً")
                } else {
                    lastEmittedFrame = null
                    TouchAutomationService.getInstance()?.clearEmergencyStop()
                    ScreenCaptureManager.updateStatus { it.copy(isPaused = false) }
                    ScreenCaptureManager.updateFloatingStatus("يعمل الآن...")
                }
                updatePlayPauseVisual()
            }
        }
        playPauseBtnRef = playPauseBtn

        val cloudBtn = TextView(this).apply {
            text = "🤖 ذكاء"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 13f
            setPadding(12, 8, 12, 8)
            setOnClickListener {
                ScreenCaptureManager.updateFloatingStatus("🤖 جاري التقاط الشاشة وسؤال Gemini...")
                val cached = lastRawFrame
                if (cached != null) {
                    triggerForegroundCloudAdvisor(cached)
                } else {
                    pendingSingleCloudShot = true
                }
            }
        }

        val clearBtn = TextView(this).apply {
            text = "🔄 مسح"
            setTextColor(Color.parseColor("#FBBF24"))
            textSize = 12f
            setPadding(12, 8, 12, 8)
            setOnClickListener {
                ScreenCaptureManager.requestClearMemoryXRay()
                ScreenCaptureManager.updateFloatingStatus("تم مسح لوحة الذاكرة لجولة جديدة")
            }
        }

        val stopBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#F43F5E"))
            textSize = 14f
            setPadding(12, 8, 6, 8)
            setOnClickListener {
                TouchAutomationService.getInstance()?.requestEmergencyStop()
                stopCaptureInternal()
                stopSelf()
            }
        }

        val dropdownScroll = ScrollView(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                520
            ).apply { topMargin = 8 }
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F20B1220"))
                cornerRadius = 22f
                setStroke(1, Color.parseColor("#6638BDF8"))
            }
        }
        val dropdownList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 8, 12, 8)
        }
        val gameChoices = listOf(
            GameId.MEMORY to "🧠 الذاكرة",
            GameId.SIMILARITY to "⚡ التشابه",
            GameId.NUMBERS to "🔢 أرقام",
            GameId.ROPE_PULL to "🪢 شد الحبل",
            GameId.TOWER to "🏗️ البرج",
            GameId.LUMBERJACK to "🪓 الحطاب",
            GameId.KUNG_FU to "🥋 كونغ فو",
            GameId.SOCCER to "⚽ كورة",
            GameId.SNOWBALL to "❄️ كورة ثلج",
            GameId.ARCHERY to "🎯 رماية",
            GameId.CHIPS to "🍟 شيبس",
            GameId.CLIMB to "🧗 تسلق",
            GameId.LUDO to "🎲 لودو",
            GameId.UNO to "🃏 أونو",
            GameId.CHESS to "♟️ شطرنج",
            GameId.CONNECT_FOUR to "🔴 4 في صف",
            GameId.BILLIARDS to "🎱 بلياردو",
            GameId.NINJA to "🥷 نينجا",
            GameId.SQUARE to "🟦 المربع",
            GameId.THORNS to "🌵 أشواك",
            GameId.BALOOT to "♠️ بلوت",
            GameId.JACKAROO to "💎 جاكارو"
        )

        val gamePickerBtn = TextView(this).apply {
            text = "▾ ${ScreenCaptureManager.activeGameNameAr}"
            setTextColor(Color.parseColor("#E0F2FE"))
            textSize = 12.5f
            setPadding(12, 8, 10, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#3338BDF8"))
                cornerRadius = 18f
            }
            setOnClickListener {
                dropdownScroll.visibility = if (dropdownScroll.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        }
        gamePickerBtnRef = gamePickerBtn

        for ((gid, label) in gameChoices) {
            val itemTv = TextView(this).apply {
                text = label
                setTextColor(Color.parseColor("#F8FAFC"))
                textSize = 13.5f
                setPadding(16, 12, 16, 12)
                setOnClickListener {
                    lastEmittedFrame = null
                    ScreenCaptureManager.requestSelectGame(gid)
                    dropdownScroll.visibility = View.GONE
                }
            }
            dropdownList.addView(itemTv)
        }
        dropdownScroll.addView(dropdownList)

        topRow.addView(gamePickerBtn)
        topRow.addView(playPauseBtn)
        topRow.addView(cloudBtn)
        topRow.addView(clearBtn)
        topRow.addView(stopBtn)

        val statusTv = TextView(this).apply {
            text = "جاهز — افتح اللعبة واضغط ▶ أو 🤖"
            setTextColor(Color.parseColor("#F1F5F9"))
            textSize = 12f
            setPadding(8, 6, 8, 2)
            maxLines = 4
            maxWidth = 760
        }
        statusTextRef = statusTv

        root.addView(topRow)
        root.addView(statusTv)
        root.addView(dropdownScroll)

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
        gameNameJob?.cancel()
        gameNameJob = serviceScope.launch {
            ScreenCaptureManager.activeGameNameFlow.collect { name ->
                gamePickerBtnRef?.text = "▾ $name"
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

    private fun removeOverlays() {
        statusJob?.cancel()
        statusJob = null
        gameNameJob?.cancel()
        gameNameJob = null
        xrayJob?.cancel()
        xrayJob = null
        cloudRequestJob?.cancel()
        cloudRequestJob = null
        mainHandler.post {
            overlayRoot?.let { v -> runCatching { windowManager?.removeView(v) } }
            xrayOverlayView?.let { v -> runCatching { windowManager?.removeView(v) } }
            overlayRoot = null
            xrayOverlayView = null
            playPauseBtnRef = null
            statusTextRef = null
            gamePickerBtnRef = null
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
        removeOverlays()
        ScreenCaptureManager.updateMemoryXRay(MemoryXRayState(active = false))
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

    /**
     * Full-screen non-touchable transparent View that draws real miniature photos of previously
     * flipped Memory cards right over their closed backs, giving 100% accurate visual X-Ray memory.
     */
    private class MemoryXRayOverlayView(context: Context) : View(context) {
        private var state: MemoryXRayState = MemoryXRayState(active = false)
        private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = 205
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f
            color = Color.parseColor("#EE38BDF8")
        }
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#880F172A")
        }

        fun updateState(newState: MemoryXRayState) {
            state = newState
            postInvalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = state
            if (!s.active) return
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            // 1. Draw neon-green rings around all detected shapes/numbers + thick double ring on the matching pair
            if (s.highlightCircles.isNotEmpty()) {
                val thinRingPaint = Paint().apply {
                    isAntiAlias = false
                    style = Paint.Style.STROKE
                    strokeWidth = 3.0f
                    color = Color.parseColor("#FF00FF18")
                }
                val matchRingPaint = Paint().apply {
                    isAntiAlias = false
                    style = Paint.Style.STROKE
                    strokeWidth = 8.0f
                    color = Color.parseColor("#FF00FF18")
                }
                val matchOuterPaint = Paint().apply {
                    isAntiAlias = false
                    style = Paint.Style.STROKE
                    strokeWidth = 3.0f
                    color = Color.parseColor("#FF00FF18")
                }
                for (c in s.highlightCircles) {
                    val cx = c.cx * w
                    val cy = c.cy * h
                    val rad = (c.radiusNormW * w).coerceIn(w * 0.035f, w * 0.14f)
                    if (c.isMatched) {
                        canvas.drawCircle(cx, cy, rad, matchRingPaint)
                        canvas.drawCircle(cx, cy, rad + 11f, matchOuterPaint)
                    } else {
                        canvas.drawCircle(cx, cy, rad, thinRingPaint)
                    }
                }
            }

            // Legacy single highlight point fallback
            s.highlightPoint?.let { pt ->
                val cx = pt.x * w
                val cy = pt.y * h
                val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 9.5f
                    color = Color.parseColor("#FF00FF18")
                }
                canvas.drawCircle(cx, cy, w * 0.085f, ringPaint)
            }

            if (s.hiddenCardThumbnails.isEmpty()) return

            val boardLeft = s.boardRegion.left * w
            val boardTop = s.boardRegion.top * h
            val cellW = (s.boardRegion.width * w) / s.columns
            val cellH = (s.boardRegion.height * h) / s.rows
            val padX = cellW * 0.11f
            val padY = cellH * 0.10f

            for ((slotIdx, bmp) in s.hiddenCardThumbnails) {
                if (bmp.isRecycled) continue
                val col = slotIdx % s.columns
                val row = slotIdx / s.columns
                if (row !in 0 until s.rows) continue

                val left = boardLeft + col * cellW + padX
                val top = boardTop + row * cellH + padY
                val right = boardLeft + (col + 1) * cellW - padX
                val bottom = boardTop + (row + 1) * cellH - padY
                val dstRect = RectF(left, top, right, bottom)
                val srcRect = Rect(0, 0, bmp.width, bmp.height)

                canvas.drawRoundRect(dstRect, 16f, 16f, bgPaint)
                canvas.drawBitmap(bmp, srcRect, dstRect, bitmapPaint)
                borderPaint.color = s.pairBadgeColors[slotIdx] ?: Color.parseColor("#EE38BDF8")
                canvas.drawRoundRect(dstRect, 16f, 16f, borderPaint)
            }
        }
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
