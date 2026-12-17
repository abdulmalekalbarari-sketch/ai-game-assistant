package com.aigameassistant.telegram.platform.capture

import android.content.Context
import android.content.Intent
import android.os.Build
import com.aigameassistant.telegram.domain.model.CaptureQuality
import com.aigameassistant.telegram.vision.FrameData
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

data class CaptureStatus(
    val isCapturing: Boolean = false,
    val isPaused: Boolean = true,
    val width: Int = 0,
    val height: Int = 0,
    val framesProcessed: Long = 0,
    val framesSkippedStatic: Long = 0,
    val lastError: String? = null
)

/**
 * Coordinates MediaProjection foreground service, embedded Floating Control Bar,
 * live local frames, and on-demand single-frame Gemini Cloud AI requests.
 */
object ScreenCaptureManager {
    private val _status = MutableStateFlow(CaptureStatus())
    val status: StateFlow<CaptureStatus> = _status.asStateFlow()

    private val _frames = MutableSharedFlow<FrameData>(extraBufferCapacity = 2)
    val frames: SharedFlow<FrameData> = _frames.asSharedFlow()

    private val _cloudFrameRequests = MutableSharedFlow<FrameData>(extraBufferCapacity = 1)
    val cloudFrameRequests: SharedFlow<FrameData> = _cloudFrameRequests.asSharedFlow()

    private val _floatingStatusText = MutableStateFlow("جاهز — ادخل اللعبة واضغط ▶ أو 🤖")
    val floatingStatusText: StateFlow<String> = _floatingStatusText.asStateFlow()

    fun startCapture(
        context: Context,
        resultCode: Int,
        resultData: Intent,
        intervalMs: Long = 450L,
        quality: CaptureQuality = CaptureQuality.BALANCED,
        gameTitle: String = "مساعد الألعاب"
    ) {
        val intent = Intent(context, ScreenCaptureService::class.java).apply {
            action = ScreenCaptureService.ACTION_START
            putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
            putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, resultData)
            putExtra(ScreenCaptureService.EXTRA_INTERVAL_MS, intervalMs)
            putExtra(ScreenCaptureService.EXTRA_SCALE_FACTOR, quality.scaleFactor)
            putExtra(ScreenCaptureService.EXTRA_GAME_TITLE, gameTitle)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    fun pauseCapture(context: Context) {
        val intent = Intent(context, ScreenCaptureService::class.java).apply {
            action = ScreenCaptureService.ACTION_PAUSE
        }
        runCatching { context.startService(intent) }
    }

    fun resumeCapture(context: Context) {
        val intent = Intent(context, ScreenCaptureService::class.java).apply {
            action = ScreenCaptureService.ACTION_RESUME
        }
        runCatching { context.startService(intent) }
    }

    fun stopCapture(context: Context) {
        val intent = Intent(context, ScreenCaptureService::class.java).apply {
            action = ScreenCaptureService.ACTION_STOP
        }
        runCatching { context.startService(intent) }
    }

    fun updateFloatingStatus(text: String) {
        _floatingStatusText.value = text
    }

    internal fun updateStatus(transform: (CaptureStatus) -> CaptureStatus) {
        _status.value = transform(_status.value)
    }

    internal fun emitFrame(frame: FrameData) {
        _frames.tryEmit(frame)
    }

    internal fun emitCloudFrame(frame: FrameData) {
        _cloudFrameRequests.tryEmit(frame)
    }
}
