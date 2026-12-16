package com.aigameassistant.telegram

import android.app.Application
import com.aigameassistant.telegram.ai.CloudAIRepository
import com.aigameassistant.telegram.ai.LocalAIEngine
import com.aigameassistant.telegram.data.local.AppDatabase
import com.aigameassistant.telegram.data.repository.GameHistoryRepository
import com.aigameassistant.telegram.data.repository.SettingsRepository
import com.aigameassistant.telegram.domain.engine.DecisionEngine
import com.aigameassistant.telegram.domain.plugin.GamePluginManager
import com.aigameassistant.telegram.games.billiards.BilliardsGameEngine
import com.aigameassistant.telegram.games.catalog.ArcheryGameEngine
import com.aigameassistant.telegram.games.catalog.BalootGameEngine
import com.aigameassistant.telegram.games.catalog.ChipsGameEngine
import com.aigameassistant.telegram.games.catalog.ClimbGameEngine
import com.aigameassistant.telegram.games.catalog.JackarooGameEngine
import com.aigameassistant.telegram.games.catalog.NumbersGameEngine
import com.aigameassistant.telegram.games.catalog.ShootingAssistModule
import com.aigameassistant.telegram.games.catalog.SnowballGameEngine
import com.aigameassistant.telegram.games.catalog.SoccerGameEngine
import com.aigameassistant.telegram.games.chess.ChessGameEngine
import com.aigameassistant.telegram.games.chopper.KungFuGameEngine
import com.aigameassistant.telegram.games.chopper.LumberjackGameEngine
import com.aigameassistant.telegram.games.connectfour.ConnectFourGameEngine
import com.aigameassistant.telegram.games.discovery.GameDiscoveryManager
import com.aigameassistant.telegram.games.ludo.LudoGameEngine
import com.aigameassistant.telegram.games.memory.MemoryGameEngine
import com.aigameassistant.telegram.games.ninja.NinjaGameEngine
import com.aigameassistant.telegram.games.ropepull.RopePullGameEngine
import com.aigameassistant.telegram.games.similarity.SimilarityGameEngine
import com.aigameassistant.telegram.games.square.SquareGameEngine
import com.aigameassistant.telegram.games.thorns.ThornsGameEngine
import com.aigameassistant.telegram.games.tower.TowerGameEngine
import com.aigameassistant.telegram.games.uno.UnoGameEngine
import com.aigameassistant.telegram.vision.ComputerVisionEngine

class AIGameAssistantApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

class AppContainer(app: Application) {
    val visionEngine = ComputerVisionEngine()
    val memoryGameEngine = MemoryGameEngine(visionEngine)

    val pluginManager = GamePluginManager(
        listOf(
            memoryGameEngine,
            SimilarityGameEngine(visionEngine),
            ConnectFourGameEngine(visionEngine),
            SquareGameEngine(),
            TowerGameEngine(visionEngine),
            LumberjackGameEngine(visionEngine),
            KungFuGameEngine(visionEngine),
            ClimbGameEngine(visionEngine),
            NinjaGameEngine(visionEngine),
            ThornsGameEngine(visionEngine),
            RopePullGameEngine(visionEngine),
            ChessGameEngine(visionEngine),
            LudoGameEngine(visionEngine),
            UnoGameEngine(visionEngine),
            BilliardsGameEngine(visionEngine),
            SoccerGameEngine(),
            SnowballGameEngine(),
            ArcheryGameEngine(),
            ChipsGameEngine(),
            NumbersGameEngine(visionEngine),
            BalootGameEngine(),
            JackarooGameEngine(),
            ShootingAssistModule()
        )
    )

    val decisionEngine = DecisionEngine(pluginManager)
    val localAIEngine = LocalAIEngine(pluginManager, decisionEngine)
    val cloudAIRepository = CloudAIRepository()
    val discoveryManager = GameDiscoveryManager(visionEngine)

    private val database = AppDatabase.getInstance(app)
    val historyRepository = GameHistoryRepository(database.matchHistoryDao())
    val settingsRepository = SettingsRepository(app)
}
