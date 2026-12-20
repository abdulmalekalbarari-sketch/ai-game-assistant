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
 * Fast, Uncontaminated Sawa Similarity (التشابه) Engine (v13):
 * - NEVER draws 16 permanent rings over the icons (prevents GPU bilinear downscale green-bleed in MediaProjection!).
 * - Draws ONLY the 2 matched icons briefly (280ms) right as it taps, then clears cleanly for the next round.
 * - Ultra-fast (~8ms/frame): 72-bin HSV pre-filter + 12-angle 12x12 foreground-masked patch matcher on top candidates.
 */
class SimilarityGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine()
) : GamePlugin {

    override val id: GameId = GameId.SIMILARITY
    override val nameAr: String = "التشابه"
    override val nameEn: String = "Similarity"
    override val shortDescriptionAr: String = "كشف سريع ودقيق للأيقونة المتطابقة بـ 12 زاوية دوران بدون تداخل بصري"
    override val shortDescriptionEn = "Fast uncontaminated 12-angle visual patch + HSV matcher"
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
    private var lastHighlightMs: Long = 0L
    private var roundsWon: Int = 0
    private var prevConsensusPt: NormalizedPoint? = null
    private var consensusCount: Int = 0

    // 12 rotation angles every 30 degrees (fast & accurate)
    private val cosTable = FloatArray(12) { i -> cos(Math.toRadians(i * 30.0)).toFloat() }
    private val sinTable = FloatArray(12) { i -> sin(Math.toRadians(i * 30.0)).toFloat() }

    override fun resetState() {
        bestBottomTarget = null
        bestMatchConfidence = 0f
        lastTapTimestampMs = 0L
        lastHighlightMs = 0L
        roundsWon = 0
        prevConsensusPt = null
        consensusCount = 0
        ScreenCaptureManager.updateMemoryXRay(MemoryXRayState(active = false))
    }

    private data class IconBlob(
        val cxNorm: Float,
        val cyNorm: Float,
        val radiusNormW: Float,
        val pixelCount: Int,
        val hsvHist: FloatArray,    // 72 bins
        val patchRgb: FloatArray,   // 12 * 12 * 3
        val patchMask: BooleanArray // 12 * 12
    )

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
                    if (rv > 235 && gv > 235 && bv > 235) white++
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

    private data class CircleBounds(val cxNorm: Float, val cyNorm: Float, val rNormW: Float)

    /** Dynamically locates a white game circle in [yStart..yEnd] so Note 9 aspect ratio never clips the black border! */
    private fun findWhiteCircle(frame: FrameData, yStartNorm: Float, yEndNorm: Float, fallbackCy: Float): CircleBounds {
        val w = frame.width
        val h = frame.height
        val x0 = (0.18f * w).toInt()
        val x1 = (0.82f * w).toInt()
        val y0 = (yStartNorm * h).toInt().coerceIn(0, h - 1)
        val y1 = (yEndNorm * h).toInt().coerceIn(y0 + 1, h - 1)
        var minX = x1; var maxX = x0; var minY = y1; var maxY = y0
        var hits = 0
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val p = frame.pixelAt(x, y)
                val rv = (p shr 16) and 0xFF
                val gv = (p shr 8) and 0xFF
                val bv = p and 0xFF
                if (rv > 240 && gv > 240 && bv > 240) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    hits++
                }
                x += 4
            }
            y += 4
        }
        val bw = maxX - minX
        val bh = maxY - minY
        if (hits >= 80 && bw > w * 0.36f && bh > w * 0.36f) {
            val cx = ((minX + maxX) * 0.5f) / w
            val cy = ((minY + maxY) * 0.5f) / h
            val rNormW = (min(bw, bh) * 0.485f / w).coerceIn(0.20f, 0.30f)
            return CircleBounds(cx, cy, rNormW)
        }
        return CircleBounds(0.50f, fallbackCy, 0.255f)
    }

    private fun isSimilarityScreenActive(frame: FrameData): Boolean {
        if (frame.width < 80 || frame.height < 120) return false
        val topWhite = measureCircleWhiteRatio(frame, 0.50f, 0.317f, 0.265f)
        val botWhite = measureCircleWhiteRatio(frame, 0.50f, 0.710f, 0.265f)
        if (topWhite < 0.45f || botWhite < 0.45f) return false
        val topBg = isColoredBackground(frame, 0.07f, 0.32f) || isColoredBackground(frame, 0.93f, 0.32f)
        val botBg = isColoredBackground(frame, 0.07f, 0.71f) || isColoredBackground(frame, 0.93f, 0.71f)
        return topBg && botBg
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

        // step = 2 with dilRad = 1 is fast (~2ms) and NEVER merges two adjacent icons!
        val step = 2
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
                    if (rv < 238 || gv < 238 || bv < 238) {
                        mask[rowOff + gx] = true
                    }
                }
            }
        }

        // Tight 1-cell dilation keeps neighboring icons separated cleanly
        val dil = BooleanArray(gh * gw)
        for (gy in 0 until gh) {
            val rowOff = gy * gw
            for (gx in 0 until gw) {
                if (mask[rowOff + gx]) {
                    val yMin = (gy - 1).coerceAtLeast(0)
                    val yMax = (gy + 1).coerceAtMost(gh - 1)
                    val xMin = (gx - 1).coerceAtLeast(0)
                    val xMax = (gx + 1).coerceAtMost(gw - 1)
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

                    if (rawCount >= 24) {
                        val hist = FloatArray(72)
                        var sum = 0f
                        for (yy in minY..maxY) {
                            val py = y0 + yy * step
                            val rowOff = yy * gw
                            for (xx in minX..maxX) {
                                if (mask[rowOff + xx]) {
                                    val p = frame.pixelAt(x0 + xx * step, py)
                                    hist[rgbToHsvBin((p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF)] += 1f
                                    sum += 1f
                                }
                            }
                        }

                        if (sum > 0f) {
                            for (b in 0 until 72) hist[b] /= sum

                            val bw = maxX - minX + 1
                            val bh = maxY - minY + 1
                            val side = max(bw, bh).toFloat().coerceAtLeast(1f)
                            val padX = (side - bw) * 0.5f
                            val padY = (side - bh) * 0.5f
                            val patchRgb = FloatArray(12 * 12 * 3)
                            val patchMask = BooleanArray(12 * 12)

                            for (py12 in 0 until 12) {
                                val srcY = (minY + ((py12 + 0.5f) / 12f) * side - padY).roundToInt()
                                for (px12 in 0 until 12) {
                                    val srcX = (minX + ((px12 + 0.5f) / 12f) * side - padX).roundToInt()
                                    val idx12 = py12 * 12 + px12
                                    if (srcX in minX..maxX && srcY in minY..maxY && mask[srcY * gw + srcX]) {
                                        val p = frame.pixelAt(x0 + srcX * step, y0 + srcY * step)
                                        patchMask[idx12] = true
                                        patchRgb[idx12 * 3] = ((p shr 16) and 0xFF) / 255f
                                        patchRgb[idx12 * 3 + 1] = ((p shr 8) and 0xFF) / 255f
                                        patchRgb[idx12 * 3 + 2] = (p and 0xFF) / 255f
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
        for (ang in 0 until 12) {
            val ca = cosTable[ang]
            val sa = sinTable[ang]
            var diff = 0f
            var unionCnt = 0
            for (y in 0 until 12) {
                val dy = y - 5.5f
                val rowB = y * 12
                for (x in 0 until 12) {
                    val dx = x - 5.5f
                    val sx = (5.5f + dx * ca - dy * sa).roundToInt()
                    val sy = (5.5f + dx * sa + dy * ca).roundToInt()
                    val inA = (sx in 0..11 && sy in 0..11 && a.patchMask[sy * 12 + sx])
                    val idxB = rowB + x
                    val inB = b.patchMask[idxB]
                    if (inA || inB) {
                        unionCnt++
                        if (inA && inB) {
                            val idxA3 = (sy * 12 + sx) * 3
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

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        // Auto-clear previous green highlight after 280ms so the next frame is 100% clean!
        if (lastHighlightMs > 0L && (frame.timestampMs - lastHighlightMs) > 280L) {
            lastHighlightMs = 0L
            ScreenCaptureManager.updateMemoryXRay(MemoryXRayState(active = false))
        }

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
                summaryEn = "Waiting for Similarity screen...",
                confidence = 0.2f
            )
        }

        // Wait 340ms after a tap so we NEVER scan during the post-tap yellow-ring fade animation!
        if (lastTapTimestampMs > 0L && (frame.timestampMs - lastTapTimestampMs) < 340L) {
            bestBottomTarget = null
            return GameState(
                gameId = GameId.SIMILARITY,
                timestampMs = frame.timestampMs,
                turnOwner = TurnOwner.UNKNOWN,
                playerScore = roundsWon,
                summaryAr = "انتقال للجولة التالية...",
                summaryEn = "Transitioning to next round...",
                confidence = 0.5f
            )
        }

        val topCircle = findWhiteCircle(frame, 0.14f, 0.48f, 0.317f)
        val botCircle = findWhiteCircle(frame, 0.54f, 0.88f, 0.710f)
        val topIcons = extractIconsFromCircle(frame, topCircle.cxNorm, topCircle.cyNorm, topCircle.rNormW)
        val botIcons = extractIconsFromCircle(frame, botCircle.cxNorm, botCircle.cyNorm, botCircle.rNormW)

        var bestTopIdx = -1
        var bestBotIdx = -1
        var bestRawSim = 0f
        var secondRawSim = 0f

        if (topIcons.size in 5..10 && botIcons.size in 5..10) {
            // Step 1: Fast HSV color histogram filter across all pairs
            val candidates = ArrayList<Triple<Int, Int, Float>>(topIcons.size * botIcons.size)
            for (ti in topIcons.indices) {
                for (bi in botIcons.indices) {
                    var hSim = 0f
                    val ha = topIcons[ti].hsvHist
                    val hb = botIcons[bi].hsvHist
                    for (k in 0 until 72) hSim += min(ha[k], hb[k])
                    candidates.add(Triple(ti, bi, hSim))
                }
            }
            candidates.sortByDescending { it.third }

            // Step 2: Run 12-angle visual patch correlation ONLY on top 10 color candidates (~3ms total!)
            val topK = min(10, candidates.size)
            for (cIdx in 0 until topK) {
                val (ti, bi, hSim) = candidates[cIdx]
                val pSim = computeRotatedPatchSim(topIcons[ti], botIcons[bi])
                val combined = (0.55f * pSim) + (0.45f * hSim)
                if (combined > bestRawSim) {
                    secondRawSim = bestRawSim
                    bestRawSim = combined
                    bestTopIdx = ti
                    bestBotIdx = bi
                } else if (combined > secondRawSim) {
                    secondRawSim = combined
                }
            }
        }

        val margin = bestRawSim - secondRawSim
        val strongMatch = bestTopIdx >= 0 && bestBotIdx >= 0 &&
            (bestRawSim >= 0.80f || (bestRawSim >= 0.72f && margin >= 0.085f))

        val candidatePt = if (strongMatch) NormalizedPoint(botIcons[bestBotIdx].cxNorm, botIcons[bestBotIdx].cyNorm) else null
        if (candidatePt != null) {
            val prev = prevConsensusPt
            if (prev != null && abs(prev.x - candidatePt.x) < 0.04f && abs(prev.y - candidatePt.y) < 0.04f) {
                consensusCount++
            } else {
                prevConsensusPt = candidatePt
                consensusCount = 1
            }
        } else {
            prevConsensusPt = null
            consensusCount = 0
        }

        // Only auto-tap after 2-frame consensus (zero penalty taps during animations or uncertain frames!)
        val readyToTap = candidatePt != null && consensusCount >= 2
        bestBottomTarget = if (readyToTap) candidatePt else null
        bestMatchConfidence = bestRawSim

        if (readyToTap && candidatePt != null) {
            lastHighlightMs = frame.timestampMs
            val pairCircles = listOf(
                HighlightCircle(topIcons[bestTopIdx].cxNorm, topIcons[bestTopIdx].cyNorm, topIcons[bestTopIdx].radiusNormW, isMatched = true),
                HighlightCircle(botIcons[bestBotIdx].cxNorm, botIcons[bestBotIdx].cyNorm, botIcons[bestBotIdx].radiusNormW, isMatched = true)
            )
            ScreenCaptureManager.updateMemoryXRay(MemoryXRayState(active = true, highlightCircles = pairCircles))
            ScreenCaptureManager.updateFloatingStatus("⚡ التشابه (${(bestRawSim * 100).toInt()}%) — تطابق مؤكد!")
        } else {
            ScreenCaptureManager.updateFloatingStatus("🔍 التشابه: فحص (${topIcons.size} / ${botIcons.size}) — ثقة ${(bestRawSim * 100).toInt()}%")
        }

        return GameState(
            gameId = GameId.SIMILARITY,
            timestampMs = frame.timestampMs,
            turnOwner = if (bestBottomTarget != null) TurnOwner.PLAYER else TurnOwner.UNKNOWN,
            playerScore = roundsWon,
            summaryAr = if (bestBottomTarget != null) "تطابق ${(bestRawSim * 100).toInt()}%" else "مسح الدائرتين...",
            summaryEn = if (bestBottomTarget != null) "Matched ${(bestRawSim * 100).toInt()}%" else "Scanning...",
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
                action = TouchAction.Tap(target, 18L, "نقر الأيقونة المتشابهة", "Tap matching icon")
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> =
        legalMoves.map { ScoredMove(it, (bestMatchConfidence * 100.0), "مطابقة سريعة بـ 12 زاوية + ألوان", "Fast 12-angle + HSV match") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        lastTapTimestampMs = newState.timestampMs
        prevConsensusPt = null
        consensusCount = 0
        roundsWon++
        return ActionVerificationResult(true, "تم النقر على المتطابق (#$roundsWon)", "Tapped match (#$roundsWon)", true)
    }
}
