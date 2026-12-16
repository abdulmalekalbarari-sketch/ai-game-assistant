package com.aigameassistant.telegram.ai

import com.aigameassistant.telegram.domain.engine.DecisionEngine
import com.aigameassistant.telegram.domain.model.CalibrationProfile
import com.aigameassistant.telegram.domain.model.GameId
import com.aigameassistant.telegram.domain.model.OperatingMode
import com.aigameassistant.telegram.domain.model.ScoredMove
import com.aigameassistant.telegram.domain.plugin.GamePluginManager
import com.aigameassistant.telegram.vision.FrameData

/**
 * 100% offline local intelligence coordinator.
 * Runs Computer Vision, known-game recognition, card memory, board-state tracking,
 * legal move generation, and time-sensitive decisions without requiring internet access.
 */
class LocalAIEngine(
    val pluginManager: GamePluginManager,
    val decisionEngine: DecisionEngine
) {
    fun analyzeAndDecide(
        gameId: GameId,
        frame: FrameData,
        calibration: CalibrationProfile,
        mode: OperatingMode
    ): DecisionEngine.DecisionCycleOutput {
        return decisionEngine.processFrame(gameId, frame, calibration, mode)
    }

    fun confirmMoveExecuted(move: ScoredMove) {
        decisionEngine.markMoveExecuted(move)
    }

    fun resetSession(gameId: GameId? = null) {
        decisionEngine.reset()
        if (gameId != null) {
            pluginManager.getPlugin(gameId)?.resetState()
        } else {
            pluginManager.resetAll()
        }
    }
}
