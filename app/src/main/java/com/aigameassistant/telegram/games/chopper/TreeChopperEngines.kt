package com.aigameassistant.telegram.games.chopper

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
import com.aigameassistant.telegram.vision.FrameData

/**
 * Shared rapid tree-chopping engine for Lumberjack (حطاب) and Kung Fu (كونغ فو).
 * Inspects left & right branch zones right above the player; taps the clear side to reach 100 slices
 * without getting frozen for 1 second by a falling branch.
 */
abstract class BaseTreeChopperEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine()
) : GamePlugin {

    private var safeSideLeft = true
    private var chopsDone = 0

    override fun resetState() {
        safeSideLeft = true
        chopsDone = 0
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        val br = calibration.boardRegion
        val leftBranchZone = NormalizedRect(br.left, br.top + br.height * 0.42f, br.centerX - 0.06f, br.top + br.height * 0.58f)
        val rightBranchZone = NormalizedRect(br.centerX + 0.06f, br.top + br.height * 0.42f, br.right, br.top + br.height * 0.58f)

        val leftSig = vision.extractSignature(frame.cropNormalized(leftBranchZone))
        val rightSig = vision.extractSignature(frame.cropNormalized(rightBranchZone))
        // Higher texture variance indicates an incoming branch on that side
        safeSideLeft = leftSig.luminanceStdDev <= rightSig.luminanceStdDev

        return GameState(
            gameId = id,
            timestampMs = frame.timestampMs,
            turnOwner = TurnOwner.PLAYER,
            playerScore = chopsDone,
            isGameOver = chopsDone >= 100,
            summaryAr = "الجهة الآمنة: ${if (safeSideLeft) "اليسار" else "اليمين"} | القطع: $chopsDone/100",
            summaryEn = "Safe side: ${if (safeSideLeft) "LEFT" else "RIGHT"} | Chops: $chopsDone/100",
            confidence = 0.82f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        if (state.isGameOver) return emptyList()
        val tapPt = if (safeSideLeft) NormalizedPoint(0.22f, 0.78f) else NormalizedPoint(0.78f, 0.78f)
        return listOf(
            LegalMove(
                id = if (safeSideLeft) "chop_left" else "chop_right",
                labelAr = if (safeSideLeft) "قطع من اليسار (آمن)" else "قطع من اليمين (آمن)",
                labelEn = if (safeSideLeft) "Chop Left (safe)" else "Chop Right (safe)",
                action = TouchAction.Tap(tapPt, holdDurationMs = 14L, descriptionAr = "قطع الشجرة", descriptionEn = "Chop tree")
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> =
        legalMoves.map { ScoredMove(it, 100.0, "جهة خالية من الأغصان لتجنب التجميد", "Branch-free side") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        chopsDone++
        return ActionVerificationResult(true, "قطعة #$chopsDone", "Chop #$chopsDone", true)
    }
}

class LumberjackGameEngine(vision: ComputerVisionEngine = ComputerVisionEngine()) : BaseTreeChopperEngine(vision) {
    override val id = GameId.LUMBERJACK
    override val nameAr = "حطاب"
    override val nameEn = "Lumberjack"
    override val shortDescriptionAr = "قطع الشجرة يميناً ويساراً مع تجنب الأغصان حتى 100 قطعة"
    override val shortDescriptionEn = "Left/right tree chopping avoiding branches to 100"
    override val status = EngineStatus.EXPERIMENTAL
    override val defaultCalibration = CalibrationProfile(GameId.LUMBERJACK, NormalizedRect(0.10f, 0.22f, 0.90f, 0.80f), 2, 4)
}

class KungFuGameEngine(vision: ComputerVisionEngine = ComputerVisionEngine()) : BaseTreeChopperEngine(vision) {
    override val id = GameId.KUNG_FU
    override val nameAr = "كونغ فو"
    override val nameEn = "Kung Fu"
    override val shortDescriptionAr = "قطع شجرة الكونغ فو يميناً ويساراً وتجنب الأغصان حتى 100 قطعة"
    override val shortDescriptionEn = "Night-theme left/right tree chopping to 100"
    override val status = EngineStatus.EXPERIMENTAL
    override val defaultCalibration = CalibrationProfile(GameId.KUNG_FU, NormalizedRect(0.10f, 0.22f, 0.90f, 0.80f), 2, 4)
}
