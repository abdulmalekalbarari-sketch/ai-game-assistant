package com.aigameassistant.telegram.data.repository

import com.aigameassistant.telegram.data.local.CustomGameProfileEntity
import com.aigameassistant.telegram.data.local.MatchHistoryDao
import com.aigameassistant.telegram.data.local.MatchRecordEntity
import com.aigameassistant.telegram.domain.model.CustomGameProfile
import com.aigameassistant.telegram.domain.model.GameId
import com.aigameassistant.telegram.domain.model.MatchRecord
import com.aigameassistant.telegram.domain.model.NormalizedRect
import com.aigameassistant.telegram.domain.model.OperatingMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

class GameHistoryRepository(private val dao: MatchHistoryDao) {

    fun observeRecentMatches(): Flow<List<MatchRecord>> =
        dao.observeRecentMatches().map { list ->
            list.map { e ->
                MatchRecord(
                    id = e.id,
                    gameId = GameId.entries.firstOrNull { it.code == e.gameCode } ?: GameId.MEMORY,
                    gameNameAr = e.gameNameAr,
                    startedAtMs = e.startedAtMs,
                    durationSeconds = e.durationSeconds,
                    playerScore = e.playerScore,
                    opponentScore = e.opponentScore,
                    outcome = e.outcome,
                    modeUsed = runCatching { OperatingMode.valueOf(e.modeUsed) }.getOrDefault(OperatingMode.ASSISTED)
                )
            }
        }

    suspend fun saveMatch(record: MatchRecord) {
        dao.insertMatch(
            MatchRecordEntity(
                gameCode = record.gameId.code,
                gameNameAr = record.gameNameAr,
                startedAtMs = record.startedAtMs,
                durationSeconds = record.durationSeconds,
                playerScore = record.playerScore,
                opponentScore = record.opponentScore,
                outcome = record.outcome,
                modeUsed = record.modeUsed.name
            )
        )
    }

    suspend fun clearHistory() = dao.clearAllMatches()

    fun observeCustomProfiles(): Flow<List<CustomGameProfile>> =
        dao.observeCustomProfiles().map { list -> list.map { it.toDomain() } }

    suspend fun saveCustomProfile(profile: CustomGameProfile) {
        val zonesJson = JSONArray().apply {
            profile.interactiveZones.forEach { z ->
                put(
                    JSONObject()
                        .put("l", z.left.toDouble())
                        .put("t", z.top.toDouble())
                        .put("r", z.right.toDouble())
                        .put("b", z.bottom.toDouble())
                )
            }
        }.toString()

        dao.upsertCustomProfile(
            CustomGameProfileEntity(
                id = profile.id,
                name = profile.name,
                rulesDescription = profile.rulesDescription,
                boardLeft = profile.boardRegion.left,
                boardTop = profile.boardRegion.top,
                boardRight = profile.boardRegion.right,
                boardBottom = profile.boardRegion.bottom,
                interactiveZonesJson = zonesJson,
                validatedInAssistedMode = profile.validatedInAssistedMode,
                createdAtMs = profile.createdAtMs
            )
        )
    }

    suspend fun deleteCustomProfile(id: String) = dao.deleteCustomProfile(id)

    private fun CustomGameProfileEntity.toDomain(): CustomGameProfile {
        val zones = mutableListOf<NormalizedRect>()
        runCatching {
            val arr = JSONArray(interactiveZonesJson)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                zones.add(
                    NormalizedRect(
                        o.getDouble("l").toFloat(),
                        o.getDouble("t").toFloat(),
                        o.getDouble("r").toFloat(),
                        o.getDouble("b").toFloat()
                    )
                )
            }
        }
        return CustomGameProfile(
            id = id,
            name = name,
            rulesDescription = rulesDescription,
            boardRegion = NormalizedRect(boardLeft, boardTop, boardRight, boardBottom),
            interactiveZones = zones,
            validatedInAssistedMode = validatedInAssistedMode,
            createdAtMs = createdAtMs
        )
    }
}
