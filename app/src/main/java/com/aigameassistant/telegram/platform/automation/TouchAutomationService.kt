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
 * and anti-freeze non-stacking multi-touch bursts (up to 10 native simultaneous fingers on Galaxy Note 9)
 * via standard GestureDescription APIs (Android 7.0+ / Android 10 compatible).
 *
 * Privacy guarantee: canRetrieveWindowContent="false" in XML config — never reads Telegram chats.
 */
class TouchAutomationService : AccessibilityService() {

    private val emergencyStop = AtomicBoolean(false)
    // Prevents overlapping dispatchGesture queues from freezing Android 10 input dispatcher
    private val isDispatching = AtomicBoolean(false)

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
        isDispatching.set(false)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        isDispatching.set(false)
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
        if (!isDispatching.compareAndSet(false, true)) {
            // Another gesture is still in flight — skip cleanly instead of stacking & freezing the phone!
            return TouchExecutionResult(completed = false, interrupted = false, message = "Gesture already in flight")
        }
        return try {
            executeInternal(action, extraDelayMs)
        } finally {
            isDispatching.set(false)
        }
    }

    private suspend fun executeInternal(action: TouchAction, extraDelayMs: Long): TouchExecutionResult {
        if (emergencyStop.get()) {
            return TouchExecutionResult(completed = false, interrupted = true, message = "Emergency stop active")
        }
        val isTurboMulti = action is TouchAction.MultiTap || action is TouchAction.Sequence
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
                val safeSteps = action.steps.take(12)
                for ((index, step) in safeSteps.withIndex()) {
                    if (emergencyStop.get()) {
                        return TouchExecutionResult(completed = false, interrupted = true, message = "Sequence interrupted")
                    }
                    val res = executeInternal(step, 0L)
                    if (!res.completed) return res
                    if (index < safeSteps.lastIndex && action.delayBetweenStepsMs > 0L) {
                        delay(action.delayBetweenStepsMs)
                    }
                }
                TouchExecutionResult(completed = true, message = "Sequence completed (${safeSteps.size} steps)")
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
        // Cap at 10 simultaneous fingers (native Galaxy Note 9 digitizer limit) to prevent Android 10 lag/freeze.
        val maxStrokes = GestureDescription.getMaxStrokeCount().coerceAtMost(10)
        val safeDuration = durationMs.coerceAtLeast(10L)
        val builder = GestureDescription.Builder()
        points.take(maxStrokes).forEachIndexed { idx, pt ->
            val (px, py) = pt.toPixel(w, h)
            val path = Path().apply { moveTo(px, py) }
            val startTime = if (staggerMs > 0L) (idx * staggerMs).coerceAtLeast(0L) else 0L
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
        if (emergencyStop.get()) {
            return TouchExecutionResult(completed = false, interrupted = true, message = "Emergency stop active")
        }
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
