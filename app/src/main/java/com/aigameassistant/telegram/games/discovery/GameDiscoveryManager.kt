package com.aigameassistant.telegram.games.discovery

import com.aigameassistant.telegram.domain.model.CustomGameProfile
import com.aigameassistant.telegram.domain.model.NormalizedRect
import com.aigameassistant.telegram.vision.ComputerVisionEngine
import com.aigameassistant.telegram.vision.FrameData

/**
 * Supports unknown Telegram Mini App games via a safe, consent-driven Discovery workflow:
 * 1. Captures cropped interface.
 * 2. Detects likely interactive regions via local contrast clustering.
 * 3. Stores user-described rules into a CustomGameProfile.
 * 4. Enforces Assisted Mode testing before allowing Automatic Mode.
 */
class GameDiscoveryManager(
    private val vision: ComputerVisionEngine = ComputerVisionEngine()
) {
    fun analyzeUnknownGame(
        frame: FrameData,
        boardRegion: NormalizedRect = NormalizedRect(0.05f, 0.18f, 0.95f, 0.85f)
    ): List<NormalizedRect> {
        return vision.detectCandidateInteractiveZones(frame, boardRegion, cols = 4, rows = 5)
    }

    fun buildProfile(
        name: String,
        rulesDescription: String,
        boardRegion: NormalizedRect,
        interactiveZones: List<NormalizedRect>
    ): CustomGameProfile {
        require(name.isNotBlank()) { "Game name is required" }
        val safeZones = interactiveZones.ifEmpty { listOf(boardRegion) }
        return CustomGameProfile(
            name = name.trim(),
            rulesDescription = rulesDescription.trim(),
            boardRegion = boardRegion,
            interactiveZones = safeZones,
            validatedInAssistedMode = false
        )
    }

    fun markValidatedInAssistedMode(profile: CustomGameProfile): CustomGameProfile =
        profile.copy(validatedInAssistedMode = true)
}
