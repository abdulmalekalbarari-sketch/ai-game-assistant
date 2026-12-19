package com.aigameassistant.telegram.platform.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import com.aigameassistant.telegram.domain.model.CaptureQuality
import com.aigameassistant.telegram.domain.model.GameId
import com.aigameassistant.telegram.domain.model.NormalizedPoint
import com.aigameassistant.telegram.domain.model.NormalizedRect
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
 * A non-touchable circular highlight drawn on screen (for Similarity shapes or Numbers).
 * - isMatched = false -> thin neon-green ring showing every detected shape/number
 * - isMatched = true  -> thick glowing double neon-green ring highlighting the matching pair to tap
 */
data class HighlightCircle(
    val cx: Float,
    val cy: Float,
    val radiusNormW: Float,
    val isMatched: Boolean = false
)

/**
 * Holds real cropped face-up card thumbnails for the transparent X-Ray Memory Overlay,
 * plus circular target highlights for Similarity and Numbers.
 */
data class MemoryXRayState(
    val active: Boolean = false,
    val boardRegion: NormalizedRect = NormalizedRect(0.069f, 0.188f, 0.932f, 0.858f),
    val columns: Int = 5,
    val rows: Int = 6,
    /** slotIndex -> miniature Bitmap of the card's real face when it was revealed */
    val hiddenCardThumbnails: Map<Int, Bitmap> = emptyMap(),
    /** slotIndex -> optional pair highlight color ARGB if matched */
    val pairBadgeColors: Map<Int, Int> = emptyMap(),
    val highlightPoint: NormalizedPoint? = null,
    val highlightCircles: List<HighlightCircle> = emptyList()
)

/**
 * Coordinates MediaProjection foreground service, embedded Floating Control Bar (with dropdown game switcher),
 * transparent non-touchable Memory X-Ray Overlay, and foreground-service Cloud Advisor.
 */
object ScreenCaptureManager {
    private val _status = MutableStateFlow(CaptureStatus())
    val status: StateFlow<CaptureStatus> = _status.asStateFlow()

    private val _frames = MutableSharedFlow<FrameData>(extraBufferCapacity = 2)
    val frames: SharedFlow<FrameData> = _frames.asSharedFlow()

    private val _cloudFrameRequests = MutableSharedFlow<FrameData>(extraBufferCapacity = 1)
    val cloudFrameRequests: SharedFlow<FrameData> = _cloudFrameRequests.asSharedFlow()

    private val _floatingStatusText = MutableStateFlow("جاهز — افتح اللعبة واضغط ▶ أو 🤖")
    val floatingStatusText: StateFlow<String> = _floatingStatusText.asStateFlow()

    private val _memoryXRay = MutableStateFlow(MemoryXRayState())
    val memoryXRay: StateFlow<MemoryXRayState> = _memoryXRay.asStateFlow()

    private val _clearMemoryTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val clearMemoryTrigger: SharedFlow<Unit> = _clearMemoryTrigger.asSharedFlow()

    private val _selectGameTrigger = MutableSharedFlow<GameId>(extraBufferCapacity = 2)
    val selectGameTrigger: SharedFlow<GameId> = _selectGameTrigger.asSharedFlow()

    private val _activeGameNameFlow = MutableStateFlow("الذاكرة")
    val activeGameNameFlow: StateFlow<String> = _activeGameNameFlow.asStateFlow()

    @Volatile
    var activeGameId: GameId = GameId.MEMORY

    @Volatile
    var activeGameNameAr: String = "الذاكرة"

    @Volatile
    var activeGameNameEn: String = "Memory"

    fun setActiveGameInfo(nameAr: String, nameEn: String, gameId: GameId = activeGameId) {
        activeGameId = gameId
        activeGameNameAr = nameAr
        activeGameNameEn = nameEn
        _activeGameNameFlow.value = nameAr
    }

    fun requestSelectGame(gameId: GameId) {
        activeGameId = gameId
        _selectGameTrigger.tryEmit(gameId)
    }

    fun startCapture(
        context: Context,
        resultCode: Int,
        resultData: Intent,
        intervalMs: Long = 450L,
        quality: CaptureQuality = CaptureQuality.BALANCED,
        gameTitle: String = activeGameNameAr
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
        _memoryXRay.value = MemoryXRayState(active = false)
        val intent = Intent(context, ScreenCaptureService::class.java).apply {
            action = ScreenCaptureService.ACTION_STOP
        }
        runCatching { context.startService(intent) }
    }

    fun updateFloatingStatus(text: String) {
        _floatingStatusText.value = text
    }

    fun updateMemoryXRay(state: MemoryXRayState) {
        _memoryXRay.value = state
    }

    fun requestClearMemoryXRay() {
        _memoryXRay.value = MemoryXRayState(active = false)
        _clearMemoryTrigger.tryEmit(Unit)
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
