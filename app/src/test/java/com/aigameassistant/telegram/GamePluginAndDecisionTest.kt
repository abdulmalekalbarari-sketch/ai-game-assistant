package com.aigameassistant.telegram

import com.aigameassistant.telegram.domain.engine.DecisionEngine
import com.aigameassistant.telegram.domain.model.CustomGameProfile
import com.aigameassistant.telegram.domain.model.GameId
import com.aigameassistant.telegram.domain.model.NormalizedRect
import com.aigameassistant.telegram.domain.model.OperatingMode
import com.aigameassistant.telegram.domain.plugin.GamePluginManager
import com.aigameassistant.telegram.games.memory.MemoryGameEngine
import com.aigameassistant.telegram.vision.FrameData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GamePluginAndDecisionTest {

    @Test
    fun pluginManagerRegistersAndRetrievesPluginsSafely() {
        val manager = GamePluginManager(listOf(MemoryGameEngine()))
        assertEquals(1, manager.getAllPlugins().size)
        assertNotNull(manager.getPlugin(GameId.MEMORY))
    }

    @Test
    fun unknownGameProfileCannotRunAutomaticallyBeforeAssistedValidation() {
        val manager = GamePluginManager()
        val unvalidated = CustomGameProfile(
            id = "custom_1",
            name = "New Mini Game",
            rulesDescription = "Tap glowing circles",
            boardRegion = NormalizedRect(0.1f, 0.2f, 0.9f, 0.8f),
            interactiveZones = listOf(NormalizedRect(0.2f, 0.3f, 0.4f, 0.5f)),
            validatedInAssistedMode = false
        )
        manager.registerCustomProfile(unvalidated)
        assertFalse(manager.canRunAutomatically("custom_1"))

        manager.registerCustomProfile(unvalidated.copy(validatedInAssistedMode = true))
        assertTrue(manager.canRunAutomatically("custom_1"))
    }

    @Test
    fun decisionEngineRequiresConfirmationInAssistedMode() {
        val memory = MemoryGameEngine()
        val manager = GamePluginManager(listOf(memory))
        val decision = DecisionEngine(manager)

        val pixels = IntArray(200 * 300) { 0xFF1E3A5F.toInt() }
        val frame = FrameData(200, 300, pixels, timestampMs = 5000L)

        val assistedOut = decision.processFrame(GameId.MEMORY, frame, memory.defaultCalibration, OperatingMode.ASSISTED)
        assertNotNull(assistedOut.recommendation)
        assertTrue(assistedOut.recommendation!!.requiresUserConfirmation)

        val autoOut = decision.processFrame(GameId.MEMORY, frame, memory.defaultCalibration, OperatingMode.AUTOMATIC)
        assertNotNull(autoOut.recommendation)
        assertFalse(autoOut.recommendation!!.requiresUserConfirmation)
    }
}
