package com.aigameassistant.telegram.games.billiards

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
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class DetectedBall(
    val x: Float,
    val y: Float,
    val isCueBall: Boolean,
    val isEightBall: Boolean
)

data class BilliardsShotPlan(
    val cue: DetectedBall,
    val target: DetectedBall,
    val pocket: NormalizedPoint,
    val ghostPoint: NormalizedPoint,
    val alignmentCos: Float,
    val totalDistance: Float,
    val score: Double
)

/**
 * Real-time 8-Ball Billiards (بلياردو) Geometric Solver calibrated for Sawa Telegram Mini-App on Galaxy Note 9.
 * Dynamically locates the moving white cue ball & colored object balls every turn on the blue felt,
 * computes Ghost-Ball pocket geometry with obstruction checks, aims at the ghost point, and pulls the bottom power bar.
 */
class BilliardsGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine()
) : GamePlugin {

    override val id: GameId = GameId.BILLIARDS
    override val nameAr: String = "بلياردو"
    override val nameEn: String = "8-Ball Billiards"
    override val shortDescriptionAr: String = "كشف ديناميكي للكرة البيضاء وحساب زوايا الجيوب الستة ونقطة التصادم الهندسية (Ghost Ball)"
    override val shortDescriptionEn: String = "Dynamic cue-ball detection & Ghost-Ball pocket geometry solver"
    override val status: EngineStatus = EngineStatus.IMPLEMENTED

    // Exact Note 9 Sawa blue felt bounds measured from live gameplay screenshot
    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.BILLIARDS,
        boardRegion = NormalizedRect(0.071f, 0.178f, 0.757f, 0.859f),
        gridColumns = 1,
        gridRows = 1
    )

    private var bestPlan: BilliardsShotPlan? = null
    private var previousFrame: FrameData? = null
    private var tableVisible: Boolean = false
    private var lastShotTimestampMs: Long = 0L

    override fun resetState() {
        bestPlan = null
        previousFrame = null
        tableVisible = false
        lastShotTimestampMs = 0L
        ScreenCaptureManager.updateMemoryXRay(MemoryXRayState(active = false))
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        val prev = previousFrame
        val motion = if (prev != null) vision.computeFrameDifference(prev, frame) else 0.0f
        previousFrame = frame

        val felt = calibration.boardRegion
        val feltRatio = measureBlueFeltRatio(frame, felt)
        tableVisible = feltRatio >= 0.45f

        if (!tableVisible) {
            bestPlan = null
            return GameState(
                gameId = id,
                timestampMs = frame.timestampMs,
                turnOwner = TurnOwner.UNKNOWN,
                summaryAr = "في انتظار ظهور طاولة البلياردو في تيليجرام...",
                summaryEn = "Waiting for Billiards table...",
                confidence = 0f
            )
        }

        // Wait 1800ms after a shot so cue animation & initial roll finish cleanly
        if (lastShotTimestampMs > 0L && (frame.timestampMs - lastShotTimestampMs) < 1800L) {
            bestPlan = null
            ScreenCaptureManager.updateFloatingStatus("🎱 البلياردو: انتظار استقرار الكور...")
            return GameState(id, frame.timestampMs, TurnOwner.UNKNOWN, summaryAr = "انتظار استقرار الكور بعد الضربة...", summaryEn = "Waiting after shot...", confidence = 0.5f)
        }

        // Wait until balls stop rolling
        if (motion > 0.025f) {
            bestPlan = null
            return GameState(
                gameId = id,
                timestampMs = frame.timestampMs,
                turnOwner = TurnOwner.UNKNOWN,
                summaryAr = "الكور لا تزال تتحرك — في انتظار الاستقرار...",
                summaryEn = "Balls still moving — waiting...",
                confidence = 0.4f
            )
        }

        val balls = detectBallsOnBlueFelt(frame, felt)
        val cue = balls.firstOrNull { it.isCueBall }
        val nonCue = balls.filter { !it.isCueBall }
        val playableTargets = nonCue.filter { !it.isEightBall }.ifEmpty { nonCue }

        bestPlan = if (cue != null && playableTargets.isNotEmpty()) {
            computeBestGhostBallShot(cue, playableTargets, balls, felt)
        } else null

        val plan = bestPlan
        if (plan != null) {
            ScreenCaptureManager.updateMemoryXRay(
                MemoryXRayState(
                    active = true,
                    highlightCircles = listOf(
                        HighlightCircle(plan.cue.x, plan.cue.y, 0.032f, isMatched = false),
                        HighlightCircle(plan.ghostPoint.x, plan.ghostPoint.y, 0.032f, isMatched = true)
                    )
                )
            )
            ScreenCaptureManager.updateFloatingStatus("🎱 البلياردو: زاوية جيب جاهزة (${(plan.alignmentCos * 100).toInt()}%)")
        } else {
            ScreenCaptureManager.updateMemoryXRay(MemoryXRayState(active = false))
            ScreenCaptureManager.updateFloatingStatus("🎱 البلياردو: رصد ${balls.size} كرة...")
        }
        return GameState(
            gameId = id,
            timestampMs = frame.timestampMs,
            turnOwner = if (plan != null) TurnOwner.PLAYER else TurnOwner.UNKNOWN,
            summaryAr = if (plan != null) {
                "تم رصد الكرة البيضاء و${playableTargets.size} كرة — زاوية تصويب جاهزة بدقة ${(plan.alignmentCos * 100).toInt()}%"
            } else {
                "تم رصد الطاولة (${balls.size} كرة) — جاري البحث عن أفضل زاوية جيب"
            },
            summaryEn = if (plan != null) {
                "Cue & ${playableTargets.size} balls locked — Ghost-Ball shot ready"
            } else {
                "Table detected (${balls.size} balls) — scanning clear pocket shot"
            },
            confidence = if (plan != null) 0.88f else 0.45f
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        val plan = bestPlan ?: return emptyList()
        // Power bar at bottom horizontal rail (y = 0.941f, pull leftward based on total distance)
        val powerRatio = (0.28f + plan.totalDistance * 0.65f).coerceIn(0.32f, 0.78f)
        val powerStart = NormalizedPoint(0.70f, 0.941f)
        val powerEnd = NormalizedPoint((0.70f - powerRatio * 0.52f).coerceIn(0.14f, 0.62f), 0.941f)

        val shotSeq = TouchAction.Sequence(
            steps = listOf(
                TouchAction.Tap(
                    target = plan.ghostPoint,
                    holdDurationMs = 45L,
                    descriptionAr = "توجيه العصا نحو نقطة التصادم",
                    descriptionEn = "Aim cue at ghost-ball point"
                ),
                TouchAction.Swipe(
                    start = powerStart,
                    end = powerEnd,
                    durationMs = 240L,
                    descriptionAr = "سحب شريط القوة والضرب",
                    descriptionEn = "Pull power bar and strike"
                )
            ),
            delayBetweenStepsMs = 140L,
            descriptionAr = "تصويب وضرب بلياردو هندسي",
            descriptionEn = "Geometric billiards aim and strike"
        )

        return listOf(
            LegalMove(
                id = "billiards_ghost_shot",
                labelAr = "ضربة جيب محسوبة (دقة ${(plan.alignmentCos * 100).toInt()}%)",
                labelEn = "Calculated pocket shot",
                action = shotSeq
            )
        )
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> {
        val score = bestPlan?.score ?: 50.0
        return legalMoves.map { ScoredMove(it, score, "أفضل مسار مباشر للجيب بدون عوائق", "Clear ghost-ball pocket trajectory") }
    }

    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState): ActionVerificationResult {
        lastShotTimestampMs = System.currentTimeMillis()
        ScreenCaptureManager.updateMemoryXRay(MemoryXRayState(active = false))
        return ActionVerificationResult(true, "تم تنفيذ الضربة المحسوبة", "Calculated shot executed", true)
    }

    private fun isBlueFelt(r: Int, g: Int, b: Int): Boolean {
        return b > 125 && r < 95 && g in 75..175 && (b - r) > 55
    }

    private fun measureBlueFeltRatio(frame: FrameData, felt: NormalizedRect): Float {
        val x0 = (felt.left * frame.width).toInt().coerceIn(0, frame.width - 1)
        val x1 = (felt.right * frame.width).toInt().coerceIn(x0 + 1, frame.width)
        val y0 = (felt.top * frame.height).toInt().coerceIn(0, frame.height - 1)
        val y1 = (felt.bottom * frame.height).toInt().coerceIn(y0 + 1, frame.height)
        val step = max(4, (x1 - x0) / 28)
        var blue = 0
        var total = 0
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val px = frame.pixelAt(x, y)
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                if (isBlueFelt(r, g, b)) blue++
                total++
                x += step
            }
            y += step
        }
        return if (total > 0) blue.toFloat() / total else 0f
    }

    private fun detectBallsOnBlueFelt(frame: FrameData, felt: NormalizedRect): List<DetectedBall> {
        // Inset slightly inside rails so cushions & pocket holes aren't mistaken for balls
        val innerLeft = felt.left + 0.045f
        val innerRight = felt.right - 0.045f
        val innerTop = felt.top + 0.035f
        val innerBottom = felt.bottom - 0.035f

        val cols = 34
        val rows = 68
        val cellNonBlue = Array(rows) { BooleanArray(cols) }
        val cellBright = Array(rows) { FloatArray(cols) }
        val cellSat = Array(rows) { FloatArray(cols) }

        val cw = (innerRight - innerLeft) / cols
        val ch = (innerBottom - innerTop) / rows

        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val nx = innerLeft + (c + 0.5f) * cw
                val ny = innerTop + (r + 0.5f) * ch
                val px = frame.pixelAt(
                    (nx * frame.width).toInt().coerceIn(0, frame.width - 1),
                    (ny * frame.height).toInt().coerceIn(0, frame.height - 1)
                )
                val red = (px shr 16) and 0xFF
                val green = (px shr 8) and 0xFF
                val blue = px and 0xFF
                if (!isBlueFelt(red, green, blue)) {
                    cellNonBlue[r][c] = true
                    cellBright[r][c] = (red + green + blue) / 3f
                    cellSat[r][c] = (max(red, max(green, blue)) - min(red, min(green, blue))).toFloat()
                }
            }
        }

        // Connected-component clustering to isolate compact ball blobs (ignore long thin aim lines)
        val visited = Array(rows) { BooleanArray(cols) }
        val rawClusters = mutableListOf<Triple<Float, Float, Pair<Float, Float>>>() // (nx, ny, (avgBright, avgSat))
        val dr = intArrayOf(-1, 1, 0, 0)
        val dc = intArrayOf(0, 0, -1, 1)

        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (!cellNonBlue[r][c] || visited[r][c]) continue
                val queue = ArrayDeque<Pair<Int, Int>>()
                queue.add(r to c)
                visited[r][c] = true
                var count = 0
                var sumR = 0f
                var sumC = 0f
                var sumB = 0f
                var sumS = 0f
                var minR = r; var maxR = r; var minC = c; var maxC = c

                while (queue.isNotEmpty()) {
                    val (cr, cc) = queue.removeFirst()
                    count++
                    sumR += cr
                    sumC += cc
                    sumB += cellBright[cr][cc]
                    sumS += cellSat[cr][cc]
                    if (cr < minR) minR = cr
                    if (cr > maxR) maxR = cr
                    if (cc < minC) minC = cc
                    if (cc > maxC) maxC = cc

                    for (k in 0..3) {
                        val nr = cr + dr[k]
                        val nc = cc + dc[k]
                        if (nr in 0 until rows && nc in 0 until cols && cellNonBlue[nr][nc] && !visited[nr][nc]) {
                            visited[nr][nc] = true
                            queue.add(nr to nc)
                        }
                    }
                }

                val spanR = maxR - minR + 1
                val spanC = maxC - minC + 1
                // A billiard ball blob is compact (2..14 cells, roughly square) — filters out cue stick & aim lines
                if (count in 2..16 && spanR <= 5 && spanC <= 5) {
                    val cx = innerLeft + (sumC / count + 0.5f) * cw
                    val cy = innerTop + (sumR / count + 0.5f) * ch
                    rawClusters.add(Triple(cx, cy, (sumB / count) to (sumS / count)))
                }
            }
        }

        if (rawClusters.isEmpty()) return emptyList()

        // Highest brightness + lowest saturation blob = White Cue Ball
        val cueIdx = rawClusters.indices.maxByOrNull { i ->
            val (b, s) = rawClusters[i].third
            b - s * 1.4f
        } ?: -1

        return rawClusters.mapIndexed { i, (x, y, bs) ->
            val (bright, sat) = bs
            val isCue = (i == cueIdx && bright > 175f && sat < 55f)
            val isEight = (!isCue && bright < 65f && sat < 45f)
            DetectedBall(x = x, y = y, isCueBall = isCue, isEightBall = isEight)
        }
    }

    private fun computeBestGhostBallShot(
        cue: DetectedBall,
        targets: List<DetectedBall>,
        allBalls: List<DetectedBall>,
        felt: NormalizedRect
    ): BilliardsShotPlan? {
        val pockets = listOf(
            NormalizedPoint(felt.left + 0.015f, felt.top + 0.015f),
            NormalizedPoint(felt.right - 0.015f, felt.top + 0.015f),
            NormalizedPoint(felt.left + 0.010f, (felt.top + felt.bottom) * 0.5f),
            NormalizedPoint(felt.right - 0.010f, (felt.top + felt.bottom) * 0.5f),
            NormalizedPoint(felt.left + 0.015f, felt.bottom - 0.015f),
            NormalizedPoint(felt.right - 0.015f, felt.bottom - 0.015f)
        )
        val ballDiameter = 0.032f
        var best: BilliardsShotPlan? = null

        for (target in targets) {
            for (pocket in pockets) {
                val tx = pocket.x - target.x
                val ty = pocket.y - target.y
                val distTP = hypot(tx.toDouble(), ty.toDouble()).toFloat()
                if (distTP < 0.02f) continue

                val ux = tx / distTP
                val uy = ty / distTP
                val gx = (target.x - ux * ballDiameter).coerceIn(felt.left + 0.02f, felt.right - 0.02f)
                val gy = (target.y - uy * ballDiameter).coerceIn(felt.top + 0.02f, felt.bottom - 0.02f)

                val cx = gx - cue.x
                val cy = gy - cue.y
                val distCG = hypot(cx.toDouble(), cy.toDouble()).toFloat()
                if (distCG < 0.02f) continue

                val cux = cx / distCG
                val cuy = cy / distCG
                val cosAngle = cux * ux + cuy * uy
                // Reject impossible cut angles (> ~70 degrees)
                if (cosAngle < 0.35f) continue

                val blocked = allBalls.any { other ->
                    other != cue && other != target && (
                        isPointNearSegment(other.x, other.y, cue.x, cue.y, gx, gy, ballDiameter * 0.95f) ||
                        isPointNearSegment(other.x, other.y, target.x, target.y, pocket.x, pocket.y, ballDiameter * 0.95f)
                    )
                }
                if (blocked) continue

                val totalDist = distCG + distTP
                val score = (cosAngle * 120.0) - (totalDist * 45.0)
                if (best == null || score > best.score) {
                    best = BilliardsShotPlan(
                        cue = cue,
                        target = target,
                        pocket = pocket,
                        ghostPoint = NormalizedPoint(gx, gy),
                        alignmentCos = cosAngle,
                        totalDistance = totalDist,
                        score = score
                    )
                }
            }
        }
        return best
    }

    private fun isPointNearSegment(
        px: Float, py: Float,
        ax: Float, ay: Float,
        bx: Float, by: Float,
        threshold: Float
    ): Boolean {
        val vx = bx - ax
        val vy = by - ay
        val lenSq = vx * vx + vy * vy
        if (lenSq < 1e-6f) return false
        val t = (((px - ax) * vx + (py - ay) * vy) / lenSq).coerceIn(0.05f, 0.95f)
        val projX = ax + t * vx
        val projY = ay + t * vy
        return hypot((px - projX).toDouble(), (py - projY).toDouble()).toFloat() < threshold
    }
}
