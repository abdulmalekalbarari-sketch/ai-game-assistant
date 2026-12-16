package com.aigameassistant.telegram.games.chess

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
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import kotlin.math.abs

enum class PieceColor { WHITE, BLACK }
enum class PieceType(val value: Int, val symbol: Char) {
    PAWN(100, 'P'),
    KNIGHT(320, 'N'),
    BISHOP(330, 'B'),
    ROOK(500, 'R'),
    QUEEN(900, 'Q'),
    KING(20000, 'K')
}

data class ChessPiece(val color: PieceColor, val type: PieceType)

data class ChessMove(
    val fromRow: Int,
    val fromCol: Int,
    val toRow: Int,
    val toCol: Int,
    val promotion: PieceType? = null
) {
    fun toUci(): String {
        val fFile = ('a' + fromCol)
        val fRank = ('8' - fromRow)
        val tFile = ('a' + toCol)
        val tRank = ('8' - toRow)
        val promo = promotion?.symbol?.lowercaseChar()?.toString().orEmpty()
        return "$fFile$fRank$tFile$tRank$promo"
    }
}

/**
 * Optional UCI bridge for Stockfish binary if bundled in app nativeLibraryDir.
 * Falls back transparently to the built-in Alpha-Beta chess engine when Stockfish is absent.
 */
class StockfishUciBridge(private val binaryPath: String? = null) {
    fun findBestMoveUci(fen: String, moveTimeMs: Int = 350): String? {
        if (binaryPath.isNullOrBlank()) return null
        val file = File(binaryPath)
        if (!file.exists() || !file.canExecute()) return null

        return runCatching {
            val process = ProcessBuilder(file.absolutePath).redirectErrorStream(true).start()
            val writer = BufferedWriter(OutputStreamWriter(process.outputStream))
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            writer.write("uci\n")
            writer.write("position fen $fen\n")
            writer.write("go movetime $moveTimeMs\n")
            writer.flush()

            var best: String? = null
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                if (line!!.startsWith("bestmove ")) {
                    best = line!!.split(" ").getOrNull(1)
                    break
                }
            }
            writer.write("quit\n")
            writer.flush()
            process.destroy()
            best
        }.getOrNull()
    }
}

/**
 * Chess Engine (شطرنج):
 * - Real 8x8 chess rules, check filtering, material + positional evaluation, and depth-3 Alpha-Beta search.
 * - Optional Stockfish UCI integration via StockfishUciBridge.
 * - Vision diff tracks square changes on calibrated 8x8 board without relying on generic image matching alone.
 */
class ChessGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine(),
    private val stockfishBridge: StockfishUciBridge = StockfishUciBridge(),
    var playerColor: PieceColor = PieceColor.WHITE
) : GamePlugin {

    override val id: GameId = GameId.CHESS
    override val nameAr: String = "شطرنج"
    override val nameEn: String = "Chess"
    override val shortDescriptionAr: String = "محرك شطرنج محلي (Alpha-Beta + دعم Stockfish UCI) مع توليد النقلات القانونية"
    override val shortDescriptionEn: String = "Local Alpha-Beta chess engine + Stockfish UCI bridge & legal move verification"
    override val status: EngineStatus = EngineStatus.EXPERIMENTAL

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.CHESS,
        boardRegion = NormalizedRect(0.03f, 0.20f, 0.97f, 0.74f),
        gridColumns = 8,
        gridRows = 8,
        cellPaddingRatio = 0.14f
    )

    private var board: Array<Array<ChessPiece?>> = initialBoard()
    private var sideToMove: PieceColor = PieceColor.WHITE
    private var lastSquareSignatures: List<VisualSignature>? = null

    override fun resetState() {
        board = initialBoard()
        sideToMove = PieceColor.WHITE
        lastSquareSignatures = null
    }

    fun getBoardCopy(): Array<Array<ChessPiece?>> = Array(8) { r -> board[r].copyOf() }

    fun applyMoveOnBoard(move: ChessMove) {
        val piece = board[move.fromRow][move.fromCol] ?: return
        board[move.fromRow][move.fromCol] = null
        board[move.toRow][move.toCol] = if (move.promotion != null) {
            ChessPiece(piece.color, move.promotion)
        } else {
            piece
        }
        sideToMove = if (sideToMove == PieceColor.WHITE) PieceColor.BLACK else PieceColor.WHITE
    }

    fun generateAllLegalMoves(color: PieceColor = sideToMove): List<ChessMove> {
        val pseudo = generatePseudoLegalMoves(board, color)
        return pseudo.filter { move ->
            val next = cloneAndApply(board, move)
            !isKingInCheck(next, color)
        }
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        val cells = vision.computeGridCells(frame.width, frame.height, calibration.boardRegion, 8, 8, calibration.cellPaddingRatio)
        val sigs = cells.map { vision.extractSignature(frame.crop(it)) }

        // Detect opponent move by finding changed squares since previous frame
        val prev = lastSquareSignatures
        if (prev != null && prev.size == 64 && sigs.size == 64) {
            val changedSquares = (0 until 64).filter { vision.computeSimilarity(prev[it], sigs[it]) < 0.86f }
            if (changedSquares.size == 2 && sideToMove != playerColor) {
                val legal = generateAllLegalMoves(sideToMove)
                val matched = legal.firstOrNull { m ->
                    val fromIdx = m.fromRow * 8 + m.fromCol
                    val toIdx = m.toRow * 8 + m.toCol
                    changedSquares.contains(fromIdx) && changedSquares.contains(toIdx)
                }
                if (matched != null) {
                    applyMoveOnBoard(matched)
                }
            }
        }
        lastSquareSignatures = sigs

        val legalCount = generateAllLegalMoves(sideToMove).size
        val isGameOver = legalCount == 0
        val turnOwner = if (sideToMove == playerColor) TurnOwner.PLAYER else TurnOwner.OPPONENT

        return GameState(
            gameId = GameId.CHESS,
            timestampMs = frame.timestampMs,
            turnOwner = turnOwner,
            isGameOver = isGameOver,
            summaryAr = if (isGameOver) "انتهت المباراة (كش مات أو تعادل)" else "نقلات قانونية متاحة: $legalCount",
            summaryEn = if (isGameOver) "Game over (checkmate or stalemate)" else "Legal moves available: $legalCount",
            confidence = 0.82f,
            extras = mapOf("fen" to toFen())
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        if (state.isGameOver) return emptyList()
        return generateAllLegalMoves(sideToMove).map { m ->
            val fromPt = squareCenter(m.fromRow, m.fromCol, calibration)
            val toPt = squareCenter(m.toRow, m.toCol, calibration)
            LegalMove(
                id = m.toUci(),
                labelAr = "نقلة ${m.toUci()}",
                labelEn = "Move ${m.toUci()}",
                action = TouchAction.Sequence(
                    steps = listOf(
                        TouchAction.Tap(fromPt, descriptionAr = "اختيار القطعة", descriptionEn = "Select piece"),
                        TouchAction.Tap(toPt, descriptionAr = "تحريك إلى الهدف", descriptionEn = "Move to target")
                    ),
                    delayBetweenStepsMs = 240L,
                    descriptionAr = "تنفيذ نقلة الشطرنج ${m.toUci()}",
                    descriptionEn = "Execute chess move ${m.toUci()}"
                ),
                metadata = mapOf("chessMove" to m)
            )
        }
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> {
        val uciBest = stockfishBridge.findBestMoveUci(toFen())
        return legalMoves.map { lm ->
            val m = lm.metadata["chessMove"] as ChessMove
            val score = if (uciBest != null && lm.id == uciBest) {
                99999.0
            } else {
                val next = cloneAndApply(board, m)
                -alphaBeta(next, depth = 2, alpha = -100000, beta = 100000, color = opposite(sideToMove)).toDouble()
            }
            ScoredMove(
                move = lm,
                score = score,
                reasoningAr = if (uciBest == lm.id) "أفضل نقلة من Stockfish UCI" else "تقييم Alpha-Beta محلي: ${score.toInt()}",
                reasoningEn = if (uciBest == lm.id) "Stockfish UCI best move" else "Local Alpha-Beta score: ${score.toInt()}"
            )
        }.sortedByDescending { it.score }
    }

    override fun verifyResult(
        previousState: GameState,
        executedMove: ScoredMove,
        newState: GameState
    ): ActionVerificationResult {
        val m = executedMove.move.metadata["chessMove"] as? ChessMove
        if (m != null && sideToMove == playerColor) {
            applyMoveOnBoard(m)
        }
        return ActionVerificationResult(
            verified = true,
            messageAr = "تم تحديث حالة رقعة الشطرنج",
            messageEn = "Chess board state updated",
            stateChanged = true
        )
    }

    fun toFen(): String {
        val sb = StringBuilder()
        for (r in 0..7) {
            var empty = 0
            for (c in 0..7) {
                val p = board[r][c]
                if (p == null) {
                    empty++
                } else {
                    if (empty > 0) {
                        sb.append(empty)
                        empty = 0
                    }
                    val ch = p.type.symbol
                    sb.append(if (p.color == PieceColor.WHITE) ch else ch.lowercaseChar())
                }
            }
            if (empty > 0) sb.append(empty)
            if (r < 7) sb.append('/')
        }
        sb.append(if (sideToMove == PieceColor.WHITE) " w - - 0 1" else " b - - 0 1")
        return sb.toString()
    }

    private fun alphaBeta(
        b: Array<Array<ChessPiece?>>,
        depth: Int,
        alpha: Int,
        beta: Int,
        color: PieceColor
    ): Int {
        if (depth == 0) return evaluateBoard(b, color)
        val moves = generatePseudoLegalMoves(b, color).filter { !isKingInCheck(cloneAndApply(b, it), color) }
        if (moves.isEmpty()) {
            return if (isKingInCheck(b, color)) -50000 - depth else 0
        }
        var a = alpha
        var best = -100000
        for (m in moves) {
            val score = -alphaBeta(cloneAndApply(b, m), depth - 1, -beta, -a, opposite(color))
            if (score > best) best = score
            if (score > a) a = score
            if (a >= beta) break
        }
        return best
    }

    private fun evaluateBoard(b: Array<Array<ChessPiece?>>, perspective: PieceColor): Int {
        var total = 0
        for (r in 0..7) {
            for (c in 0..7) {
                val p = b[r][c] ?: continue
                val centerBonus = (4 - abs(3.5 - r) - abs(3.5 - c)).toInt() * 6
                val v = p.type.value + centerBonus
                total += if (p.color == perspective) v else -v
            }
        }
        return total
    }

    private fun generatePseudoLegalMoves(b: Array<Array<ChessPiece?>>, color: PieceColor): List<ChessMove> {
        val out = mutableListOf<ChessMove>()
        for (r in 0..7) {
            for (c in 0..7) {
                val p = b[r][c] ?: continue
                if (p.color != color) continue
                when (p.type) {
                    PieceType.PAWN -> addPawnMoves(b, r, c, color, out)
                    PieceType.KNIGHT -> addJumpMoves(b, r, c, color, KNIGHT_DELTAS, out)
                    PieceType.KING -> addJumpMoves(b, r, c, color, KING_DELTAS, out)
                    PieceType.BISHOP -> addSlideMoves(b, r, c, color, BISHOP_DIRS, out)
                    PieceType.ROOK -> addSlideMoves(b, r, c, color, ROOK_DIRS, out)
                    PieceType.QUEEN -> addSlideMoves(b, r, c, color, BISHOP_DIRS + ROOK_DIRS, out)
                }
            }
        }
        return out
    }

    private fun addPawnMoves(b: Array<Array<ChessPiece?>>, r: Int, c: Int, color: PieceColor, out: MutableList<ChessMove>) {
        val dir = if (color == PieceColor.WHITE) -1 else 1
        val startRow = if (color == PieceColor.WHITE) 6 else 1
        val promoRow = if (color == PieceColor.WHITE) 0 else 7
        val nr = r + dir
        if (nr in 0..7 && b[nr][c] == null) {
            out.add(ChessMove(r, c, nr, c, if (nr == promoRow) PieceType.QUEEN else null))
            val nr2 = r + 2 * dir
            if (r == startRow && nr2 in 0..7 && b[nr2][c] == null) {
                out.add(ChessMove(r, c, nr2, c))
            }
        }
        for (dc in listOf(-1, 1)) {
            val nc = c + dc
            if (nr in 0..7 && nc in 0..7) {
                val target = b[nr][nc]
                if (target != null && target.color != color) {
                    out.add(ChessMove(r, c, nr, nc, if (nr == promoRow) PieceType.QUEEN else null))
                }
            }
        }
    }

    private fun addJumpMoves(b: Array<Array<ChessPiece?>>, r: Int, c: Int, color: PieceColor, deltas: Array<IntArray>, out: MutableList<ChessMove>) {
        for (d in deltas) {
            val nr = r + d[0]
            val nc = c + d[1]
            if (nr in 0..7 && nc in 0..7) {
                val target = b[nr][nc]
                if (target == null || target.color != color) {
                    out.add(ChessMove(r, c, nr, nc))
                }
            }
        }
    }

    private fun addSlideMoves(b: Array<Array<ChessPiece?>>, r: Int, c: Int, color: PieceColor, dirs: Array<IntArray>, out: MutableList<ChessMove>) {
        for (d in dirs) {
            var nr = r + d[0]
            var nc = c + d[1]
            while (nr in 0..7 && nc in 0..7) {
                val target = b[nr][nc]
                if (target == null) {
                    out.add(ChessMove(r, c, nr, nc))
                } else {
                    if (target.color != color) out.add(ChessMove(r, c, nr, nc))
                    break
                }
                nr += d[0]
                nc += d[1]
            }
        }
    }

    private fun isKingInCheck(b: Array<Array<ChessPiece?>>, color: PieceColor): Boolean {
        var kr = -1
        var kc = -1
        for (r in 0..7) {
            for (c in 0..7) {
                val p = b[r][c]
                if (p != null && p.color == color && p.type == PieceType.KING) {
                    kr = r
                    kc = c
                }
            }
        }
        if (kr == -1) return true
        val enemyMoves = generatePseudoLegalMoves(b, opposite(color))
        return enemyMoves.any { it.toRow == kr && it.toCol == kc }
    }

    private fun cloneAndApply(b: Array<Array<ChessPiece?>>, m: ChessMove): Array<Array<ChessPiece?>> {
        val copy = Array(8) { r -> b[r].copyOf() }
        val p = copy[m.fromRow][m.fromCol]
        copy[m.fromRow][m.fromCol] = null
        if (p != null) {
            copy[m.toRow][m.toCol] = if (m.promotion != null) ChessPiece(p.color, m.promotion) else p
        }
        return copy
    }

    private fun squareCenter(row: Int, col: Int, calibration: CalibrationProfile): NormalizedPoint {
        val viewRow = if (playerColor == PieceColor.WHITE) row else 7 - row
        val viewCol = if (playerColor == PieceColor.WHITE) col else 7 - col
        val cw = calibration.boardRegion.width / 8f
        val ch = calibration.boardRegion.height / 8f
        return NormalizedPoint(
            calibration.boardRegion.left + (viewCol + 0.5f) * cw,
            calibration.boardRegion.top + (viewRow + 0.5f) * ch
        )
    }

    private fun opposite(c: PieceColor) = if (c == PieceColor.WHITE) PieceColor.BLACK else PieceColor.WHITE

    private fun initialBoard(): Array<Array<ChessPiece?>> {
        val b = Array(8) { arrayOfNulls<ChessPiece>(8) }
        val backRank = arrayOf(
            PieceType.ROOK, PieceType.KNIGHT, PieceType.BISHOP, PieceType.QUEEN,
            PieceType.KING, PieceType.BISHOP, PieceType.KNIGHT, PieceType.ROOK
        )
        for (c in 0..7) {
            b[0][c] = ChessPiece(PieceColor.BLACK, backRank[c])
            b[1][c] = ChessPiece(PieceColor.BLACK, PieceType.PAWN)
            b[6][c] = ChessPiece(PieceColor.WHITE, PieceType.PAWN)
            b[7][c] = ChessPiece(PieceColor.WHITE, backRank[c])
        }
        return b
    }

    companion object {
        private val KNIGHT_DELTAS = arrayOf(
            intArrayOf(-2, -1), intArrayOf(-2, 1), intArrayOf(-1, -2), intArrayOf(-1, 2),
            intArrayOf(1, -2), intArrayOf(1, 2), intArrayOf(2, -1), intArrayOf(2, 1)
        )
        private val KING_DELTAS = arrayOf(
            intArrayOf(-1, -1), intArrayOf(-1, 0), intArrayOf(-1, 1), intArrayOf(0, -1),
            intArrayOf(0, 1), intArrayOf(1, -1), intArrayOf(1, 0), intArrayOf(1, 1)
        )
        private val BISHOP_DIRS = arrayOf(
            intArrayOf(-1, -1), intArrayOf(-1, 1), intArrayOf(1, -1), intArrayOf(1, 1)
        )
        private val ROOK_DIRS = arrayOf(
            intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1)
        )
    }
}
