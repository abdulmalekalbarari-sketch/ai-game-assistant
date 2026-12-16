package com.aigameassistant.telegram.platform.overlay

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.aigameassistant.telegram.platform.automation.TouchAutomationService
import com.aigameassistant.telegram.platform.capture.ScreenCaptureManager

/**
 * Lightweight, draggable Glassmorphism Floating Control Pill over Telegram Mini App WebViews.
 * Allows instant Play / Pause / Emergency Stop without switching back to the assistant app.
 * Requires explicit SYSTEM_ALERT_WINDOW ("Display over other apps") permission from the user.
 */
class FloatingControlService : Service() {

    private var windowManager: WindowManager? = null
    private var rootView: View? = null
    private var isPaused: Boolean = false
    private var gameTitle: String = "ذاكرة"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_HIDE -> {
                removeOverlay()
                stopSelf()
            }
            else -> {
                gameTitle = intent?.getStringExtra(EXTRA_GAME_TITLE) ?: gameTitle
                if (Settings.canDrawOverlays(this)) {
                    showOverlay()
                } else {
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        removeOverlay()
        super.onDestroy()
    }

    private fun showOverlay() {
        if (rootView != null) return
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
            y = 180
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 14, 24, 14)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC0F172A"))
                cornerRadius = 64f
                setStroke(2, Color.parseColor("#8838BDF8"))
            }
        }

        val titleView = TextView(this).apply {
            text = "🎮 $gameTitle  "
            setTextColor(Color.WHITE)
            textSize = 13f
        }

        val playPauseBtn = TextView(this).apply {
            text = "⏸ إيقاف مؤقت"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 13f
            setPadding(14, 6, 14, 6)
            setOnClickListener {
                isPaused = !isPaused
                if (isPaused) {
                    ScreenCaptureManager.pauseCapture(this@FloatingControlService)
                    text = "▶ تشغيل"
                    setTextColor(Color.parseColor("#10B981"))
                } else {
                    TouchAutomationService.getInstance()?.clearEmergencyStop()
                    ScreenCaptureManager.resumeCapture(this@FloatingControlService)
                    text = "⏸ إيقاف مؤقت"
                    setTextColor(Color.parseColor("#38BDF8"))
                }
            }
        }

        val stopBtn = TextView(this).apply {
            text = "⏹ إيقاف"
            setTextColor(Color.parseColor("#F43F5E"))
            textSize = 13f
            setPadding(14, 6, 6, 6)
            setOnClickListener {
                TouchAutomationService.getInstance()?.requestEmergencyStop()
                ScreenCaptureManager.stopCapture(this@FloatingControlService)
                removeOverlay()
                stopSelf()
            }
        }

        container.addView(titleView)
        container.addView(playPauseBtn)
        container.addView(stopBtn)

        // Allow dragging the glass pill anywhere on the screen
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        container.setOnTouchListener { _, event ->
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
                    windowManager?.updateViewLayout(container, params)
                    true
                }
                else -> false
            }
        }

        rootView = container
        windowManager?.addView(container, params)
    }

    private fun removeOverlay() {
        rootView?.let { view ->
            runCatching { windowManager?.removeView(view) }
        }
        rootView = null
    }

    companion object {
        const val ACTION_SHOW = "com.aigameassistant.telegram.action.SHOW_FLOATING"
        const val ACTION_HIDE = "com.aigameassistant.telegram.action.HIDE_FLOATING"
        const val EXTRA_GAME_TITLE = "extra_game_title"

        fun show(context: Context, gameTitle: String) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, FloatingControlService::class.java).apply {
                action = ACTION_SHOW
                putExtra(EXTRA_GAME_TITLE, gameTitle)
            }
            context.startService(intent)
        }

        fun hide(context: Context) {
            val intent = Intent(context, FloatingControlService::class.java).apply {
                action = ACTION_HIDE
            }
            context.startService(intent)
        }
    }
}
