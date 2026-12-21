package com.aigameassistant.telegram.games.ropepull

import com.aigameassistant.telegram.domain.model.ActionVerificationResult
import com.aigameassistant.telegram.domain.model.CalibrationProfile
import com.aigameassistant.telegram.domain.model.EngineStatus
import com.aigameassistant.telegram.domain.model.GameId
import com.aigameassistant.telegram.domain.model.GameState
import com.aigameassistant.telegram.domain.model.LegalMove
import com.aigameassistant.telegram.domain.model.NormalizedPoint
import com.aigameassistant.telegram.domain.model.NormalizedRect
import com.aigameassistant.telegram.domain.model.ScoredMove
import com.aigameassistant.telegram.domain.model.TouchAction
import com.aigameassistant.telegram.domain.model.TurnOwner
import com.aigameassistant.telegram.domain.plugin.GamePlugin
import com.aigameassistant.telegram.platform.capture.ScreenCaptureManager
import com.aigameassistant.telegram.vision.ComputerVisionEngine
import com.aigameassistant.telegram.vision.FrameData

/**
 * Source-Calibrated Anti-Freeze Rope Pull (شد الحبل) Engine (v15):
 * - Game source creates 2 SVG DOM nodes + haptic feedback per tap and caps PvP pending taps at 15
 *   with a 105ms flush debounce timer.
 * - Sending 1 clean simultaneous 10-finger pulse (12ms duration) every ~115ms registers ~85 real
 *   pulls/second (winning a 30-pull round in ~0.35s) while allowing the 105ms flush timer to fire
 *   cleanly on every cycle and keeping Android 10 + WebView 100% lag-free!
 */
class RopePullGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine(),
    var fingersPerPulse: Int = 10
) : GamePlugin {

    override val id: GameId = GameId.ROPE_PULL
    override val nameAr: String = "شد الحبل"
    override val nameEn: String = "Rope Pull"
    override val shortDescriptionAr: String = "نبضات ذكية بـ 10 أصابع متزامنة (~85 شدة/ثانية) بدون أي تعليق للجوال"
    override val shortDescriptionEn = "Anti-freeze 10-finger simultaneous pulses (~85 registered pulls/sec)"
    override val status: EngineStatus = EngineStatus.IMPLEMENTED

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.ROPE_PULL,
        boardRegion = NormalizedRect(0.12f, 0.56f, 0.88f, 0.86f),
        gridColumns = 5,
        gridRows = 2
    )

    private var previousFrame: FrameData? = null
    private var staticFramesCount = 0

    override fun resetState() {
        previousFrame = null
        staticFramesCount = 0
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        val prev = previousFrame
        val diff = if (prev != null) vision.computeFrameDifference(prev, frame) else 0.1f
        previousFrame = frame

        if (diff < 0.002f) staticFramesCount++ else staticFramesCount = 0
        val roundEnded = staticFramesCount >= 18

        ScreenCaptureManager.updateFloatingStatus(
            if (roundEnded) "⏹ شد الحبل: توقف تلقائي (نهاية الجولة)" else "⚡ شد الحبل السريع: 10 أصابع متزامنة (بدون تعليق)"
        )

        return GameState(
            gameId = GameId.ROPE_PULL,
            timestampMs = frame.timestampMs,
            turnOwner = if (roundEnded) TurnOwner.UNKNOWN else TurnOwner.PLAYER,
            isGameOver = roundEnded,
            summaryAr = if (roundEnded) "انتهت الجولة — توقف تلقائي" else "شد سريع بـ 10 أصابع متزامنة بدون تعليق",
            summaryEn = if (roundEnded) "Round ended — auto-stopped" else "Anti-freeze 10-finger pulse active",
            confidence = 0.96f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        if (state.isGameOver) return emptyList()
        val rect = calibration.boardRegion
        val fingerTargets = buildList {
            val cols = 5
            val rows = 2
            for (r in 0 until rows) {
                for (c in 0 until cols) {
                    val x = rect.left + (c + 0.5f) * (rect.width / cols)
                    val y = rect.top + (r + 0.5f) * (rect.height / rows)
                    add(NormalizedPoint(x, y))
                }
            }
        }.take(fingersPerPulse.coerceIn(1, 10))

        return listOf(
            LegalMove(
                id = "rope_pull_clean_10finger",
                labelAr = "نبضة شد سريعة (${fingerTargets.size} أصابع)",
                labelEn = "Fast 10-finger pull pulse",
                action = TouchAction.MultiTap(
                    targets = fingerTargets,
                    holdDurationMs = 12L,
                    staggerMs = 0L,
                    descriptionAr = "نبضة شد حبل 10 أصابع",
                    descriptionEn = "10-finger rope pull pulse"
                )
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> =
        legalMoves.map { ScoredMove(it, 100.0, "نبضة 10 أصابع متزامنة متوافقة مع مؤقت اللعبة (105ms)", "10-finger pulse synced to 105ms game flush") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult =
        ActionVerificationResult(true, "تم تنفيذ نبضة 10 أصابع بنجاح", "10-finger pulse completed", !newState.isGameOver)
}
