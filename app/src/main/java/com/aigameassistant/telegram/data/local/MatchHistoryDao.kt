package com.aigameassistant.telegram.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MatchHistoryDao {
    @Query("SELECT * FROM match_history ORDER BY startedAtMs DESC LIMIT 50")
    fun observeRecentMatches(): Flow<List<MatchRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMatch(entity: MatchRecordEntity): Long

    @Query("DELETE FROM match_history")
    suspend fun clearAllMatches()

    @Query("SELECT * FROM custom_game_profiles ORDER BY createdAtMs DESC")
    fun observeCustomProfiles(): Flow<List<CustomGameProfileEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCustomProfile(profile: CustomGameProfileEntity)

    @Query("DELETE FROM custom_game_profiles WHERE id = :id")
    suspend fun deleteCustomProfile(id: String)
}
