package com.aigameassistant.telegram.games.tower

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
import kotlin.math.abs

class TowerGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine(),
    var targetCenterX: Float = 0.50f,
    var alignmentTolerance: Float = 0.045f,
    var touchLatencyMs: Long = 85L
) : GamePlugin {

    override val id: GameId = GameId.TOWER
    override val nameAr: String = "البرج"
    override val nameEn: String = "Tower"
    override val shortDescriptionAr: String = "تتبع الكتلة المتحركة وحساب لحظة الإسقاط المثالية مع تعويض التأخير"
    override val shortDescriptionEn: String = "Moving-block velocity tracker & latency-compensated drop timing"
    override val status: EngineStatus = EngineStatus.EXPERIMENTAL

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.TOWER,
        boardRegion = NormalizedRect(0.05f, 0.22f, 0.95f, 0.72f),
        gridColumns = 1,
        gridRows = 1
    )

    private var previousRoiFrame: FrameData? = null
    private var lastObjectX: Float? = null
    private var lastTimestampMs: Long = 0L
    private var estimatedVelocityPerMs: Float = 0f
    private var predictedAlignedX: Float = 0f
    private var blocksDropped: Int = 0

    override fun resetState() {
        previousRoiFrame = null
        lastObjectX = null
        lastTimestampMs = 0L
        estimatedVelocityPerMs = 0f
        predictedAlignedX = 0f
        blocksDropped = 0
    }

    fun predictPositionAfterLatency(currentX: Float, velocityPerMs: Float, latencyMs: Long = touchLatencyMs): Float {
        return (currentX + velocityPerMs * latencyMs).coerceIn(0f, 1f)
    }

    fun isAlignedForDrop(predictedX: Float): Boolean =
        abs(predictedX - targetCenterX) <= alignmentTolerance

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        val roi = frame.cropNormalized(calibration.boardRegion)
        val prev = previousRoiFrame
        var aligned = false

        if (prev != null) {
            val moving = vision.detectMovingObject(prev, roi)
            if (moving != null) {
                val dt = (frame.timestampMs - lastTimestampMs).coerceAtLeast(1L)
                lastObjectX?.let { prevX ->
                    estimatedVelocityPerMs = (moving.centerXNormalized - prevX) / dt.toFloat()
                }
                lastObjectX = moving.centerXNormalized
                lastTimestampMs = frame.timestampMs
                predictedAlignedX = predictPositionAfterLatency(moving.centerXNormalized, estimatedVelocityPerMs)
                aligned = isAlignedForDrop(predictedAlignedX)
            }
        } else {
            lastTimestampMs = frame.timestampMs
        }
        previousRoiFrame = roi

        return GameState(
            gameId = GameId.TOWER,
            timestampMs = frame.timestampMs,
            turnOwner = TurnOwner.PLAYER,
            playerScore = blocksDropped,
            summaryAr = if (aligned) "الكتلة بمحاذاة المركز — جاهز للإسقاط!" else "تتبع الكتلة المتحركة...",
            summaryEn = if (aligned) "Block aligned with center — ready to drop!" else "Tracking moving block...",
            confidence = if (lastObjectX != null) 0.80f else 0.40f,
            extras = mapOf("aligned" to aligned, "predictedX" to predictedAlignedX)
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        val aligned = state.extras["aligned"] as? Boolean ?: false
        if (!aligned) return emptyList()
        return listOf(
            LegalMove(
                id = "tower_drop",
                labelAr = "إسقاط الكتلة الآن",
                labelEn = "Drop block now",
                action = TouchAction.Tap(
                    target = NormalizedPoint(0.50f, 0.78f),
                    holdDurationMs = 35L,
                    descriptionAr = "نقر إسقاط البرج",
                    descriptionEn = "Tap to drop tower block"
                )
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> =
        legalMoves.map {
            ScoredMove(it, 100.0, "توقيت محاذاة محسوب مع تعويض زمن الاستجابة", "Latency-compensated center alignment")
        }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        blocksDropped++
        return ActionVerificationResult(true, "تم إسقاط الكتلة #$blocksDropped", "Dropped block #$blocksDropped", true)
    }
}
