package com.aigameassistant.telegram.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "match_history")
data class MatchRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val gameCode: String,
    val gameNameAr: String,
    val startedAtMs: Long,
    val durationSeconds: Int,
    val playerScore: Int,
    val opponentScore: Int,
    val outcome: String,
    val modeUsed: String
)

@Entity(tableName = "custom_game_profiles")
data class CustomGameProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val rulesDescription: String,
    val boardLeft: Float,
    val boardTop: Float,
    val boardRight: Float,
    val boardBottom: Float,
    val interactiveZonesJson: String,
    val validatedInAssistedMode: Boolean,
    val createdAtMs: Long
)
