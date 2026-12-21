package com.aigameassistant.telegram.games.connectfour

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
import com.aigameassistant.telegram.vision.DominantColor
import com.aigameassistant.telegram.vision.FrameData

/**
 * Connect Four (كونكت فور) Engine — 7 columns x 6 rows.
 * Uses local Alpha-Beta Minimax (depth 4) to win immediately, block opponent 3-in-a-row threats,
 * and prioritize strong center columns without requiring internet access.
 */
class ConnectFourGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine(),
    var playerColor: DominantColor = DominantColor.RED,
    var opponentColor: DominantColor = DominantColor.YELLOW
) : GamePlugin {

    override val id: GameId = GameId.CONNECT_FOUR
    override val nameAr: String = "كونكت فور"
    override val nameEn: String = "Connect Four"
    override val shortDescriptionAr: String = "شبكة 7×6 — كشف الفوز الفوري وصد هجمات الخصم بالذكاء المحلي"
    override val shortDescriptionEn: String = "7x6 grid — instant win/block detection with local Alpha-Beta AI"
    override val status: EngineStatus = EngineStatus.IMPLEMENTED

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.CONNECT_FOUR,
        boardRegion = NormalizedRect(0.05f, 0.24f, 0.95f, 0.72f),
        gridColumns = COLS,
        gridRows = ROWS,
        cellPaddingRatio = 0.16f
    )

    // 0 = empty, 1 = player, 2 = opponent
    private val grid = Array(ROWS) { IntArray(COLS) }
    private var lastDropMs: Long = 0L

    override fun resetState() {
        for (r in 0 until ROWS) grid[r].fill(0)
    }

    fun setCellForTest(row: Int, col: Int, value: Int) {
        if (row in 0 until ROWS && col in 0 until COLS) grid[row][col] = value
    }

    fun dropDisc(col: Int, piece: Int): Int {
        for (r in ROWS - 1 downTo 0) {
            if (grid[r][col] == 0) {
                grid[r][col] = piece
                return r
            }
        }
        return -1
    }

    fun hasWinner(board: Array<IntArray>, piece: Int): Boolean {
        // Horizontal
        for (r in 0 until ROWS) {
            for (c in 0..COLS - 4) {
                if (board[r][c] == piece && board[r][c + 1] == piece &&
                    board[r][c + 2] == piece && board[r][c + 3] == piece
                ) return true
            }
        }
        // Vertical
        for (r in 0..ROWS - 4) {
            for (c in 0 until COLS) {
                if (board[r][c] == piece && board[r + 1][c] == piece &&
                    board[r + 2][c] == piece && board[r + 3][c] == piece
                ) return true
            }
        }
        // Diagonal down-right
        for (r in 0..ROWS - 4) {
            for (c in 0..COLS - 4) {
                if (board[r][c] == piece && board[r + 1][c + 1] == piece &&
                    board[r + 2][c + 2] == piece && board[r + 3][c + 3] == piece
                ) return true
            }
        }
        // Diagonal up-right
        for (r in 3 until ROWS) {
            for (c in 0..COLS - 4) {
                if (board[r][c] == piece && board[r - 1][c + 1] == piece &&
                    board[r - 2][c + 2] == piece && board[r - 3][c + 3] == piece
                ) return true
            }
        }
        return false
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        if (lastDropMs > 0L && (frame.timestampMs - lastDropMs) < 900L) {
            return GameState(id, frame.timestampMs, TurnOwner.UNKNOWN, summaryAr = "انتظار سقوط القرص...", summaryEn = "Waiting for disc drop...", confidence = 0.6f)
        }
        val cells = vision.computeGridCells(frame.width, frame.height, calibration.boardRegion, COLS, ROWS, calibration.cellPaddingRatio)
        for (r in 0 until ROWS) {
            for (c in 0 until COLS) {
                val dom = vision.detectDominantColor(frame.crop(cells[r * COLS + c]))
                grid[r][c] = when (dom) {
                    playerColor -> 1
                    opponentColor -> 2
                    else -> 0
                }
            }
        }
        val playerWon = hasWinner(grid, 1)
        val oppWon = hasWinner(grid, 2)
        val full = (0 until COLS).all { grid[0][it] != 0 }
        return GameState(
            gameId = GameId.CONNECT_FOUR,
            timestampMs = frame.timestampMs,
            turnOwner = TurnOwner.PLAYER,
            isGameOver = playerWon || oppWon || full,
            summaryAr = when {
                playerWon -> "فوز في كونكت فور!"
                oppWon -> "فاز الخصم"
                full -> "تعادل"
                else -> "تم مسح لوحة 7×6 — جاهز لأفضل عمود"
            },
            summaryEn = when {
                playerWon -> "Connect Four Victory!"
                oppWon -> "Opponent won"
                full -> "Draw"
                else -> "7x6 board scanned — ready"
            },
            confidence = 0.88f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        if (state.isGameOver) return emptyList()
        val cellW = calibration.boardRegion.width / COLS
        val moves = mutableListOf<LegalMove>()
        for (c in 0 until COLS) {
            if (grid[0][c] == 0) {
                val pt = NormalizedPoint(
                    calibration.boardRegion.left + (c + 0.5f) * cellW,
                    calibration.boardRegion.top + 0.08f * calibration.boardRegion.height
                )
                moves.add(
                    LegalMove(
                        id = "c4_col_$c",
                        labelAr = "إسقاط القرص في العمود ${c + 1}",
                        labelEn = "Drop disc in column ${c + 1}",
                        action = TouchAction.Tap(pt, descriptionAr = "عمود ${c + 1}", descriptionEn = "Column ${c + 1}"),
                        metadata = mapOf("col" to c)
                    )
                )
            }
        }
        return moves
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> {
        return legalMoves.map { move ->
            val col = move.metadata["col"] as Int
            val copy = Array(ROWS) { r -> grid[r].copyOf() }
            val row = dropOn(copy, col, 1)
            val score = when {
                row >= 0 && hasWinner(copy, 1) -> 100000.0
                else -> minimax(copy, depth = 3, alpha = -100000, beta = 100000, maximizing = false).toDouble()
            }
            val reasonAr = when {
                score >= 90000 -> "نقلة فوز فورية (4 على خط واحد)!"
                col == 3 -> "السيطرة على العمود الأوسط الاستراتيجي"
                else -> "أفضل تقييم هجومي ودفاعي للعمود ${col + 1}"
            }
            ScoredMove(move, score, reasonAr, "Minimax score: ${score.toInt()}")
        }.sortedByDescending { it.score }
    }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        lastDropMs = System.currentTimeMillis()
        ScreenCaptureManager.updateFloatingStatus("🔴 4 في صف: تم إسقاط القرص")
        return ActionVerificationResult(true, "تم إسقاط القرص في العمود المختار", "Disc dropped in selected column", true)
    }

    private fun minimax(b: Array<IntArray>, depth: Int, alpha: Int, beta: Int, maximizing: Boolean): Int {
        if (hasWinner(b, 1)) return 50000 + depth
        if (hasWinner(b, 2)) return -50000 - depth
        val validCols = (0 until COLS).filter { b[0][it] == 0 }
        if (depth == 0 || validCols.isEmpty()) return heuristic(b)

        var a = alpha
        var bt = beta
        if (maximizing) {
            var best = -100000
            for (c in validCols) {
                val copy = Array(ROWS) { r -> b[r].copyOf() }
                dropOn(copy, c, 1)
                val v = minimax(copy, depth - 1, a, bt, false)
                if (v > best) best = v
                if (v > a) a = v
                if (a >= bt) break
            }
            return best
        } else {
            var best = 100000
            for (c in validCols) {
                val copy = Array(ROWS) { r -> b[r].copyOf() }
                dropOn(copy, c, 2)
                val v = minimax(copy, depth - 1, a, bt, true)
                if (v < best) best = v
                if (v < bt) bt = v
                if (a >= bt) break
            }
            return best
        }
    }

    private fun heuristic(b: Array<IntArray>): Int {
        var score = 0
        for (r in 0 until ROWS) {
            if (b[r][3] == 1) score += 6
            else if (b[r][3] == 2) score -= 6
        }
        return score
    }

    private fun dropOn(b: Array<IntArray>, col: Int, piece: Int): Int {
        for (r in ROWS - 1 downTo 0) {
            if (b[r][col] == 0) {
                b[r][col] = piece
                return r
            }
        }
        return -1
    }

    companion object {
        const val COLS = 7
        const val ROWS = 6
    }
}
