package com.aigameassistant.telegram.games.thorns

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
import com.aigameassistant.telegram.platform.capture.ScreenCaptureManager
import com.aigameassistant.telegram.vision.ComputerVisionEngine
import com.aigameassistant.telegram.vision.FrameData

/**
 * Source-Calibrated Thorns / Spikes (أشواك) Engine (v16):
 * - Grounded in spikes_core.js: spikes extend in 180ms, hold 420ms, retract 300ms from T/B/L/R lanes.
 * - Uses direct RGB red-warning pixel density scanning (>= 4.5% red warning pixels on any edge)
 *   paired with 65ms capture cadence and fast 150ms evade swipes to dodge BEFORE spikes extend!
 */
class ThornsGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine()
) : GamePlugin {

    override val id: GameId = GameId.THORNS
    override val nameAr: String = "أشواك"
    override val nameEn: String = "Spikes"
    override val shortDescriptionAr: String = "رصد فائق السرعة لتحذيرات الأشواك الحمراء والاحتماء قبل خروجها (180ms)"
    override val shortDescriptionEn = "Fast RGB red-warning detector + 150ms evade swipe before spike extension"
    override val status: EngineStatus = EngineStatus.IMPLEMENTED

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.THORNS,
        boardRegion = NormalizedRect(0.06f, 0.22f, 0.94f, 0.76f),
        gridColumns = 5,
        gridRows = 5
    )

    private var safeDragTarget: NormalizedPoint? = null
    private var warningSide: String = "NONE"
    private var lastEvadeMs: Long = 0L

    override fun resetState() {
        safeDragTarget = null
        warningSide = "NONE"
        lastEvadeMs = 0L
    }

    private fun measureRedWarningRatio(frame: FrameData, rect: NormalizedRect): Float {
        val w = frame.width
        val h = frame.height
        val x0 = (rect.left * w).toInt().coerceIn(0, w - 1)
        val x1 = (rect.right * w).toInt().coerceIn(x0 + 1, w)
        val y0 = (rect.top * h).toInt().coerceIn(0, h - 1)
        val y1 = (rect.bottom * h).toInt().coerceIn(y0 + 1, h)
        var redHits = 0
        var total = 0
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val p = frame.pixelAt(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (r > 185 && g < 95 && b < 95 && (r - g) > 95) redHits++
                total++
                x += 3
            }
            y += 3
        }
        return if (total > 0) redHits.toFloat() / total.toFloat() else 0f
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        if (lastEvadeMs > 0L && (frame.timestampMs - lastEvadeMs) < 220L) {
            safeDragTarget = null
            return GameState(
                gameId = GameId.THORNS,
                timestampMs = frame.timestampMs,
                turnOwner = TurnOwner.UNKNOWN,
                summaryAr = "جاري التحرك للاحتماء...",
                summaryEn = "Evading spikes...",
                confidence = 0.75f
            )
        }

        val br = calibration.boardRegion
        val topRed = measureRedWarningRatio(frame, NormalizedRect(br.left, br.top, br.right, br.top + 0.09f))
        val botRed = measureRedWarningRatio(frame, NormalizedRect(br.left, br.bottom - 0.09f, br.right, br.bottom))
        val leftRed = measureRedWarningRatio(frame, NormalizedRect(br.left, br.top, br.left + 0.09f, br.bottom))
        val rightRed = measureRedWarningRatio(frame, NormalizedRect(br.right - 0.09f, br.top, br.right, br.bottom))

        val threshold = 0.045f
        val maxRed = maxOf(topRed, botRed, leftRed, rightRed)
        warningSide = if (maxRed >= threshold) {
            when (maxRed) {
                topRed -> "TOP"
                botRed -> "BOTTOM"
                leftRed -> "LEFT"
                else -> "RIGHT"
            }
        } else "NONE"

        safeDragTarget = when (warningSide) {
            "TOP" -> NormalizedPoint(br.centerX, br.centerY + 0.16f)
            "BOTTOM" -> NormalizedPoint(br.centerX, br.centerY - 0.16f)
            "LEFT" -> NormalizedPoint(br.centerX + 0.16f, br.centerY)
            "RIGHT" -> NormalizedPoint(br.centerX - 0.16f, br.centerY)
            else -> null
        }

        ScreenCaptureManager.updateFloatingStatus(
            if (warningSide != "NONE") "⚡ أشواك: تحذير $warningSide — تفادي فوري!" else "🛡️ أشواك: الساحة آمنة"
        )

        return GameState(
            gameId = GameId.THORNS,
            timestampMs = frame.timestampMs,
            turnOwner = if (safeDragTarget != null) TurnOwner.PLAYER else TurnOwner.UNKNOWN,
            summaryAr = if (warningSide != "NONE") "تحذير شوك من جهة $warningSide — تحرك فوري!" else "الساحة آمنة — مراقبة التحذيرات الحمراء",
            summaryEn = if (warningSide != "NONE") "Spike warning from $warningSide — evading!" else "Arena clear",
            confidence = if (warningSide != "NONE") 0.90f else 0.70f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        val target = safeDragTarget ?: return emptyList()
        val start = NormalizedPoint(0.50f, 0.84f)
        val end = NormalizedPoint(
            (0.50f + (target.x - calibration.boardRegion.centerX) * 1.1f).coerceIn(0.14f, 0.86f),
            (0.84f + (target.y - calibration.boardRegion.centerY) * 1.1f).coerceIn(0.68f, 0.96f)
        )
        return listOf(
            LegalMove(
                id = "thorns_evade_$warningSide",
                labelAr = "الاحتماء خلف الحائط (عكس $warningSide)",
                labelEn = "Evade $warningSide spikes behind cover",
                action = TouchAction.Swipe(start, end, durationMs = 150L, descriptionAr = "سحب سريع للاحتماء", descriptionEn = "Fast evade swipe")
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> =
        legalMoves.map { ScoredMove(it, 100.0, "الهروب الفوري قبل خروج الأشواك (180ms)", "Fast evade before 180ms spike extension") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        lastEvadeMs = System.currentTimeMillis()
        return ActionVerificationResult(true, "تم التحرك نحو المنطقة الآمنة", "Moved to safe cover", true)
    }
}
