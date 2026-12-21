package com.aigameassistant.telegram.games.catalog

import android.graphics.Bitmap
import android.graphics.Matrix
import com.aigameassistant.telegram.domain.model.ActionVerificationResult
import com.aigameassistant.telegram.platform.capture.HighlightCircle
import com.aigameassistant.telegram.platform.capture.MemoryXRayState
import com.aigameassistant.telegram.platform.capture.ScreenCaptureManager
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit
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
import kotlin.random.Random

/** تسلق (Climb) — Source-Calibrated Wall-Aware Jump Avoidance (v16) */
class ClimbGameEngine(private val vision: ComputerVisionEngine = ComputerVisionEngine()) : GamePlugin {
    override val id = GameId.CLIMB
    override val nameAr = "تسلق"
    override val nameEn = "Climb"
    override val shortDescriptionAr = "القفز الفوري بين الحائطين لتجنب الصناديق والمسامير وسهام الثلج (65ms)"
    override val shortDescriptionEn = "65ms wall-aware obstacle & spike jump avoidance"
    override val status = EngineStatus.IMPLEMENTED
    override val defaultCalibration = CalibrationProfile(GameId.CLIMB, NormalizedRect(0.10f, 0.18f, 0.90f, 0.82f), 2, 4)

    private var onLeftWall = true
    private var shouldJump = false
    private var lastJumpMs = 0L

    override fun resetState() {
        onLeftWall = true
        shouldJump = false
        lastJumpMs = 0L
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        if (lastJumpMs > 0L && (frame.timestampMs - lastJumpMs) < 160L) {
            shouldJump = false
            return GameState(id, frame.timestampMs, TurnOwner.UNKNOWN, summaryAr = "قفز للحائط المقابل...", summaryEn = "Mid-jump...", confidence = 0.80f)
        }
        val activeZone = if (onLeftWall) NormalizedRect(0.11f, 0.34f, 0.40f, 0.54f) else NormalizedRect(0.60f, 0.34f, 0.89f, 0.54f)
        val sig = vision.extractSignature(frame.cropNormalized(activeZone))
        shouldJump = sig.luminanceStdDev > 38f
        ScreenCaptureManager.updateFloatingStatus(
            if (shouldJump) "⚡ تسلق: عائق قادم — قفز فوري!" else "🧗 تسلق: الطريق مفتوح"
        )
        return GameState(
            id, frame.timestampMs,
            turnOwner = if (shouldJump) TurnOwner.PLAYER else TurnOwner.UNKNOWN,
            summaryAr = if (shouldJump) "عائق أمامك — اقفز للحائط المقابل!" else "الطريق مفتوح",
            summaryEn = if (shouldJump) "Obstacle ahead — jump!" else "Clear",
            confidence = if (shouldJump) 0.88f else 0.72f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> =
        if (!shouldJump) emptyList() else listOf(LegalMove("climb_jump", "قفز للحائط المقابل", "Jump wall", TouchAction.Tap(NormalizedPoint(0.5f, 0.75f), 18L, "قفز", "Jump")))

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>) =
        legalMoves.map { ScoredMove(it, 100.0, "تجنب فخ أو صندوق قادم على الحائط الحالي", "Avoid obstacle on current wall") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        onLeftWall = !onLeftWall
        lastJumpMs = System.currentTimeMillis()
        return ActionVerificationResult(true, "تم القفز للحائط المقابل", "Jumped to opposite wall", true)
    }
}

/** شيبس (Chips) — 3x3 tray bomb hiding & eating (3 hearts, 15s timer) */
class ChipsGameEngine : GamePlugin {
    override val id = GameId.CHIPS
    override val nameAr = "شيبس"
    override val nameEn = "Chips"
    override val shortDescriptionAr = "إخفاء 3 قنابل بتوزيع غير متوقع واختيار الشيبس من طبق 3×3 (3 قلوب)"
    override val shortDescriptionEn = "3x3 tray bomb placement & safe eating (3 hearts)"
    override val status = EngineStatus.IMPLEMENTED
    override val defaultCalibration = CalibrationProfile(GameId.CHIPS, NormalizedRect(0.08f, 0.25f, 0.92f, 0.75f), 3, 3)
    private val eaten = mutableSetOf<Int>()
    override fun resetState() { eaten.clear() }
    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile) =
        GameState(id, frame.timestampMs, TurnOwner.PLAYER, summaryAr = "شيبس (3×3) — تم أكل ${eaten.size}/9", summaryEn = "Chips eaten ${eaten.size}/9", confidence = 0.85f)
    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        val br = calibration.boardRegion
        val cw = br.width / 3f
        val ch = br.height / 3f
        return (0 until 9).filter { !eaten.contains(it) }.map { idx ->
            val pt = NormalizedPoint(br.left + ((idx % 3) + 0.5f) * cw, br.top + ((idx / 3) + 0.5f) * ch)
            LegalMove("chip_$idx", "اختيار الشيبس #${idx + 1}", "Pick chip #${idx + 1}", TouchAction.Tap(pt, 40L, "شيبس #${idx + 1}", "Chip #${idx + 1}"), mapOf("idx" to idx))
        }
    }
    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>) =
        legalMoves.map { ScoredMove(it, Random.nextDouble(50.0, 100.0), "اختيار غير متوقع لتجنب نمط القنابل", "Randomized anti-pattern pick") }.sortedByDescending { it.score }
    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        (executedMove.move.metadata["idx"] as? Int)?.let { eaten.add(it) }
        return ActionVerificationResult(true, "تم اختيار الشيبس", "Chip picked", true)
    }
}

/** أرقام (Numbers) — Source-Calibrated High-Speed Top-Box + Board OCR (v15) */
class NumbersGameEngine(private val vision: ComputerVisionEngine = ComputerVisionEngine()) : GamePlugin {
    override val id = GameId.NUMBERS
    override val nameAr = "أرقام"
    override val nameEn = "Numbers"
    override val shortDescriptionAr = "قراءة فائقة السرعة والدقة للرقم العلوي مع هامش أبيض وفلترة +1 ونقر فوري"
    override val shortDescriptionEn = "High-speed padded top-box OCR with +1 flash filtering & instant board tap"
    override val status = EngineStatus.IMPLEMENTED
    override val defaultCalibration = CalibrationProfile(GameId.NUMBERS, NormalizedRect(0.03f, 0.28f, 0.97f, 0.94f), 5, 4)

    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private var matchedPt: NormalizedPoint? = null
    private var lastTargetDigits: String = ""
    private var lastTapTimestampMs: Long = 0L
    private var lastHighlightMs: Long = 0L
    private var scoreCount: Int = 0

    override fun resetState() {
        matchedPt = null
        lastTargetDigits = ""
        lastTapTimestampMs = 0L
        lastHighlightMs = 0L
        scoreCount = 0
        ScreenCaptureManager.updateMemoryXRay(MemoryXRayState(active = false))
    }

    private fun isMaroonPx(frame: FrameData, xNorm: Float, yNorm: Float): Boolean {
        val px = frame.pixelAt((xNorm * frame.width).toInt().coerceIn(0, frame.width - 1), (yNorm * frame.height).toInt().coerceIn(0, frame.height - 1))
        val r = (px shr 16) and 0xFF
        val g = (px shr 8) and 0xFF
        val b = px and 0xFF
        return r in 75..170 && g < 80 && b < 80
    }

    private fun isYellowPaperPx(frame: FrameData, xNorm: Float, yNorm: Float): Boolean {
        val px = frame.pixelAt((xNorm * frame.width).toInt().coerceIn(0, frame.width - 1), (yNorm * frame.height).toInt().coerceIn(0, frame.height - 1))
        val r = (px shr 16) and 0xFF
        val g = (px shr 8) and 0xFF
        val b = px and 0xFF
        return r > 195 && g > 170 && b in 70..185 && (r - b) > 35
    }

    private fun isNumbersScreenActive(frame: FrameData): Boolean {
        if (frame.width < 80 || frame.height < 120) return false
        val hasMaroon = isMaroonPx(frame, 0.20f, 0.08f) || isMaroonPx(frame, 0.50f, 0.08f) || isMaroonPx(frame, 0.80f, 0.08f)
        val hasYellow = isYellowPaperPx(frame, 0.12f, 0.22f) || isYellowPaperPx(frame, 0.88f, 0.22f)
        return hasMaroon && hasYellow
    }

    private fun findTopWhiteBox(frame: FrameData): NormalizedRect {
        val w = frame.width
        val h = frame.height
        val xStart = (0.30f * w).toInt()
        val xEnd = (0.70f * w).toInt()
        val yStart = (0.12f * h).toInt()
        val yEnd = (0.33f * h).toInt()

        var minX = xEnd; var maxX = xStart
        var minY = yEnd; var maxY = yStart
        var hits = 0

        var y = yStart
        while (y < yEnd) {
            var x = xStart
            while (x < xEnd) {
                val p = frame.pixelAt(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (r > 228 && g > 222 && b > 195) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    hits++
                }
                x += 3
            }
            y += 3
        }

        if (hits >= 35 && (maxX - minX) > w * 0.14f && (maxY - minY) > h * 0.06f) {
            val padX = (maxX - minX) * 0.06f
            val padY = (maxY - minY) * 0.07f
            return NormalizedRect(
                left = ((minX + padX) / w).coerceIn(0.31f, 0.45f),
                top = ((minY + padY) / h).coerceIn(0.125f, 0.25f),
                right = ((maxX - padX) / w).coerceIn(0.55f, 0.69f),
                bottom = ((maxY - padY) / h).coerceIn(0.20f, 0.325f)
            )
        }
        return NormalizedRect(0.375f, 0.165f, 0.625f, 0.275f)
    }

    /**
     * Natural-RGB crop with optional gentle contrast stretch and clean solid-white border padding.
     * Adding a white border dramatically boosts ML Kit accuracy on isolated 1-2 digit numbers.
     */
    private fun cropNaturalRgbBitmap(
        frame: FrameData,
        rect: NormalizedRect,
        scaleUp: Float,
        boostFadingContrast: Boolean = false,
        whitePaddingPx: Int = 0
    ): Bitmap? {
        val x0 = (rect.left * frame.width).toInt().coerceIn(0, frame.width - 2)
        val y0 = (rect.top * frame.height).toInt().coerceIn(0, frame.height - 2)
        val x1 = (rect.right * frame.width).toInt().coerceIn(x0 + 1, frame.width)
        val y1 = (rect.bottom * frame.height).toInt().coerceIn(y0 + 1, frame.height)
        val cw = x1 - x0
        val ch = y1 - y0
        if (cw < 16 || ch < 16) return null

        val sub = IntArray(cw * ch)
        for (y in 0 until ch) {
            val rowOff = (y0 + y) * frame.width + x0
            val dstOff = y * cw
            for (x in 0 until cw) {
                val px = frame.pixels[rowOff + x]
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                if (boostFadingContrast) {
                    val lum = (r * 3 + g * 6 + b) / 10
                    val v = when {
                        lum >= 225 -> 255
                        lum <= 120 -> 0
                        else -> ((lum - 120) * 255) / (225 - 120)
                    }
                    sub[dstOff + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                } else {
                    val isPaper = r > 195 && g > 175 && b in 80..185 && (r - b) > 35
                    sub[dstOff + x] = if (isPaper) 0xFFFFFFFF.toInt() else (px or 0xFF000000.toInt())
                }
            }
        }
        val raw = Bitmap.createBitmap(sub, cw, ch, Bitmap.Config.ARGB_8888)
        val scaled = if (scaleUp > 1.05f) {
            Bitmap.createScaledBitmap(raw, (cw * scaleUp).toInt(), (ch * scaleUp).toInt(), true).also { raw.recycle() }
        } else {
            raw
        }
        if (whitePaddingPx <= 0) return scaled

        val pw = scaled.width + whitePaddingPx * 2
        val ph = scaled.height + whitePaddingPx * 2
        val padded = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(padded)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.drawBitmap(scaled, whitePaddingPx.toFloat(), whitePaddingPx.toFloat(), null)
        scaled.recycle()
        return padded
    }

    /**
     * Picks the primary target number inside the top box by selecting the largest central
     * digit-only line (ignoring small "+1" score flash badges at the box corner).
     */
    private fun extractPrimaryTopNumber(bmp: Bitmap, timeoutMs: Long): String {
        return try {
            val res = Tasks.await(recognizer.process(InputImage.fromBitmap(bmp, 0)), timeoutMs, TimeUnit.MILLISECONDS)
            var bestDigits = ""
            var bestScore = -1f
            val cxImg = bmp.width * 0.5f
            val cyImg = bmp.height * 0.5f

            for (block in res.textBlocks) {
                for (line in block.lines) {
                    val rawLine = line.text.trim()
                    if (rawLine.startsWith("+")) continue
                    val digits = rawLine.filter { it.isDigit() }
                    val box = line.boundingBox
                    if (digits.isNotEmpty() && digits.length <= 3 && box != null) {
                        val area = (box.width() * box.height()).toFloat()
                        val distPenalty = kotlin.math.abs(box.exactCenterX() - cxImg) + kotlin.math.abs(box.exactCenterY() - cyImg)
                        val score = area - distPenalty * 4f
                        if (score > bestScore) {
                            bestScore = score
                            bestDigits = digits
                        }
                    }
                }
            }
            if (bestDigits.isNotEmpty()) bestDigits
            else {
                val fallback = res.text.replace("+1", "").filter { it.isDigit() }
                if (fallback.length in 1..3) fallback else ""
            }
        } catch (_: Throwable) {
            ""
        }
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        if (lastHighlightMs > 0L && (frame.timestampMs - lastHighlightMs) > 220L) {
            lastHighlightMs = 0L
            ScreenCaptureManager.updateMemoryXRay(MemoryXRayState(active = false))
        }

        if (!isNumbersScreenActive(frame)) {
            matchedPt = null
            lastTapTimestampMs = 0L
            ScreenCaptureManager.updateMemoryXRay(MemoryXRayState(active = false))
            return GameState(
                id, frame.timestampMs, TurnOwner.UNKNOWN,
                summaryAr = "بانتظار شاشة لعبة الأرقام...",
                summaryEn = "Waiting for Numbers screen...",
                confidence = 0.2f
            )
        }

        if (lastTapTimestampMs > 0L && (frame.timestampMs - lastTapTimestampMs) < 110L) {
            matchedPt = null
            return GameState(
                id, frame.timestampMs, TurnOwner.UNKNOWN,
                playerScore = scoreCount,
                summaryAr = "تحميل الورقة الجديدة...",
                summaryEn = "Loading next board...",
                confidence = 0.5f
            )
        }

        val targetBoxRect = findTopWhiteBox(frame)
        val boardRect = NormalizedRect(
            left = 0.03f,
            top = (targetBoxRect.bottom + 0.015f).coerceIn(0.26f, 0.34f),
            right = 0.97f,
            bottom = 0.94f
        )

        // Pass 1: Natural-RGB 2.6x upscaled with 24px white border (~14ms, ultra-crisp for 1-2 digit numbers)
        var targetDigits = ""
        val natBmp = cropNaturalRgbBitmap(frame, targetBoxRect, scaleUp = 2.6f, boostFadingContrast = false, whitePaddingPx = 24)
        if (natBmp != null) {
            try {
                targetDigits = extractPrimaryTopNumber(natBmp, 180L)
            } finally {
                natBmp.recycle()
            }
        }
        // Pass 2 (only if Pass 1 empty): Soft contrast boost + 24px white border
        if (targetDigits.isEmpty()) {
            val contrastBmp = cropNaturalRgbBitmap(frame, targetBoxRect, scaleUp = 2.6f, boostFadingContrast = true, whitePaddingPx = 24)
            if (contrastBmp != null) {
                try {
                    targetDigits = extractPrimaryTopNumber(contrastBmp, 180L)
                } finally {
                    contrastBmp.recycle()
                }
            }
        }
        // Pass 3 (only if still empty): Wider fallback crop with white padding
        if (targetDigits.isEmpty()) {
            val wideRect = NormalizedRect(0.34f, 0.145f, 0.66f, 0.295f)
            val wideBmp = cropNaturalRgbBitmap(frame, wideRect, scaleUp = 2.2f, boostFadingContrast = false, whitePaddingPx = 20)
            if (wideBmp != null) {
                try {
                    targetDigits = extractPrimaryTopNumber(wideBmp, 180L)
                } finally {
                    wideBmp.recycle()
                }
            }
        }
        if (targetDigits.isNotEmpty()) lastTargetDigits = targetDigits

        // Fresh board scan every time a valid target digit is read
        var foundPt: NormalizedPoint? = null
        if (targetDigits.isNotEmpty()) {
            val boardBmp = cropNaturalRgbBitmap(frame, boardRect, scaleUp = if (frame.width < 600) 1.4f else 1.0f)
            if (boardBmp != null) {
                try {
                    val res = Tasks.await(recognizer.process(InputImage.fromBitmap(boardBmp, 0)), 380L, TimeUnit.MILLISECONDS)
                    outer@ for (block in res.textBlocks) {
                        for (line in block.lines) {
                            for (el in line.elements) {
                                val elDigits = el.text.filter { it.isDigit() }
                                val box = el.boundingBox
                                if (elDigits == targetDigits && box != null) {
                                    val nx = (boardRect.left + (box.exactCenterX() / boardBmp.width.toFloat()) * boardRect.width).coerceIn(0.05f, 0.95f)
                                    val ny = (boardRect.top + (box.exactCenterY() / boardBmp.height.toFloat()) * boardRect.height).coerceIn(0.28f, 0.94f)
                                    foundPt = NormalizedPoint(nx, ny)
                                    break@outer
                                }
                            }
                            val lineDigits = line.text.filter { it.isDigit() }
                            val lBox = line.boundingBox
                            if (lineDigits == targetDigits && lBox != null) {
                                val nx = (boardRect.left + (lBox.exactCenterX() / boardBmp.width.toFloat()) * boardRect.width).coerceIn(0.05f, 0.95f)
                                val ny = (boardRect.top + (lBox.exactCenterY() / boardBmp.height.toFloat()) * boardRect.height).coerceIn(0.28f, 0.94f)
                                foundPt = NormalizedPoint(nx, ny)
                                break@outer
                            }
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    boardBmp.recycle()
                }
            }
        }

        matchedPt = foundPt

        if (foundPt != null) {
            lastHighlightMs = frame.timestampMs
            val boxCx = (targetBoxRect.left + targetBoxRect.right) * 0.5f
            val boxCy = (targetBoxRect.top + targetBoxRect.bottom) * 0.5f
            val boxRad = ((targetBoxRect.right - targetBoxRect.left) * 0.58f).coerceIn(0.08f, 0.13f)
            ScreenCaptureManager.updateMemoryXRay(
                MemoryXRayState(
                    active = true,
                    highlightCircles = listOf(
                        HighlightCircle(boxCx, boxCy, boxRad, isMatched = true),
                        HighlightCircle(foundPt.x, foundPt.y, 0.062f, isMatched = true)
                    )
                )
            )
            ScreenCaptureManager.updateFloatingStatus("⚡ الرقم ($targetDigits) — نقر فوري!")
        } else if (targetDigits.isNotEmpty()) {
            ScreenCaptureManager.updateFloatingStatus("🔍 البحث عن الرقم ($targetDigits)...")
        } else {
            ScreenCaptureManager.updateFloatingStatus("🔍 قراءة الرقم العلوي...")
        }

        return GameState(
            id,
            frame.timestampMs,
            turnOwner = if (matchedPt != null) TurnOwner.PLAYER else TurnOwner.UNKNOWN,
            playerScore = scoreCount,
            summaryAr = if (matchedPt != null) "تم رصد ($targetDigits)!" else "البحث عن ($lastTargetDigits)...",
            summaryEn = if (matchedPt != null) "Found ($targetDigits)!" else "Scanning ($lastTargetDigits)...",
            confidence = if (foundPt != null) 0.98f else 0.35f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile) =
        matchedPt?.let {
            listOf(
                LegalMove(
                    "num_tap",
                    "نقر الرقم المطابق ($lastTargetDigits)",
                    "Tap matched number ($lastTargetDigits)",
                    TouchAction.Tap(it, 16L, "نقر الرقم المطابق", "Tap matched number")
                )
            )
        } ?: emptyList()

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>) =
        legalMoves.map { ScoredMove(it, 100.0, "قراءة فائقة السرعة للصندوق العلوي مع هامش أبيض وفلترة +1", "Fast padded top-box OCR match") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        lastTapTimestampMs = newState.timestampMs
        scoreCount++
        return ActionVerificationResult(true, "تم النقر على الرقم $lastTargetDigits", "Tapped number $lastTargetDigits", true)
    }
}

/** كورة ثلج (Snowball) — Reverse-drag slingshot aimed at opponent's head */
class SnowballGameEngine(private val vision: ComputerVisionEngine = ComputerVisionEngine()) : GamePlugin {
    override val id = GameId.SNOWBALL
    override val nameAr = "كورة ثلج"
    override val nameEn = "Snowball"
    override val shortDescriptionAr = "رمي كرات الثلج بدائرة السحب العكسي — مضبوط على إحداثيات النوت 9 واكتشاف دورك"
    override val shortDescriptionEn = "Reverse-drag snowball arc calibrated for Note 9 joystick & turn banner"
    override val status = EngineStatus.IMPLEMENTED
    // Exact Note 9 joystick center measured at (0.500f, 0.814f)
    override val defaultCalibration = CalibrationProfile(GameId.SNOWBALL, NormalizedRect(0.28f, 0.70f, 0.72f, 0.93f), 1, 1)

    private var isMyTurn = false
    private var joystickCenter = NormalizedPoint(0.500f, 0.814f)

    override fun resetState() {
        isMyTurn = false
        joystickCenter = NormalizedPoint(0.500f, 0.814f)
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        // Detect bright yellow "دورك" pill at top center (x: 0.36..0.64, y: 0.16..0.22)
        val yellowBannerRatio = measureColorRatio(frame, NormalizedRect(0.38f, 0.165f, 0.62f, 0.215f)) { r, g, b ->
            r > 210 && g > 175 && b < 110
        }
        // Detect red center dot of bottom slingshot joystick
        val redDotCenter = findColorCentroid(frame, NormalizedRect(0.42f, 0.76f, 0.58f, 0.87f)) { r, g, b ->
            r > 175 && g < 85 && b < 85
        }
        if (redDotCenter != null) {
            joystickCenter = redDotCenter
        }
        isMyTurn = yellowBannerRatio > 0.18f && redDotCenter != null

        return GameState(
            gameId = id,
            timestampMs = frame.timestampMs,
            turnOwner = if (isMyTurn) TurnOwner.PLAYER else TurnOwner.UNKNOWN,
            summaryAr = if (isMyTurn) "دورك الآن — جاري سحب دائرة الثلج بزاوية قوس مثالية!" else "في انتظار دورك في لعبة كورة ثلج...",
            summaryEn = if (isMyTurn) "Your turn — launching calibrated snowball arc!" else "Waiting for your turn...",
            confidence = if (isMyTurn) 0.90f else 0.2f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        if (!isMyTurn) return emptyList()
        // Pull down-left from joystick center (0.500, 0.814) to launch parabolic arc up-right toward opponent
        val start = joystickCenter
        val pullEnd = NormalizedPoint(
            (start.x - 0.148f).coerceIn(0.25f, 0.45f),
            (start.y + 0.082f).coerceIn(0.84f, 0.94f)
        )
        return listOf(
            LegalMove(
                id = "snow_calibrated_arc",
                labelAr = "رمية مقوسة مضبوطة نحو الخصم",
                labelEn = "Calibrated arc snowball throw",
                action = TouchAction.Swipe(start, pullEnd, 260L, "رمي كرة الثلج", "Throw snowball")
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>) =
        legalMoves.map { ScoredMove(it, 92.0, "زاوية قوس 43° مضبوطة على دائرة النوت 9", "Calibrated 43-deg arc") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState) =
        ActionVerificationResult(true, "تم رمي كرة الثلج", "Snowball thrown", true)
}

class ArcheryGameEngine(private val vision: ComputerVisionEngine = ComputerVisionEngine()) : GamePlugin {
    override val id = GameId.ARCHERY
    override val nameAr = "رماية"
    override val nameEn = "Archery"
    override val shortDescriptionAr = "اكتشاف مركز الهدف الأصفر + تعويض اتجاه الهواء + اكتشاف دورك تلقائياً"
    override val shortDescriptionEn = "Yellow bullseye tracking + wind bias compensation + turn detection"
    override val status = EngineStatus.IMPLEMENTED
    // Exact Note 9 bullseye measured at (0.499f, 0.470f)
    override val defaultCalibration = CalibrationProfile(GameId.ARCHERY, NormalizedRect(0.35f, 0.40f, 0.65f, 0.55f), 1, 1)

    private var isMyTurn = false
    private var aimPoint = NormalizedPoint(0.499f, 0.470f)

    override fun resetState() {
        isMyTurn = false
        aimPoint = NormalizedPoint(0.499f, 0.470f)
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        // Detect bright yellow "دورك" pill at top center
        val yellowBannerRatio = measureColorRatio(frame, NormalizedRect(0.38f, 0.17f, 0.62f, 0.225f)) { r, g, b ->
            r > 210 && g > 175 && b < 110
        }
        // Locate exact yellow bullseye center inside target board
        val bullseye = findColorCentroid(frame, calibration.boardRegion) { r, g, b ->
            r > 210 && g > 170 && b < 105
        }
        isMyTurn = yellowBannerRatio > 0.18f && bullseye != null

        if (bullseye != null) {
            // Subtle wind bias estimation from wind arrow circle (x: 0.51..0.59, y: 0.335..0.385)
            val windArrowCenter = findColorCentroid(frame, NormalizedRect(0.515f, 0.338f, 0.585f, 0.382f)) { r, g, b ->
                r > 215 && g > 215 && b > 215
            }
            val dxWind = if (windArrowCenter != null) ((0.550f - windArrowCenter.x) * 0.45f).coerceIn(-0.025f, 0.025f) else 0f
            val dyWind = if (windArrowCenter != null) ((0.360f - windArrowCenter.y) * 0.45f).coerceIn(-0.020f, 0.020f) else 0f
            aimPoint = NormalizedPoint(
                (bullseye.x + dxWind).coerceIn(0.38f, 0.62f),
                (bullseye.y + dyWind).coerceIn(0.41f, 0.53f)
            )
        }

        return GameState(
            gameId = id,
            timestampMs = frame.timestampMs,
            turnOwner = if (isMyTurn) TurnOwner.PLAYER else TurnOwner.UNKNOWN,
            summaryAr = if (isMyTurn) "دورك الآن — تم قفل مركز الهدف الأصفر بدقة!" else "في انتظار دورك في لعبة الرماية...",
            summaryEn = if (isMyTurn) "Your turn — bullseye locked!" else "Waiting for your turn...",
            confidence = if (isMyTurn) 0.88f else 0.2f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        if (!isMyTurn) return emptyList()
        // Hold and drag smoothly from lower center onto compensated bullseye, then release
        val start = NormalizedPoint(0.50f, 0.68f)
        return listOf(
            LegalMove(
                id = "archery_bullseye_shot",
                labelAr = "تنشين وإطلاق السهم نحو المركز الأصفر",
                labelEn = "Aim & release at bullseye",
                action = TouchAction.Swipe(start, aimPoint, 360L, "إطلاق السهم", "Release arrow")
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>) =
        legalMoves.map { ScoredMove(it, 90.0, "قفل بصري على مركز الهدف وتعويض الهواء", "Visual bullseye lock") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState) =
        ActionVerificationResult(true, "تم إطلاق السهم", "Arrow released", true)
}

class SoccerGameEngine(private val vision: ComputerVisionEngine = ComputerVisionEngine()) : GamePlugin {
    override val id = GameId.SOCCER
    override val nameAr = "كورة"
    override val nameEn = "Soccer Discs"
    override val shortDescriptionAr = "كشف الكرة وأقراصك الزرقاء وحساب خط التسديد العكسي المباشر نحو المرمى العلوي"
    override val shortDescriptionEn = "Live ball & blue disc detection with reverse-slingshot goal geometry"
    override val status = EngineStatus.IMPLEMENTED
    // Exact Note 9 green pitch bounds measured from live gameplay screenshot
    override val defaultCalibration = CalibrationProfile(GameId.SOCCER, NormalizedRect(0.056f, 0.187f, 0.943f, 0.869f), 1, 1)

    private var plannedSwipe: Pair<NormalizedPoint, NormalizedPoint>? = null
    private var previousFrame: FrameData? = null

    override fun resetState() {
        plannedSwipe = null
        previousFrame = null
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        val prev = previousFrame
        val motion = if (prev != null) vision.computeFrameDifference(prev, frame) else 0f
        previousFrame = frame

        val pitch = calibration.boardRegion
        val greenRatio = measureColorRatio(frame, pitch) { r, g, b ->
            (g - r) > 18 && (g - b) > 18 && g > 80
        }
        if (greenRatio < 0.35f || motion > 0.028f) {
            plannedSwipe = null
            return GameState(
                gameId = id,
                timestampMs = frame.timestampMs,
                turnOwner = TurnOwner.UNKNOWN,
                summaryAr = if (greenRatio < 0.35f) "في انتظار ظهور ملعب الكورة في تيليجرام..." else "الأقراص تتحرك — في انتظار الاستقرار...",
                summaryEn = if (greenRatio < 0.35f) "Waiting for Soccer pitch..." else "Discs moving...",
                confidence = 0.2f
            )
        }

        // Detect soccer ball (bright white/black low-saturation cluster inside pitch)
        val ball = findBallOnPitch(frame, pitch) ?: NormalizedPoint(0.50f, 0.52f)
        // Detect your blue discs (B > R + 35 && B > G + 15)
        val blueDiscs = findBlueDiscs(frame, pitch)
        val goal = NormalizedPoint(0.500f, pitch.top + 0.005f)

        // Ghost impact point right behind the ball on the line from top goal through ball
        val gx = goal.x - ball.x
        val gy = goal.y - ball.y
        val gDist = kotlin.math.hypot(gx.toDouble(), gy.toDouble()).toFloat().coerceAtLeast(0.01f)
        val ux = gx / gDist
        val uy = gy / gDist
        val impact = NormalizedPoint(
            (ball.x - ux * 0.042f).coerceIn(pitch.left + 0.03f, pitch.right - 0.03f),
            (ball.y - uy * 0.042f).coerceIn(pitch.top + 0.03f, pitch.bottom - 0.03f)
        )

        // Pick best blue disc behind/near the ball aligned toward the impact point
        val bestDisc = blueDiscs.maxByOrNull { disc ->
            val dx = impact.x - disc.x
            val dy = impact.y - disc.y
            val dist = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(0.01f)
            val cosAlign = (dx / dist) * ux + (dy / dist) * uy
            val behindBonus = if (disc.y > ball.y) 0.5f else -0.4f
            cosAlign * 2.0f + behindBonus - dist * 1.1f
        }

        plannedSwipe = if (bestDisc != null) {
            val dx = impact.x - bestDisc.x
            val dy = impact.y - bestDisc.y
            val dist = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(0.01f)
            // Reverse slingshot: drag OPPOSITE to (impact - disc)
            val pullLen = (0.14f + dist * 0.25f).coerceIn(0.14f, 0.24f)
            val pullEnd = NormalizedPoint(
                (bestDisc.x - (dx / dist) * pullLen).coerceIn(0.05f, 0.95f),
                (bestDisc.y - (dy / dist) * pullLen).coerceIn(0.15f, 0.94f)
            )
            bestDisc to pullEnd
        } else null

        return GameState(
            gameId = id,
            timestampMs = frame.timestampMs,
            turnOwner = if (plannedSwipe != null) TurnOwner.PLAYER else TurnOwner.UNKNOWN,
            summaryAr = if (plannedSwipe != null) "تم رصد الكرة و${blueDiscs.size} أقراص زرقاء — تسديدة نحو المرمى جاهزة!" else "جاري رصد الأقراص الزرقاء...",
            summaryEn = if (plannedSwipe != null) "Ball & ${blueDiscs.size} blue discs locked — goal shot ready!" else "Scanning discs...",
            confidence = if (plannedSwipe != null) 0.86f else 0.3f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        val (start, end) = plannedSwipe ?: return emptyList()
        return listOf(
            LegalMove(
                id = "soccer_calibrated_shot",
                labelAr = "تسديدة عكسية محسوبة نحو مرمى الخصم",
                labelEn = "Calibrated reverse-drag goal shot",
                action = TouchAction.Swipe(start, end, 240L, "شوطة كورة", "Soccer shot")
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>) =
        legalMoves.map { ScoredMove(it, 90.0, "أفضل قرص أزرق بزاوية تسديد مباشرة على المرمى", "Best aligned blue striker") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState) =
        ActionVerificationResult(true, "تم تنفيذ التسديدة", "Shot executed", true)

    private fun findBallOnPitch(frame: FrameData, pitch: NormalizedRect): NormalizedPoint? {
        // Scan pitch interior for bright neutral white patch surrounded by darker/black soccer ball patches
        var bestScore = 0
        var bestPt: NormalizedPoint? = null
        val cols = 28
        val rows = 44
        val cw = pitch.width / cols
        val ch = pitch.height / rows
        for (r in 2 until rows - 2) {
            for (c in 2 until cols - 2) {
                val nx = pitch.left + (c + 0.5f) * cw
                val ny = pitch.top + (r + 0.5f) * ch
                val px = frame.pixelAt((nx * frame.width).toInt().coerceIn(0, frame.width - 1), (ny * frame.height).toInt().coerceIn(0, frame.height - 1))
                val red = (px shr 16) and 0xFF
                val green = (px shr 8) and 0xFF
                val blue = px and 0xFF
                val isWhite = red > 200 && green > 200 && blue > 200
                if (!isWhite) continue
                // Check immediate 4 neighbors for dark pentagon pixels (distinguishes soccer ball from solid white pitch lines)
                var darkNeighbors = 0
                val offsets = arrayOf(-6 to 0, 6 to 0, 0 to -6, 0 to 6, -4 to -4, 4 to 4)
                for ((ox, oy) in offsets) {
                    val np = frame.pixelAt(
                        ((nx * frame.width).toInt() + ox).coerceIn(0, frame.width - 1),
                        ((ny * frame.height).toInt() + oy).coerceIn(0, frame.height - 1)
                    )
                    val nr = (np shr 16) and 0xFF
                    val ng = (np shr 8) and 0xFF
                    val nb = np and 0xFF
                    if (nr < 75 && ng < 75 && nb < 75) darkNeighbors++
                }
                if (darkNeighbors > bestScore) {
                    bestScore = darkNeighbors
                    bestPt = NormalizedPoint(nx, ny)
                }
            }
        }
        return bestPt
    }

    private fun findBlueDiscs(frame: FrameData, pitch: NormalizedRect): List<NormalizedPoint> {
        val cols = 26
        val rows = 42
        val cw = pitch.width / cols
        val ch = pitch.height / rows
        val mask = Array(rows) { BooleanArray(cols) }
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val nx = pitch.left + (c + 0.5f) * cw
                val ny = pitch.top + (r + 0.5f) * ch
                val px = frame.pixelAt((nx * frame.width).toInt().coerceIn(0, frame.width - 1), (ny * frame.height).toInt().coerceIn(0, frame.height - 1))
                val red = (px shr 16) and 0xFF
                val green = (px shr 8) and 0xFF
                val blue = px and 0xFF
                if (blue > 115 && (blue - red) > 45 && (blue - green) > 20) {
                    mask[r][c] = true
                }
            }
        }
        val visited = Array(rows) { BooleanArray(cols) }
        val discs = mutableListOf<NormalizedPoint>()
        val dr = intArrayOf(-1, 1, 0, 0)
        val dc = intArrayOf(0, 0, -1, 1)
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (!mask[r][c] || visited[r][c]) continue
                val q = ArrayDeque<Pair<Int, Int>>()
                q.add(r to c)
                visited[r][c] = true
                var cnt = 0; var sr = 0f; var sc = 0f
                while (q.isNotEmpty()) {
                    val (cr, cc) = q.removeFirst()
                    cnt++; sr += cr; sc += cc
                    for (k in 0..3) {
                        val nr = cr + dr[k]; val nc = cc + dc[k]
                        if (nr in 0 until rows && nc in 0 until cols && mask[nr][nc] && !visited[nr][nc]) {
                            visited[nr][nc] = true
                            q.add(nr to nc)
                        }
                    }
                }
                if (cnt >= 2) {
                    discs.add(NormalizedPoint(pitch.left + (sc / cnt + 0.5f) * cw, pitch.top + (sr / cnt + 0.5f) * ch))
                }
            }
        }
        return discs
    }
}

private inline fun measureColorRatio(
    frame: FrameData,
    rect: NormalizedRect,
    predicate: (r: Int, g: Int, b: Int) -> Boolean
): Float {
    val x0 = (rect.left * frame.width).toInt().coerceIn(0, frame.width - 1)
    val x1 = (rect.right * frame.width).toInt().coerceIn(x0 + 1, frame.width)
    val y0 = (rect.top * frame.height).toInt().coerceIn(0, frame.height - 1)
    val y1 = (rect.bottom * frame.height).toInt().coerceIn(y0 + 1, frame.height)
    val step = kotlin.math.max(3, (x1 - x0) / 22)
    var hits = 0
    var total = 0
    var y = y0
    while (y < y1) {
        var x = x0
        while (x < x1) {
            val px = frame.pixelAt(x, y)
            if (predicate((px shr 16) and 0xFF, (px shr 8) and 0xFF, px and 0xFF)) hits++
            total++
            x += step
        }
        y += step
    }
    return if (total > 0) hits.toFloat() / total else 0f
}

private inline fun findColorCentroid(
    frame: FrameData,
    rect: NormalizedRect,
    predicate: (r: Int, g: Int, b: Int) -> Boolean
): NormalizedPoint? {
    val x0 = (rect.left * frame.width).toInt().coerceIn(0, frame.width - 1)
    val x1 = (rect.right * frame.width).toInt().coerceIn(x0 + 1, frame.width)
    val y0 = (rect.top * frame.height).toInt().coerceIn(0, frame.height - 1)
    val y1 = (rect.bottom * frame.height).toInt().coerceIn(y0 + 1, frame.height)
    val step = kotlin.math.max(2, (x1 - x0) / 30)
    var sx = 0f; var sy = 0f; var cnt = 0
    var y = y0
    while (y < y1) {
        var x = x0
        while (x < x1) {
            val px = frame.pixelAt(x, y)
            if (predicate((px shr 16) and 0xFF, (px shr 8) and 0xFF, px and 0xFF)) {
                sx += x
                sy += y
                cnt++
            }
            x += step
        }
        y += step
    }
    if (cnt < 3) return null
    return NormalizedPoint((sx / cnt) / frame.width, (sy / cnt) / frame.height)
}

class BalootGameEngine : GamePlugin {
    override val id = GameId.BALOOT
    override val nameAr = "بلوت"
    override val nameEn = "Baloot"
    override val shortDescriptionAr = "صن وحكم بفريقين حتى 152 نقطة مع متابعة النوع والطرنيب والمشاريع (20 ثانية)"
    override val shortDescriptionEn = "Sun/Hokom 4-player Baloot assistant to 152 pts (20s turn)"
    override val status = EngineStatus.EXPERIMENTAL
    override val defaultCalibration = CalibrationProfile(GameId.BALOOT, NormalizedRect(0.05f, 0.18f, 0.95f, 0.85f), 8, 1)
    override fun resetState() {}
    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile) =
        GameState(id, frame.timestampMs, TurnOwner.PLAYER, remainingTimeSeconds = 20f, summaryAr = "بلوت — تحليل أوراق اليد وحالة الشراء (صن/حكم)", summaryEn = "Baloot hand analysis", confidence = 0.70f)
    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile) = emptyList<LegalMove>()
    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>) = emptyList<ScoredMove>()
    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState) = ActionVerificationResult(true, "تم تحديث دور البلوت", "Baloot updated", true)
}

/** جاكارو (Jackaroo) — 4-player 8-marble card rules (30s turn) */
class JackarooGameEngine : GamePlugin {
    override val id = GameId.JACKAROO
    override val nameAr = "جاكارو"
    override val nameEn = "Jackaroo"
    override val shortDescriptionAr = "فريقان و8 كور — قواعد أوراق الجاكارو الكاملة (آكة/شايب/ولد/10/7/5/4)"
    override val shortDescriptionEn = "4-player Jackaroo card & 8-marble rules assistant (30s turn)"
    override val status = EngineStatus.EXPERIMENTAL
    override val defaultCalibration = CalibrationProfile(GameId.JACKAROO, NormalizedRect(0.05f, 0.16f, 0.95f, 0.84f), 5, 1)
    override fun resetState() {}
    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile) =
        GameState(id, frame.timestampMs, TurnOwner.PLAYER, remainingTimeSeconds = 30f, summaryAr = "جاكارو — تحليل أوراق اليد وحركة الكور الـ 8", summaryEn = "Jackaroo hand & marble analysis", confidence = 0.70f)
    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile) = emptyList<LegalMove>()
    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>) = emptyList<ScoredMove>()
    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState) = ActionVerificationResult(true, "تم تحديث دور الجاكارو", "Jackaroo updated", true)
}

/** شوتينج (Shooting) — Fair-Play Assisted HUD Only (No Aimbot) */
class ShootingAssistModule : GamePlugin {
    override val id = GameId.SHOOTING
    override val nameAr = "شوتينج"
    override val nameEn = "Shooting (HUD Only)"
    override val shortDescriptionAr = "وضع إرشادي فقط (لا أتمتة تصويب التزاماً بقواعد اللعب النظيف)"
    override val shortDescriptionEn = "Assisted HUD only — no automated aiming (fair-play compliant)"
    override val status = EngineStatus.CALIBRATION_REQUIRED
    override val defaultCalibration = CalibrationProfile(GameId.SHOOTING, NormalizedRect(0.05f, 0.15f, 0.95f, 0.85f), 1, 1)
    override fun resetState() {}
    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile) =
        GameState(id, frame.timestampMs, TurnOwner.UNKNOWN, summaryAr = "شوتينج: وضع إرشادي فقط لحماية اللعب النظيف", summaryEn = "Shooting: HUD-only fair-play mode", confidence = 1.0f)
    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile) = emptyList<LegalMove>()
    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>) = emptyList<ScoredMove>()
    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState) = ActionVerificationResult(false, "وضع إرشادي فقط", "HUD only", false)
}
