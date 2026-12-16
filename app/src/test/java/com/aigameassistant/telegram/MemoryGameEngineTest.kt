package com.aigameassistant.telegram

import com.aigameassistant.telegram.domain.model.GameId
import com.aigameassistant.telegram.domain.model.GameState
import com.aigameassistant.telegram.domain.model.TurnOwner
import com.aigameassistant.telegram.games.memory.CardSlotStatus
import com.aigameassistant.telegram.games.memory.MemoryGameEngine
import com.aigameassistant.telegram.vision.VisualSignature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MemoryGameEngineTest {

    private lateinit var engine: MemoryGameEngine

    @Before
    fun setUp() {
        engine = MemoryGameEngine()
        engine.resetState()
    }

    private fun makeSig(seed: Long, rBin: Int, gBin: Int, bBin: Int): VisualSignature {
        val hist = FloatArray(48)
        hist[rBin.coerceIn(0, 15)] = 0.7f
        hist[16 + gBin.coerceIn(0, 15)] = 0.7f
        hist[32 + bBin.coerceIn(0, 15)] = 0.7f
        return VisualSignature(
            dHash = seed,
            colorHistogram = hist,
            meanLuminance = 130f,
            luminanceStdDev = 45f
        )
    }

    @Test
    fun selectsKnownMatchingPairImmediatelyWhenAvailable() {
        val starSigA = makeSig(0x0F0F0F0F0F0F0F0FL, 14, 12, 2)
        // Slight 2-bit hash jitter to simulate WebView compression / animation
        val starSigB = makeSig(0x0F0F0F0F0F0F0F0CL, 14, 12, 2)

        engine.recordObservedCard(3, starSigA)
        engine.recordObservedCard(17, starSigB)
        engine.markCardsFaceDown(3, 17)

        val pairs = engine.findKnownMatchingPairs()
        assertEquals(1, pairs.size)
        assertEquals(3 to 17, pairs.first())

        val state = GameState(GameId.MEMORY, 1000L, TurnOwner.PLAYER, remainingTimeSeconds = 12f)
        val legal = engine.generateLegalMoves(state, engine.defaultCalibration)
        val scored = engine.evaluateMoves(state, legal)
        val best = engine.selectNextAction(state, scored)

        assertNotNull(best)
        assertEquals("pair_3_17", best!!.move.id)
    }

    @Test
    fun selectsKnownPartnerWhenOneCardIsRevealed() {
        val catSig = makeSig(0x123456789ABCDEF0L, 2, 10, 14)
        engine.recordObservedCard(5, catSig)
        engine.markCardsFaceDown(5)

        // Now slot 22 is revealed with matching symbol
        engine.recordObservedCard(22, catSig)

        val state = GameState(GameId.MEMORY, 2000L, TurnOwner.PLAYER, remainingTimeSeconds = 10f)
        val legal = engine.generateLegalMoves(state, engine.defaultCalibration)
        val best = engine.selectNextAction(state, engine.evaluateMoves(state, legal))

        assertNotNull(best)
        assertEquals("tap_5", best!!.move.id)
    }

    @Test
    fun neverSelectsAlreadyCollectedCards() {
        engine.markPairCollected(0, 1, byPlayer = true)
        engine.markPairCollected(2, 3, byPlayer = true)

        val state = GameState(GameId.MEMORY, 3000L, TurnOwner.PLAYER, playerScore = 2, remainingTimeSeconds = 14f)
        val legal = engine.generateLegalMoves(state, engine.defaultCalibration)
        val legalIds = legal.map { it.id }.toSet()

        assertFalse(legalIds.contains("tap_0"))
        assertFalse(legalIds.contains("tap_1"))
        assertFalse(legalIds.contains("tap_2"))
        assertFalse(legalIds.contains("tap_3"))
        assertEquals(26, legal.size)
    }

    @Test
    fun threeConsecutiveTimeoutsTriggerLossCondition() {
        assertFalse(engine.onTurnTimeout(1000L))
        assertFalse(engine.onTurnTimeout(2000L))
        assertTrue(engine.onTurnTimeout(3000L))
    }

    @Test
    fun collectingEightPairsWinsTheMatch() {
        for (i in 0 until 8) {
            engine.markPairCollected(i * 2, i * 2 + 1, byPlayer = true)
        }
        val collectedCount = engine.getSlotSnapshot().count { it.status == CardSlotStatus.COLLECTED }
        assertEquals(16, collectedCount)
    }
}
