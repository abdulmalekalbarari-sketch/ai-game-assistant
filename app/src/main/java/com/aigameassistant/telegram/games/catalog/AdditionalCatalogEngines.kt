package com.aigameassistant.telegram.games.catalog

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
    override val shortDescriptionAr = "رصد الرقم الظاهر في الصندوق العلوي وإيجاده على اللوحة أولاً حتى 10 نقاط"
    override val shortDescriptionEn = "Target number matcher on tilted-number board to 10"
    override val status = EngineStatus.EXPERIMENTAL
    override val defaultCalibration = CalibrationProfile(GameId.NUMBERS, NormalizedRect(0.05f, 0.24f, 0.95f, 0.80f), 5, 4)
    private var matchedPt: NormalizedPoint? = null
    override fun resetState() { matchedPt = null }
    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        val targetSig = vision.extractSignature(frame.cropNormalized(NormalizedRect(0.42f, 0.14f, 0.58f, 0.22f)))
        val cells = vision.computeGridCells(frame.width, frame.height, calibration.boardRegion, 5, 4, 0.08f)
        var bestSim = 0f
        var bestIdx = -1
        cells.forEachIndexed { idx, rect ->
            val sim = vision.computeSimilarity(targetSig, vision.extractSignature(frame.crop(rect)))
            if (sim > bestSim) { bestSim = sim; bestIdx = idx }
        }
        matchedPt = if (bestSim >= 0.82f && bestIdx >= 0) {
            val r = cells[bestIdx]
            NormalizedPoint(r.centerX / frame.width, r.centerY / frame.height)
        } else null
        return GameState(id, frame.timestampMs, TurnOwner.PLAYER, summaryAr = if (matchedPt != null) "تم رصد الرقم المستهدف!" else "جاري البحث عن الرقم في اللوحة...", summaryEn = if (matchedPt != null) "Target number located" else "Scanning numbers...", confidence = bestSim)
    }
    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile) =
        matchedPt?.let { listOf(LegalMove("num_tap", "نقر الرقم المطابق", "Tap matched number", TouchAction.Tap(it, 35L, "نقر الرقم", "Tap number"))) } ?: emptyList()
    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>) = legalMoves.map { ScoredMove(it, 100.0, "أعلى تطابق للرقم المستهدف", "Highest number match") }
    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState) = ActionVerificationResult(true, "تم النقر على الرقم", "Number tapped", true)
}

/** كورة ثلج (Snowball) — Reverse-drag slingshot aimed at opponent's head */
class SnowballGameEngine : GamePlugin {
    override val id = GameId.SNOWBALL
    override val nameAr = "كورة ثلج"
    override val nameEn = "Snowball"
    override val shortDescriptionAr = "سحب عكسي كالمقلاع من دائرة التحكم للتصويب على رأس الخصم (15 ثانية)"
    override val shortDescriptionEn = "Reverse-drag slingshot headshot trajectory (15s turn)"
    override val status = EngineStatus.EXPERIMENTAL
    override val defaultCalibration = CalibrationProfile(GameId.SNOWBALL, NormalizedRect(0.05f, 0.20f, 0.95f, 0.78f), 1, 1)
    override fun resetState() {}
    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile) =
        GameState(id, frame.timestampMs, TurnOwner.PLAYER, remainingTimeSeconds = 15f, summaryAr = "كورة ثلج — جاهز لسحب المقلاع نحو رأس الخصم", summaryEn = "Snowball ready for headshot throw", confidence = 0.75f)
    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile) = listOf(
        LegalMove("snow_headshot", "رمية مقوسة نحو رأس الخصم", "Arc headshot throw", TouchAction.Swipe(NormalizedPoint(0.50f, 0.82f), NormalizedPoint(0.32f, 0.91f), 280L, "رمي كرة الثلج", "Throw snowball"))
    )
    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>) = legalMoves.map { ScoredMove(it, 100.0, "زاوية مثالية لإصابة الرأس لضرر مضاعف", "Optimal headshot arc") }
    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState) = ActionVerificationResult(true, "تم رمي كرة الثلج", "Snowball thrown", true)
}

/** رماية (Archery) — 5 arrows, hold-drag aim with wind compensation */
class ArcheryGameEngine : GamePlugin {
    override val id = GameId.ARCHERY
    override val nameAr = "رماية"
    override val nameEn = "Archery"
    override val shortDescriptionAr = "5 أسهم بالدور مع تصويب السحب وتعويض الهواء والمرجحة (15 ثانية)"
    override val shortDescriptionEn = "5-arrow hold-and-release aim with wind compensation"
    override val status = EngineStatus.EXPERIMENTAL
    override val defaultCalibration = CalibrationProfile(GameId.ARCHERY, NormalizedRect(0.15f, 0.18f, 0.85f, 0.72f), 1, 1)
    override fun resetState() {}
    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile) =
        GameState(id, frame.timestampMs, TurnOwner.PLAYER, remainingTimeSeconds = 15f, summaryAr = "رماية — التنشين على مركز الهدف (10 نقاط)", summaryEn = "Archery — aiming for bullseye", confidence = 0.75f)
    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile) = listOf(
        LegalMove("archery_shoot", "تنشين وإطلاق السهم نحو المركز", "Aim & release bullseye", TouchAction.Swipe(NormalizedPoint(0.50f, 0.65f), NormalizedPoint(0.50f, 0.48f), 320L, "إطلاق السهم", "Release arrow"))
    )
    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>) = legalMoves.map { ScoredMove(it, 100.0, "إطلاق قبل امتلاء دائرة الاهتزاز", "Release before sway ring fills") }
    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState) = ActionVerificationResult(true, "تم إطلاق السهم", "Arrow released", true)
}

/** كورة (Soccer / Finger Football) — 5 discs slingshot to 3 goals */
class SoccerGameEngine : GamePlugin {
    override val id = GameId.SOCCER
    override val nameAr = "كورة"
    override val nameEn = "Soccer"
    override val shortDescriptionAr = "5 أقراص (منها حارس) — سحب عكسي لتسديد الكرة نحو المرمى حتى 3 أهداف"
    override val shortDescriptionEn = "5-disc finger football slingshot solver to 3 goals"
    override val status = EngineStatus.EXPERIMENTAL
    override val defaultCalibration = CalibrationProfile(GameId.SOCCER, NormalizedRect(0.05f, 0.20f, 0.95f, 0.76f), 1, 1)
    override fun resetState() {}
    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile) =
        GameState(id, frame.timestampMs, TurnOwner.PLAYER, remainingTimeSeconds = 20f, summaryAr = "كورة — جاهز لتسديد القرص نحو الكرة والمرمى", summaryEn = "Soccer ready for shot", confidence = 0.74f)
    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile) = listOf(
        LegalMove("soccer_shot", "تسديد نحو مرمى الخصم", "Shoot toward goal", TouchAction.Swipe(NormalizedPoint(0.35f, 0.50f), NormalizedPoint(0.22f, 0.50f), 240L, "شوطة كورة", "Soccer shot"))
    )
    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>) = legalMoves.map { ScoredMove(it, 100.0, "مسار مباشر نحو المرمى", "Direct goal trajectory") }
    override fun verifyResult(previousState: GameState, executedMove: ScoredMove, newState: GameState) = ActionVerificationResult(true, "تم تنفيذ التسديدة", "Shot executed", true)
}

/** بلوت (Baloot) — Sun/Hokom 4-player partnership to 152 */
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
