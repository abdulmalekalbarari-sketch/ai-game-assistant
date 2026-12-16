package com.aigameassistant.telegram.domain.plugin

import com.aigameassistant.telegram.domain.model.ActionVerificationResult
import com.aigameassistant.telegram.domain.model.CalibrationProfile
import com.aigameassistant.telegram.domain.model.EngineStatus
import com.aigameassistant.telegram.domain.model.GameId
import com.aigameassistant.telegram.domain.model.GameState
import com.aigameassistant.telegram.domain.model.LegalMove
import com.aigameassistant.telegram.domain.model.ScoredMove
import com.aigameassistant.telegram.vision.FrameData

/**
 * Common contract implemented by every independent game module.
 * Adding a new game only requires implementing this interface and registering it in GamePluginManager;
 * ScreenCaptureService and TouchAutomationService never need modification.
 */
interface GamePlugin {
    val id: GameId
    val nameAr: String
    val nameEn: String
    val shortDescriptionAr: String
    val shortDescriptionEn: String
    val status: EngineStatus
    val defaultCalibration: CalibrationProfile

    /** Extract structured GameState from a captured frame using the calibrated ROI. */
    fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState

    /** Generate all legal moves given the current structured state. */
    fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove>

    /** Score and rank legal moves using deterministic local algorithms. */
    fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove>

    /** Select the highest-value next action. */
    fun selectNextAction(state: GameState, scoredMoves: List<ScoredMove>): ScoredMove? =
        scoredMoves.maxByOrNull { it.score }

    /** Verify whether the executed action produced the expected transition. */
    fun verifyResult(
        previousState: GameState,
        executedMove: ScoredMove,
        newState: GameState
    ): ActionVerificationResult

    /** Reset internal round/match memory cleanly. */
    fun resetState()

    /** Handle recoverable errors without crashing the assistant loop. */
    fun handleError(error: Throwable): String =
        error.localizedMessage ?: "Unknown game plugin error"
}
