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
import com.aigameassistant.telegram.vision.ComputerVisionEngine
import com.aigameassistant.telegram.vision.FrameData

class RopePullGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine(),
    var tapsPerBurst: Int = 4,
    var tapIntervalMs: Long = 95L
) : GamePlugin {

    override val id: GameId = GameId.ROPE_PULL
    override val nameAr: String = "شد الحبل"
    override val nameEn: String = "Rope Pull"
    override val shortDescriptionAr: String = "تفاعل سريع مضبوط التوقيت مع إيقاف تلقائي فور انتهاء الجولة"
    override val shortDescriptionEn: String = "Configurable rapid-tap bursts with automatic round-end stop"
    override val status: EngineStatus = EngineStatus.EXPERIMENTAL

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.ROPE_PULL,
        boardRegion = NormalizedRect(0.15f, 0.55f, 0.85f, 0.85f),
        gridColumns = 1,
        gridRows = 1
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

        if (diff < 0.006f) staticFramesCount++ else staticFramesCount = 0
        val roundEnded = staticFramesCount >= 5

        return GameState(
            gameId = GameId.ROPE_PULL,
            timestampMs = frame.timestampMs,
            turnOwner = if (roundEnded) TurnOwner.UNKNOWN else TurnOwner.PLAYER,
            isGameOver = roundEnded,
            summaryAr = if (roundEnded) "انتهت الجولة — توقف تلقائي" else "منطقة التفاعل نشطة — جاهز للشد",
            summaryEn = if (roundEnded) "Round ended — auto-stopped" else "Active pull zone detected",
            confidence = 0.80f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        if (state.isGameOver) return emptyList()
        val target = NormalizedPoint(calibration.boardRegion.centerX, calibration.boardRegion.centerY)
        val steps = List(tapsPerBurst.coerceIn(1, 8)) {
            TouchAction.Tap(target, holdDurationMs = 30L, descriptionAr = "شد الحبل", descriptionEn = "Pull tap")
        }
        return listOf(
            LegalMove(
                id = "rope_pull_burst",
                labelAr = "دفعة شد سريعة ($tapsPerBurst نقرات)",
                labelEn = "Rapid pull burst ($tapsPerBurst taps)",
                action = TouchAction.Sequence(
                    steps = steps,
                    delayBetweenStepsMs = tapIntervalMs.coerceAtLeast(60L),
                    descriptionAr = "دفعة نقرات شد الحبل",
                    descriptionEn = "Rope pull tap burst"
                )
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> =
        legalMoves.map { ScoredMove(it, 100.0, "معدل نقر آمن ومستقر للجهاز", "Safe sustained tap cadence") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult =
        ActionVerificationResult(true, "تم تنفيذ دفعة الشد", "Pull burst completed", !newState.isGameOver)
}
