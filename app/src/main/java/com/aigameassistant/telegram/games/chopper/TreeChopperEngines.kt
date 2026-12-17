package com.aigameassistant.telegram.games.chopper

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

/**
 * Calibrated rapid tree-chopping engine for Sawa Lumberjack (حطاب) and Kung Fu (كونغ فو).
 * Both games use a horizontal split-screen (y = 0.50 divider):
 * - Top half (y < 0.49): Opponent (ignored)
 * - Bottom half (y in 0.51..0.95): Player standing at bottom, chopping central wooden trunk (x ~ 0.45..0.55)
 * Uses exact color-based branch detection (green leaves for Lumberjack, warm wood planks touching the trunk
 * for Kung Fu) across 3 vertical zones above the player, issuing 2-tap rapid bursts whenever 2+ levels are clear.
 */
abstract class BaseTreeChopperEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine()
) : GamePlugin {

    private var safeSideLeft = true
    private var doubleChopSafe = false
    private var chopsDone = 0

    override fun resetState() {
        safeSideLeft = true
        doubleChopSafe = false
        chopsDone = 0
    }

    /** Subclasses define exact color-based branch detection for a normalized rectangle. */
    protected abstract fun hasBranchInZone(frame: FrameData, zone: NormalizedRect): Boolean

    /** Verifies the horizontal split-screen divider (~y=0.50) and central trunk are visible so no stray taps occur. */
    protected fun isChopperScreenActive(frame: FrameData): Boolean {
        val w = frame.width
        val h = frame.height
        if (w < 60 || h < 100) return false
        val divY = (0.497f * h).toInt().coerceIn(0, h - 1)
        var darkHits = 0
        for (i in 0 until 8) {
            val x = ((0.20f + i * 0.085f) * w).toInt().coerceIn(0, w - 1)
            var foundDark = false
            for (dy in -4..4) {
                val p = frame.pixelAt(x, (divY + dy).coerceIn(0, h - 1))
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (r < 75 && g < 65 && b < 75) {
                    foundDark = true
                    break
                }
            }
            if (foundDark) darkHits++
        }
        return darkHits >= 5
    }

    protected abstract val leftStripX: Pair<Float, Float>
    protected abstract val rightStripX: Pair<Float, Float>
    /** 3 vertical zones from bottom up: Zone 0 (player level), Zone 1 (1 chop above), Zone 2 (2 chops above). */
    protected abstract val verticalZonesY: List<Pair<Float, Float>>

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        if (!isChopperScreenActive(frame)) {
            return GameState(
                gameId = id,
                timestampMs = frame.timestampMs,
                turnOwner = TurnOwner.UNKNOWN,
                playerScore = chopsDone,
                summaryAr = "بانتظار شاشة اللعبة...",
                summaryEn = "Waiting for game screen...",
                confidence = 0.20f
            )
        }

        val leftDanger = BooleanArray(3)
        val rightDanger = BooleanArray(3)
        for (i in 0 until 3) {
            val (y0, y1) = verticalZonesY[i]
            leftDanger[i] = hasBranchInZone(frame, NormalizedRect(leftStripX.first, y0, leftStripX.second, y1))
            rightDanger[i] = hasBranchInZone(frame, NormalizedRect(rightStripX.first, y0, rightStripX.second, y1))
        }

        val leftImmediateDanger = leftDanger[0] || leftDanger[1]
        val rightImmediateDanger = rightDanger[0] || rightDanger[1]

        when {
            leftImmediateDanger && !rightImmediateDanger -> {
                safeSideLeft = false
                doubleChopSafe = !rightDanger[2]
            }
            rightImmediateDanger && !leftImmediateDanger -> {
                safeSideLeft = true
                doubleChopSafe = !leftDanger[2]
            }
            !leftImmediateDanger && !rightImmediateDanger -> {
                // Both sides safe right now; pick side that is also clear at Zone 2 so we can burst 2 chops
                if (leftDanger[2] && !rightDanger[2]) {
                    safeSideLeft = false
                    doubleChopSafe = true
                } else if (rightDanger[2] && !leftDanger[2]) {
                    safeSideLeft = true
                    doubleChopSafe = true
                } else {
                    // Keep current side to avoid unnecessary switching
                    doubleChopSafe = if (safeSideLeft) !leftDanger[2] else !rightDanger[2]
                }
            }
            else -> {
                // Rare transition frame where both sides show edges; prefer opposite of Zone 0
                safeSideLeft = !leftDanger[0]
                doubleChopSafe = false
            }
        }

        return GameState(
            gameId = id,
            timestampMs = frame.timestampMs,
            turnOwner = TurnOwner.PLAYER,
            playerScore = chopsDone,
            isGameOver = chopsDone >= 100,
            summaryAr = "الجهة الآمنة: ${if (safeSideLeft) "اليسار" else "اليمين"}${if (doubleChopSafe) " (سريع ×2)" else ""}",
            summaryEn = "Safe: ${if (safeSideLeft) "LEFT" else "RIGHT"}${if (doubleChopSafe) " (x2 burst)" else ""}",
            confidence = 0.92f,
            extras = mapOf("safeSideLeft" to safeSideLeft, "doubleChopSafe" to doubleChopSafe)
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        if (state.isGameOver) return emptyList()
        val tapPt = if (safeSideLeft) NormalizedPoint(0.22f, 0.78f) else NormalizedPoint(0.78f, 0.78f)
        val action: TouchAction = if (doubleChopSafe) {
            val single = TouchAction.Tap(tapPt, holdDurationMs = 12L, descriptionAr = "قطع سريع", descriptionEn = "Fast chop")
            TouchAction.Sequence(
                steps = listOf(single, single),
                delayBetweenStepsMs = 34L,
                descriptionAr = "ضربتان سريعتان آمنتان",
                descriptionEn = "Safe double-chop burst"
            )
        } else {
            TouchAction.Tap(tapPt, holdDurationMs = 12L, descriptionAr = "قطع الشجرة", descriptionEn = "Chop tree")
        }
        return listOf(
            LegalMove(
                id = if (safeSideLeft) "chop_left" else "chop_right",
                labelAr = if (safeSideLeft) "قطع من اليسار (آمن)" else "قطع من اليمين (آمن)",
                labelEn = if (safeSideLeft) "Chop Left (safe)" else "Chop Right (safe)",
                action = action
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> =
        legalMoves.map { ScoredMove(it, 100.0, "تجنب دقيق للأغصان مع تسريع الضرب الآمن", "Color-calibrated branch avoidance") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        chopsDone += if (doubleChopSafe) 2 else 1
        return ActionVerificationResult(true, "قطعة #$chopsDone", "Chop #$chopsDone", true)
    }
}

class LumberjackGameEngine(vision: ComputerVisionEngine = ComputerVisionEngine()) : BaseTreeChopperEngine(vision) {
    override val id = GameId.LUMBERJACK
    override val nameAr = "حطاب"
    override val nameEn = "Lumberjack"
    override val shortDescriptionAr = "كشف الأغصان الخضراء في النصف السفلي وقطع سريع حتى 100 قطعة"
    override val shortDescriptionEn = "Green-leaf branch detection in bottom half for rapid chopping"
    override val status = EngineStatus.EXPERIMENTAL
    override val defaultCalibration = CalibrationProfile(GameId.LUMBERJACK, NormalizedRect(0.27f, 0.51f, 0.73f, 0.95f), 2, 4)

    override val leftStripX = 0.30f to 0.44f
    override val rightStripX = 0.56f to 0.70f
    override val verticalZonesY = listOf(
        0.86f to 0.94f, // Zone 0: player level
        0.78f to 0.86f, // Zone 1: 1 chop above
        0.70f to 0.78f  // Zone 2: 2 chops above
    )

    override fun hasBranchInZone(frame: FrameData, zone: NormalizedRect): Boolean {
        val w = frame.width
        val h = frame.height
        val x0 = (zone.left * w).toInt().coerceIn(0, w - 1)
        val x1 = (zone.right * w).toInt().coerceIn(x0 + 1, w)
        val y0 = (zone.top * h).toInt().coerceIn(0, h - 1)
        val y1 = (zone.bottom * h).toInt().coerceIn(y0 + 1, h)
        val step = 2
        var greenHits = 0
        var total = 0
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val p = frame.pixelAt(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                // Bright green leafy branch against peach sky and cyan clouds
                if (g > r + 20 && g > b + 40 && g > 110) {
                    greenHits++
                }
                total++
                x += step
            }
            y += step
        }
        return total > 0 && (greenHits.toFloat() / total.toFloat()) > 0.04f
    }
}

class KungFuGameEngine(vision: ComputerVisionEngine = ComputerVisionEngine()) : BaseTreeChopperEngine(vision) {
    override val id = GameId.KUNG_FU
    override val nameAr = "كونغ فو"
    override val nameEn = "Kung Fu"
    override val shortDescriptionAr = "كشف الألواح الخشبية الملاصقة للجذع في النصف السفلي وقطع سريع"
    override val shortDescriptionEn = "Trunk-adjacent wood-plank detection in bottom half for rapid chopping"
    override val status = EngineStatus.EXPERIMENTAL
    override val defaultCalibration = CalibrationProfile(GameId.KUNG_FU, NormalizedRect(0.30f, 0.51f, 0.70f, 0.95f), 2, 4)

    // Tight strip right next to the central pole so flying chopped logs further out never cause false positives
    override val leftStripX = 0.35f to 0.435f
    override val rightStripX = 0.565f to 0.65f
    override val verticalZonesY = listOf(
        0.89f to 0.95f, // Zone 0: player level (plank at y ~ 0.93)
        0.81f to 0.89f, // Zone 1: 1 chop above (plank at y ~ 0.86)
        0.74f to 0.81f  // Zone 2: 2 chops above (plank at y ~ 0.79)
    )

    override fun hasBranchInZone(frame: FrameData, zone: NormalizedRect): Boolean {
        val w = frame.width
        val h = frame.height
        val x0 = (zone.left * w).toInt().coerceIn(0, w - 1)
        val x1 = (zone.right * w).toInt().coerceIn(x0 + 1, w)
        val y0 = (zone.top * h).toInt().coerceIn(0, h - 1)
        val y1 = (zone.bottom * h).toInt().coerceIn(y0 + 1, h)
        val stepX = 2
        val stepY = 2
        var maxRowRatio = 0f
        var y = y0
        while (y < y1) {
            var woodHits = 0
            var rowTotal = 0
            var x = x0
            while (x < x1) {
                val p = frame.pixelAt(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                // Warm brown wooden plank distinct from purple night sky and bright yellow moon
                if (r > 115 && r > g + 20 && g > b + 20 && b < 95 && g < 160) {
                    woodHits++
                }
                rowTotal++
                x += stepX
            }
            if (rowTotal > 0) {
                val ratio = woodHits.toFloat() / rowTotal.toFloat()
                if (ratio > maxRowRatio) maxRowRatio = ratio
            }
            y += stepY
        }
        return maxRowRatio > 0.52f
    }
}
