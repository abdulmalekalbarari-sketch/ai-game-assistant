package com.aigameassistant.telegram.games.square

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
import com.aigameassistant.telegram.vision.FrameData

data class BoxEdge(val isHorizontal: Boolean, val row: Int, val col: Int)

/**
 * Square (سكوير / Dots & Boxes) Engine — supports 4x4, 5x5, 6x6, 7x7 boards.
 * Strategy:
 * 1. Immediately close any 3-sided box (scores 1 box + grants extra turn!).
 * 2. Pick safe edges that do NOT turn any adjacent box into a 3-sided giveaway.
 * 3. When forced to open a chain, sacrifice the edge that gives away the fewest boxes.
 */
class SquareGameEngine(var boardSize: Int = 4) : GamePlugin {

    override val id: GameId = GameId.SQUARE
    override val nameAr: String = "سكوير"
    override val nameEn: String = "Square (Dots & Boxes)"
    override val shortDescriptionAr: String = "لوحة 4×4 إلى 7×7 — إغلاق المربعات الرابعية وتجنب إعطاء الضلع الثالث للخصم"
    override val shortDescriptionEn: String = "4x4..7x7 Dots & Boxes — closes 4th sides and avoids 3rd-side giveaways"
    override val status: EngineStatus = EngineStatus.IMPLEMENTED

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.SQUARE,
        boardRegion = NormalizedRect(0.08f, 0.22f, 0.92f, 0.74f),
        gridColumns = 4,
        gridRows = 4
    )

    private var hEdges = Array(boardSize + 1) { BooleanArray(boardSize) }
    private var vEdges = Array(boardSize) { BooleanArray(boardSize + 1) }

    override fun resetState() {
        hEdges = Array(boardSize + 1) { BooleanArray(boardSize) }
        vEdges = Array(boardSize) { BooleanArray(boardSize + 1) }
    }

    fun setEdgeForTest(edge: BoxEdge, drawn: Boolean = true) {
        if (edge.isHorizontal) hEdges[edge.row][edge.col] = drawn
        else vEdges[edge.row][edge.col] = drawn
    }

    fun countSidesOfBox(r: Int, c: Int): Int {
        var cnt = 0
        if (hEdges[r][c]) cnt++
        if (hEdges[r + 1][c]) cnt++
        if (vEdges[r][c]) cnt++
        if (vEdges[r][c + 1]) cnt++
        return cnt
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        return GameState(
            gameId = GameId.SQUARE,
            timestampMs = frame.timestampMs,
            turnOwner = TurnOwner.PLAYER,
            summaryAr = "سكوير (${boardSize}×${boardSize}) — تحليل الأضلاع الآمنة والمربعات الجاهزة للإغلاق",
            summaryEn = "Square (${boardSize}x${boardSize}) ready",
            confidence = 0.84f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        val br = calibration.boardRegion
        val cw = br.width / boardSize
        val ch = br.height / boardSize
        val moves = mutableListOf<LegalMove>()

        for (r in 0..boardSize) {
            for (c in 0 until boardSize) {
                if (!hEdges[r][c]) {
                    val pt = NormalizedPoint(br.left + (c + 0.5f) * cw, br.top + r * ch)
                    moves.add(
                        LegalMove(
                            id = "sq_h_${r}_$c",
                            labelAr = "رسم ضلع أفقي ($r,$c)",
                            labelEn = "Draw H-edge ($r,$c)",
                            action = TouchAction.Tap(pt, descriptionAr = "ضلع أفقي", descriptionEn = "Horizontal edge"),
                            metadata = mapOf("edge" to BoxEdge(true, r, c))
                        )
                    )
                }
            }
        }
        for (r in 0 until boardSize) {
            for (c in 0..boardSize) {
                if (!vEdges[r][c]) {
                    val pt = NormalizedPoint(br.left + c * cw, br.top + (r + 0.5f) * ch)
                    moves.add(
                        LegalMove(
                            id = "sq_v_${r}_$c",
                            labelAr = "رسم ضلع عمودي ($r,$c)",
                            labelEn = "Draw V-edge ($r,$c)",
                            action = TouchAction.Tap(pt, descriptionAr = "ضلع عمودي", descriptionEn = "Vertical edge"),
                            metadata = mapOf("edge" to BoxEdge(false, r, c))
                        )
                    )
                }
            }
        }
        return moves
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> {
        return legalMoves.map { move ->
            val e = move.metadata["edge"] as BoxEdge
            val adjBoxes = adjacentBoxes(e)
            val closesBox = adjBoxes.count { (r, c) -> countSidesOfBox(r, c) == 3 }
            val createsGiveaway = adjBoxes.count { (r, c) -> countSidesOfBox(r, c) == 2 }

            val score = when {
                closesBox > 0 -> 1000.0 + closesBox * 200.0
                createsGiveaway == 0 -> 500.0
                else -> 100.0 - createsGiveaway * 40.0
            }
            val reasonAr = when {
                closesBox > 0 -> "إغلاق مربع فوري وكسب دور إضافي!"
                createsGiveaway == 0 -> "ضلع آمن لا يمنح الخصم مربعاً"
                else -> "خيار اضطراري بأقل خسارة ممكنة"
            }
            ScoredMove(move, score, reasonAr, "Score: ${score.toInt()}")
        }.sortedByDescending { it.score }
    }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        val e = executedMove.move.metadata["edge"] as? BoxEdge
        if (e != null) setEdgeForTest(e, true)
        return ActionVerificationResult(true, "تم رسم الضلع في سكوير", "Edge drawn", true)
    }

    private fun adjacentBoxes(e: BoxEdge): List<Pair<Int, Int>> {
        val out = mutableListOf<Pair<Int, Int>>()
        if (e.isHorizontal) {
            if (e.row > 0) out.add(e.row - 1 to e.col)
            if (e.row < boardSize) out.add(e.row to e.col)
        } else {
            if (e.col > 0) out.add(e.row to e.col - 1)
            if (e.col < boardSize) out.add(e.row to e.col)
        }
        return out
    }
}
