package com.aigameassistant.telegram.domain.model

import java.util.UUID

/**
 * Canonical identifiers for supported Telegram Mini App games and custom discovered profiles.
 */
enum class GameId(val code: String) {
    MEMORY("memory"),
    SIMILARITY("similarity"),
    CONNECT_FOUR("connect_four"),
    SQUARE("square"),
    TOWER("tower"),
    LUMBERJACK("lumberjack"),
    KUNG_FU("kung_fu"),
    CLIMB("climb"),
    NINJA("ninja"),
    THORNS("thorns"),
    ROPE_PULL("rope_pull"),
    CHESS("chess"),
    LUDO("ludo"),
    UNO("uno"),
    BILLIARDS("billiards"),
    SOCCER("soccer"),
    SNOWBALL("snowball"),
    ARCHERY("archery"),
    CHIPS("chips"),
    NUMBERS("numbers"),
    BALOOT("baloot"),
    JACKAROO("jackaroo"),
    SHOOTING("shooting"),
    CUSTOM("custom")
}

/**
 * Honest implementation & validation status displayed clearly in the Game Library UI.
 */
enum class EngineStatus(val labelAr: String, val labelEn: String) {
    IMPLEMENTED("مكتمل (منطقياً)", "Implemented"),
    TESTED_ON_DEVICE("مختبر على الجهاز", "Device Verified"),
    EXPERIMENTAL("تجريبي", "Experimental"),
    CALIBRATION_REQUIRED("يحتاج معايرة", "Needs Calibration"),
    PLANNED("مخطط له", "Planned")
}

enum class OperatingMode(val labelAr: String, val labelEn: String) {
    ASSISTED("الوضع المساعد", "Assisted Mode"),
    AUTOMATIC("الوضع التلقائي", "Automatic Mode")
}

enum class AppLanguage(val code: String, val isRtl: Boolean) {
    ARABIC("ar", true),
    ENGLISH("en", false)
}

enum class AppThemeMode {
    DARK_GLASS,
    LIGHT_GLASS
}

enum class CaptureQuality(val scaleFactor: Float, val labelAr: String, val labelEn: String) {
    LOW(0.35f, "منخفضة (أسرع لـ Note 9)", "Low (Fastest for Note 9)"),
    BALANCED(0.50f, "متوازنة", "Balanced"),
    HIGH(0.75f, "عالية", "High")
}

/**
 * Device-independent normalized rectangle [0.0..1.0] so game layouts work across
 * Samsung Galaxy Note 9 resolutions (1080x2220 / 1440x2960) and orientations.
 */
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    init {
        require(left in 0f..1f && top in 0f..1f && right in 0f..1f && bottom in 0f..1f) {
            "NormalizedRect coordinates must be within 0..1"
        }
        require(right > left && bottom > top) {
            "NormalizedRect must have positive width and height"
        }
    }

    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun toPixelRect(screenWidth: Int, screenHeight: Int): PixelRect = PixelRect(
        left = (left * screenWidth).toInt().coerceIn(0, screenWidth - 1),
        top = (top * screenHeight).toInt().coerceIn(0, screenHeight - 1),
        right = (right * screenWidth).toInt().coerceIn(1, screenWidth),
        bottom = (bottom * screenHeight).toInt().coerceIn(1, screenHeight)
    )
}

data class PixelRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(1)
    val height: Int get() = (bottom - top).coerceAtLeast(1)
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

data class NormalizedPoint(
    val x: Float,
    val y: Float
) {
    fun toPixel(screenWidth: Int, screenHeight: Int): Pair<Float, Float> =
        (x.coerceIn(0f, 1f) * screenWidth) to (y.coerceIn(0f, 1f) * screenHeight)
}

/**
 * Per-game screen calibration so coordinates are never hardcoded to one device.
 */
data class CalibrationProfile(
    val gameId: GameId,
    val boardRegion: NormalizedRect = NormalizedRect(0.04f, 0.22f, 0.96f, 0.78f),
    val timerRegion: NormalizedRect? = NormalizedRect(0.35f, 0.14f, 0.65f, 0.20f),
    val scoreRegion: NormalizedRect? = NormalizedRect(0.05f, 0.08f, 0.95f, 0.14f),
    val gridColumns: Int = 5,
    val gridRows: Int = 6,
    val cellPaddingRatio: Float = 0.12f
) {
    constructor(gameId: GameId, boardRegion: NormalizedRect, gridColumns: Int, gridRows: Int) : this(
        gameId = gameId,
        boardRegion = boardRegion,
        timerRegion = NormalizedRect(0.35f, 0.14f, 0.65f, 0.20f),
        scoreRegion = NormalizedRect(0.05f, 0.08f, 0.95f, 0.14f),
        gridColumns = gridColumns,
        gridRows = gridRows,
        cellPaddingRatio = 0.12f
    )
}

/**
 * Structured touch actions executed via Android AccessibilityService GestureDescription.
 */
sealed class TouchAction {
    abstract val descriptionAr: String
    abstract val descriptionEn: String

    data class Tap(
        val target: NormalizedPoint,
        val holdDurationMs: Long = 55L,
        override val descriptionAr: String,
        override val descriptionEn: String
    ) : TouchAction()

    data class Swipe(
        val start: NormalizedPoint,
        val end: NormalizedPoint,
        val durationMs: Long = 220L,
        override val descriptionAr: String,
        override val descriptionEn: String
    ) : TouchAction()

    data class LongPress(
        val target: NormalizedPoint,
        val durationMs: Long = 550L,
        override val descriptionAr: String,
        override val descriptionEn: String
    ) : TouchAction()

    data class Sequence(
        val steps: List<TouchAction>,
        val delayBetweenStepsMs: Long = 260L,
        override val descriptionAr: String,
        override val descriptionEn: String
    ) : TouchAction()

    data class MultiTap(
        val targets: List<NormalizedPoint>,
        val holdDurationMs: Long = 12L,
        val staggerMs: Long = 0L,
        override val descriptionAr: String,
        override val descriptionEn: String
    ) : TouchAction()

    data class Wait(
        val durationMs: Long,
        override val descriptionAr: String = "انتظار",
        override val descriptionEn: String = "Wait"
    ) : TouchAction()
}

enum class TurnOwner(val labelAr: String, val labelEn: String) {
    PLAYER("دورك", "Your Turn"),
    OPPONENT("دور الخصم", "Opponent's Turn"),
    UNKNOWN("غير محدد", "Unknown")
}

/**
 * Structured observation produced by the Vision + Game Plugin pipeline.
 */
data class GameState(
    val gameId: GameId,
    val timestampMs: Long,
    val turnOwner: TurnOwner = TurnOwner.UNKNOWN,
    val playerScore: Int? = null,
    val opponentScore: Int? = null,
    val remainingTimeSeconds: Float? = null,
    val isGameOver: Boolean = false,
    val summaryAr: String = "",
    val summaryEn: String = "",
    val confidence: Float = 0f,
    val extras: Map<String, Any> = emptyMap()
)

data class LegalMove(
    val id: String,
    val labelAr: String,
    val labelEn: String,
    val action: TouchAction,
    val metadata: Map<String, Any> = emptyMap()
)

data class ScoredMove(
    val move: LegalMove,
    val score: Double,
    val reasoningAr: String,
    val reasoningEn: String
)

data class MoveRecommendation(
    val id: String = UUID.randomUUID().toString(),
    val gameId: GameId,
    val selectedMove: ScoredMove,
    val alternatives: List<ScoredMove> = emptyList(),
    val requiresUserConfirmation: Boolean,
    val generatedAtMs: Long = System.currentTimeMillis()
)

data class ActionVerificationResult(
    val verified: Boolean,
    val messageAr: String,
    val messageEn: String,
    val stateChanged: Boolean
)

data class MatchRecord(
    val id: Long = 0,
    val gameId: GameId,
    val gameNameAr: String,
    val startedAtMs: Long,
    val durationSeconds: Int,
    val playerScore: Int,
    val opponentScore: Int,
    val outcome: String,
    val modeUsed: OperatingMode
)

data class CustomGameProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val rulesDescription: String,
    val boardRegion: NormalizedRect,
    val interactiveZones: List<NormalizedRect>,
    val validatedInAssistedMode: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class AppSettings(
    val language: AppLanguage = AppLanguage.ARABIC,
    val themeMode: AppThemeMode = AppThemeMode.DARK_GLASS,
    val captureQuality: CaptureQuality = CaptureQuality.BALANCED,
    val processingIntervalMs: Long = 450L,
    val touchDelayMs: Long = 180L,
    val defaultMode: OperatingMode = OperatingMode.ASSISTED,
    val cloudAiEnabled: Boolean = false,
    val cloudConsentGranted: Boolean = false,
    val debugOverlayEnabled: Boolean = true,
    val memorySafetyMarginSec: Float = 2.5f,
    val cloudApiKey: String = "",
    val cloudGameIds: Set<String> = DEFAULT_CLOUD_GAME_IDS
) {
    fun usesCloudFor(gameId: GameId): Boolean = cloudGameIds.contains(gameId.name)

    companion object {
        val DEFAULT_CLOUD_GAME_IDS: Set<String> = setOf(
            GameId.CHESS.name,
            GameId.CONNECT_FOUR.name,
            GameId.SQUARE.name,
            GameId.UNO.name,
            GameId.BALOOT.name,
            GameId.JACKAROO.name,
            GameId.LUDO.name,
            GameId.CHIPS.name,
            GameId.BILLIARDS.name,
            GameId.ARCHERY.name,
            GameId.SOCCER.name,
            GameId.SNOWBALL.name,
            GameId.SIMILARITY.name,
            GameId.NUMBERS.name
        )
    }
}
