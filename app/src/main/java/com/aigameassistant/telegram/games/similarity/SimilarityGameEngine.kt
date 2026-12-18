package com.aigameassistant.telegram.games.similarity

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
import com.aigameassistant.telegram.platform.capture.HighlightCircle
import com.aigameassistant.telegram.platform.capture.MemoryXRayState
import com.aigameassistant.telegram.platform.capture.ScreenCaptureManager
import com.aigameassistant.telegram.vision.ComputerVisionEngine
import com.aigameassistant.telegram.vision.FrameData
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * High-precision calibrated Sawa Similarity / Dobble (التشابه) local engine (v11):
 * - Detects Similarity screen via the two white circles (immune to Red/Blue team color swaps or floating bar position).
 * - Full-resolution (step=1) icon segmentation with exact neon-green ring exclusion (#00FF18) that never touches Broccoli or any icon.
 * - 4-part rotation- & scale-invariant fingerprint:
 *   50% Fine 72-bin HSV/Grayscale Histogram + 25% 3-Ring Concentric Radial RGB + 13% Radial Occupancy + 12% Fill Density,
 *   plus row/column distinctiveness bonus to eliminate false positives.
 * - Draws thin neon-green rings around ALL detected shapes and thick double glowing green rings on the matching pair, then taps immediately.
 */
class SimilarityGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine()
) : GamePlugin {

    override val id: GameId = GameId.SIMILARITY
    override val nameAr: String = "التشابه"
    override val nameEn: String = "Similarity"
    override val shortDescriptionAr: String = "رسم دوائر خضراء حول جميع الأشكال وتمييز المتطابقين بدائرة مزدوجة مع نقر فوري"
    override val shortDescriptionEn = "Green rings on all detected icons + double highlight & instant tap on matching pair"
    override val status: EngineStatus = EngineStatus.IMPLEMENTED

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.SIMILARITY,
        boardRegion = NormalizedRect(0.20f, 0.17f, 0.80f, 0.86f),
        gridColumns = 1,
        gridRows = 2
    )

    private var bestBottomTarget: NormalizedPoint? = null
    private var bestMatchConfidence: Float = 0f
    private var lastTapTimestampMs: Long = 0L
    private var roundsWon: Int = 0

    override fun resetState() {
        bestBottomTarget = null
        bestMatchConfidence = 0f
        lastTapTimestampMs = 0L
        roundsWon = 0
        ScreenCaptureManager.updateMemoryXRay(MemoryXRayState(active = false))
    }

    private data class IconBlob(
        val cxNorm: Float,
        val cyNorm: Float,
        val radiusNormW: Float,
        val pixelCount: Int,
        val fillDensity: Float,
        val hsvHist: FloatArray,   // 72 bins: 18 hue x 3 sat + 18 gray/value bins
        val ringRgb: FloatArray,   // 9 floats: 3 concentric rings (inner/mid/outer) x RGB
        val ringOcc: FloatArray    // 3 floats: occupancy ratio in each concentric ring
    )

    private fun isOwnNeonGreenRingPixel(r: Int, g: Int, b: Int): Boolean {
        // Exact pure neon green (#00FF18) used for our overlay rings; 0 pixels in Sawa icons match this (Broccoli has B~113)
        return r < 50 && g > 220 && b < 60
    }

    private fun measureCircleWhiteRatio(frame: FrameData, cxNorm: Float, cyNorm: Float, rNormW: Float): Float {
        val w = frame.width
        val h = frame.height
        val cx = (cxNorm * w).toInt()
        val cy = (cyNorm * h).toInt()
        val r = (rNormW * w * 0.88f).toInt().coerceAtLeast(16)
        val rSq = r * r
        val step = max(4, r / 14)
        var white = 0
        var total = 0
        var dy = -r
        while (dy <= r) {
            val py = (cy + dy).coerceIn(0, h - 1)
            val dySq = dy * dy
            var dx = -r
            while (dx <= r) {
                if (dx * dx + dySq <= rSq) {
                    val px = (cx + dx).coerceIn(0, w - 1)
                    val p = frame.pixelAt(px, py)
                    val rv = (p shr 16) and 0xFF
                    val gv = (p shr 8) and 0xFF
                    val bv = p and 0xFF
                    if (isOwnNeonGreenRingPixel(rv, gv, bv) || (rv > 235 && gv > 235 && bv > 235)) {
                        white++
                    }
                    total++
                }
                dx += step
            }
            dy += step
        }
        return if (total > 0) white.toFloat() / total else 0f
    }

    private fun isColoredBackground(frame: FrameData, xNorm: Float, yNorm: Float): Boolean {
        val p = frame.pixelAt((xNorm * frame.width).toInt().coerceIn(0, frame.width - 1), (yNorm * frame.height).toInt().coerceIn(0, frame.height - 1))
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        // Colored saturated background (cyan, coral, purple, green, etc.) — works even when team colors swap!
        return (mx - mn) > 55 && mx > 130
    }

    private fun isSimilarityScreenActive(frame: FrameData): Boolean {
        val w = frame.width
        val h = frame.height
        if (w < 80 || h < 120) return false
        val topWhite = measureCircleWhiteRatio(frame, 0.50f, 0.317f, 0.265f)
        val botWhite = measureCircleWhiteRatio(frame, 0.50f, 0.710f, 0.265f)
        if (topWhite < 0.42f || botWhite < 0.42f) return false

        // Check left OR right margin for both halves so the floating bar can never block detection
        val topBgColored = isColoredBackground(frame, 0.07f, 0.32f) || isColoredBackground(frame, 0.93f, 0.32f)
        val botBgColored = isColoredBackground(frame, 0.07f, 0.71f) || isColoredBackground(frame, 0.93f, 0.71f)
        return topBgColored && botBgColored
    }

    private fun rgbToHsvBin(r: Int, g: Int, b: Int): Int {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val mx = max(rf, max(gf, bf))
        val mn = min(rf, min(gf, bf))
        val d = mx - mn
        val sat = if (mx == 0f) 0f else d / mx
        if (sat < 0.15f) {
            val vBin = (mx * 17.99f).toInt().coerceIn(0, 17)
            return 54 + vBin
        }
        val hue = when {
            d == 0f -> 0f
            mx == rf -> ((gf - bf) / d + (if (gf < bf) 6f else 0f)) / 6f
            mx == gf -> ((bf - rf) / d + 2f) / 6f
            else -> ((rf - gf) / d + 4f) / 6f
        }
        val hBin = (hue * 18f).toInt().coerceIn(0, 17)
        val sBin = when {
            sat < 0.40f -> 0
            sat < 0.70f -> 1
            else -> 2
        }
        return hBin * 3 + sBin
    }

    private fun extractIconsFromCircle(
        frame: FrameData,
        cxNorm: Float,
        cyNorm: Float,
        rNormWidth: Float
    ): List<IconBlob> {
        val w = frame.width
        val h = frame.height
        val cx = (cxNorm * w).toInt()
        val cy = (cyNorm * h).toInt()
        val r = (rNormWidth * w * 0.89f).toInt().coerceAtLeast(24)
        val rSq = r * r

        val x0 = (cx - r).coerceAtLeast(0)
        val x1 = (cx + r).coerceAtMost(w - 1)
        val y0 = (cy - r).coerceAtLeast(0)
        val y1 = (cy + r).coerceAtMost(h - 1)

        // Full resolution inside the white circles (step = 1 if width <= 640, else 2)
        val step = if (w <= 640) 1 else 2
        val gw = ((x1 - x0) / step).coerceAtLeast(1)
        val gh = ((y1 - y0) / step).coerceAtLeast(1)

        val mask = BooleanArray(gh * gw)
        for (gy in 0 until gh) {
            val py = y0 + gy * step
            val dy = py - cy
            val dySq = dy * dy
            val rowOff = gy * gw
            for (gx in 0 until gw) {
                val px = x0 + gx * step
                val dx = px - cx
                if (dx * dx + dySq <= rSq) {
                    val p = frame.pixelAt(px, py)
                    val rv = (p shr 16) and 0xFF
                    val gv = (p shr 8) and 0xFF
                    val bv = p and 0xFF
                    if (!isOwnNeonGreenRingPixel(rv, gv, bv) && (rv < 242 || gv < 242 || bv < 242)) {
                        mask[rowOff + gx] = true
                    }
                }
            }
        }

        // Morphological dilation (radius scales with step) merges disconnected sub-parts of one icon
        val dilRad = if (step == 1) 3 else 2
        val dil = BooleanArray(gh * gw)
        for (gy in 0 until gh) {
            val rowOff = gy * gw
            for (gx in 0 until gw) {
                if (mask[rowOff + gx]) {
                    val yMin = (gy - dilRad).coerceAtLeast(0)
                    val yMax = (gy + dilRad).coerceAtMost(gh - 1)
                    val xMin = (gx - dilRad).coerceAtLeast(0)
                    val xMax = (gx + dilRad).coerceAtMost(gw - 1)
                    for (ny in yMin..yMax) {
                        val nOff = ny * gw
                        for (nx in xMin..xMax) {
                            dil[nOff + nx] = true
                        }
                    }
                }
            }
        }

        val visited = BooleanArray(gh * gw)
        val queue = ArrayDeque<Int>()
        val icons = ArrayList<IconBlob>()
        val minPixels = if (step == 1) 70 else 20

        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                val startIdx = gy * gw + gx
                if (dil[startIdx] && !visited[startIdx]) {
                    visited[startIdx] = true
                    queue.clear()
                    queue.add(startIdx)

                    var minX = gx; var maxX = gx
                    var minY = gy; var maxY = gy
                    var rawCount = 0

                    while (queue.isNotEmpty()) {
                        val cur = queue.removeFirst()
                        val cyG = cur / gw
                        val cxG = cur % gw
                        if (mask[cur]) rawCount++
                        if (cxG < minX) minX = cxG
                        if (cxG > maxX) maxX = cxG
                        if (cyG < minY) minY = cyG
                        if (cyG > maxY) maxY = cyG

                        if (cyG > 0) { val n = cur - gw; if (dil[n] && !visited[n]) { visited[n] = true; queue.add(n) } }
                        if (cyG < gh - 1) { val n = cur + gw; if (dil[n] && !visited[n]) { visited[n] = true; queue.add(n) } }
                        if (cxG > 0) { val n = cur - 1; if (dil[n] && !visited[n]) { visited[n] = true; queue.add(n) } }
                        if (cxG < gw - 1) { val n = cur + 1; if (dil[n] && !visited[n]) { visited[n] = true; queue.add(n) } }
                    }

                    if (rawCount >= minPixels) {
                        val hist = FloatArray(72)
                        val ringRgb = FloatArray(9)
                        val ringCnt = FloatArray(3)
                        val ringTotal = FloatArray(3)
                        var sum = 0f

                        val midX = (minX + maxX) * 0.5f
                        val midY = (minY + maxY) * 0.5f
                        val halfW = (maxX - minX) * 0.5f
                        val halfH = (maxY - minY) * 0.5f
                        val maxRad = max(2f, sqrt(halfW * halfW + halfH * halfH))

                        for (yy in minY..maxY) {
                            val py = y0 + yy * step
                            val rowOff = yy * gw
                            val dyg = yy - midY
                            for (xx in minX..maxX) {
                                val dxg = xx - midX
                                val normDist = sqrt(dxg * dxg + dyg * dyg) / maxRad
                                val rIdx = when {
                                    normDist <= 0.38f -> 0
                                    normDist <= 0.72f -> 1
                                    normDist <= 1.05f -> 2
                                    else -> -1
                                }
                                if (rIdx >= 0) ringTotal[rIdx] += 1f

                                if (mask[rowOff + xx]) {
                                    val p = frame.pixelAt(x0 + xx * step, py)
                                    val rv = (p shr 16) and 0xFF
                                    val gv = (p shr 8) and 0xFF
                                    val bv = p and 0xFF
                                    hist[rgbToHsvBin(rv, gv, bv)] += 1f
                                    sum += 1f

                                    if (rIdx >= 0) {
                                        ringRgb[rIdx * 3] += rv / 255f
                                        ringRgb[rIdx * 3 + 1] += gv / 255f
                                        ringRgb[rIdx * 3 + 2] += bv / 255f
                                        ringCnt[rIdx] += 1f
                                    }
                                }
                            }
                        }

                        if (sum > 0f) {
                            for (b in 0 until 72) hist[b] /= sum
                            val ringOcc = FloatArray(3)
                            for (ri in 0..2) {
                                if (ringCnt[ri] > 0f) {
                                    ringRgb[ri * 3] /= ringCnt[ri]
                                    ringRgb[ri * 3 + 1] /= ringCnt[ri]
                                    ringRgb[ri * 3 + 2] /= ringCnt[ri]
                                }
                                ringOcc[ri] = if (ringTotal[ri] > 0f) (ringCnt[ri] / ringTotal[ri]).coerceIn(0f, 1f) else 0f
                            }
                            val boxArea = ((maxX - minX + 1) * (maxY - minY + 1)).toFloat().coerceAtLeast(1f)
                            val density = (rawCount.toFloat() / boxArea).coerceIn(0f, 1f)
                            val icx = (x0 + midX * step) / w.toFloat()
                            val icy = (y0 + midY * step) / h.toFloat()
                            val iconRadiusNormW = ((max(halfW, halfH) * step) / w.toFloat() + 0.012f).coerceIn(0.045f, 0.115f)
                            icons.add(IconBlob(icx, icy, iconRadiusNormW, rawCount, density, hist, ringRgb, ringOcc))
                        }
                    }
                }
            }
        }
        return icons
    }

    private fun computeIconSimilarity(a: IconBlob, b: IconBlob): Float {
        var histSim = 0f
        for (i in 0 until 72) histSim += min(a.hsvHist[i], b.hsvHist[i])

        var rgbDiff = 0f
        for (i in 0 until 9) rgbDiff += abs(a.ringRgb[i] - b.ringRgb[i])
        val radialRgbSim = (1f - rgbDiff / 9f).coerceIn(0f, 1f)

        var occDiff = 0f
        for (i in 0 until 3) occDiff += abs(a.ringOcc[i] - b.ringOcc[i])
        val radialOccSim = (1f - occDiff / 3f).coerceIn(0f, 1f)

        val densitySim = (1f - abs(a.fillDensity - b.fillDensity) * 1.4f).coerceIn(0f, 1f)

        return (0.50f * histSim) + (0.25f * radialRgbSim) + (0.13f * radialOccSim) + (0.12f * densitySim)
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        if (!isSimilarityScreenActive(frame)) {
            bestBottomTarget = null
            lastTapTimestampMs = 0L
            ScreenCaptureManager.updateMemoryXRay(MemoryXRayState(active = false))
            return GameState(
                gameId = GameId.SIMILARITY,
                timestampMs = frame.timestampMs,
                turnOwner = TurnOwner.UNKNOWN,
                playerScore = roundsWon,
                summaryAr = "بانتظار شاشة لعبة التشابه...",
                summaryEn = "Waiting for Similarity game screen...",
                confidence = 0.2f
            )
        }

        val topIcons = extractIconsFromCircle(frame, 0.50f, 0.317f, 0.265f)
        val botIcons = extractIconsFromCircle(frame, 0.50f, 0.710f, 0.265f)

        var bestTopIdx = -1
        var bestBotIdx = -1
        var bestRawSim = 0f
        var bestCombinedScore = -1f
        var secondCombinedScore = -1f

        if (topIcons.isNotEmpty() && botIcons.isNotEmpty()) {
            val simMatrix = Array(topIcons.size) { ti ->
                FloatArray(botIcons.size) { bi ->
                    computeIconSimilarity(topIcons[ti], botIcons[bi])
                }
            }

            // Compute row & column distinctiveness: in Dobble exactly ONE pair matches!
            val rowMax1 = FloatArray(topIcons.size)
            val rowMax2 = FloatArray(topIcons.size)
            val colMax1 = FloatArray(botIcons.size)
            val colMax2 = FloatArray(botIcons.size)

            for (ti in topIcons.indices) {
                for (bi in botIcons.indices) {
                    val s = simMatrix[ti][bi]
                    if (s > rowMax1[ti]) { rowMax2[ti] = rowMax1[ti]; rowMax1[ti] = s } else if (s > rowMax2[ti]) { rowMax2[ti] = s }
                    if (s > colMax1[bi]) { colMax2[bi] = colMax1[bi]; colMax1[bi] = s } else if (s > colMax2[bi]) { colMax2[bi] = s }
                }
            }

            for (ti in topIcons.indices) {
                for (bi in botIcons.indices) {
                    val s = simMatrix[ti][bi]
                    val rowMargin = (s - if (s == rowMax1[ti]) rowMax2[ti] else rowMax1[ti]).coerceAtLeast(0f)
                    val colMargin = (s - if (s == colMax1[bi]) colMax2[bi] else colMax1[bi]).coerceAtLeast(0f)
                    val combined = s + 0.35f * (rowMargin + colMargin)
                    if (combined > bestCombinedScore) {
                        secondCombinedScore = bestCombinedScore
                        bestCombinedScore = combined
                        bestRawSim = s
                        bestTopIdx = ti
                        bestBotIdx = bi
                    } else if (combined > secondCombinedScore) {
                        secondCombinedScore = combined
                    }
                }
            }
        }

        val confident = bestTopIdx >= 0 && bestBotIdx >= 0 &&
            topIcons.size >= 4 &&
            botIcons.size >= 4 &&
            (bestRawSim >= 0.76f || (bestRawSim >= 0.65f && (bestCombinedScore - secondCombinedScore) >= 0.055f))

        // Build green circles around ALL detected icons + thick glowing double-rings on the matched pair!
        val circles = ArrayList<HighlightCircle>(topIcons.size + botIcons.size)
        topIcons.forEachIndexed { idx, icon ->
            circles.add(
                HighlightCircle(
                    cx = icon.cxNorm,
                    cy = icon.cyNorm,
                    radiusNormW = icon.radiusNormW,
                    isMatched = confident && idx == bestTopIdx
                )
            )
        }
        botIcons.forEachIndexed { idx, icon ->
            circles.add(
                HighlightCircle(
                    cx = icon.cxNorm,
                    cy = icon.cyNorm,
                    radiusNormW = icon.radiusNormW,
                    isMatched = confident && idx == bestBotIdx
                )
            )
        }

        val cooldownReady = (frame.timestampMs - lastTapTimestampMs) >= 480L
        val targetPt = if (confident) NormalizedPoint(botIcons[bestBotIdx].cxNorm, botIcons[bestBotIdx].cyNorm) else null
        bestBottomTarget = if (targetPt != null && cooldownReady) targetPt else null
        bestMatchConfidence = bestRawSim

        ScreenCaptureManager.updateMemoryXRay(
            MemoryXRayState(
                active = circles.isNotEmpty(),
                highlightPoint = null,
                highlightCircles = circles
            )
        )

        if (confident && targetPt != null) {
            ScreenCaptureManager.updateFloatingStatus("⚡ التشابه (${(bestRawSim * 100).toInt()}%) — تم تحديد الزوج المتطابق!")
        } else {
            ScreenCaptureManager.updateFloatingStatus("🔍 التشابه: رصد ${topIcons.size} فوق و ${botIcons.size} تحت...")
        }

        return GameState(
            gameId = GameId.SIMILARITY,
            timestampMs = frame.timestampMs,
            turnOwner = if (bestBottomTarget != null) TurnOwner.PLAYER else TurnOwner.UNKNOWN,
            playerScore = roundsWon,
            summaryAr = if (bestBottomTarget != null) {
                "تم إيجاد الرمز المتطابق بدقة ${(bestRawSim * 100).toInt()}%"
            } else {
                "مسح الدائرتين (${topIcons.size} / ${botIcons.size})..."
            },
            summaryEn = if (bestBottomTarget != null) {
                "Matched icon at ${(bestRawSim * 100).toInt()}%"
            } else {
                "Scanning circles (${topIcons.size} / ${botIcons.size})..."
            },
            confidence = bestRawSim
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        val target = bestBottomTarget ?: return emptyList()
        return listOf(
            LegalMove(
                id = "similarity_tap_match",
                labelAr = "نقر الرمز المتطابق فوراً",
                labelEn = "Tap matching icon immediately",
                action = TouchAction.Tap(
                    target = target,
                    holdDurationMs = 20L,
                    descriptionAr = "نقر الأيقونة المتشابهة",
                    descriptionEn = "Tap matching icon"
                )
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> =
        legalMoves.map {
            ScoredMove(it, (bestMatchConfidence * 100.0), "تطابق HSV وحلقات دائرية وتمايز زوجي مقاوم للدوران", "HSV + 3-ring radial + pair margin")
        }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        lastTapTimestampMs = newState.timestampMs
        roundsWon++
        return ActionVerificationResult(true, "تم النقر على الرمز المتطابق (#$roundsWon)", "Tapped matched icon (#$roundsWon)", true)
    }
}
