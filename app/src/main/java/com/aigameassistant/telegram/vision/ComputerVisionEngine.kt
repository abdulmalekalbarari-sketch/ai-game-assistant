package com.aigameassistant.telegram.vision

import com.aigameassistant.telegram.domain.model.NormalizedRect
import com.aigameassistant.telegram.domain.model.PixelRect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Compact visual fingerprint combining structural perceptual dHash (64-bit)
 * and a quantized 48-bin RGB color histogram.
 * Robust to slight Telegram WebView compression, animation scale jitter, and brightness shifts.
 */
data class VisualSignature(
    val dHash: Long,
    val colorHistogram: FloatArray,
    val meanLuminance: Float,
    val luminanceStdDev: Float
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VisualSignature) return false
        return dHash == other.dHash &&
            meanLuminance == other.meanLuminance &&
            luminanceStdDev == other.luminanceStdDev &&
            colorHistogram.contentEquals(other.colorHistogram)
    }

    override fun hashCode(): Int {
        var result = dHash.hashCode()
        result = 31 * result + colorHistogram.contentHashCode()
        return result
    }
}

data class MovingObjectEstimate(
    val centerXNormalized: Float,
    val centerYNormalized: Float,
    val widthNormalized: Float,
    val motionMagnitude: Float
)

enum class DominantColor {
    RED, YELLOW, GREEN, BLUE, DARK, WHITE, NEUTRAL
}

/**
 * Local, allocation-conscious Computer Vision subsystem optimized for Samsung Galaxy Note 9 (API 29).
 * Operates exclusively on cropped game regions (ROIs) to avoid unnecessary full-screen scanning.
 */
class ComputerVisionEngine {

    /**
     * Computes fast sampled Mean Absolute Difference (0f..1f) between two same-sized frames.
     * Used to skip redundant processing when the game screen has not changed.
     */
    fun computeFrameDifference(previous: FrameData, current: FrameData, stride: Int = 6): Float {
        if (previous.width != current.width || previous.height != current.height) return 1f
        val step = stride.coerceAtLeast(1)
        var totalDiff = 0L
        var samples = 0L
        var y = 0
        while (y < current.height) {
            val rowOffset = y * current.width
            var x = 0
            while (x < current.width) {
                val p1 = previous.pixels[rowOffset + x]
                val p2 = current.pixels[rowOffset + x]
                val dr = abs(((p1 shr 16) and 0xFF) - ((p2 shr 16) and 0xFF))
                val dg = abs(((p1 shr 8) and 0xFF) - ((p2 shr 8) and 0xFF))
                val db = abs((p1 and 0xFF) - (p2 and 0xFF))
                totalDiff += (dr + dg + db)
                samples++
                x += step
            }
            y += step
        }
        if (samples == 0L) return 0f
        return (totalDiff.toFloat() / (samples * 3f * 255f)).coerceIn(0f, 1f)
    }

    /**
     * Extracts a 64-bit difference hash (9x8 grayscale grid) + 48-bin RGB histogram + luminance stats.
     */
    fun extractSignature(region: FrameData): VisualSignature {
        val gridW = 9
        val gridH = 8
        val gray = FloatArray(gridW * gridH)

        for (gy in 0 until gridH) {
            val y0 = (gy * region.height) / gridH
            val y1 = max(y0 + 1, ((gy + 1) * region.height) / gridH)
            for (gx in 0 until gridW) {
                val x0 = (gx * region.width) / gridW
                val x1 = max(x0 + 1, ((gx + 1) * region.width) / gridW)
                var sum = 0f
                var count = 0
                for (y in y0 until min(y1, region.height)) {
                    val off = y * region.width
                    for (x in x0 until min(x1, region.width)) {
                        sum += luminance(region.pixels[off + x])
                        count++
                    }
                }
                gray[gy * gridW + gx] = if (count > 0) sum / count else 0f
            }
        }

        var dHash = 0L
        var bit = 0
        for (gy in 0 until gridH) {
            for (gx in 0 until 8) {
                if (gray[gy * gridW + gx] > gray[gy * gridW + gx + 1]) {
                    dHash = dHash or (1L shl bit)
                }
                bit++
            }
        }

        // 16 bins per channel (R, G, B) = 48 floats
        val hist = FloatArray(48)
        var lumSum = 0.0
        var lumSqSum = 0.0
        val sampleStep = max(1, min(region.width, region.height) / 24)
        var totalSamples = 0

        var y = 0
        while (y < region.height) {
            val off = y * region.width
            var x = 0
            while (x < region.width) {
                val p = region.pixels[off + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                hist[r ushr 4] += 1f
                hist[16 + (g ushr 4)] += 1f
                hist[32 + (b ushr 4)] += 1f

                val lum = 0.299 * r + 0.587 * g + 0.114 * b
                lumSum += lum
                lumSqSum += lum * lum
                totalSamples++
                x += sampleStep
            }
            y += sampleStep
        }

        if (totalSamples > 0) {
            val inv = 1f / totalSamples.toFloat()
            for (i in hist.indices) hist[i] *= inv
        }

        val meanLum = if (totalSamples > 0) (lumSum / totalSamples).toFloat() else 0f
        val variance = if (totalSamples > 0) {
            max(0.0, (lumSqSum / totalSamples) - meanLum * meanLum)
        } else 0.0

        return VisualSignature(
            dHash = dHash,
            colorHistogram = hist,
            meanLuminance = meanLum,
            luminanceStdDev = sqrt(variance).toFloat()
        )
    }

    /**
     * Computes hybrid visual similarity in (0.0..1.0).
     * Combines structural dHash similarity (45%) and color histogram cosine similarity (55%).
     */
    fun computeSimilarity(a: VisualSignature, b: VisualSignature): Float {
        val hamming = java.lang.Long.bitCount(a.dHash xor b.dHash)
        val hashSim = 1f - (hamming / 64f)

        var dot = 0f
        var normA = 0f
        var normB = 0f
        for (i in a.colorHistogram.indices) {
            val va = a.colorHistogram[i]
            val vb = b.colorHistogram[i]
            dot += va * vb
            normA += va * va
            normB += vb * vb
        }
        val denom = sqrt(normA) * sqrt(normB)
        val colorSim = if (denom > 1e-6f) (dot / denom).coerceIn(0f, 1f) else 0f

        return (0.45f * hashSim + 0.55f * colorSim).coerceIn(0f, 1f)
    }

    /**
     * Slices a calibrated board region into rows x columns cell PixelRects with inner padding
     * to exclude card borders and rounded-corner shadows.
     */
    fun computeGridCells(
        screenWidth: Int,
        screenHeight: Int,
        boardRegion: NormalizedRect,
        columns: Int,
        rows: Int,
        paddingRatio: Float = 0.12f
    ): List<PixelRect> {
        val boardPx = boardRegion.toPixelRect(screenWidth, screenHeight)
        val cellW = boardPx.width.toFloat() / columns
        val cellH = boardPx.height.toFloat() / rows
        val padX = (cellW * paddingRatio).toInt()
        val padY = (cellH * paddingRatio).toInt()

        val cells = ArrayList<PixelRect>(rows * columns)
        for (r in 0 until rows) {
            for (c in 0 until columns) {
                val left = (boardPx.left + c * cellW).toInt() + padX
                val top = (boardPx.top + r * cellH).toInt() + padY
                val right = (boardPx.left + (c + 1) * cellW).toInt() - padX
                val bottom = (boardPx.top + (r + 1) * cellH).toInt() - padY
                cells.add(
                    PixelRect(
                        left = left.coerceIn(0, screenWidth - 1),
                        top = top.coerceIn(0, screenHeight - 1),
                        right = right.coerceIn(left + 1, screenWidth),
                        bottom = bottom.coerceIn(top + 1, screenHeight)
                    )
                )
            }
        }
        return cells
    }

    /**
     * Detects the dominant game color inside a region (used by UNO & Ludo engines).
     */
    fun detectDominantColor(region: FrameData): DominantColor {
        var redVotes = 0
        var yellowVotes = 0
        var greenVotes = 0
        var blueVotes = 0
        var darkVotes = 0
        var whiteVotes = 0

        val step = max(1, min(region.width, region.height) / 16)
        var y = 0
        while (y < region.height) {
            val off = y * region.width
            var x = 0
            while (x < region.width) {
                val p = region.pixels[off + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val sat = if (maxC == 0) 0f else (maxC - minC).toFloat() / maxC.toFloat()

                when {
                    maxC < 48 -> darkVotes++
                    minC > 215 && sat < 0.15f -> whiteVotes++
                    sat >= 0.30f -> {
                        val hue = rgbToHue(r, g, b, maxC, minC)
                        when {
                            hue < 25f || hue >= 335f -> redVotes++
                            hue in 25f..75f -> yellowVotes++
                            hue in 75f..165f -> greenVotes++
                            hue in 180f..260f -> blueVotes++
                        }
                    }
                }
                x += step
            }
            y += step
        }

        val candidates = listOf(
            DominantColor.RED to redVotes,
            DominantColor.YELLOW to yellowVotes,
            DominantColor.GREEN to greenVotes,
            DominantColor.BLUE to blueVotes,
            DominantColor.DARK to darkVotes,
            DominantColor.WHITE to whiteVotes
        )
        val best = candidates.maxByOrNull { it.second }
        return if (best != null && best.second > 0) best.first else DominantColor.NEUTRAL
    }

    /**
     * Detects moving object horizontal centroid by diffing consecutive frames inside a game ROI.
     * Used by Tower and Ninja engines.
     */
    fun detectMovingObject(previous: FrameData, current: FrameData, diffThreshold: Int = 32): MovingObjectEstimate? {
        if (previous.width != current.width || previous.height != current.height) return null
        var sumX = 0L
        var sumY = 0L
        var minX = current.width
        var maxX = 0
        var count = 0

        val step = max(1, min(current.width, current.height) / 48)
        var y = 0
        while (y < current.height) {
            val off = y * current.width
            var x = 0
            while (x < current.width) {
                val p1 = previous.pixels[off + x]
                val p2 = current.pixels[off + x]
                val diff = abs(((p1 shr 16) and 0xFF) - ((p2 shr 16) and 0xFF)) +
                    abs(((p1 shr 8) and 0xFF) - ((p2 shr 8) and 0xFF)) +
                    abs((p1 and 0xFF) - (p2 and 0xFF))
                if (diff > diffThreshold * 3) {
                    sumX += x
                    sumY += y
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    count++
                }
                x += step
            }
            y += step
        }

        if (count < 4) return null
        val cx = (sumX.toFloat() / count) / current.width
        val cy = (sumY.toFloat() / count) / current.height
        val wNorm = ((maxX - minX).toFloat() / current.width).coerceIn(0.02f, 1f)
        val mag = (count.toFloat() / ((current.width / step) * (current.height / step)).coerceAtLeast(1))
        return MovingObjectEstimate(cx, cy, wNorm, mag)
    }

    /**
     * Scans a cropped game screen for high-contrast rectangular interactive button/card clusters
     * (used by Game Discovery mode for unknown games).
     */
    fun detectCandidateInteractiveZones(
        frame: FrameData,
        boardRegion: NormalizedRect,
        cols: Int = 4,
        rows: Int = 5
    ): List<NormalizedRect> {
        val cells = computeGridCells(frame.width, frame.height, boardRegion, cols, rows, 0.08f)
        val zones = mutableListOf<NormalizedRect>()
        for (cell in cells) {
            val sig = extractSignature(frame.crop(cell))
            if (sig.luminanceStdDev >= 24f) {
                zones.add(
                    NormalizedRect(
                        left = cell.left.toFloat() / frame.width,
                        top = cell.top.toFloat() / frame.height,
                        right = cell.right.toFloat() / frame.width,
                        bottom = cell.bottom.toFloat() / frame.height
                    )
                )
            }
        }
        return zones
    }

    private fun luminance(argb: Int): Float {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return 0.299f * r + 0.587f * g + 0.114f * b
    }

    private fun rgbToHue(r: Int, g: Int, b: Int, maxC: Int, minC: Int): Float {
        val delta = (maxC - minC).toFloat()
        if (delta == 0f) return 0f
        val h = when (maxC) {
            r -> ((g - b) / delta) % 6f
            g -> ((b - r) / delta) + 2f
            else -> ((r - g) / delta) + 4f
        } * 60f
        return if (h < 0f) h + 360f else h
    }
}
