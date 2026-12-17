package com.aigameassistant.telegram.games.tower

import com.aigameassistant.telegram.domain.model.ActionVerificationResult
import com.aigameassistant.telegram.domain.model.CalibrationProfile
import com.aigameassistant.telegram.domain.model.EngineStatus
import com.aigameassistant.telegram.domain.model.GameId
import com.aigameassistant.telegram.domain.model.GameState
import com.aigameassistant.telegram.domain.model.LegalMove
import com.aigameassistant.telegram.domain.model.NormalizedPoint
import com.aigameassistant.telegram.domain.model.NormalizedRect
import com.aigameassistant.telegram.domain.model.ScoredMove
import com.aigameassistant.telegram.domain.model.TouchAction
import com.aigameassistant.telegram.domain.model.TurnOwner
import com.aigameassistant.telegram.domain.plugin.GamePlugin
import com.aigameassistant.telegram.vision.ComputerVisionEngine
import com.aigameassistant.telegram.vision.FrameData
import kotlin.math.abs

/**
 * Calibrated Sawa Tower (البرج) engine for split-screen 2-player layout:
 * - Left half (x < 0.50): Opponent's red tower (strictly ignored)
 * - Right half (x in 0.515..0.995): Player's blue/teal tower
 * Dynamically tracks the top-most moving blue block AND the top stacked blue block
 * directly beneath it, with velocity latency compensation and drop cooldown.
 */
class TowerGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine(),
    var targetCenterX: Float = 0.750f,
    var alignmentTolerance: Float = 0.024f,
    var touchLatencyMs: Long = 65L
) : GamePlugin {

    override val id: GameId = GameId.TOWER
    override val nameAr: String = "البرج"
    override val nameEn: String = "Tower"
    override val shortDescriptionAr: String = "تتبع الكتلة الزرقاء المتحركة في نصفك الأيمن ومطابقتها مع أعلى طابق ثابت"
    override val shortDescriptionEn: String = "Right-half blue block tracker with dynamic top-stack alignment"
    override val status: EngineStatus = EngineStatus.EXPERIMENTAL

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.TOWER,
        boardRegion = NormalizedRect(0.515f, 0.15f, 0.995f, 0.86f),
        gridColumns = 1,
        gridRows = 1
    )

    private var lastMovingX: Float? = null
    private var lastMovingY: Float? = null
    private var lastTimestampMs: Long = 0L
    private var estimatedVelocityPerMs: Float = 0f
    private var predictedAlignedX: Float = 0.750f
    private var lastDropTimestampMs: Long = 0L
    private var blocksDropped: Int = 0

    override fun resetState() {
        lastMovingX = null
        lastMovingY = null
        lastTimestampMs = 0L
        estimatedVelocityPerMs = 0f
        predictedAlignedX = 0.750f
        targetCenterX = 0.750f
        lastDropTimestampMs = 0L
        blocksDropped = 0
    }

    fun predictPositionAfterLatency(currentX: Float, velocityPerMs: Float, latencyMs: Long = touchLatencyMs): Float {
        return (currentX + velocityPerMs * latencyMs).coerceIn(0.50f, 1f)
    }

    fun isAlignedForDrop(predictedX: Float): Boolean =
        abs(predictedX - targetCenterX) <= alignmentTolerance

    private fun isBlueBlockPixel(r: Int, g: Int, b: Int): Boolean {
        // Exclude bright cyan sky (~44, 197, 241) and white/light-cyan clouds
        val isSky = abs(r - 44) < 26 && abs(g - 197) < 26 && abs(b - 241) < 26
        val isCloud = r > 100 && g > 185 && b > 215
        if (isSky || isCloud) return false
        return (b > r + 25) && (r < 95) && (b > 90)
    }

    private fun isDarkBorderPixel(r: Int, g: Int, b: Int): Boolean =
        r < 62 && g < 62 && b < 78

    private fun isTowerScreenActive(frame: FrameData): Boolean {
        val w = frame.width
        val h = frame.height
        if (w < 60 || h < 100) return false
        // Check black vertical center divider at x ~ 0.50 and cyan sky on right half
        var darkDividerHits = 0
        val divX = (0.50f * w).toInt().coerceIn(0, w - 1)
        for (i in 0 until 8) {
            val y = ((0.22f + i * 0.07f) * h).toInt().coerceIn(0, h - 1)
            var foundDark = false
            for (dx in -2..2) {
                val p = frame.pixelAt((divX + dx).coerceIn(0, w - 1), y)
                if (isDarkBorderPixel((p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF)) {
                    foundDark = true
                    break
                }
            }
            if (foundDark) darkDividerHits++
        }
        return darkDividerHits >= 5
    }

    private data class BlockBand(val yMid: Float, val centerX: Float, val widthNorm: Float)

    private fun detectRightHalfBlueBlocks(frame: FrameData, region: NormalizedRect): List<BlockBand> {
        val w = frame.width
        val h = frame.height
        val x0 = (region.left * w).toInt().coerceIn(0, w - 1)
        val x1 = (region.right * w).toInt().coerceIn(x0 + 1, w)
        val y0 = (region.top * h).toInt().coerceIn(0, h - 1)
        val y1 = (region.bottom * h).toInt().coerceIn(y0 + 1, h)
        val roiW = (x1 - x0).coerceAtLeast(1)
        val stepX = (roiW / 80).coerceAtLeast(1)
        val stepY = ((y1 - y0) / 260).coerceAtLeast(1)

        val interiorRows = ArrayList<Int>()
        var y = y0
        while (y < y1) {
            var blueCount = 0
            var darkCount = 0
            var total = 0
            var x = x0
            while (x < x1) {
                val p = frame.pixelAt(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (isBlueBlockPixel(r, g, b)) blueCount++
                else if (isDarkBorderPixel(r, g, b)) darkCount++
                total++
                x += stepX
            }
            if (total > 0 && blueCount.toFloat() / total >= 0.14f && darkCount.toFloat() / total < 0.16f) {
                interiorRows.add(y)
            }
            y += stepY
        }

        if (interiorRows.isEmpty()) return emptyList()

        // Group contiguous y rows into separate block bands
        val rawBands = ArrayList<Pair<Int, Int>>()
        var startY = interiorRows[0]
        var prevY = interiorRows[0]
        val maxGap = (stepY * 3).coerceAtLeast(6)
        for (i in 1 until interiorRows.size) {
            val curY = interiorRows[i]
            if (curY - prevY > maxGap) {
                if (prevY - startY >= (0.010f * h).toInt()) {
                    rawBands.add(startY to prevY)
                }
                startY = curY
            }
            prevY = curY
        }
        if (prevY - startY >= (0.010f * h).toInt()) {
            rawBands.add(startY to prevY)
        }

        // For each band, find the longest contiguous horizontal run of blue pixels on its center row
        val result = ArrayList<BlockBand>()
        for ((b0, b1) in rawBands) {
            val midY = (b0 + b1) / 2
            var bestStart = -1
            var bestEnd = -1
            var curStart = -1
            var gapAllowed = 0
            var x = x0
            while (x < x1) {
                val p = frame.pixelAt(x, midY)
                val isBlue = isBlueBlockPixel((p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF)
                if (isBlue) {
                    if (curStart == -1) curStart = x
                    gapAllowed = 0
                    if (x - curStart > bestEnd - bestStart) {
                        bestStart = curStart
                        bestEnd = x
                    }
                } else {
                    gapAllowed++
                    if (gapAllowed > 3) curStart = -1
                }
                x += stepX
            }
            if (bestStart != -1 && bestEnd > bestStart) {
                val widthNorm = (bestEnd - bestStart).toFloat() / w.toFloat()
                if (widthNorm >= 0.06f) {
                    val cx = ((bestStart + bestEnd) * 0.5f) / w.toFloat()
                    result.add(BlockBand(midY.toFloat() / h.toFloat(), cx, widthNorm))
                }
            }
        }
        return result
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        if (!isTowerScreenActive(frame)) {
            return GameState(
                gameId = GameId.TOWER,
                timestampMs = frame.timestampMs,
                turnOwner = TurnOwner.UNKNOWN,
                playerScore = blocksDropped,
                summaryAr = "بانتظار شاشة لعبة البرج...",
                summaryEn = "Waiting for Tower game screen...",
                confidence = 0.20f,
                extras = mapOf("aligned" to false)
            )
        }

        val bands = detectRightHalfBlueBlocks(frame, calibration.boardRegion)
        var aligned = false

        if (bands.isNotEmpty()) {
            val moving = bands[0]
            // Second band from top is the top stacked block; if first block of game, target white base center (0.750)
            targetCenterX = if (bands.size >= 2) bands[1].centerX else 0.750f

            val dt = (frame.timestampMs - lastTimestampMs).coerceAtLeast(1L)
            val prevX = lastMovingX
            val prevY = lastMovingY
            if (prevX != null && prevY != null && abs(moving.yMid - prevY) < 0.045f && dt in 10L..350L) {
                val rawVel = (moving.centerX - prevX) / dt.toFloat()
                if (abs(rawVel) < 0.004f) {
                    estimatedVelocityPerMs = rawVel
                }
            } else {
                estimatedVelocityPerMs = 0f
            }

            lastMovingX = moving.centerX
            lastMovingY = moving.yMid
            lastTimestampMs = frame.timestampMs

            predictedAlignedX = predictPositionAfterLatency(moving.centerX, estimatedVelocityPerMs)
            val cooldownReady = (frame.timestampMs - lastDropTimestampMs) >= 320L
            aligned = cooldownReady && isAlignedForDrop(predictedAlignedX)
        }

        return GameState(
            gameId = GameId.TOWER,
            timestampMs = frame.timestampMs,
            turnOwner = TurnOwner.PLAYER,
            playerScore = blocksDropped,
            summaryAr = if (aligned) "محاذاة مثالية — إسقاط!" else "تتبع الكتلة (${String.format("%.2f", predictedAlignedX)} → ${String.format("%.2f", targetCenterX)})",
            summaryEn = if (aligned) "Aligned — dropping!" else "Tracking (${String.format("%.2f", predictedAlignedX)} -> ${String.format("%.2f", targetCenterX)})",
            confidence = if (bands.isNotEmpty()) 0.90f else 0.45f,
            extras = mapOf("aligned" to aligned, "predictedX" to predictedAlignedX, "targetX" to targetCenterX)
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        val aligned = state.extras["aligned"] as? Boolean ?: false
        if (!aligned) return emptyList()
        return listOf(
            LegalMove(
                id = "tower_drop",
                labelAr = "إسقاط الكتلة الآن",
                labelEn = "Drop block now",
                action = TouchAction.Tap(
                    target = NormalizedPoint(0.75f, 0.78f),
                    holdDurationMs = 22L,
                    descriptionAr = "نقر إسقاط البرج",
                    descriptionEn = "Tap to drop tower block"
                )
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> =
        legalMoves.map {
            ScoredMove(it, 100.0, "محاذاة الكتلة المتحركة مع أعلى طابق ثابت", "Dynamic top-stack alignment")
        }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        blocksDropped++
        lastDropTimestampMs = newState.timestampMs
        return ActionVerificationResult(true, "تم إسقاط الكتلة #$blocksDropped", "Dropped block #$blocksDropped", true)
    }
}
