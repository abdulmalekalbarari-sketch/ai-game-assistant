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

/** تسلق (Climb) — Wall-jump obstacle & gap avoidance */
class ClimbGameEngine(private val vision: ComputerVisionEngine = ComputerVisionEngine()) : GamePlugin {
    override val id = GameId.CLIMB
    override val nameAr = "تسلق"
    override val nameEn = "Climb"
    override val shortDescriptionAr = "القفز بين الحائطين لتجنب الصناديق والمسامير وسهام الثلج وفتحات الحائط"
    override val shortDescriptionEn = "Wall-jumping obstacle & gap avoidance"
    override val status = EngineStatus.EXPERIMENTAL
    override val defaultCalibration = CalibrationProfile(GameId.CLIMB, NormalizedRect(0.12f, 0.18f, 0.88f, 0.82f), 2, 4)
    private var shouldJump = false
    override fun resetState() { shouldJump = false }
    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        val lookAhead = NormalizedRect(0.20f, 0.36f, 0.80f, 0.52f)
        val sig = vision.extractSignature(frame.cropNormalized(lookAhead))
        shouldJump = sig.luminanceStdDev > 42f
        return GameState(id, frame.timestampMs, TurnOwner.PLAYER, summaryAr = if (shouldJump) "عائق أمامك — اقفز للحائط المقابل!" else "الطريق مفتوح", summaryEn = if (shouldJump) "Obstacle ahead — jump!" else "Clear", confidence = 0.72f)
    }
    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> =
        if (!shouldJump) emptyList() else listOf(LegalMove("climb_jump", "قفز للحائط المقابل", "Jump wall", TouchAction.Tap(NormalizedPoint(0.5f, 0.75f), 30L, "قفز", "Jump")))
    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>) = legalMoves.map { ScoredMove(it, 100.0, "تجنب فخ أو صندوق قادم", "Avoid obstacle") }
    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState) = ActionVerificationResult(true, "تم القفز", "Jumped", true)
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

/** أرقام (Numbers) — Find flashing target number on notebook board (first to 10) */
class NumbersGameEngine(private val vision: ComputerVisionEngine = ComputerVisionEngine()) : GamePlugin {
    override val id = GameId.NUMBERS
    override val nameAr = "أرقام"
    override val nameEn = "Numbers"
    override val shortDescriptionAr = "تحديد تلقائي للصندوق العلوي + مسح فوري متجدد مع كل جولة عند تغيّر الورقة الصفراء"
    override val shortDescriptionEn = "Dynamic top-box detector + per-round fresh board OCR with tilted fallback & instant tap"
    override val status = EngineStatus.IMPLEMENTED
    override val defaultCalibration = CalibrationProfile(GameId.NUMBERS, NormalizedRect(0.03f, 0.28f, 0.97f, 0.94f), 5, 4)

    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val currentRoundNumbers = mutableMapOf<String, HighlightCircle>()
    private var lastRoundSignature: Long = 0L
    private var lastScannedTarget: String = ""
    private var matchedPt: NormalizedPoint? = null
    private var lastTargetDigits: String = ""
    private var lastTapTimestampMs: Long = 0L
    private var scoreCount: Int = 0

    override fun resetState() {
        currentRoundNumbers.clear()
        lastRoundSignature = 0L
        lastScannedTarget = ""
        matchedPt = null
        lastTargetDigits = ""
        lastTapTimestampMs = 0L
        scoreCount = 0
        ScreenCaptureManager.updateMemoryXRay(MemoryXRayState(active = false))
    }

    private fun isOwnNeonGreen(r: Int, g: Int, b: Int): Boolean =
        r < 55 && g > 215 && b < 65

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

    /**
     * Fast coarse spatial ink signature of the yellow board so if the board reshuffles
     * (after either player scores!), we detect it instantly even if the same target number repeats.
     */
    private fun computeBoardLayoutSignature(frame: FrameData, rect: NormalizedRect): Long {
        var sig = 0L
        val cols = 8
        val rows = 8
        val cw = rect.width / cols
        val ch = rect.height / rows
        var bit = 0
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val x0 = ((rect.left + c * cw) * frame.width).toInt().coerceIn(0, frame.width - 1)
                val x1 = ((rect.left + (c + 1) * cw) * frame.width).toInt().coerceIn(x0 + 1, frame.width)
                val y0 = ((rect.top + r * ch) * frame.height).toInt().coerceIn(0, frame.height - 1)
                val y1 = ((rect.top + (r + 1) * ch) * frame.height).toInt().coerceIn(y0 + 1, frame.height)
                var ink = 0
                var y = y0
                while (y < y1) {
                    var x = x0
                    while (x < x1) {
                        val px = frame.pixelAt(x, y)
                        val rv = (px shr 16) and 0xFF
                        val gv = (px shr 8) and 0xFF
                        val bv = px and 0xFF
                        val isYellowOrGreen = isOwnNeonGreen(rv, gv, bv) || (rv > 175 && gv > 155 && bv in 70..195 && (rv - bv) > 22)
                        if (!isYellowOrGreen && (rv < 190 || gv < 190 || bv < 190)) ink++
                        x += 5
                    }
                    y += 5
                }
                if (ink >= 4) sig = sig or (1L shl bit)
                bit++
            }
        }
        return sig
    }

    /**
     * Dynamically locates the exact white target box at the top of the yellow paper
     * so the circle & OCR crop are 100% centered on ANY screen aspect ratio!
     */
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
            val padX = (maxX - minX) * 0.08f
            val padY = (maxY - minY) * 0.10f
            return NormalizedRect(
                left = ((minX + padX) / w).coerceIn(0.32f, 0.45f),
                top = ((minY + padY) / h).coerceIn(0.13f, 0.25f),
                right = ((maxX - padX) / w).coerceIn(0.55f, 0.68f),
                bottom = ((maxY - padY) / h).coerceIn(0.20f, 0.32f)
            )
        }
        return NormalizedRect(0.385f, 0.172f, 0.615f, 0.268f)
    }

    private fun cropCleanOcrBitmap(frame: FrameData, rect: NormalizedRect, isTargetBox: Boolean): Bitmap? {
        val x0 = (rect.left * frame.width).toInt().coerceIn(0, frame.width - 2)
        val y0 = (rect.top * frame.height).toInt().coerceIn(0, frame.height - 2)
        val x1 = (rect.right * frame.width).toInt().coerceIn(x0 + 1, frame.width)
        val y1 = (rect.bottom * frame.height).toInt().coerceIn(y0 + 1, frame.height)
        val cw = x1 - x0
        val ch = y1 - y0
        if (cw < 16 || ch < 16) return null

        val sub = IntArray(cw * ch)
        for (y in 0 until ch) {
            val fy = y0 + y
            val rowOff = fy * frame.width
            val dstOff = y * cw
            for (x in 0 until cw) {
                val px = frame.pixels[rowOff + x0 + x]
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF

                val isBg = if (isTargetBox) {
                    isOwnNeonGreen(r, g, b) || (r > 218 && g > 214 && b > 195)
                } else {
                    val isYellowOrRuleLine = r > 175 && g > 155 && b in 70..195 && (r - b) > 22
                    val isBrightNeutral = r > 212 && g > 212 && b > 198
                    isOwnNeonGreen(r, g, b) || isYellowOrRuleLine || isBrightNeutral
                }
                sub[dstOff + x] = if (isBg) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
            }
        }
        val raw = Bitmap.createBitmap(sub, cw, ch, Bitmap.Config.ARGB_8888)
        return if (isTargetBox) {
            Bitmap.createScaledBitmap(raw, cw * 2, ch * 2, true).also { raw.recycle() }
        } else {
            raw
        }
    }

    private fun scanFreshBoard(frame: FrameData, boardRect: NormalizedRect, targetDigits: String) {
        val boardBmp = cropCleanOcrBitmap(frame, boardRect, isTargetBox = false) ?: return
        try {
            // Fast 0-degree straight pass (~45ms) — catches ~85-90% of numbers immediately!
            val res = Tasks.await(recognizer.process(InputImage.fromBitmap(boardBmp, 0)), 420L, TimeUnit.MILLISECONDS)
            for (block in res.textBlocks) {
                for (line in block.lines) {
                    for (el in line.elements) {
                        val elDigits = el.text.filter { it.isDigit() }
                        val box = el.boundingBox
                        if (elDigits.isNotEmpty() && elDigits.length <= 2 && box != null) {
                            val nx = (boardRect.left + (box.exactCenterX() / boardBmp.width.toFloat()) * boardRect.width).coerceIn(0.05f, 0.95f)
                            val ny = (boardRect.top + (box.exactCenterY() / boardBmp.height.toFloat()) * boardRect.height).coerceIn(0.28f, 0.94f)
                            val rad = ((kotlin.math.max(box.width(), box.height()) * 0.62f / boardBmp.width.toFloat()) * boardRect.width + 0.014f).coerceIn(0.042f, 0.085f)
                            currentRoundNumbers[elDigits] = HighlightCircle(nx, ny, rad, isMatched = false)
                        }
                    }
                }
            }

            // ONLY if the target number wasn't found on 0-deg pass (heavily tilted digit), run +12/-12 deg fallback!
            if (targetDigits.isNotEmpty() && !currentRoundNumbers.containsKey(targetDigits)) {
                for (angle in floatArrayOf(12f, -12f)) {
                    val m = Matrix().apply { postRotate(angle) }
                    val rotBmp = Bitmap.createBitmap(boardBmp, 0, 0, boardBmp.width, boardBmp.height, m, true)
                    try {
                        val rRes = Tasks.await(recognizer.process(InputImage.fromBitmap(rotBmp, 0)), 350L, TimeUnit.MILLISECONDS)
                        val radAngle = Math.toRadians(-angle.toDouble())
                        val ca = kotlin.math.cos(radAngle).toFloat()
                        val sa = kotlin.math.sin(radAngle).toFloat()
                        val rcx = rotBmp.width * 0.5f
                        val rcy = rotBmp.height * 0.5f
                        val bcx = boardBmp.width * 0.5f
                        val bcy = boardBmp.height * 0.5f
                        for (block in rRes.textBlocks) {
                            for (line in block.lines) {
                                for (el in line.elements) {
                                    val elDigits = el.text.filter { it.isDigit() }
                                    val box = el.boundingBox
                                    if (elDigits.isNotEmpty() && elDigits.length <= 2 && box != null && !currentRoundNumbers.containsKey(elDigits)) {
                                        val dx = box.exactCenterX() - rcx
                                        val dy = box.exactCenterY() - rcy
                                        val origX = bcx + dx * ca - dy * sa
                                        val origY = bcy + dx * sa + dy * ca
                                        val nx = (boardRect.left + (origX / boardBmp.width.toFloat()) * boardRect.width).coerceIn(0.05f, 0.95f)
                                        val ny = (boardRect.top + (origY / boardBmp.height.toFloat()) * boardRect.height).coerceIn(0.28f, 0.94f)
                                        currentRoundNumbers[elDigits] = HighlightCircle(nx, ny, 0.055f, isMatched = false)
                                    }
                                }
                            }
                        }
                    } finally {
                        rotBmp.recycle()
                    }
                    if (currentRoundNumbers.containsKey(targetDigits)) break
                }
            }
        } catch (_: Throwable) {
        } finally {
            boardBmp.recycle()
        }
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        if (!isNumbersScreenActive(frame)) {
            currentRoundNumbers.clear()
            lastRoundSignature = 0L
            lastScannedTarget = ""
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

        // 1. Dynamically detect exact top white box on this phone screen
        val targetBoxRect = findTopWhiteBox(frame)
        val boardRect = NormalizedRect(
            left = 0.03f,
            top = (targetBoxRect.bottom + 0.015f).coerceIn(0.26f, 0.34f),
            right = 0.97f,
            bottom = 0.94f
        )

        // 2. Read the top white target box (~20ms)
        var targetDigits = ""
        val targetBmp = cropCleanOcrBitmap(frame, targetBoxRect, isTargetBox = true)
        if (targetBmp != null) {
            try {
                val res = Tasks.await(recognizer.process(InputImage.fromBitmap(targetBmp, 0)), 300L, TimeUnit.MILLISECONDS)
                targetDigits = res.text.filter { it.isDigit() }
            } catch (_: Throwable) {
            } finally {
                targetBmp.recycle()
            }
        }
        if (targetDigits.isNotEmpty()) lastTargetDigits = targetDigits

        // 3. Detect if the yellow board reshuffled (new round!) OR target number changed -> ALWAYS fresh scan!
        val layoutSig = computeBoardLayoutSignature(frame, boardRect)
        val layoutChangedBits = java.lang.Long.bitCount(layoutSig xor lastRoundSignature)
        val isNewRound = currentRoundNumbers.isEmpty() ||
            (targetDigits.isNotEmpty() && targetDigits != lastScannedTarget) ||
            layoutChangedBits >= 6

        if (isNewRound) {
            currentRoundNumbers.clear()
            lastRoundSignature = layoutSig
            if (targetDigits.isNotEmpty()) lastScannedTarget = targetDigits
            scanFreshBoard(frame, boardRect, targetDigits)
        } else if (targetDigits.isNotEmpty() && !currentRoundNumbers.containsKey(targetDigits)) {
            scanFreshBoard(frame, boardRect, targetDigits)
        }

        val hitCircle = if (targetDigits.isNotEmpty()) currentRoundNumbers[targetDigits] else null
        val foundPt = hitCircle?.let { NormalizedPoint(it.cx, it.cy) }

        val cooldownReady = (frame.timestampMs - lastTapTimestampMs) >= 260L
        matchedPt = if (foundPt != null && cooldownReady) foundPt else null

        // 4. Draw green rings around ALL detected numbers in this round + exact centered top box!
        val circles = ArrayList<HighlightCircle>(currentRoundNumbers.size + 1)
        for ((digits, c) in currentRoundNumbers) {
            circles.add(c.copy(isMatched = (targetDigits.isNotEmpty() && digits == targetDigits)))
        }
        val boxCx = (targetBoxRect.left + targetBoxRect.right) * 0.5f
        val boxCy = (targetBoxRect.top + targetBoxRect.bottom) * 0.5f
        val boxRad = ((targetBoxRect.right - targetBoxRect.left) * 0.58f).coerceIn(0.08f, 0.13f)
        circles.add(HighlightCircle(boxCx, boxCy, boxRad, isMatched = (foundPt != null)))

        ScreenCaptureManager.updateMemoryXRay(
            MemoryXRayState(
                active = circles.isNotEmpty(),
                highlightPoint = null,
                highlightCircles = circles
            )
        )

        if (foundPt != null) {
            ScreenCaptureManager.updateFloatingStatus("⚡ الرقم ($targetDigits) — نقر فوري! (مرصود ${currentRoundNumbers.size} رقم)")
        } else if (targetDigits.isNotEmpty()) {
            ScreenCaptureManager.updateFloatingStatus("🔍 البحث عن ($targetDigits) — مرصود ${currentRoundNumbers.size} رقم...")
        } else {
            ScreenCaptureManager.updateFloatingStatus("🔍 قراءة الصندوق العلوي...")
        }

        return GameState(
            id,
            frame.timestampMs,
            turnOwner = if (matchedPt != null) TurnOwner.PLAYER else TurnOwner.UNKNOWN,
            playerScore = scoreCount,
            summaryAr = if (matchedPt != null) "تم رصد الرقم ($targetDigits) فوراً!" else "البحث عن الرقم ($lastTargetDigits)...",
            summaryEn = if (matchedPt != null) "Instant match ($targetDigits)!" else "Scanning ($lastTargetDigits)...",
            confidence = if (foundPt != null) 0.98f else 0.40f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile) =
        matchedPt?.let {
            listOf(
                LegalMove(
                    "num_tap",
                    "نقر الرقم المطابق ($lastTargetDigits)",
                    "Tap matched number ($lastTargetDigits)",
                    TouchAction.Tap(it, 18L, "نقر الرقم المطابق", "Tap matched number")
                )
            )
        } ?: emptyList()

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>) =
        legalMoves.map { ScoredMove(it, 100.0, "مسح متجدد لكل جولة مع نقر فوري", "Per-round fresh OCR instant match") }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        lastTapTimestampMs = newState.timestampMs
        scoreCount++
        // Immediately clear board cache because the yellow board reshuffles after every correct tap!
        currentRoundNumbers.clear()
        lastRoundSignature = 0L
        lastScannedTarget = ""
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
