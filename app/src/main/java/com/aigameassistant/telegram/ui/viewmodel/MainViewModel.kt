package com.aigameassistant.telegram.ui.viewmodel

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aigameassistant.telegram.AIGameAssistantApp
import com.aigameassistant.telegram.domain.model.AppLanguage
import com.aigameassistant.telegram.domain.model.AppSettings
import com.aigameassistant.telegram.domain.model.AppThemeMode
import com.aigameassistant.telegram.domain.model.CalibrationProfile
import com.aigameassistant.telegram.domain.model.CaptureQuality
import com.aigameassistant.telegram.domain.model.CustomGameProfile
import com.aigameassistant.telegram.domain.model.GameId
import com.aigameassistant.telegram.domain.model.GameState
import com.aigameassistant.telegram.domain.model.MatchRecord
import com.aigameassistant.telegram.domain.model.MoveRecommendation
import com.aigameassistant.telegram.domain.model.NormalizedRect
import com.aigameassistant.telegram.domain.model.OperatingMode
import com.aigameassistant.telegram.domain.plugin.GamePlugin
import com.aigameassistant.telegram.games.memory.MemoryDebugBoardState
import com.aigameassistant.telegram.games.memory.MemoryGameEngine
import com.aigameassistant.telegram.platform.automation.TouchAutomationService
import com.aigameassistant.telegram.platform.capture.CaptureStatus
import com.aigameassistant.telegram.platform.capture.ScreenCaptureManager
import com.aigameassistant.telegram.vision.FrameData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class MainUiState(
    val settings: AppSettings = AppSettings(),
    val selectedGameId: GameId = GameId.MEMORY,
    val operatingMode: OperatingMode = OperatingMode.ASSISTED,
    val plugins: List<GamePlugin> = emptyList(),
    val calibrations: Map<GameId, CalibrationProfile> = emptyMap(),
    val captureStatus: CaptureStatus = CaptureStatus(),
    val accessibilityConnected: Boolean = false,
    val currentGameState: GameState? = null,
    val memoryDebugState: MemoryDebugBoardState? = null,
    val pendingRecommendation: MoveRecommendation? = null,
    val lastVerificationMessage: String? = null,
    val recentMatches: List<MatchRecord> = emptyList(),
    val customProfiles: List<CustomGameProfile> = emptyList(),
    val discoveredZones: List<NormalizedRect> = emptyList(),
    val cloudExplanation: String? = null,
    val cloudTestResult: String? = null,
    val cloudTestLoading: Boolean = false,
    val statusMessageAr: String = "جاهز للتشغيل",
    val statusMessageEn: String = "Ready"
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as AIGameAssistantApp).container
    private val _uiState = MutableStateFlow(
        MainUiState(
            plugins = container.pluginManager.getAllPlugins(),
            calibrations = container.pluginManager.getAllPlugins().associate { it.id to it.defaultCalibration }
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var lastFrame: FrameData? = null
    private var sessionStartTimeMs: Long = 0L

    init {
        observeStreams()
    }

    private fun observeStreams() {
        viewModelScope.launch {
            container.settingsRepository.settingsFlow.collect { settings ->
                container.memoryGameEngine.safetyMarginSeconds = settings.memorySafetyMarginSec
                _uiState.update { it.copy(settings = settings, operatingMode = settings.defaultMode) }
            }
        }
        viewModelScope.launch {
            ScreenCaptureManager.status.collect { cap ->
                _uiState.update { it.copy(captureStatus = cap) }
            }
        }
        viewModelScope.launch {
            TouchAutomationService.isConnected.collect { connected ->
                _uiState.update { it.copy(accessibilityConnected = connected) }
            }
        }
        viewModelScope.launch {
            container.historyRepository.observeRecentMatches().collect { matches ->
                _uiState.update { it.copy(recentMatches = matches) }
            }
        }
        viewModelScope.launch {
            container.historyRepository.observeCustomProfiles().collect { profiles ->
                profiles.forEach { runCatching { container.pluginManager.registerCustomProfile(it) } }
                _uiState.update { it.copy(customProfiles = profiles) }
            }
        }
        viewModelScope.launch {
            ScreenCaptureManager.frames.collect { frame ->
                onFrameReceived(frame)
            }
        }
        viewModelScope.launch {
            ScreenCaptureManager.cloudFrameRequests.collect { frame ->
                runCloudMoveForFrame(frame)
            }
        }
        viewModelScope.launch {
            ScreenCaptureManager.clearMemoryTrigger.collect {
                container.memoryGameEngine.resetState()
                container.localAIEngine.resetSession(_uiState.value.selectedGameId)
            }
        }
        viewModelScope.launch {
            ScreenCaptureManager.selectGameTrigger.collect { newGameId ->
                selectGame(newGameId)
            }
        }
    }

    private suspend fun onFrameReceived(frame: FrameData) {
        lastFrame = frame
        val state = _uiState.value
        if (state.settings.usesCloudFor(state.selectedGameId)) {
            ScreenCaptureManager.updateFloatingStatus("وضع Gemini السحابي — اضغط 🤖 وقت دورك")
            return
        }
        val calibration = state.calibrations[state.selectedGameId]
            ?: container.pluginManager.getPlugin(state.selectedGameId)?.defaultCalibration
            ?: return

        val output = withContext(Dispatchers.Default) {
            container.localAIEngine.analyzeAndDecide(
                gameId = state.selectedGameId,
                frame = frame,
                calibration = calibration,
                mode = state.operatingMode
            )
        }

        val memDebug = output.gameState.extras[MemoryGameEngine.EXTRA_DEBUG_STATE] as? MemoryDebugBoardState

        _uiState.update {
            it.copy(
                currentGameState = output.gameState,
                memoryDebugState = memDebug ?: it.memoryDebugState,
                pendingRecommendation = output.recommendation,
                lastVerificationMessage = output.verification?.let { v ->
                    if (it.settings.language == AppLanguage.ARABIC) v.messageAr else v.messageEn
                },
                statusMessageAr = output.errorMessage ?: output.gameState.summaryAr,
                statusMessageEn = output.errorMessage ?: output.gameState.summaryEn
            )
        }

        // Execute automatically ONLY when Automatic mode is active AND AccessibilityService is authorized
        val rec = output.recommendation
        if (rec != null && !rec.requiresUserConfirmation && state.operatingMode == OperatingMode.AUTOMATIC) {
            executeRecommendation(rec)
        }
    }

    fun selectGame(gameId: GameId) {
        val prevGameId = _uiState.value.selectedGameId
        container.pluginManager.getPlugin(prevGameId)?.resetState()
        container.localAIEngine.resetSession(gameId)
        val p = container.pluginManager.getPlugin(gameId)
        ScreenCaptureManager.setActiveGameInfo(p?.nameAr ?: gameId.name, p?.nameEn ?: gameId.name, gameId)
        ScreenCaptureManager.updateMemoryXRay(com.aigameassistant.telegram.platform.capture.MemoryXRayState(active = false))
        if (_uiState.value.captureStatus.isCapturing && !_uiState.value.captureStatus.isPaused) {
            TouchAutomationService.getInstance()?.clearEmergencyStop()
        }
        ScreenCaptureManager.updateFloatingStatus("تم اختيار: ${p?.nameAr ?: gameId.name} — جاهز")
        _uiState.update {
            it.copy(
                selectedGameId = gameId,
                currentGameState = null,
                pendingRecommendation = null,
                memoryDebugState = null
            )
        }
    }

    fun setOperatingMode(mode: OperatingMode) {
        _uiState.update { it.copy(operatingMode = mode) }
        viewModelScope.launch {
            container.settingsRepository.updateSettings { it.copy(defaultMode = mode) }
        }
    }

    fun startCaptureWithConsent(resultCode: Int, data: Intent) {
        sessionStartTimeMs = System.currentTimeMillis()
        TouchAutomationService.getInstance()?.clearEmergencyStop()
        val settings = _uiState.value.settings
        ScreenCaptureManager.startCapture(
            context = getApplication(),
            resultCode = resultCode,
            resultData = data,
            intervalMs = settings.processingIntervalMs,
            quality = settings.captureQuality
        )
    }

    fun pauseAssistant() {
        ScreenCaptureManager.pauseCapture(getApplication())
    }

    fun resumeAssistant() {
        TouchAutomationService.getInstance()?.clearEmergencyStop()
        ScreenCaptureManager.resumeCapture(getApplication())
    }

    fun stopAssistantImmediately() {
        TouchAutomationService.getInstance()?.requestEmergencyStop()
        ScreenCaptureManager.stopCapture(getApplication())
        recordMatchSummaryIfActive()
        container.localAIEngine.resetSession(_uiState.value.selectedGameId)
        _uiState.update {
            it.copy(
                pendingRecommendation = null,
                statusMessageAr = "تم الإيقاف الفوري بأمان",
                statusMessageEn = "Stopped immediately"
            )
        }
    }

    fun confirmAssistedMove() {
        val rec = _uiState.value.pendingRecommendation ?: return
        viewModelScope.launch { executeRecommendation(rec) }
    }

    private suspend fun executeRecommendation(rec: MoveRecommendation) {
        val service = TouchAutomationService.getInstance()
        if (service == null) {
            _uiState.update {
                it.copy(
                    statusMessageAr = "يرجى تفعيل خدمة إمكانية الوصول لتنفيذ اللمس",
                    statusMessageEn = "Enable Accessibility Service to execute touch actions"
                )
            }
            return
        }
        val result = service.executeAction(rec.selectedMove.move.action, _uiState.value.settings.touchDelayMs)
        if (result.completed) {
            container.localAIEngine.confirmMoveExecuted(rec.selectedMove)
            _uiState.update { it.copy(pendingRecommendation = null) }
        } else if (result.interrupted) {
            _uiState.update {
                it.copy(
                    statusMessageAr = "تمت مقاطعة الإيماءة — توقف مؤقت",
                    statusMessageEn = "Gesture interrupted"
                )
            }
        }
    }

    fun updateCalibration(gameId: GameId, profile: CalibrationProfile) {
        _uiState.update {
            it.copy(calibrations = it.calibrations + (gameId to profile))
        }
    }

    fun runGameDiscoveryScan() {
        val frame = lastFrame
        val zones = if (frame != null) {
            container.discoveryManager.analyzeUnknownGame(frame)
        } else {
            listOf(
                NormalizedRect(0.10f, 0.30f, 0.45f, 0.45f),
                NormalizedRect(0.55f, 0.30f, 0.90f, 0.45f),
                NormalizedRect(0.25f, 0.65f, 0.75f, 0.80f)
            )
        }
        _uiState.update { it.copy(discoveredZones = zones) }
    }

    fun saveDiscoveredProfile(name: String, rules: String) {
        if (name.isBlank()) return
        val profile = container.discoveryManager.buildProfile(
            name = name,
            rulesDescription = rules,
            boardRegion = NormalizedRect(0.05f, 0.18f, 0.95f, 0.85f),
            interactiveZones = _uiState.value.discoveredZones
        )
        viewModelScope.launch {
            container.historyRepository.saveCustomProfile(profile)
        }
    }

    fun markProfileValidatedInAssisted(profile: CustomGameProfile) {
        val updated = container.discoveryManager.markValidatedInAssistedMode(profile)
        viewModelScope.launch {
            container.historyRepository.saveCustomProfile(updated)
        }
    }

    fun updateLanguage(language: AppLanguage) {
        viewModelScope.launch { container.settingsRepository.updateSettings { it.copy(language = language) } }
    }

    fun updateTheme(themeMode: AppThemeMode) {
        viewModelScope.launch { container.settingsRepository.updateSettings { it.copy(themeMode = themeMode) } }
    }

    fun updateCaptureQuality(quality: CaptureQuality) {
        viewModelScope.launch { container.settingsRepository.updateSettings { it.copy(captureQuality = quality) } }
    }

    fun updateProcessingInterval(ms: Long) {
        viewModelScope.launch { container.settingsRepository.updateSettings { it.copy(processingIntervalMs = ms) } }
    }

    fun updateTouchDelay(ms: Long) {
        viewModelScope.launch { container.settingsRepository.updateSettings { it.copy(touchDelayMs = ms) } }
    }

    fun updateCloudAiToggle(enabled: Boolean, consentGranted: Boolean = _uiState.value.settings.cloudConsentGranted) {
        viewModelScope.launch {
            container.settingsRepository.updateSettings {
                it.copy(cloudAiEnabled = enabled, cloudConsentGranted = consentGranted)
            }
        }
    }

    fun updateCloudApiKey(apiKey: String) {
        viewModelScope.launch {
            container.settingsRepository.updateSettings {
                it.copy(cloudApiKey = apiKey.trim(), cloudAiEnabled = apiKey.isNotBlank(), cloudConsentGranted = true)
            }
            _uiState.update { it.copy(cloudTestResult = null) }
        }
    }

    fun testCloudConnection(apiKey: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(cloudTestLoading = true, cloudTestResult = "جاري اختبار الاتصال بـ Gemini...") }
            val trimmed = apiKey.trim()
            if (trimmed.isNotBlank()) {
                container.settingsRepository.updateSettings {
                    it.copy(cloudApiKey = trimmed, cloudAiEnabled = true, cloudConsentGranted = true)
                }
            }
            val res = container.cloudAIRepository.testConnection(trimmed)
            _uiState.update {
                it.copy(
                    cloudTestLoading = false,
                    cloudTestResult = if (res.success) res.text else "⚠️ ${res.error}"
                )
            }
        }
    }

    fun toggleGameCloudMode(gameId: GameId) {
        viewModelScope.launch {
            container.settingsRepository.updateSettings { current ->
                val next = current.cloudGameIds.toMutableSet()
                if (next.contains(gameId.name)) next.remove(gameId.name) else next.add(gameId.name)
                current.copy(cloudGameIds = next)
            }
        }
    }

    private suspend fun runCloudMoveForFrame(frame: FrameData) {
        val state = _uiState.value
        val plugin = container.pluginManager.getPlugin(state.selectedGameId)
        val nameAr = plugin?.nameAr ?: state.selectedGameId.name
        val nameEn = plugin?.nameEn ?: state.selectedGameId.name

        ScreenCaptureManager.updateFloatingStatus("🤖 جاري تحليل $nameAr عبر Gemini...")
        val decision = container.cloudAIRepository.analyzeGameScreenshot(
            apiKey = state.settings.cloudApiKey,
            gameNameAr = nameAr,
            gameNameEn = nameEn,
            frame = frame
        )
        if (!decision.success) {
            ScreenCaptureManager.updateFloatingStatus("⚠️ ${decision.labelAr}")
            _uiState.update { it.copy(statusMessageAr = "${decision.labelAr}: ${decision.reasonAr}") }
            return
        }

        ScreenCaptureManager.updateFloatingStatus("🤖 ${decision.labelAr}")
        _uiState.update { it.copy(statusMessageAr = "Gemini: ${decision.labelAr} (${decision.reasonAr})") }

        val action = decision.action
        if (action != null && state.operatingMode == OperatingMode.AUTOMATIC) {
            val service = TouchAutomationService.getInstance()
            if (service != null) {
                service.clearEmergencyStop()
                service.executeAction(action, state.settings.touchDelayMs)
            }
        }
    }

    private fun recordMatchSummaryIfActive() {
        val gs = _uiState.value.currentGameState ?: return
        val plugin = container.pluginManager.getPlugin(gs.gameId) ?: return
        val durationSec = ((System.currentTimeMillis() - sessionStartTimeMs).coerceAtLeast(0L) / 1000L).toInt()
        viewModelScope.launch {
            container.historyRepository.saveMatch(
                MatchRecord(
                    gameId = gs.gameId,
                    gameNameAr = plugin.nameAr,
                    startedAtMs = sessionStartTimeMs.takeIf { it > 0 } ?: System.currentTimeMillis(),
                    durationSeconds = durationSec,
                    playerScore = gs.playerScore ?: 0,
                    opponentScore = gs.opponentScore ?: 0,
                    outcome = if (gs.isGameOver) "Completed" else "Stopped",
                    modeUsed = _uiState.value.operatingMode
                )
            )
        }
    }
}
