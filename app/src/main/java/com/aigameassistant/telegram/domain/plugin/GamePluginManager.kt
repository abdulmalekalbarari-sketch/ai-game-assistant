package com.aigameassistant.telegram.domain.plugin

import com.aigameassistant.telegram.domain.model.CustomGameProfile
import com.aigameassistant.telegram.domain.model.GameId
import java.util.concurrent.ConcurrentHashMap

/**
 * Controlled plugin registry.
 * Only compiled, verified Kotlin GamePlugin modules and validated declarative CustomGameProfiles
 * are permitted. Never loads or executes arbitrary downloaded code.
 */
class GamePluginManager(initialPlugins: List<GamePlugin> = emptyList()) {

    private val plugins = ConcurrentHashMap<GameId, GamePlugin>()
    private val customProfiles = ConcurrentHashMap<String, CustomGameProfile>()

    init {
        initialPlugins.forEach { registerPlugin(it) }
    }

    fun registerPlugin(plugin: GamePlugin) {
        plugins[plugin.id] = plugin
    }

    fun getPlugin(gameId: GameId): GamePlugin? = plugins[gameId]

    fun getAllPlugins(): List<GamePlugin> = plugins.values.sortedBy { it.id.ordinal }

    fun registerCustomProfile(profile: CustomGameProfile) {
        require(profile.name.isNotBlank()) { "Profile name cannot be blank" }
        require(profile.interactiveZones.isNotEmpty()) { "At least one interactive zone is required" }
        customProfiles[profile.id] = profile
    }

    fun getCustomProfiles(): List<CustomGameProfile> = customProfiles.values.toList()

    fun getCustomProfile(id: String): CustomGameProfile? = customProfiles[id]

    fun canRunAutomatically(customProfileId: String): Boolean {
        val profile = customProfiles[customProfileId] ?: return false
        return profile.validatedInAssistedMode
    }

    fun resetAll() {
        plugins.values.forEach { it.resetState() }
    }
}
