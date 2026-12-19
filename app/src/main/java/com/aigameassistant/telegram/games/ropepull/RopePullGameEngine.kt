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
import com.aigameassistant.telegram.platform.capture.ScreenCaptureManager
import com.aigameassistant.telegram.vision.ComputerVisionEngine
import com.aigameassistant.telegram.vision.FrameData

/**
 * Hyper-Turbo Rope Pull (شد الحبل) Engine (v12):
 * - Dispatches 25 continuous dual-wave bursts x 20 simultaneous fingers = 500 taps per burst
 *   with 6ms stroke duration and 1ms wave gap (zero extra delay).
 * - Paired with 80ms adaptive capture cadence so tapping never pauses between bursts.
 */
class RopePullGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine(),
    var wavesPerBurst: Int = 25,
    var fingersPerWave: Int = 20,
    var waveGapMs: Long = 1L
) : GamePlugin {

    override val id: GameId = GameId.ROPE_PULL
    override val nameAr: String = "شد الحبل"
    override val nameEn: String = "Rope Pull"
    override val shortDescriptionAr: String = "توربو فائق متواصل (500 نقرة/دفعة عبر 20 إصبعاً بأقصى سرعة لمس للنظام)"
    override val shortDescriptionEn = "Hyper-Turbo 500-tap continuous 20-finger bursts at max Android cadence"
    override val status: EngineStatus = EngineStatus.IMPLEMENTED

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.ROPE_PULL,
        boardRegion = NormalizedRect(0.10f, 0.52f, 0.90f, 0.88f),
        gridColumns = 5,
        gridRows = 4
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

        if (diff < 0.002f) staticFramesCount++ else staticFramesCount = 0
        val roundEnded = staticFramesCount >= 18

        ScreenCaptureManager.updateFloatingStatus(
            if (roundEnded) "⏹ شد الحبل: توقف تلقائي (نهاية الجولة)" else "⚡ شد الحبل توربو: 500 نقرة متتالية × 20 إصبع!"
        )

        return GameState(
            gameId = GameId.ROPE_PULL,
            timestampMs = frame.timestampMs,
            turnOwner = if (roundEnded) TurnOwner.UNKNOWN else TurnOwner.PLAYER,
            isGameOver = roundEnded,
            summaryAr = if (roundEnded) "انتهت الجولة — توقف تلقائي" else "توربو فائق 500 نقرة متتالية نشط!",
            summaryEn = if (roundEnded) "Round ended — auto-stopped" else "Hyper-Turbo 500-tap burst active!",
            confidence = 0.95f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        if (state.isGameOver) return emptyList()
        val rect = calibration.boardRegion
        val fingerTargets = buildList {
            val cols = 5
            val rows = 4
            for (r in 0 until rows) {
                for (c in 0 until cols) {
                    val x = rect.left + (c + 0.5f) * (rect.width / cols)
                    val y = rect.top + (r + 0.5f) * (rect.height / rows)
                    add(NormalizedPoint(x, y))
                }
            }
        }.take(fingersPerWave.coerceIn(1, 20))

        val waves = List(wavesPerBurst.coerceIn(1, 30)) {
            TouchAction.MultiTap(
                targets = fingerTargets,
                holdDurationMs = 6L,
                staggerMs = 0L,
                descriptionAr = "شد توربو فائق 20 إصبع",
                descriptionEn = "20-finger hyper-turbo pull"
            )
        }
        val totalTaps = waves.size * fingerTargets.size
        return listOf(
            LegalMove(
                id = "rope_pull_hyper_burst",
                labelAr = "دفعة توربو متواصلة ($totalTaps نقرة)",
                labelEn = "Hyper-turbo burst ($totalTaps taps)",
                action = TouchAction.Sequence(
                    steps = waves,
                    delayBetweenStepsMs = waveGapMs.coerceAtLeast(1L),
                    descriptionAr = "دفعة شد حبل 500 نقرة",
                    descriptionEn = "500-tap rope pull burst"
                )
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> =
        legalMoves.map { ScoredMove(it, 100.0, "أقصى سرعة لمس متواصلة (500 نقرة × 20 إصبع)", "Max continuous 500-tap 20-finger cadence") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult =
        ActionVerificationResult(true, "تم تنفيذ دفعة 500 نقرة توربو", "500-tap turbo burst completed", !newState.isGameOver)
}
