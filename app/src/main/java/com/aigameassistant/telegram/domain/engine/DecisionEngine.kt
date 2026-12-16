package com.aigameassistant.telegram.domain.engine

import com.aigameassistant.telegram.domain.model.ActionVerificationResult
import com.aigameassistant.telegram.domain.model.CalibrationProfile
import com.aigameassistant.telegram.domain.model.GameId
import com.aigameassistant.telegram.domain.model.GameState
import com.aigameassistant.telegram.domain.model.MoveRecommendation
import com.aigameassistant.telegram.domain.model.OperatingMode
import com.aigameassistant.telegram.domain.model.ScoredMove
import com.aigameassistant.telegram.domain.model.TurnOwner
import com.aigameassistant.telegram.domain.plugin.GamePluginManager
import com.aigameassistant.telegram.vision.FrameData

/**
 * Central deterministic decision coordinator.
 * Keeps time-sensitive gameplay 100% local and never relies on cloud AI for per-tap decisions.
 */
class DecisionEngine(
    private val pluginManager: GamePluginManager
) {
    data class DecisionCycleOutput(
        val gameState: GameState,
        val recommendation: MoveRecommendation?,
        val verification: ActionVerificationResult?,
        val errorMessage: String? = null
    )

    private var lastState: GameState? = null
    private var lastExecutedMove: ScoredMove? = null

    fun processFrame(
        gameId: GameId,
        frame: FrameData,
        calibration: CalibrationProfile,
        mode: OperatingMode
    ): DecisionCycleOutput {
        val plugin = pluginManager.getPlugin(gameId)
            ?: return DecisionCycleOutput(
                gameState = GameState(gameId, frame.timestampMs, summaryAr = "المحرك غير مسجل", summaryEn = "Engine not registered"),
                recommendation = null,
                verification = null,
                errorMessage = "No plugin registered for $gameId"
            )

        return try {
            val currentState = plugin.analyzeFrame(frame, calibration)

            val verification = if (lastState != null && lastExecutedMove != null) {
                plugin.verifyResult(lastState!!, lastExecutedMove!!, currentState).also {
                    if (it.verified) {
                        lastExecutedMove = null
                    }
                }
            } else {
                null
            }

            if (currentState.isGameOver || currentState.turnOwner == TurnOwner.OPPONENT) {
                lastState = currentState
                return DecisionCycleOutput(
                    gameState = currentState,
                    recommendation = null,
                    verification = verification
                )
            }

            val legalMoves = plugin.generateLegalMoves(currentState, calibration)
            val scoredMoves = plugin.evaluateMoves(currentState, legalMoves)
            val bestMove = plugin.selectNextAction(currentState, scoredMoves)

            val recommendation = bestMove?.let { selected ->
                MoveRecommendation(
                    gameId = gameId,
                    selectedMove = selected,
                    alternatives = scoredMoves.filter { it.move.id != selected.move.id }.take(3),
                    requiresUserConfirmation = (mode == OperatingMode.ASSISTED)
                )
            }

            lastState = currentState
            DecisionCycleOutput(
                gameState = currentState,
                recommendation = recommendation,
                verification = verification
            )
        } catch (t: Throwable) {
            val msg = plugin.handleError(t)
            DecisionCycleOutput(
                gameState = GameState(gameId, frame.timestampMs, summaryAr = "خطأ: $msg", summaryEn = "Error: $msg"),
                recommendation = null,
                verification = null,
                errorMessage = msg
            )
        }
    }

    fun markMoveExecuted(move: ScoredMove) {
        lastExecutedMove = move
    }

    fun reset() {
        lastState = null
        lastExecutedMove = null
    }
}
