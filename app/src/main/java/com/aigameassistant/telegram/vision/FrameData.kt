package com.aigameassistant.telegram.vision

import android.graphics.Bitmap
import com.aigameassistant.telegram.domain.model.NormalizedRect
import com.aigameassistant.telegram.domain.model.PixelRect

/**
 * Lightweight, immutable ARGB frame representation.
 * Decoupled from android.graphics.Bitmap so vision and game engines can be unit-tested on JVM
 * while still supporting zero-overhead Bitmap conversion on Android 10 (Galaxy Note 9).
 */
data class FrameData(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
    val timestampMs: Long = System.currentTimeMillis(),
    val rotationDegrees: Int = 0
) {
    init {
        require(width > 0 && height > 0) { "Frame dimensions must be positive" }
        require(pixels.size == width * height) { "Pixel buffer size must equal width * height" }
    }

    fun pixelAt(x: Int, y: Int): Int {
        val cx = x.coerceIn(0, width - 1)
        val cy = y.coerceIn(0, height - 1)
        return pixels[cy * width + cx]
    }

    fun crop(rect: PixelRect): FrameData {
        val left = rect.left.coerceIn(0, width - 1)
        val top = rect.top.coerceIn(0, height - 1)
        val right = rect.right.coerceIn(left + 1, width)
        val bottom = rect.bottom.coerceIn(top + 1, height)
        val cw = right - left
        val ch = bottom - top
        val out = IntArray(cw * ch)
        for (row in 0 until ch) {
            System.arraycopy(pixels, (top + row) * width + left, out, row * cw, cw)
        }
        return FrameData(cw, ch, out, timestampMs, rotationDegrees)
    }

    fun cropNormalized(region: NormalizedRect): FrameData =
        crop(region.toPixelRect(width, height))

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FrameData) return false
        return width == other.width && height == other.height &&
            timestampMs == other.timestampMs && pixels.contentEquals(other.pixels)
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + timestampMs.hashCode()
        result = 31 * result + pixels.contentHashCode()
        return result
    }

    companion object {
        fun fromBitmap(bitmap: Bitmap, timestampMs: Long = System.currentTimeMillis(), rotationDegrees: Int = 0): FrameData {
            val w = bitmap.width
            val h = bitmap.height
            val buf = IntArray(w * h)
            bitmap.getPixels(buf, 0, w, 0, 0, w, h)
            return FrameData(w, h, buf, timestampMs, rotationDegrees)
        }
    }
}
