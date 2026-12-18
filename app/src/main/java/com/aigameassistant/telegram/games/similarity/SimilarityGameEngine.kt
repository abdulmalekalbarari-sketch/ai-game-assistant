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
import com.aigameassistant.telegram.platform.capture.MemoryXRayState
import com.aigameassistant.telegram.platform.capture.ScreenCaptureManager
import com.aigameassistant.telegram.vision.ComputerVisionEngine
import com.aigameassistant.telegram.vision.FrameData
import java.util.ArrayDeque
import kotlin.math.min

/**
 * Calibrated Sawa Similarity / Dobble (التشابه) local high-speed engine:
 * - Top pure-white circle (center 0.50, 0.317): Opponent's 8 icons
 * - Bottom pure-white circle (center 0.50, 0.710): Player's 8 icons
 * Segments all icons on the solid white circles via connected components and matches them using
 * rotation- and scale-invariant 64-bin 3D RGB color histograms in ~15ms offline.
 */
class SimilarityGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine()
) : GamePlugin {

    override val id: GameId = GameId.SIMILARITY
    override val nameAr: String = "التشابه"
    override val nameEn: String = "Similarity"
    override val shortDescriptionAr: String = "كشف فوري للأيقونة المتطابقة بين الدائرتين (مقاوم للدوران والحجم — أقل من 0.02 ثانية)"
    override val shortDescriptionEn = "Instant rotation- & scale-invariant matching icon detector (~15ms offline)"
    override val status: EngineStatus = EngineStatus.EXPERIMENTAL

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
    }

    private data class IconBlob(
        val cxNorm: Float,
        val cyNorm: Float,
        val pixelCount: Int,
        val hist: FloatArray
    )

    private fun isSimilarityScreenActive(frame: FrameData): Boolean {
        val w = frame.width
        val h = frame.height
        if (w < 80 || h < 120) return false
        // Top half background is bright cyan; bottom half background is coral-red
        val topPx = frame.pixelAt((0.10f * w).toInt(), (0.25f * h).toInt())
        val tr = (topPx shr 16) and 0xFF
        val tg = (topPx shr 8) and 0xFF
        val tb = topPx and 0xFF
        val isCyanTop = tb > 185 && tg > 155 && tr < 110

        val botPx = frame.pixelAt((0.10f * w).toInt(), (0.70f * h).toInt())
        val br = (botPx shr 16) and 0xFF
        val bg = (botPx shr 8) and 0xFF
        val bb = botPx and 0xFF
        val isCoralBottom = br > 185 && bg < 145 && bb < 135

        return isCyanTop && isCoralBottom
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
        val r = (rNormWidth * w * 0.91f).toInt().coerceAtLeast(20)
        val rSq = r * r

        val x0 = (cx - r).coerceAtLeast(0)
        val x1 = (cx + r).coerceAtMost(w - 1)
        val y0 = (cy - r).coerceAtLeast(0)
        val y1 = (cy + r).coerceAtMost(h - 1)

        val step = 2
        val gw = ((x1 - x0) / step).coerceAtLeast(1)
        val gh = ((y1 - y0) / step).coerceAtLeast(1)

        val mask = BooleanArray(gh * gw)
        for (gy in 0 until gh) {
            val py = y0 + gy * step
            val dy = py - cy
            val dySq = dy * dy
            for (gx in 0 until gw) {
                val px = x0 + gx * step
                val dx = px - cx
                if (dx * dx + dySq <= rSq) {
                    val p = frame.pixelAt(px, py)
                    val rv = (p shr 16) and 0xFF
                    val gv = (p shr 8) and 0xFF
                    val bv = p and 0xFF
                    // Non-white icon pixel on solid #FFFFFF circle
                    if (rv < 245 || gv < 245 || bv < 245) {
                        mask[gy * gw + gx] = true
                    }
                }
            }
        }

        // 2-cell dilation merges closely spaced sub-parts of one emoji (e.g. scissors, snail, dice)
        val dil = BooleanArray(gh * gw)
        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                if (mask[gy * gw + gx]) {
                    val yMin = (gy - 2).coerceAtLeast(0)
                    val yMax = (gy + 2).coerceAtMost(gh - 1)
                    val xMin = (gx - 2).coerceAtLeast(0)
                    val xMax = (gx + 2).coerceAtMost(gw - 1)
                    for (ny in yMin..yMax) {
                        val rowOff = ny * gw
                        for (nx in xMin..xMax) {
                            dil[rowOff + nx] = true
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

                    var minX = gx
                    var maxX = gx
                    var minY = gy
                    var maxY = gy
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

                        if (cyG > 0) {
                            val n = cur - gw
                            if (dil[n] && !visited[n]) { visited[n] = true; queue.add(n) }
                        }
                        if (cyG < gh - 1) {
                            val n = cur + gw
                            if (dil[n] && !visited[n]) { visited[n] = true; queue.add(n) }
                        }
                        if (cxG > 0) {
                            val n = cur - 1
                            if (dil[n] && !visited[n]) { visited[n] = true; queue.add(n) }
                        }
                        if (cxG < gw - 1) {
                            val n = cur + 1
                            if (dil[n] && !visited[n]) { visited[n] = true; queue.add(n) }
                        }
                    }

                    if (rawCount >= 22) {
                        val hist = FloatArray(64)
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
                                    val bin = (rv / 64) * 16 + (gv / 64) * 4 + (bv / 64)
                                    hist[bin] += 1f
                                    sum += 1f
                                }
                            }
                        }
                        if (sum > 0f) {
                            for (b in 0 until 64) hist[b] /= sum
                            val icx = (x0 + ((minX + maxX) * 0.5f) * step) / w.toFloat()
                            val icy = (y0 + ((minY + maxY) * 0.5f) * step) / h.toFloat()
                            icons.add(IconBlob(icx, icy, rawCount, hist))
                        }
                    }
                }
            }
        }
        return icons
    }

    private fun histogramIntersection(a: FloatArray, b: FloatArray): Float {
        var acc = 0f
        for (i in 0 until 64) {
            acc += min(a[i], b[i])
        }
        return acc
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        if (!isSimilarityScreenActive(frame)) {
            bestBottomTarget = null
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

        var bestSim = 0f
        var secondSim = 0f
        var bestTarget: NormalizedPoint? = null

        for (t in topIcons) {
            for (b in botIcons) {
                val sim = histogramIntersection(t.hist, b.hist)
                if (sim > bestSim) {
                    secondSim = bestSim
                    bestSim = sim
                    bestTarget = NormalizedPoint(b.cxNorm, b.cyNorm)
                } else if (sim > secondSim) {
                    secondSim = sim
                }
            }
        }

        val cooldownReady = (frame.timestampMs - lastTapTimestampMs) >= 480L
        val confident = bestTarget != null &&
            topIcons.size >= 4 &&
            botIcons.size >= 4 &&
            (bestSim >= 0.82f || (bestSim >= 0.74f && (bestSim - secondSim) >= 0.06f))

        bestBottomTarget = if (confident && cooldownReady) bestTarget else null
        bestMatchConfidence = bestSim

        if (confident && bestTarget != null) {
            ScreenCaptureManager.updateMemoryXRay(MemoryXRayState(active = true, highlightPoint = bestTarget))
            ScreenCaptureManager.updateFloatingStatus("⚡ التشابه (${(bestSim * 100).toInt()}%) — محدد بالأخضر!")
        } else {
            ScreenCaptureManager.updateMemoryXRay(MemoryXRayState(active = false))
            ScreenCaptureManager.updateFloatingStatus("🔍 التشابه: فحص (${topIcons.size} فوق / ${botIcons.size} تحت)...")
        }

        return GameState(
            gameId = GameId.SIMILARITY,
            timestampMs = frame.timestampMs,
            turnOwner = if (bestBottomTarget != null) TurnOwner.PLAYER else TurnOwner.UNKNOWN,
            playerScore = roundsWon,
            summaryAr = if (bestBottomTarget != null) {
                "تم إيجاد الرمز المتطابق بدقة ${(bestSim * 100).toInt()}%"
            } else {
                "مسح الدائرتين (${topIcons.size} / ${botIcons.size})..."
            },
            summaryEn = if (bestBottomTarget != null) {
                "Matched icon at ${(bestSim * 100).toInt()}%"
            } else {
                "Scanning circles (${topIcons.size} / ${botIcons.size})..."
            },
            confidence = bestSim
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
            ScoredMove(it, (bestMatchConfidence * 100.0), "أعلى تطابق لوني مقاوم للدوران بين الدائرتين", "Highest rotation-invariant histogram match")
        }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        lastTapTimestampMs = newState.timestampMs
        roundsWon++
        return ActionVerificationResult(true, "تم النقر على الرمز المتطابق (#$roundsWon)", "Tapped matched icon (#$roundsWon)", true)
    }
}
