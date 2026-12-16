package com.aigameassistant.telegram.games.ludo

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

data class LudoRuleset(
    val requireSixToExitBase: Boolean = true,
    val exactRollToEnterHome: Boolean = true,
    val captureGrantsExtraTurn: Boolean = true,
    val trackLength: Int = 52,
    val homeStretchLength: Int = 5,
    val safeSquares: Set<Int> = setOf(0, 8, 13, 21, 26, 34, 39, 47)
)

data class LudoToken(
    val id: Int,
    /** -1 = in base, 0..51 = main track, 52..56 = home stretch, 57 = finished */
    val progress: Int
)

class LudoGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine(),
    var ruleset: LudoRuleset = LudoRuleset()
) : GamePlugin {

    override val id: GameId = GameId.LUDO
    override val nameAr: String = "لودو"
    override val nameEn: String = "Ludo"
    override val shortDescriptionAr: String = "محرك لودو بقواعد قابلة للتخصيص وتقييم المربعات الآمنة والأسر"
    override val shortDescriptionEn: String = "Configurable Ludo ruleset with safe-square & capture tactics"
    override val status: EngineStatus = EngineStatus.EXPERIMENTAL

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.LUDO,
        boardRegion = NormalizedRect(0.03f, 0.20f, 0.97f, 0.72f),
        gridColumns = 15,
        gridRows = 15
    )

    private val playerTokens = MutableList(4) { LudoToken(it, -1) }
    private var opponentTokenSquares: Set<Int> = emptySet()
    private var lastDiceRoll: Int = 0

    override fun resetState() {
        for (i in 0 until 4) playerTokens[i] = LudoToken(i, -1)
        opponentTokenSquares = emptySet()
        lastDiceRoll = 0
    }

    fun updateGameStateForTest(tokens: List<LudoToken>, opponentSquares: Set<Int>, diceValue: Int) {
        tokens.forEachIndexed { i, t -> if (i < 4) playerTokens[i] = t }
        opponentTokenSquares = opponentSquares
        lastDiceRoll = diceValue
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        // Estimate dice activity from bottom dice zone luminance variance
        val diceZone = NormalizedRect(0.40f, 0.76f, 0.60f, 0.86f)
        val diceSig = vision.extractSignature(frame.cropNormalized(diceZone))
        val finishedCount = playerTokens.count { it.progress >= ruleset.trackLength + ruleset.homeStretchLength }

        return GameState(
            gameId = GameId.LUDO,
            timestampMs = frame.timestampMs,
            turnOwner = TurnOwner.PLAYER,
            playerScore = finishedCount,
            isGameOver = finishedCount == 4,
            summaryAr = "لودو — النرد: ${if (lastDiceRoll > 0) lastDiceRoll else "?"} | قطع واصلة: $finishedCount/4",
            summaryEn = "Ludo — Dice: ${if (lastDiceRoll > 0) lastDiceRoll else "?"} | Finished: $finishedCount/4",
            confidence = if (diceSig.luminanceStdDev > 15f) 0.78f else 0.55f,
            extras = mapOf("dice" to lastDiceRoll)
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        if (state.isGameOver || lastDiceRoll !in 1..6) return emptyList()
        val finishPos = ruleset.trackLength + ruleset.homeStretchLength
        val moves = mutableListOf<LegalMove>()

        for (token in playerTokens) {
            val targetProgress = when {
                token.progress == -1 -> {
                    if (!ruleset.requireSixToExitBase || lastDiceRoll == 6) 0 else null
                }
                token.progress >= finishPos -> null
                else -> {
                    val next = token.progress + lastDiceRoll
                    when {
                        next == finishPos -> finishPos
                        next < finishPos -> next
                        !ruleset.exactRollToEnterHome -> finishPos
                        else -> null
                    }
                }
            }

            if (targetProgress != null) {
                val pt = NormalizedPoint(
                    calibration.boardRegion.left + (0.20f + token.id * 0.18f) * calibration.boardRegion.width,
                    calibration.boardRegion.centerY
                )
                moves.add(
                    LegalMove(
                        id = "ludo_token_${token.id}_to_$targetProgress",
                        labelAr = "تحريك القطعة #${token.id + 1} إلى الخانة $targetProgress",
                        labelEn = "Move token #${token.id + 1} to step $targetProgress",
                        action = TouchAction.Tap(pt, descriptionAr = "نقر القطعة #${token.id + 1}", descriptionEn = "Tap token #${token.id + 1}"),
                        metadata = mapOf("tokenId" to token.id, "from" to token.progress, "to" to targetProgress)
                    )
                )
            }
        }
        return moves
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> {
        val finishPos = ruleset.trackLength + ruleset.homeStretchLength
        return legalMoves.map { move ->
            val from = move.metadata["from"] as Int
            val to = move.metadata["to"] as Int
            var score = to.toDouble()
            val reasons = mutableListOf<String>()

            if (to == finishPos) {
                score += 500.0
                reasons.add("إدخال القطعة للبيت")
            }
            if (to < ruleset.trackLength && opponentTokenSquares.contains(to) && !ruleset.safeSquares.contains(to)) {
                score += if (ruleset.captureGrantsExtraTurn) 420.0 else 320.0
                reasons.add("أسر قطعة خصم")
            }
            if (from == -1 && to == 0) {
                score += 260.0
                reasons.add("إخراج قطعة من القاعدة")
            }
            if (ruleset.safeSquares.contains(to)) {
                score += 180.0
                reasons.add("الوصول لمربع آمن")
            }
            if (to >= ruleset.trackLength) {
                score += 150.0
                reasons.add("دخول ممر الأمان")
            }

            ScoredMove(
                move = move,
                score = score,
                reasoningAr = if (reasons.isEmpty()) "تقدم تكتيكي" else reasons.joinToString(" + "),
                reasoningEn = "Tactical score: ${score.toInt()}"
            )
        }.sortedByDescending { it.score }
    }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        val tokenId = executedMove.move.metadata["tokenId"] as? Int
        val to = executedMove.move.metadata["to"] as? Int
        if (tokenId != null && to != null && tokenId in 0..3) {
            playerTokens[tokenId] = LudoToken(tokenId, to)
        }
        return ActionVerificationResult(true, "تم تحديث موقع قطعة اللودو", "Ludo token position updated", true)
    }
}
