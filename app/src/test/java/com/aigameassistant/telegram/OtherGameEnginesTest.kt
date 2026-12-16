package com.aigameassistant.telegram

import com.aigameassistant.telegram.domain.model.GameId
import com.aigameassistant.telegram.domain.model.GameState
import com.aigameassistant.telegram.domain.model.TurnOwner
import com.aigameassistant.telegram.games.billiards.BilliardsGameEngine
import com.aigameassistant.telegram.games.billiards.PoolBall
import com.aigameassistant.telegram.games.chess.ChessGameEngine
import com.aigameassistant.telegram.games.connectfour.ConnectFourGameEngine
import com.aigameassistant.telegram.games.ludo.LudoGameEngine
import com.aigameassistant.telegram.games.ludo.LudoToken
import com.aigameassistant.telegram.games.thorns.ThornsGameEngine
import com.aigameassistant.telegram.games.tower.TowerGameEngine
import com.aigameassistant.telegram.games.uno.UnoCard
import com.aigameassistant.telegram.games.uno.UnoColor
import com.aigameassistant.telegram.games.uno.UnoGameEngine
import com.aigameassistant.telegram.games.uno.UnoValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OtherGameEnginesTest {

    @Test
    fun chessInitialPositionHasExactlyTwentyLegalMoves() {
        val chess = ChessGameEngine()
        assertEquals(20, chess.generateAllLegalMoves().size)
        assertTrue(chess.toFen().startsWith("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w"))
    }

    @Test
    fun ludoRequiresSixToExitBaseByDefaultAndPrioritizesCapture() {
        val ludo = LudoGameEngine()
        ludo.updateGameStateForTest(
            tokens = listOf(LudoToken(0, 10), LudoToken(1, -1), LudoToken(2, -1), LudoToken(3, -1)),
            opponentSquares = setOf(14),
            diceValue = 4
        )
        val state = GameState(GameId.LUDO, 1000L, TurnOwner.PLAYER)
        val legal = ludo.generateLegalMoves(state, ludo.defaultCalibration)
        assertEquals(1, legal.size)
        val best = ludo.selectNextAction(state, ludo.evaluateMoves(state, legal))
        assertEquals("ludo_token_0_to_14", best!!.move.id)
    }

    @Test
    fun unoPlaysMatchingColorOrDrawsWhenNoLegalCardExists() {
        val uno = UnoGameEngine()
        uno.setStateForTest(
            active = UnoColor.BLUE,
            discard = UnoCard(UnoColor.BLUE, UnoValue.THREE),
            playerHand = listOf(
                UnoCard(UnoColor.RED, UnoValue.NINE, 0),
                UnoCard(UnoColor.BLUE, UnoValue.SKIP, 1)
            )
        )
        val state = GameState(GameId.UNO, 1000L, TurnOwner.PLAYER)
        val best = uno.selectNextAction(state, uno.evaluateMoves(state, uno.generateLegalMoves(state, uno.defaultCalibration)))
        assertEquals("uno_play_1_BLUE_SKIP", best!!.move.id)
    }

    @Test
    fun towerPredictsCenterAlignmentWithLatencyCompensation() {
        val tower = TowerGameEngine(targetCenterX = 0.50f, alignmentTolerance = 0.04f, touchLatencyMs = 100L)
        val predicted = tower.predictPositionAfterLatency(currentX = 0.40f, velocityPerMs = 0.001f)
        assertTrue(tower.isAlignedForDrop(predicted))
    }

    @Test
    fun thornsDoesNotInventAutomaticMovesBeforeCalibration() {
        val thorns = ThornsGameEngine()
        val state = GameState(GameId.THORNS, 1000L, TurnOwner.UNKNOWN)
        assertTrue(thorns.generateLegalMoves(state, thorns.defaultCalibration).isEmpty())
    }

    @Test
    fun connectFourDetectsImmediateWinningColumn() {
        val c4 = ConnectFourGameEngine()
        c4.dropDisc(0, 1)
        c4.dropDisc(1, 1)
        c4.dropDisc(2, 1)
        val state = GameState(GameId.CONNECT_FOUR, 1000L, TurnOwner.PLAYER)
        val best = c4.selectNextAction(state, c4.evaluateMoves(state, c4.generateLegalMoves(state, c4.defaultCalibration)))
        assertEquals("c4_col_3", best!!.move.id)
    }

    @Test
    fun billiardsFindsAlignedPocketShot() {
        val pool = BilliardsGameEngine()
        pool.setBallsForTest(
            cue = PoolBall(0.20f, 0.20f, true),
            targets = listOf(PoolBall(0.70f, 0.70f, false))
        )
        val state = GameState(GameId.BILLIARDS, 1000L, TurnOwner.PLAYER)
        val legal = pool.generateLegalMoves(state, pool.defaultCalibration)
        assertTrue(legal.isNotEmpty())
    }
}
