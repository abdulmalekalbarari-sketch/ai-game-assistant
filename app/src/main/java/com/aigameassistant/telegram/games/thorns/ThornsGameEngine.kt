package com.aigameassistant.telegram.games.thorns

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

/**
 * Thorns / Spikes (أشواك) Engine — based on exact arena rules:
 * - 2 to 5 players in an arena; drag anywhere to move.
 * - Red warnings indicate incoming spikes from edges or floor.
 * - Move behind grey cover blocks opposite the red warning to preserve 3 lives.
 */
class ThornsGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine()
) : GamePlugin {

    override val id: GameId = GameId.THORNS
    override val nameAr: String = "أشواك"
    override val nameEn: String = "Spikes"
    override val shortDescriptionAr: String = "رصد التحذير الأحمر والاحتماء بالسحب خلف المكعبات للحفاظ على الأرواح الـ 3"
    override val shortDescriptionEn: String = "Red spike warning detector + drag-to-cover avoidance (3 lives)"
    override val status: EngineStatus = EngineStatus.EXPERIMENTAL

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.THORNS,
        boardRegion = NormalizedRect(0.06f, 0.22f, 0.94f, 0.76f),
        gridColumns = 5,
        gridRows = 5
    )

    private var safeDragTarget: NormalizedPoint? = null
    private var warningSide: String = "NONE"

    override fun resetState() {
        safeDragTarget = null
        warningSide = "NONE"
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        val br = calibration.boardRegion
        val topWarn = vision.detectDominantColor(frame.cropNormalized(NormalizedRect(br.left, br.top, br.right, br.top + 0.08f))) == DominantColor.RED
        val bottomWarn = vision.detectDominantColor(frame.cropNormalized(NormalizedRect(br.left, br.bottom - 0.08f, br.right, br.bottom))) == DominantColor.RED
        val leftWarn = vision.detectDominantColor(frame.cropNormalized(NormalizedRect(br.left, br.top, br.left + 0.08f, br.bottom))) == DominantColor.RED
        val rightWarn = vision.detectDominantColor(frame.cropNormalized(NormalizedRect(br.right - 0.08f, br.top, br.right, br.bottom))) == DominantColor.RED

        warningSide = when {
            topWarn -> "TOP"
            bottomWarn -> "BOTTOM"
            leftWarn -> "LEFT"
            rightWarn -> "RIGHT"
            else -> "NONE"
        }

        // Move opposite to the detected red warning toward central cover blocks
        safeDragTarget = when (warningSide) {
            "TOP" -> NormalizedPoint(br.centerX, br.centerY + 0.14f)
            "BOTTOM" -> NormalizedPoint(br.centerX, br.centerY - 0.14f)
            "LEFT" -> NormalizedPoint(br.centerX + 0.14f, br.centerY)
            "RIGHT" -> NormalizedPoint(br.centerX - 0.14f, br.centerY)
            else -> null
        }

        return GameState(
            gameId = GameId.THORNS,
            timestampMs = frame.timestampMs,
            turnOwner = TurnOwner.PLAYER,
            summaryAr = if (warningSide != "NONE") "تحذير شوك من جهة $warningSide — التحرك خلف الحائط!" else "الساحة آمنة حالياً — مراقبة التحذيرات الحمراء",
            summaryEn = if (warningSide != "NONE") "Spike warning from $warningSide — moving to cover" else "Arena clear",
            confidence = 0.78f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        val target = safeDragTarget ?: return emptyList()
        val start = NormalizedPoint(0.50f, 0.84f)
        val end = NormalizedPoint(
            (0.50f + (target.x - calibration.boardRegion.centerX)).coerceIn(0.15f, 0.85f),
            (0.84f + (target.y - calibration.boardRegion.centerY)).coerceIn(0.70f, 0.96f)
        )
        return listOf(
            LegalMove(
                id = "thorns_evade_$warningSide",
                labelAr = "الاحتماء خلف الحائط (عكس $warningSide)",
                labelEn = "Evade $warningSide spikes behind cover",
                action = TouchAction.Swipe(start, end, durationMs = 240L, descriptionAr = "سحب للاحتماء", descriptionEn = "Drag to cover")
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> =
        legalMoves.map { ScoredMove(it, 100.0, "الهروب من اتجاه التحذير الأحمر نحو الحائط الواقي", "Move behind cover opposite red warning") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult =
        ActionVerificationResult(true, "تم التحرك نحو المنطقة الآمنة", "Moved to safe cover", true)
}
