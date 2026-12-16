package com.aigameassistant.telegram

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aigameassistant.telegram.data.local.AppDatabase
import com.aigameassistant.telegram.data.repository.GameHistoryRepository
import com.aigameassistant.telegram.domain.model.GameId
import com.aigameassistant.telegram.domain.model.MatchRecord
import com.aigameassistant.telegram.domain.model.OperatingMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlatformIntegrationTest {

    private lateinit var db: AppDatabase
    private lateinit var repo: GameHistoryRepository

    @Before
    fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build()
        repo = GameHistoryRepository(db.matchHistoryDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun localMatchHistoryPersistsAndReadsBack() = runBlocking {
        repo.saveMatch(
            MatchRecord(
                gameId = GameId.MEMORY,
                gameNameAr = "ذاكرة",
                startedAtMs = 1000L,
                durationSeconds = 92,
                playerScore = 8,
                opponentScore = 4,
                outcome = "Win",
                modeUsed = OperatingMode.ASSISTED
            )
        )
        val matches = repo.observeRecentMatches().first()
        assertEquals(1, matches.size)
        assertEquals(8, matches.first().playerScore)
        assertEquals("ذاكرة", matches.first().gameNameAr)
    }
}
