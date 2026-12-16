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
import com.aigameassistant.telegram.vision.ComputerVisionEngine
import com.aigameassistant.telegram.vision.DominantColor
import com.aigameassistant.telegram.vision.FrameData

class NinjaGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine()
) : GamePlugin {

    override val id: GameId = GameId.NINJA
    override val nameAr: String = "النينجا"
    override val nameEn: String = "Ninja"
    override val shortDescriptionAr: String = "تتبع الأهداف المتحركة وتجنب العوائق والمناطق الخطرة"
    override val shortDescriptionEn: String = "Moving target tracker with hazard/obstacle avoidance"
    override val status: EngineStatus = EngineStatus.EXPERIMENTAL

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.NINJA,
        boardRegion = NormalizedRect(0.05f, 0.18f, 0.95f, 0.82f),
        gridColumns = 1,
        gridRows = 1
    )

    private var previousRoi: FrameData? = null
    private var safeTargetPoint: NormalizedPoint? = null

    override fun resetState() {
        previousRoi = null
        safeTargetPoint = null
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        val roi = frame.cropNormalized(calibration.boardRegion)
        val prev = previousRoi
        safeTargetPoint = null
        var hazardDetected = false

        if (prev != null) {
            val obj = vision.detectMovingObject(prev, roi)
            if (obj != null) {
                val patchLeft = (obj.centerXNormalized - 0.08f).coerceIn(0f, 0.84f)
                val patchTop = (obj.centerYNormalized - 0.08f).coerceIn(0f, 0.84f)
                val patch = roi.cropNormalized(
                    NormalizedRect(patchLeft, patchTop, (patchLeft + 0.16f).coerceAtMost(1f), (patchTop + 0.16f).coerceAtMost(1f))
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

        return GameState(
            gameId = GameId.NINJA,
            timestampMs = frame.timestampMs,
            turnOwner = TurnOwner.PLAYER,
            summaryAr = when {
                hazardDetected -> "تم رصد عائق خطر — تجنب التفاعل"
                safeTargetPoint != null -> "هدف آمن مرصود — جاهز للتمرير"
                else -> "بانتظار هدف آمن..."
            },
            summaryEn = when {
                hazardDetected -> "Hazard detected — holding action"
                safeTargetPoint != null -> "Safe target detected — ready to slice"
                else -> "Waiting for safe target..."
            },
            confidence = 0.72f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        val pt = safeTargetPoint ?: return emptyList()
        val start = NormalizedPoint((pt.x - 0.09f).coerceAtLeast(0.05f), (pt.y + 0.05f).coerceAtMost(0.95f))
        val end = NormalizedPoint((pt.x + 0.09f).coerceAtMost(0.95f), (pt.y - 0.05f).coerceAtLeast(0.05f))
        return listOf(
            LegalMove(
                id = "ninja_slice",
                labelAr = "تمرير آمن على الهدف",
                labelEn = "Safe swipe across target",
                action = TouchAction.Swipe(start, end, durationMs = 130L, descriptionAr = "تمرير النينجا", descriptionEn = "Ninja slice")
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> =
        legalMoves.map { ScoredMove(it, 100.0, "مسار آمن بعيد عن العوائق", "Safe trajectory clear of hazards") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult =
        ActionVerificationResult(true, "تم تنفيذ حركة النينجا", "Ninja swipe executed", true)
}
