package com.aigameassistant.telegram.games.billiards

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
import kotlin.math.hypot

data class PoolBall(val x: Float, val y: Float, val isCueBall: Boolean)

/**
 * Billiards / 8-Ball Pool (بلياردو) Engine.
 * Detects cue ball and target balls on the calibrated green/blue table, computes ghost-ball
 * alignment vectors toward the 6 pockets, and generates an aimed swipe gesture.
 */
class BilliardsGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine()
) : GamePlugin {

    override val id: GameId = GameId.BILLIARDS
    override val nameAr: String = "بلياردو"
    override val nameEn: String = "Billiards"
    override val shortDescriptionAr: String = "حساب زاوية التصويب والمسار الهندسي للكرة البيضاء نحو الجيوب الستة"
    override val shortDescriptionEn: String = "Ghost-ball aim & pocket trajectory solver with swipe execution"
    override val status: EngineStatus = EngineStatus.EXPERIMENTAL

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.BILLIARDS,
        boardRegion = NormalizedRect(0.06f, 0.24f, 0.94f, 0.72f),
        gridColumns = 10,
        gridRows = 6
    )

    private var cueBall: PoolBall = PoolBall(0.30f, 0.50f, true)
    private var targetBalls: List<PoolBall> = emptyList()

    private val pockets = listOf(
        NormalizedPoint(0.04f, 0.06f), NormalizedPoint(0.50f, 0.04f), NormalizedPoint(0.96f, 0.06f),
        NormalizedPoint(0.04f, 0.94f), NormalizedPoint(0.50f, 0.96f), NormalizedPoint(0.96f, 0.94f)
    )

    override fun resetState() {
        cueBall = PoolBall(0.30f, 0.50f, true)
        targetBalls = emptyList()
    }

    fun setBallsForTest(cue: PoolBall, targets: List<PoolBall>) {
        cueBall = cue
        targetBalls = targets
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        val cells = vision.computeGridCells(frame.width, frame.height, calibration.boardRegion, 10, 6, 0.10f)
        val detectedTargets = mutableListOf<PoolBall>()
        for (r in 0 until 6) {
            for (c in 0 until 10) {
                val dom = vision.detectDominantColor(frame.crop(cells[r * 10 + c]))
                val nx = (c + 0.5f) / 10f
                val ny = (r + 0.5f) / 6f
                when (dom) {
                    DominantColor.WHITE -> cueBall = PoolBall(nx, ny, true)
                    DominantColor.RED, DominantColor.YELLOW, DominantColor.BLUE -> detectedTargets.add(PoolBall(nx, ny, false))
                    else -> Unit
                }
            }
        }
        if (detectedTargets.isNotEmpty()) targetBalls = detectedTargets

        return GameState(
            gameId = GameId.BILLIARDS,
            timestampMs = frame.timestampMs,
            turnOwner = TurnOwner.PLAYER,
            summaryAr = "بلياردو — تم رصد ${targetBalls.size} كرة هدف وحساب زاوية الجيوب",
            summaryEn = "Billiards — detected ${targetBalls.size} target ball(s)",
            confidence = 0.76f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        if (targetBalls.isEmpty()) return emptyList()
        val moves = mutableListOf<LegalMove>()
        val br = calibration.boardRegion

        for ((idx, ball) in targetBalls.withIndex()) {
            for ((pIdx, pocket) in pockets.withIndex()) {
                val dxPocket = pocket.x - ball.x
                val dyPocket = pocket.y - ball.y
                val distPocket = hypot(dxPocket, dyPocket).coerceAtLeast(0.01f)
                // Ghost-ball aim point slightly behind target ball opposite the pocket
                val ghostX = (ball.x - (dxPocket / distPocket) * 0.045f).coerceIn(0.05f, 0.95f)
                val ghostY = (ball.y - (dyPocket / distPocket) * 0.045f).coerceIn(0.05f, 0.95f)

                val dxCue = ghostX - cueBall.x
                val dyCue = ghostY - cueBall.y
                val distCue = hypot(dxCue, dyCue).coerceAtLeast(0.01f)
                val alignment = ((dxCue / distCue) * (dxPocket / distPocket) + (dyCue / distCue) * (dyPocket / distPocket))

                if (alignment > 0.35f) {
                    val startPt = NormalizedPoint(br.left + cueBall.x * br.width, br.top + cueBall.y * br.height)
                    val endPt = NormalizedPoint(br.left + ghostX * br.width, br.top + ghostY * br.height)
                    moves.add(
                        LegalMove(
                            id = "pool_b${idx}_p${pIdx}",
                            labelAr = "تسديد الكرة #${idx + 1} نحو الجيب #${pIdx + 1}",
                            labelEn = "Shoot ball #${idx + 1} toward pocket #${pIdx + 1}",
                            action = TouchAction.Swipe(startPt, endPt, durationMs = 260L, descriptionAr = "تصويب بلياردو", descriptionEn = "Billiards aim swipe"),
                            metadata = mapOf("alignment" to alignment, "distance" to (distCue + distPocket))
                        )
                    )
                }
            }
        }
        return moves
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> =
        legalMoves.map { m ->
            val align = (m.metadata["alignment"] as? Float) ?: 0.5f
            val dist = (m.metadata["distance"] as? Float) ?: 1f
            val score = (align * 100.0) - (dist * 30.0)
            ScoredMove(
                m,
                score,
                "زاوية استقامة ممتازة (${(align * 100).toInt()}%) نحو الجيب",
                "High alignment (${(align * 100).toInt()}%) toward pocket"
            )
        }.sortedByDescending { it.score }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult =
        ActionVerificationResult(true, "تم تنفيذ ضربة البلياردو", "Billiards shot executed", true)
}
