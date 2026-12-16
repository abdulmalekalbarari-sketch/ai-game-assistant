package com.aigameassistant.telegram.games.similarity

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
import com.aigameassistant.telegram.vision.VisualSignature
import kotlin.math.cos
import kotlin.math.sin

data class CircleSymbolMatch(
    val leftIndex: Int,
    val rightIndex: Int,
    val similarity: Float,
    val tapPoint: NormalizedPoint
)

/**
 * Similarity (تشابه / Dobble) Engine — calibrated to the exact Telegram game rules:
 * - Two circles (8 symbols per circle), exactly ONE shared symbol between them.
 * - First to tap the shared symbol scores 1 point; first to 10 points wins.
 * - Wrong tap gives the point to the opponent -> enforces strict confidence & margin guard!
 */
class SimilarityGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine(),
    var minSimilarityThreshold: Float = 0.85f,
    var minConfidenceMargin: Float = 0.05f
) : GamePlugin {

    override val id: GameId = GameId.SIMILARITY
    override val nameAr: String = "تشابه"
    override val nameEn: String = "Similarity (Dobble)"
    override val shortDescriptionAr: String = "دائرتان (8 رموز لكل دائرة) — كشف الرمز المشترك الوحيد بدقة عالية حتى 10 نقاط"
    override val shortDescriptionEn: String = "Two 8-symbol circles — strict high-confidence shared icon match to 10 pts"
    override val status: EngineStatus = EngineStatus.IMPLEMENTED

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.SIMILARITY,
        boardRegion = NormalizedRect(0.04f, 0.24f, 0.96f, 0.72f),
        gridColumns = 8,
        gridRows = 2
    )

    private var bestMatch: CircleSymbolMatch? = null
    private var playerScore = 0
    private var opponentScore = 0

    override fun resetState() {
        bestMatch = null
        playerScore = 0
        opponentScore = 0
    }

    /**
     * Finds the single shared symbol between the 8 items in circle A and 8 items in circle B.
     * Returns null if confidence margin is too low to avoid handing a wrong-tap point to opponent.
     */
    fun findUniqueSharedSymbol(
        circleA: List<VisualSignature>,
        circleB: List<VisualSignature>,
        tapPointsA: List<NormalizedPoint>
    ): CircleSymbolMatch? {
        var top: CircleSymbolMatch? = null
        var secondSim = 0f

        for (i in circleA.indices) {
            for (j in circleB.indices) {
                val sim = vision.computeSimilarity(circleA[i], circleB[j])
                if (top == null || sim > top.similarity) {
                    if (top != null) secondSim = top.similarity
                    top = CircleSymbolMatch(i, j, sim, tapPointsA.getOrElse(i) { NormalizedPoint(0.25f, 0.5f) })
                } else if (sim > secondSim) {
                    secondSim = sim
                }
            }
        }
        val candidate = top ?: return null
        val margin = candidate.similarity - secondSim
        return if (candidate.similarity >= minSimilarityThreshold && margin >= minConfidenceMargin) {
            candidate
        } else {
            null
        }
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        val br = calibration.boardRegion
        val leftCenter = NormalizedPoint(br.left + br.width * 0.25f, br.centerY)
        val rightCenter = NormalizedPoint(br.left + br.width * 0.75f, br.centerY)
        val radiusX = br.width * 0.16f
        val radiusY = br.height * 0.28f

        val ptsA = sampleCircleSlots(leftCenter, radiusX, radiusY)
        val ptsB = sampleCircleSlots(rightCenter, radiusX, radiusY)

        val sigsA = ptsA.map { pt -> vision.extractSignature(frame.cropNormalized(patchAround(pt, 0.055f))) }
        val sigsB = ptsB.map { pt -> vision.extractSignature(frame.cropNormalized(patchAround(pt, 0.055f))) }

        bestMatch = findUniqueSharedSymbol(sigsA, sigsB, ptsA)

        return GameState(
            gameId = GameId.SIMILARITY,
            timestampMs = frame.timestampMs,
            turnOwner = TurnOwner.PLAYER,
            playerScore = playerScore,
            opponentScore = opponentScore,
            isGameOver = playerScore >= 10 || opponentScore >= 10,
            summaryAr = if (bestMatch != null) {
                "تم كشف الرمز المشترك بدقة ${(bestMatch!!.similarity * 100).toInt()}%"
            } else {
                "جاري مقارنة الـ 8 رموز في الدائرتين بحذر لتجنب الخطأ..."
            },
            summaryEn = if (bestMatch != null) "Shared icon found (${(bestMatch!!.similarity * 100).toInt()}%)" else "Scanning two 8-icon circles...",
            confidence = bestMatch?.similarity ?: 0.5f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        val m = bestMatch ?: return emptyList()
        if (state.isGameOver) return emptyList()
        return listOf(
            LegalMove(
                id = "dobble_${m.leftIndex}_${m.rightIndex}",
                labelAr = "نقر الرمز المشترك (ثقة ${(m.similarity * 100).toInt()}%)",
                labelEn = "Tap shared symbol (${(m.similarity * 100).toInt()}%)",
                action = TouchAction.Tap(m.tapPoint, holdDurationMs = 35L, descriptionAr = "نقر الرمز المشترك", descriptionEn = "Tap shared symbol")
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> =
        legalMoves.map { ScoredMove(it, 1000.0, "أعلى تطابق وحيد بين الدائرتين مع هامش أمان ضد الخطأ", "Unique high-margin match") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        playerScore++
        return ActionVerificationResult(true, "تم النقر على الرمز المشترك! النقاط: $playerScore/10", "Shared symbol tapped! Score: $playerScore/10", true)
    }

    private fun sampleCircleSlots(center: NormalizedPoint, rx: Float, ry: Float): List<NormalizedPoint> {
        // 1 center slot + 7 outer ring slots = 8 symbols per circle
        val list = mutableListOf(center)
        for (k in 0 until 7) {
            val angle = (k * 2.0 * Math.PI) / 7.0
            list.add(
                NormalizedPoint(
                    (center.x + rx * cos(angle).toFloat()).coerceIn(0.05f, 0.95f),
                    (center.y + ry * sin(angle).toFloat()).coerceIn(0.05f, 0.95f)
                )
            )
        }
        return list
    }

    private fun patchAround(pt: NormalizedPoint, half: Float): NormalizedRect {
        val l = (pt.x - half).coerceIn(0f, 0.90f)
        val t = (pt.y - half).coerceIn(0f, 0.90f)
        return NormalizedRect(l, t, (l + half * 2f).coerceAtMost(1f), (t + half * 2f).coerceAtMost(1f))
    }
}
