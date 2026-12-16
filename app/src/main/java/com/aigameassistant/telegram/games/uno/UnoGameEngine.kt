package com.aigameassistant.telegram.games.uno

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

enum class UnoColor { RED, YELLOW, GREEN, BLUE, WILD }

enum class UnoValue(val priority: Int) {
    ZERO(10), ONE(11), TWO(12), THREE(13), FOUR(14), FIVE(15),
    SIX(16), SEVEN(17), EIGHT(18), NINE(19),
    SKIP(35), REVERSE(35), DRAW_TWO(45), WILD(25), WILD_DRAW_FOUR(55)
}

data class UnoCard(val color: UnoColor, val value: UnoValue, val handIndex: Int = 0)

data class UnoRuleset(
    val allowDrawTwoStacking: Boolean = true,
    val allowWildDrawFourStacking: Boolean = false,
    val drawUntilPlayable: Boolean = false
)

class UnoGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine(),
    var ruleset: UnoRuleset = UnoRuleset()
) : GamePlugin {

    override val id: GameId = GameId.UNO
    override val nameAr: String = "أونو"
    override val nameEn: String = "UNO"
    override val shortDescriptionAr: String = "تمييز الألوان، تتبع اللون النشط، وقواعد أونو قابلة للتخصيص"
    override val shortDescriptionEn: String = "Card color detection, active color tracking & configurable UNO rules"
    override val status: EngineStatus = EngineStatus.EXPERIMENTAL

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.UNO,
        boardRegion = NormalizedRect(0.05f, 0.25f, 0.95f, 0.88f),
        gridColumns = 7,
        gridRows = 1
    )

    private var activeColor: UnoColor = UnoColor.RED
    private var topDiscard: UnoCard = UnoCard(UnoColor.RED, UnoValue.FIVE)
    private var pendingDrawPenalty: Int = 0
    private var hand: List<UnoCard> = emptyList()

    override fun resetState() {
        activeColor = UnoColor.RED
        topDiscard = UnoCard(UnoColor.RED, UnoValue.FIVE)
        pendingDrawPenalty = 0
        hand = emptyList()
    }

    fun setStateForTest(active: UnoColor, discard: UnoCard, playerHand: List<UnoCard>, penalty: Int = 0) {
        activeColor = active
        topDiscard = discard
        hand = playerHand
        pendingDrawPenalty = penalty
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        // Detect active color from center discard pile
        val discardRegion = NormalizedRect(0.42f, 0.40f, 0.58f, 0.56f)
        val dom = vision.detectDominantColor(frame.cropNormalized(discardRegion))
        mapDominantToUnoColor(dom)?.let { activeColor = it }

        return GameState(
            gameId = GameId.UNO,
            timestampMs = frame.timestampMs,
            turnOwner = TurnOwner.PLAYER,
            playerScore = hand.size,
            isGameOver = false,
            summaryAr = "أونو — اللون النشط: $activeColor | بطاقات اليد: ${hand.size}",
            summaryEn = "UNO — Active color: $activeColor | Hand size: ${hand.size}",
            confidence = 0.78f,
            extras = mapOf("activeColor" to activeColor)
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        val playable = hand.filter { isLegalPlay(it) }
        val moves = playable.map { card ->
            val x = (0.12f + (card.handIndex.toFloat() / maxOf(1, hand.size)) * 0.76f).coerceIn(0.1f, 0.9f)
            LegalMove(
                id = "uno_play_${card.handIndex}_${card.color}_${card.value}",
                labelAr = "لعب ${card.color} ${card.value}",
                labelEn = "Play ${card.color} ${card.value}",
                action = TouchAction.Tap(
                    NormalizedPoint(x, 0.84f),
                    descriptionAr = "لعب بطاقة أونو",
                    descriptionEn = "Play UNO card"
                ),
                metadata = mapOf("card" to card)
            )
        }.toMutableList()

        if (moves.isEmpty()) {
            moves.add(
                LegalMove(
                    id = "uno_draw",
                    labelAr = "سحب بطاقة من المجموعة",
                    labelEn = "Draw card from deck",
                    action = TouchAction.Tap(
                        NormalizedPoint(0.32f, 0.48f),
                        descriptionAr = "سحب بطاقة",
                        descriptionEn = "Draw card"
                    ),
                    metadata = mapOf("draw" to true)
                )
            )
        }
        return moves
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> {
        val dominantHandColor = hand.filter { it.color != UnoColor.WILD }
            .groupingBy { it.color }
            .eachCount()
            .maxByOrNull { it.value }?.key

        return legalMoves.map { move ->
            val card = move.metadata["card"] as? UnoCard
            if (card == null) {
                ScoredMove(move, 10.0, "لا توجد بطاقة قانونية — سحب بطاقة", "No playable card — draw")
            } else {
                var score = card.value.priority.toDouble()
                // Save Wild cards until needed
                if (card.color == UnoColor.WILD) score -= 20.0
                if (card.color == dominantHandColor) score += 15.0
                ScoredMove(
                    move = move,
                    score = score,
                    reasoningAr = "بطاقة قانونية مناسبة للون النشط ($activeColor)",
                    reasoningEn = "Legal play matching active color ($activeColor)"
                )
            }
        }.sortedByDescending { it.score }
    }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult =
        ActionVerificationResult(true, "تم تنفيذ حركة أونو", "UNO action executed", true)

    private fun isLegalPlay(card: UnoCard): Boolean {
        if (pendingDrawPenalty > 0) {
            if (topDiscard.value == UnoValue.DRAW_TWO && ruleset.allowDrawTwoStacking) {
                return card.value == UnoValue.DRAW_TWO
            }
            if (topDiscard.value == UnoValue.WILD_DRAW_FOUR && ruleset.allowWildDrawFourStacking) {
                return card.value == UnoValue.WILD_DRAW_FOUR
            }
            return false
        }
        return card.color == UnoColor.WILD ||
            card.color == activeColor ||
            card.value == topDiscard.value
    }

    private fun mapDominantToUnoColor(dom: DominantColor): UnoColor? = when (dom) {
        DominantColor.RED -> UnoColor.RED
        DominantColor.YELLOW -> UnoColor.YELLOW
        DominantColor.GREEN -> UnoColor.GREEN
        DominantColor.BLUE -> UnoColor.BLUE
        else -> null
    }
}
