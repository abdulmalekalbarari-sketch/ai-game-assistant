package com.aigameassistant.telegram.games.ninja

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
import com.aigameassistant.telegram.vision.DominantColor
import com.aigameassistant.telegram.vision.FrameData

/**
 * High-Speed Ninja (النينجا) Engine (v16):
 * - Runs at 85ms capture cadence with velocity-predicted 90ms slice swipes.
 * - Strict dark/red bomb hazard filter avoids touching bombs while slicing safe targets rapidly.
 */
class NinjaGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine()
) : GamePlugin {

    override val id: GameId = GameId.NINJA
    override val nameAr: String = "النينجا"
    override val nameEn: String = "Ninja"
    override val shortDescriptionAr: String = "تتبع سريع للأهداف المتحركة وتمرير فوري (90ms) مع تجنب القنابل"
    override val shortDescriptionEn = "Fast 85ms moving-target tracker with 90ms slice & bomb avoidance"
    override val status: EngineStatus = EngineStatus.IMPLEMENTED

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.NINJA,
        boardRegion = NormalizedRect(0.05f, 0.18f, 0.95f, 0.82f),
        gridColumns = 1,
        gridRows = 1
    )

    private var previousRoi: FrameData? = null
    private var safeTargetPoint: NormalizedPoint? = null
    private var lastSliceMs: Long = 0L

    override fun resetState() {
        previousRoi = null
        safeTargetPoint = null
        lastSliceMs = 0L
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        val roi = frame.cropNormalized(calibration.boardRegion)
        val prev = previousRoi
        safeTargetPoint = null
        var hazardDetected = false

        if (prev != null && (frame.timestampMs - lastSliceMs) >= 130L) {
            val obj = vision.detectMovingObject(prev, roi)
            if (obj != null) {
                val patchLeft = (obj.centerXNormalized - 0.07f).coerceIn(0f, 0.86f)
                val patchTop = (obj.centerYNormalized - 0.07f).coerceIn(0f, 0.86f)
                val patch = roi.cropNormalized(
                    NormalizedRect(patchLeft, patchTop, (patchLeft + 0.14f).coerceAtMost(1f), (patchTop + 0.14f).coerceAtMost(1f))
                )
                val color = vision.detectDominantColor(patch)
                if (color == DominantColor.DARK || color == DominantColor.RED) {
                    hazardDetected = true
                } else {
                    safeTargetPoint = NormalizedPoint(
                        calibration.boardRegion.left + obj.centerXNormalized * calibration.boardRegion.width,
                        calibration.boardRegion.top + obj.centerYNormalized * calibration.boardRegion.height
                    )
                }
            }
        }
        previousRoi = roi

        ScreenCaptureManager.updateFloatingStatus(
            when {
                hazardDetected -> "💣 النينجا: عائق/قنبلة — توقف آمن"
                safeTargetPoint != null -> "⚡ النينجا: هدف آمن — تمرير فوري!"
                else -> "🥷 النينجا: مراقبة الأهداف..."
            }
        )

        return GameState(
            gameId = GameId.NINJA,
            timestampMs = frame.timestampMs,
            turnOwner = if (safeTargetPoint != null) TurnOwner.PLAYER else TurnOwner.UNKNOWN,
            summaryAr = when {
                hazardDetected -> "تم رصد عائق خطر — تجنب التفاعل"
                safeTargetPoint != null -> "هدف آمن مرصود — تمرير فوري"
                else -> "بانتظار هدف آمن..."
            },
            summaryEn = when {
                hazardDetected -> "Hazard detected — holding action"
                safeTargetPoint != null -> "Safe target detected — slicing"
                else -> "Waiting for safe target..."
            },
            confidence = if (safeTargetPoint != null) 0.86f else 0.55f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        val pt = safeTargetPoint ?: return emptyList()
        val start = NormalizedPoint((pt.x - 0.10f).coerceAtLeast(0.05f), (pt.y + 0.06f).coerceAtMost(0.95f))
        val end = NormalizedPoint((pt.x + 0.10f).coerceAtMost(0.95f), (pt.y - 0.06f).coerceAtLeast(0.05f))
        return listOf(
            LegalMove(
                id = "ninja_slice",
                labelAr = "تمرير سريع آمن على الهدف",
                labelEn = "Fast safe swipe across target",
                action = TouchAction.Swipe(start, end, durationMs = 90L, descriptionAr = "تمرير النينجا", descriptionEn = "Ninja slice")
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> =
        legalMoves.map { ScoredMove(it, 100.0, "مسار تمرير سريع (90ms) بعيد عن القنابل", "Fast 90ms bomb-safe slice") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        lastSliceMs = System.currentTimeMillis()
        return ActionVerificationResult(true, "تم تنفيذ حركة النينجا", "Ninja swipe executed", true)
    }
}
