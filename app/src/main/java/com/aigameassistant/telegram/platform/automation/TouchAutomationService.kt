package com.aigameassistant.telegram.platform.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.aigameassistant.telegram.domain.model.NormalizedPoint
import com.aigameassistant.telegram.domain.model.TouchAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

data class TouchExecutionResult(
    val completed: Boolean,
    val interrupted: Boolean = false,
    val message: String = ""
)

/**
 * Authorized Android AccessibilityService for executing taps, swipes, long presses,
 * and 20-stroke dual-wave multi-touch bursts (2 waves x 10 simultaneous fingers = 20 taps in 18ms)
 * via standard GestureDescription APIs (Android 7.0+ / Galaxy Note 9 Android 10 compatible).
 *
 * Privacy guarantee: canRetrieveWindowContent="false" in XML config — never reads Telegram chats.
 */
class TouchAutomationService : AccessibilityService() {

    private val emergencyStop = AtomicBoolean(false)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally minimal: we do not inspect private chat content.
    }

    override fun onInterrupt() {
        emergencyStop.set(true)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
        super.onDestroy()
    }

    fun requestEmergencyStop() {
        emergencyStop.set(true)
    }

    fun clearEmergencyStop() {
        emergencyStop.set(false)
    }

    suspend fun executeAction(action: TouchAction, extraDelayMs: Long = 0L): TouchExecutionResult {
        if (emergencyStop.get()) {
            return TouchExecutionResult(completed = false, interrupted = true, message = "Emergency stop active")
        }
        val isTurboMulti = action is TouchAction.MultiTap || (action is TouchAction.Sequence && action.steps.firstOrNull() is TouchAction.MultiTap)
        if (extraDelayMs > 0L && !isTurboMulti) delay(extraDelayMs)

        return when (action) {
            is TouchAction.Tap -> dispatchTap(action.target, action.holdDurationMs)
            is TouchAction.MultiTap -> dispatchMultiTap(action.targets, action.holdDurationMs, action.staggerMs)
            is TouchAction.LongPress -> dispatchTap(action.target, action.durationMs)
            is TouchAction.Swipe -> dispatchSwipe(action.start, action.end, action.durationMs)
            is TouchAction.Wait -> {
                delay(action.durationMs)
                TouchExecutionResult(completed = true, message = "Waited ${action.durationMs}ms")
            }
            is TouchAction.Sequence -> {
                for ((index, step) in action.steps.withIndex()) {
                    if (emergencyStop.get()) {
                        return TouchExecutionResult(completed = false, interrupted = true, message = "Sequence interrupted")
                    }
                    val res = executeAction(step, 0L)
                    if (!res.completed) return res
                    if (index < action.steps.lastIndex && action.delayBetweenStepsMs > 0L) {
                        delay(action.delayBetweenStepsMs)
                    }
                }
                TouchExecutionResult(completed = true, message = "Sequence completed (${action.steps.size} steps)")
            }
        }
    }

    private suspend fun dispatchTap(point: NormalizedPoint, durationMs: Long): TouchExecutionResult {
        val (w, h) = getCurrentScreenDimensions()
        val (px, py) = point.toPixel(w, h)
        val path = Path().apply { moveTo(px, py) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceAtLeast(10L))
        return dispatchAndAwait(GestureDescription.Builder().addStroke(stroke).build())
    }

    private suspend fun dispatchMultiTap(
        points: List<NormalizedPoint>,
        durationMs: Long,
        staggerMs: Long
    ): TouchExecutionResult {
        if (points.isEmpty()) return TouchExecutionResult(completed = true, message = "Empty multi-tap")
        val (w, h) = getCurrentScreenDimensions()
        // Android GestureDescription allows up to 20 strokes; Galaxy Note 9 digitizer handles 10 simultaneous fingers.
        // Packing 2 waves x 10 fingers delivers 20 taps inside ONE single 18ms gesture!
        val maxStrokes = GestureDescription.getMaxStrokeCount().coerceAtMost(20)
        val safeDuration = durationMs.coerceAtLeast(6L)
        val builder = GestureDescription.Builder()
        points.take(maxStrokes).forEachIndexed { idx, pt ->
            val (px, py) = pt.toPixel(w, h)
            val path = Path().apply { moveTo(px, py) }
            val waveIndex = idx / 10
            val startTime = if (staggerMs > 0L) {
                (idx * staggerMs).coerceAtLeast(0L)
            } else {
                waveIndex * (safeDuration + 1L)
            }
            builder.addStroke(GestureDescription.StrokeDescription(path, startTime, safeDuration))
        }
        return dispatchAndAwait(builder.build())
    }

    private suspend fun dispatchSwipe(
        start: NormalizedPoint,
        end: NormalizedPoint,
        durationMs: Long
    ): TouchExecutionResult {
        val (w, h) = getCurrentScreenDimensions()
        val (sx, sy) = start.toPixel(w, h)
        val (ex, ey) = end.toPixel(w, h)
        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceAtLeast(60L))
        return dispatchAndAwait(GestureDescription.Builder().addStroke(stroke).build())
    }

    private suspend fun dispatchAndAwait(gesture: GestureDescription): TouchExecutionResult {
        val deferred = CompletableDeferred<TouchExecutionResult>()
        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    deferred.complete(TouchExecutionResult(completed = true, message = "Gesture completed"))
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    deferred.complete(
                        TouchExecutionResult(completed = false, interrupted = true, message = "Gesture cancelled by system or user")
                    )
                }
            },
            null
        )
        if (!accepted) {
            return TouchExecutionResult(completed = false, message = "dispatchGesture rejected")
        }
        return deferred.await()
    }

    private fun getCurrentScreenDimensions(): Pair<Int, Int> {
        val metrics = DisplayMetrics()
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        return metrics.widthPixels to metrics.heightPixels
    }

    companion object {
        @Volatile
        private var instance: TouchAutomationService? = null

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun getInstance(): TouchAutomationService? = instance
    }
}
