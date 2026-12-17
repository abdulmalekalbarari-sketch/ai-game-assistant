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
    var wavesPerBurst: Int = 6,
    var fingersPerWave: Int = 8,
    var waveGapMs: Long = 14L
) : GamePlugin {

    override val id: GameId = GameId.ROPE_PULL
    override val nameAr: String = "شد الحبل"
    override val nameEn: String = "Rope Pull"
    override val shortDescriptionAr: String = "وضع توربو 8 أصابع متزامنة (عشرات النقرات في الثانية) مع إيقاف تلقائي عند انتهاء الجولة"
    override val shortDescriptionEn: String = "Turbo 8-finger simultaneous multi-touch bursts with automatic round-end stop"
    override val status: EngineStatus = EngineStatus.EXPERIMENTAL

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.ROPE_PULL,
        boardRegion = NormalizedRect(0.12f, 0.55f, 0.88f, 0.86f),
        gridColumns = 4,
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

        if (diff < 0.005f) staticFramesCount++ else staticFramesCount = 0
        val roundEnded = staticFramesCount >= 6

        return GameState(
            gameId = GameId.ROPE_PULL,
            timestampMs = frame.timestampMs,
            turnOwner = if (roundEnded) TurnOwner.UNKNOWN else TurnOwner.PLAYER,
            isGameOver = roundEnded,
            summaryAr = if (roundEnded) "انتهت الجولة — توقف تلقائي" else "توربو 8 أصابع جاهز للشد!",
            summaryEn = if (roundEnded) "Round ended — auto-stopped" else "Turbo 8-finger pull active!",
            confidence = 0.88f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        if (state.isGameOver) return emptyList()
        val rect = calibration.boardRegion
        val fingerTargets = buildList {
            val cols = 4
            val rows = 2
            for (r in 0 until rows) {
                for (c in 0 until cols) {
                    val x = rect.left + (c + 0.5f) * (rect.width / cols)
                    val y = rect.top + (r + 0.5f) * (rect.height / rows)
                    add(NormalizedPoint(x, y))
                }
            }
        }.take(fingersPerWave.coerceIn(1, 8))

        val waves = List(wavesPerBurst.coerceIn(1, 10)) {
            TouchAction.MultiTap(
                targets = fingerTargets,
                holdDurationMs = 12L,
                staggerMs = 0L,
                descriptionAr = "شد 8 أصابع متزامنة",
                descriptionEn = "8-finger simultaneous pull"
            )
        }
        val totalTaps = waves.size * fingerTargets.size
        return listOf(
            LegalMove(
                id = "rope_pull_turbo_burst",
                labelAr = "دفعة توربو ($totalTaps نقرة بـ ${fingerTargets.size} أصابع)",
                labelEn = "Turbo burst ($totalTaps taps via ${fingerTargets.size} fingers)",
                action = TouchAction.Sequence(
                    steps = waves,
                    delayBetweenStepsMs = waveGapMs.coerceAtLeast(8L),
                    descriptionAr = "دفعة شد حبل توربو",
                    descriptionEn = "Turbo rope pull burst"
                )
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> =
        legalMoves.map { ScoredMove(it, 100.0, "أقصى سرعة لمس متعدد (8 أصابع)", "Maximum 8-finger multi-touch cadence") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult =
        ActionVerificationResult(true, "تم تنفيذ دفعة التوربو", "Turbo burst completed", !newState.isGameOver)
}
