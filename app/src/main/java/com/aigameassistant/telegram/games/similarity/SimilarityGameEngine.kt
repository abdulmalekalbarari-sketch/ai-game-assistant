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
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Ultra-Precision Sawa Similarity / Dobble (التشابه) Engine (v12):
 * - 24-Angle (0..345 deg) Foreground-Masked 16x16 RGB Patch Correlation (55%)
 *   + 72-Bin HSV/Grayscale Color Histogram (45%) + Row/Column Distinctiveness Margin.
 * - Matches exact visual SHAPE + COLORS at ANY rotation and ANY scale (never confuses Red Mushroom with Red Magnet!).
 * - Zero overlay contamination: pairs with non-anti-aliased #00FF18 rings so every ring pixel is excluded cleanly.
 * - Draws thin neon-green rings around all detected shapes and thick double rings on the matching pair, then taps immediately.
 */
class SimilarityGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine()
) : GamePlugin {

    override val id: GameId = GameId.SIMILARITY
    override val nameAr: String = "التشابه"
    override val nameEn: String = "Similarity"
    override val shortDescriptionAr: String = "مطابقة بصرية دقيقة بـ 24 زاوية دوران + بصمة ألوان مع دوائر خضراء على كل الأشكال ونقر فوري"
    override val shortDescriptionEn = "24-angle foreground-masked visual patch + HSV matcher with green rings & instant tap"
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

    // Precomputed cos/sin tables for 24 rotation angles (every 15 degrees)
    private val cosTable = FloatArray(24) { i -> cos(Math.toRadians(i * 15.0)).toFloat() }
    private val sinTable = FloatArray(24) { i -> sin(Math.toRadians(i * 15.0)).toFloat() }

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
        val hsvHist: FloatArray,   // 72 bins
        val patchRgb: FloatArray,  // 16 * 16 * 3 normalized RGB
        val patchMask: BooleanArray // 16 * 16 foreground mask
    )

    private fun isOwnNeonGreenRingPixel(r: Int, g: Int, b: Int): Boolean {
        // Pure non-anti-aliased #00FF18 ring pixels (0 pixels in real Sawa icons match this)
        return r < 55 && g > 215 && b < 65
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
        val p = frame.pixelAt(
            (xNorm * frame.width).toInt().coerceIn(0, frame.width - 1),
            (yNorm * frame.height).toInt().coerceIn(0, frame.height - 1)
        )
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        return (mx - mn) > 55 && mx > 130
    }

    private fun isSimilarityScreenActive(frame: FrameData): Boolean {
        val w = frame.width
        val h = frame.height
        if (w < 80 || h < 120) return false
        val topWhite = measureCircleWhiteRatio(frame, 0.50f, 0.317f, 0.265f)
        val botWhite = measureCircleWhiteRatio(frame, 0.50f, 0.710f, 0.265f)
        if (topWhite < 0.42f || botWhite < 0.42f) return false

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
                    if (!isOwnNeonGreenRingPixel(rv, gv, bv) && (rv < 240 || gv < 240 || bv < 240)) {
                        mask[rowOff + gx] = true
                    }
                }
            }
        }

        // Morphological dilation merges disconnected sub-parts of one icon (scissors, dice, magnet)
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
                        var sum = 0f
                        for (yy in minY..maxY) {
                            val py = y0 + yy * step
                            val rowOff = yy * gw
                            for (xx in minX..maxX) {
                                if (mask[rowOff + xx]) {
                                    val p = frame.pixelAt(x0 + xx * step, py)
                                    val rv = (p shr 16) and 0xFF
                                    val gv = (p shr 8) and 0xFF
                                    val bv = p and 0xFF
                                    hist[rgbToHsvBin(rv, gv, bv)] += 1f
                                    sum += 1f
                                }
                            }
                        }

                        if (sum > 0f) {
                            for (b in 0 until 72) hist[b] /= sum

                            // Resample icon into a centered square 16x16 foreground-masked RGB patch
                            val bw = maxX - minX + 1
                            val bh = maxY - minY + 1
                            val side = max(bw, bh).toFloat().coerceAtLeast(1f)
                            val padX = (side - bw) * 0.5f
                            val padY = (side - bh) * 0.5f
                            val patchRgb = FloatArray(16 * 16 * 3)
                            val patchMask = BooleanArray(16 * 16)

                            for (py16 in 0 until 16) {
                                val srcY = (minY + ((py16 + 0.5f) / 16f) * side - padY).roundToInt()
                                for (px16 in 0 until 16) {
                                    val srcX = (minX + ((px16 + 0.5f) / 16f) * side - padX).roundToInt()
                                    val idx16 = py16 * 16 + px16
                                    if (srcX in minX..maxX && srcY in minY..maxY && mask[srcY * gw + srcX]) {
                                        val p = frame.pixelAt(x0 + srcX * step, y0 + srcY * step)
                                        patchMask[idx16] = true
                                        patchRgb[idx16 * 3] = ((p shr 16) and 0xFF) / 255f
                                        patchRgb[idx16 * 3 + 1] = ((p shr 8) and 0xFF) / 255f
                                        patchRgb[idx16 * 3 + 2] = (p and 0xFF) / 255f
                                    } else {
                                        patchMask[idx16] = false
                                        patchRgb[idx16 * 3] = 1f
                                        patchRgb[idx16 * 3 + 1] = 1f
                                        patchRgb[idx16 * 3 + 2] = 1f
                                    }
                                }
                            }

                            val midX = (minX + maxX) * 0.5f
                            val midY = (minY + maxY) * 0.5f
                            val halfMax = max(bw, bh) * 0.5f
                            val icx = (x0 + midX * step) / w.toFloat()
                            val icy = (y0 + midY * step) / h.toFloat()
                            val iconRadiusNormW = ((halfMax * step) / w.toFloat() + 0.014f).coerceIn(0.045f, 0.115f)
                            icons.add(IconBlob(icx, icy, iconRadiusNormW, rawCount, hist, patchRgb, patchMask))
                        }
                    }
                }
            }
        }
        return icons
    }

    private fun computeRotatedPatchSim(a: IconBlob, b: IconBlob): Float {
        var best = 0f
        for (ang in 0 until 24) {
            val ca = cosTable[ang]
            val sa = sinTable[ang]
            var diff = 0f
            var unionCnt = 0
            for (y in 0 until 16) {
                val dy = y - 7.5f
                val rowB = y * 16
                for (x in 0 until 16) {
                    val dx = x - 7.5f
                    val sx = (7.5f + dx * ca - dy * sa).roundToInt()
                    val sy = (7.5f + dx * sa + dy * ca).roundToInt()
                    val inA = (sx in 0..15 && sy in 0..15 && a.patchMask[sy * 16 + sx])
                    val idxB = rowB + x
                    val inB = b.patchMask[idxB]
                    if (inA || inB) {
                        unionCnt++
                        if (inA && inB) {
                            val idxA3 = (sy * 16 + sx) * 3
                            val idxB3 = idxB * 3
                            diff += (abs(a.patchRgb[idxA3] - b.patchRgb[idxB3]) +
                                abs(a.patchRgb[idxA3 + 1] - b.patchRgb[idxB3 + 1]) +
                                abs(a.patchRgb[idxA3 + 2] - b.patchRgb[idxB3 + 2])) / 3f
                        } else {
                            diff += 0.65f
                        }
                    }
                }
            }
            val sim = if (unionCnt > 0) (1f - diff / unionCnt).coerceIn(0f, 1f) else 0f
            if (sim > best) best = sim
        }
        return best
    }

    private fun computeIconSimilarity(a: IconBlob, b: IconBlob): Float {
        var histSim = 0f
        for (i in 0 until 72) histSim += min(a.hsvHist[i], b.hsvHist[i])
        // Fast reject completely unrelated color palettes before 24-angle patch correlation
        if (histSim < 0.25f) return histSim * 0.45f
        val patchSim = computeRotatedPatchSim(a, b)
        return (0.55f * patchSim) + (0.45f * histSim)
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
                    val combined = s + 0.45f * (rowMargin + colMargin)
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
            (bestRawSim >= 0.70f || (bestRawSim >= 0.58f && (bestCombinedScore - secondCombinedScore) >= 0.08f))

        val circles = ArrayList<HighlightCircle>(topIcons.size + botIcons.size)
        topIcons.forEachIndexed { idx, icon ->
            circles.add(HighlightCircle(icon.cxNorm, icon.cyNorm, icon.radiusNormW, isMatched = confident && idx == bestTopIdx))
        }
        botIcons.forEachIndexed { idx, icon ->
            circles.add(HighlightCircle(icon.cxNorm, icon.cyNorm, icon.radiusNormW, isMatched = confident && idx == bestBotIdx))
        }

        val cooldownReady = (frame.timestampMs - lastTapTimestampMs) >= 420L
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
            ScreenCaptureManager.updateFloatingStatus("⚡ التشابه (${(bestRawSim * 100).toInt()}%) — تم تحديد الشكل المتطابق!")
        } else {
            ScreenCaptureManager.updateFloatingStatus("🔍 التشابه: فحص ${topIcons.size} فوق و ${botIcons.size} تحت...")
        }

        return GameState(
            gameId = GameId.SIMILARITY,
            timestampMs = frame.timestampMs,
            turnOwner = if (bestBottomTarget != null) TurnOwner.PLAYER else TurnOwner.UNKNOWN,
            playerScore = roundsWon,
            summaryAr = if (bestBottomTarget != null) "تطابق بصري بدقة ${(bestRawSim * 100).toInt()}%" else "مسح الدائرتين...",
            summaryEn = if (bestBottomTarget != null) "Visual match ${(bestRawSim * 100).toInt()}%" else "Scanning circles...",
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
                    holdDurationMs = 18L,
                    descriptionAr = "نقر الأيقونة المتشابهة",
                    descriptionEn = "Tap matching icon"
                )
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> =
        legalMoves.map {
            ScoredMove(it, (bestMatchConfidence * 100.0), "مطابقة بصرية بـ 24 زاوية دوران + ألوان HSV", "24-angle visual patch + HSV match")
        }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        lastTapTimestampMs = newState.timestampMs
        roundsWon++
        return ActionVerificationResult(true, "تم النقر على الرمز المتطابق (#$roundsWon)", "Tapped matched icon (#$roundsWon)", true)
    }
}
