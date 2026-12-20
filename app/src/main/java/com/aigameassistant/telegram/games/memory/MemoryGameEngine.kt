package com.aigameassistant.telegram.games.memory

import android.graphics.Bitmap
import android.graphics.Color
import com.aigameassistant.telegram.domain.model.ActionVerificationResult
import com.aigameassistant.telegram.platform.capture.MemoryXRayState
import com.aigameassistant.telegram.platform.capture.ScreenCaptureManager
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
import com.aigameassistant.telegram.vision.VisualSignature
import kotlin.math.abs

enum class CardSlotStatus {
    UNKNOWN_FACE_DOWN,
    KNOWN_FACE_DOWN,
    CURRENTLY_REVEALED,
    COLLECTED
}

data class CardSlotState(
    val positionId: Int,
    val row: Int,
    val col: Int,
    val status: CardSlotStatus,
    val symbolGroupId: Int? = null,
    val lastSignature: VisualSignature? = null,
    val seenCount: Int = 0
)

data class MemoryDebugBoardState(
    val columns: Int = 5,
    val rows: Int = 6,
    val slots: List<CardSlotState>,
    val knownPairsCount: Int,
    val collectedPairsCount: Int,
    val playerPairs: Int,
    val opponentPairs: Int,
    val consecutiveTimeouts: Int,
    val remainingSeconds: Float,
    val highlightedTargetIds: List<Int> = emptyList()
)

/**
 * Complete, end-to-end Memory Game (ذاكرة) Engine.
 *
 * Specifications implemented:
 * - 5 columns x 6 rows = 30 cards (15 matching pairs).
 * - First player to collect 8 pairs wins.
 * - 15-second turn limit with configurable safety margin; 3 consecutive timeouts = loss.
 * - Dynamic card-back calibration (never assumes card images in advance).
 * - Robust visual identity matching (64-bit dHash + 48-bin RGB histogram) tolerant to
 *   slight scaling, animation, and Telegram WebView compression.
 * - Optimal memory strategy:
 *   1. If a known pair exists among uncollected face-down cards -> play both immediately.
 *   2. If 1 card is currently revealed and its partner is in memory -> tap the partner immediately.
 *   3. Otherwise explore an unknown uncollected face-down card to maximize information gain.
 * - Never selects an already collected card.
 */
class MemoryGameEngine(
    private val vision: ComputerVisionEngine = ComputerVisionEngine(),
    var similarityThreshold: Float = 0.80f,
    var turnLimitSeconds: Float = 15.0f,
    var safetyMarginSeconds: Float = 2.5f
) : GamePlugin {

    override val id: GameId = GameId.MEMORY
    override val nameAr: String = "ذاكرة"
    override val nameEn: String = "Memory"
    override val shortDescriptionAr: String = "شبكة 5×6 (30 بطاقة) — تتبع بصري ذكي للأزواج ومؤقت 15 ثانية"
    override val shortDescriptionEn: String = "5x6 grid (30 cards) — visual pair memory & 15s timer strategy"
    override val status: EngineStatus = EngineStatus.IMPLEMENTED

    override val defaultCalibration: CalibrationProfile = CalibrationProfile(
        gameId = GameId.MEMORY,
        boardRegion = NormalizedRect(0.069f, 0.188f, 0.932f, 0.858f),
        timerRegion = NormalizedRect(0.35f, 0.12f, 0.65f, 0.18f),
        scoreRegion = NormalizedRect(0.05f, 0.06f, 0.95f, 0.12f),
        gridColumns = COLUMNS,
        gridRows = ROWS,
        cellPaddingRatio = 0.12f
    )

    private val slots = Array(TOTAL_CARDS) { idx ->
        CardSlotState(
            positionId = idx,
            row = idx / COLUMNS,
            col = idx % COLUMNS,
            status = CardSlotStatus.UNKNOWN_FACE_DOWN
        )
    }

    private val symbolPrototypes = mutableMapOf<Int, VisualSignature>()
    private var nextSymbolGroupId = 1

    private var cardBackReference: VisualSignature? = null
    private var emptySlotReference: VisualSignature? = null

    private var playerPairs: Int = 0
    private var opponentPairs: Int = 0
    private var currentTurn: TurnOwner = TurnOwner.PLAYER
    private var turnStartedAtMs: Long = 0L
    private var consecutiveTimeouts: Int = 0
    private var lastRevealedPair: Pair<Int, Int>? = null
    private var lastHighlightedTargets: List<Int> = emptyList()
    private val revealedThumbnails = mutableMapOf<Int, Bitmap>()
    private val thumbnailWhiteScores = mutableMapOf<Int, Float>()
    private val thumbnailFirstSeenMs = mutableMapOf<Int, Long>()
    private val collectedStreak = IntArray(TOTAL_CARDS)
    private val openStreak = IntArray(TOTAL_CARDS)
    private val prevOpenSig = arrayOfNulls<VisualSignature>(TOTAL_CARDS)
    var xRayVisualOnlyMode: Boolean = true

    override fun resetState() {
        for (i in 0 until TOTAL_CARDS) {
            slots[i] = CardSlotState(
                positionId = i,
                row = i / COLUMNS,
                col = i % COLUMNS,
                status = CardSlotStatus.UNKNOWN_FACE_DOWN
            )
        }
        symbolPrototypes.clear()
        nextSymbolGroupId = 1
        cardBackReference = null
        emptySlotReference = null
        playerPairs = 0
        opponentPairs = 0
        currentTurn = TurnOwner.PLAYER
        turnStartedAtMs = 0L
        consecutiveTimeouts = 0
        lastRevealedPair = null
        lastHighlightedTargets = emptyList()
        revealedThumbnails.clear()
        thumbnailWhiteScores.clear()
        thumbnailFirstSeenMs.clear()
        collectedStreak.fill(0)
        openStreak.fill(0)
        prevOpenSig.fill(null)
        ScreenCaptureManager.updateMemoryXRay(MemoryXRayState(active = false))
    }

    /**
     * Direct programmatic state injection for unit testing or hybrid calibration.
     */
    fun recordObservedCard(positionId: Int, signature: VisualSignature, isCollected: Boolean = false) {
        require(positionId in 0 until TOTAL_CARDS)
        if (isCollected) {
            slots[positionId] = slots[positionId].copy(
                status = CardSlotStatus.COLLECTED,
                lastSignature = signature
            )
            return
        }
        val groupId = matchOrRegisterSymbol(signature)
        slots[positionId] = slots[positionId].copy(
            status = CardSlotStatus.CURRENTLY_REVEALED,
            symbolGroupId = groupId,
            lastSignature = signature,
            seenCount = slots[positionId].seenCount + 1
        )
    }

    fun markCardsFaceDown(vararg positionIds: Int) {
        for (pos in positionIds) {
            if (pos in 0 until TOTAL_CARDS && slots[pos].status != CardSlotStatus.COLLECTED) {
                val hasMemory = slots[pos].symbolGroupId != null
                slots[pos] = slots[pos].copy(
                    status = if (hasMemory) CardSlotStatus.KNOWN_FACE_DOWN else CardSlotStatus.UNKNOWN_FACE_DOWN
                )
            }
        }
    }

    fun markPairCollected(posA: Int, posB: Int, byPlayer: Boolean) {
        if (posA in 0 until TOTAL_CARDS) {
            slots[posA] = slots[posA].copy(status = CardSlotStatus.COLLECTED)
        }
        if (posB in 0 until TOTAL_CARDS) {
            slots[posB] = slots[posB].copy(status = CardSlotStatus.COLLECTED)
        }
        if (byPlayer) {
            playerPairs++
            consecutiveTimeouts = 0
            currentTurn = TurnOwner.PLAYER
        } else {
            opponentPairs++
            currentTurn = TurnOwner.OPPONENT
        }
        turnStartedAtMs = System.currentTimeMillis()
    }

    fun onAttemptFailed(posA: Int, posB: Int) {
        markCardsFaceDown(posA, posB)
        currentTurn = if (currentTurn == TurnOwner.PLAYER) TurnOwner.OPPONENT else TurnOwner.PLAYER
        turnStartedAtMs = System.currentTimeMillis()
    }

    fun onTurnTimeout(nowMs: Long = System.currentTimeMillis()): Boolean {
        consecutiveTimeouts++
        currentTurn = TurnOwner.OPPONENT
        turnStartedAtMs = nowMs
        return consecutiveTimeouts >= MAX_CONSECUTIVE_TIMEOUTS
    }

    fun setTurnOwner(owner: TurnOwner, nowMs: Long = System.currentTimeMillis()) {
        if (currentTurn != owner) {
            currentTurn = owner
            turnStartedAtMs = nowMs
        }
    }

    fun getSlotSnapshot(): List<CardSlotState> = slots.toList()

    fun findKnownMatchingPairs(): List<Pair<Int, Int>> {
        val byGroup = mutableMapOf<Int, MutableList<Int>>()
        for (slot in slots) {
            if (slot.status == CardSlotStatus.KNOWN_FACE_DOWN && slot.symbolGroupId != null) {
                byGroup.getOrPut(slot.symbolGroupId) { mutableListOf() }.add(slot.positionId)
            }
        }
        val pairs = mutableListOf<Pair<Int, Int>>()
        for ((_, positions) in byGroup) {
            if (positions.size >= 2) {
                pairs.add(positions[0] to positions[1])
            }
        }
        return pairs
    }

    override fun analyzeFrame(frame: FrameData, calibration: CalibrationProfile): GameState {
        // STRICT GUARD: Only run & show overlay when the actual Sawa sky-blue Memory screen is visible!
        if (!isMemoryScreenActive(frame)) {
            ScreenCaptureManager.updateMemoryXRay(MemoryXRayState(active = false))
            return GameState(
                gameId = id,
                timestampMs = frame.timestampMs,
                turnOwner = TurnOwner.UNKNOWN,
                summaryAr = "في انتظار شاشة لعبة الذاكرة (خارج اللعبة)...",
                summaryEn = "Waiting for Memory game screen...",
                confidence = 0f
            )
        }
        if (turnStartedAtMs == 0L) {
            turnStartedAtMs = frame.timestampMs
        }

        val cells = vision.computeGridCells(
            screenWidth = frame.width,
            screenHeight = frame.height,
            boardRegion = calibration.boardRegion,
            columns = COLUMNS,
            rows = ROWS,
            paddingRatio = calibration.cellPaddingRatio
        )

        val cellSignatures = cells.map { cell -> vision.extractSignature(frame.crop(cell)) }

        // Step 1: Wait until the real 30-card board is visible before locking card-back reference (and auto-reset on new match)
        if (cellSignatures.size == TOTAL_CARDS) {
            val texturedCount = cellSignatures.count { it.luminanceStdDev >= 15f }
            val candidateBack = findConsensusCardBack(cellSignatures)
            val matchingBackCount = cellSignatures.count { vision.computeSimilarity(it, candidateBack) >= 0.84f }
            val collectedNow = slots.count { it.status == CardSlotStatus.COLLECTED }

            if (cardBackReference == null) {
                if (texturedCount >= 18 && matchingBackCount >= 16) {
                    cardBackReference = candidateBack
                } else {
                    return GameState(
                        gameId = id,
                        timestampMs = frame.timestampMs,
                        turnOwner = TurnOwner.UNKNOWN,
                        summaryAr = "في انتظار ظهور لوحة لعبة ذاكرة في تيليجرام...",
                        summaryEn = "Waiting for Memory board...",
                        confidence = 0f
                    )
                }
            } else if (collectedNow >= 26 && texturedCount >= 20 && matchingBackCount >= 18) {
                resetState()
                cardBackReference = candidateBack
            }
        }

        val backRef = cardBackReference
        val currentlyRevealed = mutableListOf<Int>()
        val candidateNewCaptures = mutableListOf<Pair<Int, Float>>()

        for (idx in 0 until minOf(TOTAL_CARDS, cellSignatures.size)) {
            val existing = slots[idx]
            if (existing.status == CardSlotStatus.COLLECTED) {
                openStreak[idx] = 0
                continue
            }

            val sig = cellSignatures[idx]
            val simToBack = backRef?.let { vision.computeSimilarity(sig, it) } ?: 1f

            // Detect empty/collected slot (very low luminance variance & very different from card back)
            val looksEmpty = sig.luminanceStdDev < 8.5f && simToBack < 0.72f
            if (looksEmpty) {
                if (emptySlotReference == null) emptySlotReference = sig
                slots[idx] = existing.copy(status = CardSlotStatus.COLLECTED, lastSignature = sig)
                revealedThumbnails.remove(idx)
                thumbnailWhiteScores.remove(idx)
                thumbnailFirstSeenMs.remove(idx)
                openStreak[idx] = 0
                continue
            }

            val simToEmpty = emptySlotReference?.let { vision.computeSimilarity(sig, it) } ?: 0f
            if (emptySlotReference != null && simToEmpty >= 0.90f && sig.luminanceStdDev < 12f) {
                slots[idx] = existing.copy(status = CardSlotStatus.COLLECTED, lastSignature = sig)
                revealedThumbnails.remove(idx)
                thumbnailWhiteScores.remove(idx)
                thumbnailFirstSeenMs.remove(idx)
                openStreak[idx] = 0
                continue
            }

            if (simToBack >= 0.84f) {
                // Card is face down
                openStreak[idx] = 0
                prevOpenSig[idx] = null
                slots[idx] = existing.copy(
                    status = if (existing.symbolGroupId != null) {
                        CardSlotStatus.KNOWN_FACE_DOWN
                    } else {
                        CardSlotStatus.UNKNOWN_FACE_DOWN
                    },
                    lastSignature = sig
                )
            } else {
                // Card appears face up — verify it is STATIONARY (identical pixels across 2 frames),
                // NOT a matched card flying upward across the slot!
                val whiteRatio = computeCardWhiteRatio(frame, calibration.boardRegion, idx)
                val firstSeen = thumbnailFirstSeenMs[idx]
                if (whiteRatio >= 0.28f) {
                    val prev = prevOpenSig[idx]
                    if (prev != null && vision.computeSimilarity(prev, sig) >= 0.94f) {
                        openStreak[idx]++
                    } else {
                        // First frame seeing this image OR card is still moving/flying -> keep at 1
                        openStreak[idx] = 1
                    }
                    prevOpenSig[idx] = sig
                } else {
                    openStreak[idx] = 0
                    prevOpenSig[idx] = null
                }

                val groupId = matchOrRegisterSymbol(sig)
                slots[idx] = existing.copy(
                    status = CardSlotStatus.CURRENTLY_REVEALED,
                    symbolGroupId = groupId,
                    lastSignature = sig,
                    seenCount = existing.seenCount + 1
                )
                currentlyRevealed.add(idx)

                // Queue for pinning ONLY if stationary for >= 2 consecutive frames (blocks 1-frame flying cards!)
                val withinCaptureWindow = (firstSeen == null) || ((frame.timestampMs - firstSeen) <= 1300L)
                if (withinCaptureWindow && openStreak[idx] >= 2) {
                    val prevWhite = thumbnailWhiteScores[idx] ?: 0f
                    if (firstSeen == null || whiteRatio > prevWhite + 0.012f) {
                        candidateNewCaptures.add(idx to whiteRatio)
                    }
                }
            }
        }

        // In Memory at most 2 cards can ever be newly opened simultaneously.
        // If 3+ previously-unseen slots suddenly trigger on the same frame, it's a flying pair animation -> ignore!
        val brandNewCount = candidateNewCaptures.count { !revealedThumbnails.containsKey(it.first) }
        if (brandNewCount <= 2) {
            for ((idx, whiteRatio) in candidateNewCaptures) {
                cropCardThumbnail(frame, calibration.boardRegion, idx)?.let { bmp ->
                    revealedThumbnails[idx] = bmp
                    thumbnailWhiteScores[idx] = whiteRatio
                    if (thumbnailFirstSeenMs[idx] == null) {
                        thumbnailFirstSeenMs[idx] = frame.timestampMs
                    }
                }
            }
        }

        // Check if two revealed cards share the same visual identity -> match!
        if (currentlyRevealed.size == 2) {
            val a = currentlyRevealed[0]
            val b = currentlyRevealed[1]
            val ga = slots[a].symbolGroupId
            val gb = slots[b].symbolGroupId
            if (ga != null && ga == gb && lastRevealedPair != (a to b)) {
                lastRevealedPair = a to b
                markPairCollected(a, b, byPlayer = (currentTurn == TurnOwner.PLAYER))
            }
        } else if (currentlyRevealed.isEmpty()) {
            lastRevealedPair = null
        }

        val elapsedSec = ((frame.timestampMs - turnStartedAtMs).coerceAtLeast(0L)) / 1000f
        val remainingSec = (turnLimitSeconds - elapsedSec).coerceAtLeast(0f)
        val collectedCards = slots.count { it.status == CardSlotStatus.COLLECTED }
        val collectedPairs = collectedCards / 2
        val knownPairs = findKnownMatchingPairs()

        val isWinOrLoss = playerPairs >= WINNING_PAIRS ||
            opponentPairs >= WINNING_PAIRS ||
            collectedPairs >= TOTAL_PAIRS ||
            consecutiveTimeouts >= MAX_CONSECUTIVE_TIMEOUTS

        val debugState = MemoryDebugBoardState(
            columns = COLUMNS,
            rows = ROWS,
            slots = slots.toList(),
            knownPairsCount = knownPairs.size,
            collectedPairsCount = collectedPairs,
            playerPairs = playerPairs,
            opponentPairs = opponentPairs,
            consecutiveTimeouts = consecutiveTimeouts,
            remainingSeconds = remainingSec,
            highlightedTargetIds = lastHighlightedTargets
        )

        val summaryAr = when {
            playerPairs >= WINNING_PAIRS -> "فوز! تم جمع $playerPairs أزواج"
            opponentPairs >= WINNING_PAIRS -> "انتهت المباراة — فاز الخصم ($opponentPairs أزواج)"
            consecutiveTimeouts >= MAX_CONSECUTIVE_TIMEOUTS -> "خسارة بسبب 3 انتهاءات وقت متتالية"
            knownPairs.isNotEmpty() -> "تم اكتشاف ${knownPairs.size} زوج معروف جاهز للجمع"
            currentlyRevealed.size == 1 -> "بطاقة مكشوفة في الموقع #${currentlyRevealed[0] + 1}"
            else -> "تم مسح $TOTAL_CARDS بطاقة — تم جمع $collectedPairs/$TOTAL_PAIRS أزواج"
        }

        val summaryEn = when {
            playerPairs >= WINNING_PAIRS -> "Victory! Collected $playerPairs pairs"
            opponentPairs >= WINNING_PAIRS -> "Match over — opponent reached $opponentPairs pairs"
            consecutiveTimeouts >= MAX_CONSECUTIVE_TIMEOUTS -> "Lost due to 3 consecutive timeouts"
            knownPairs.isNotEmpty() -> "${knownPairs.size} known matching pair(s) ready"
            currentlyRevealed.size == 1 -> "1 card revealed at slot #${currentlyRevealed[0] + 1}"
            else -> "Scanned $TOTAL_CARDS cards — $collectedPairs/$TOTAL_PAIRS pairs collected"
        }

        // Push real miniature thumbnails for all currently face-down cards that we have seen before
        val hiddenThumbs = mutableMapOf<Int, Bitmap>()
        val pairColors = mutableMapOf<Int, Int>()
        val palette = intArrayOf(
            Color.parseColor("#EE10B981"),
            Color.parseColor("#EEF59E0B"),
            Color.parseColor("#EEF43F5E"),
            Color.parseColor("#EEA855F7"),
            Color.parseColor("#EE38BDF8")
        )
        knownPairs.forEachIndexed { pairIdx, (a, b) ->
            val c = palette[pairIdx % palette.size]
            pairColors[a] = c
            pairColors[b] = c
        }
        // Remove thumbnails ONLY if the outer card band turns >=82% pure sky-blue for 2 consecutive frames
        val iter = revealedThumbnails.entries.iterator()
        while (iter.hasNext()) {
            val (slotIdx, _) = iter.next()
            if (isCardBandPureSkyBlue(frame, calibration.boardRegion, slotIdx)) {
                collectedStreak[slotIdx]++
                if (collectedStreak[slotIdx] >= 2) {
                    iter.remove()
                    thumbnailWhiteScores.remove(slotIdx)
                    thumbnailFirstSeenMs.remove(slotIdx)
                    collectedStreak[slotIdx] = 0
                }
            } else {
                collectedStreak[slotIdx] = 0
            }
        }
        // Keep ALL remaining saved thumbnails rock-solid & steadily drawn (ZERO flickering!)
        for ((slotIdx, bmp) in revealedThumbnails) {
            hiddenThumbs[slotIdx] = bmp
        }
        ScreenCaptureManager.updateMemoryXRay(
            MemoryXRayState(
                active = true,
                boardRegion = calibration.boardRegion,
                columns = COLUMNS,
                rows = ROWS,
                hiddenCardThumbnails = hiddenThumbs,
                pairBadgeColors = pairColors
            )
        )
        ScreenCaptureManager.updateFloatingStatus("👁️ الذاكرة الشفافة: محفوظ ${revealedThumbnails.size} كرت | أزواج: ${knownPairs.size}")

        // Detect dark "اقلب كارتين" pill below row 6 (x: 0.39..0.61, y: 0.845..0.880) on Sawa Note 9
        val myTurnPillPresent = detectYourTurnPill(frame)
        val effectiveTurn = if (myTurnPillPresent) TurnOwner.PLAYER else TurnOwner.OPPONENT

        return GameState(
            gameId = GameId.MEMORY,
            timestampMs = frame.timestampMs,
            turnOwner = effectiveTurn,
            playerScore = playerPairs,
            opponentScore = opponentPairs,
            remainingTimeSeconds = remainingSec,
            isGameOver = isWinOrLoss,
            summaryAr = summaryAr,
            summaryEn = summaryEn,
            confidence = if (cardBackReference != null) 0.92f else 0.65f,
            extras = mapOf(
                EXTRA_DEBUG_STATE to debugState,
                EXTRA_REVEALED_IDS to currentlyRevealed,
                EXTRA_KNOWN_PAIRS to knownPairs
            )
        )
    }

    override fun generateLegalMoves(state: GameState, calibration: CalibrationProfile): List<LegalMove> {
        if (xRayVisualOnlyMode) return emptyList()
        if (state.isGameOver) return emptyList()

        val revealed = slots.filter { it.status == CardSlotStatus.CURRENTLY_REVEALED }
        val selectableFaceDown = slots.filter {
            it.status == CardSlotStatus.UNKNOWN_FACE_DOWN || it.status == CardSlotStatus.KNOWN_FACE_DOWN
        }

        if (selectableFaceDown.isEmpty()) return emptyList()

        val moves = mutableListOf<LegalMove>()

        // If 0 cards are revealed and we have a known matching pair, expose direct pair-collection moves
        if (revealed.isEmpty()) {
            val knownPairs = findKnownMatchingPairs()
            for ((posA, posB) in knownPairs) {
                val ptA = slotCenterNormalized(posA, calibration)
                val ptB = slotCenterNormalized(posB, calibration)
                moves.add(
                    LegalMove(
                        id = "pair_${posA}_${posB}",
                        labelAr = "جمع الزوج المعروف (#${posA + 1} و #${posB + 1})",
                        labelEn = "Collect known pair (#${posA + 1} & #${posB + 1})",
                        action = TouchAction.Sequence(
                            steps = listOf(
                                TouchAction.Tap(ptA, descriptionAr = "فتح البطاقة #${posA + 1}", descriptionEn = "Tap card #${posA + 1}"),
                                TouchAction.Tap(ptB, descriptionAr = "فتح البطاقة #${posB + 1}", descriptionEn = "Tap card #${posB + 1}")
                            ),
                            delayBetweenStepsMs = 750L,
                            descriptionAr = "جمع الزوج المعروف #${posA + 1} و #${posB + 1}",
                            descriptionEn = "Collect known pair #${posA + 1} & #${posB + 1}"
                        ),
                        metadata = mapOf("type" to "KNOWN_PAIR", "posA" to posA, "posB" to posB)
                    )
                )
            }
        }

        // Single-card taps for every uncollected face-down card (never selects collected cards)
        for (slot in selectableFaceDown) {
            val pt = slotCenterNormalized(slot.positionId, calibration)
            val isMatchForRevealed = revealed.size == 1 &&
                slot.symbolGroupId != null &&
                slot.symbolGroupId == revealed[0].symbolGroupId

            val moveType = when {
                isMatchForRevealed -> "MATCH_REVEALED"
                slot.status == CardSlotStatus.UNKNOWN_FACE_DOWN -> "EXPLORE_UNKNOWN"
                else -> "KNOWN_SINGLE"
            }

            moves.add(
                LegalMove(
                    id = "tap_${slot.positionId}",
                    labelAr = "فتح البطاقة #${slot.positionId + 1} (صف ${slot.row + 1}، عمود ${slot.col + 1})",
                    labelEn = "Reveal card #${slot.positionId + 1} (R${slot.row + 1}, C${slot.col + 1})",
                    action = TouchAction.Tap(
                        target = pt,
                        descriptionAr = "نقر البطاقة #${slot.positionId + 1}",
                        descriptionEn = "Tap card #${slot.positionId + 1}"
                    ),
                    metadata = mapOf("type" to moveType, "pos" to slot.positionId)
                )
            )
        }

        return moves
    }

    override fun evaluateMoves(state: GameState, legalMoves: List<LegalMove>): List<ScoredMove> {
        val urgent = (state.remainingTimeSeconds ?: turnLimitSeconds) <= safetyMarginSeconds
        val scored = legalMoves.map { move ->
            when (move.metadata["type"]) {
                "MATCH_REVEALED" -> ScoredMove(
                    move = move,
                    score = 1000.0,
                    reasoningAr = "تطابق مؤكد مع البطاقة المكشوفة حالياً — جمع فوري للزوج",
                    reasoningEn = "Guaranteed match with currently revealed card"
                )
                "KNOWN_PAIR" -> ScoredMove(
                    move = move,
                    score = 950.0,
                    reasoningAr = "زوج محفوظ في الذاكرة — مضمون النجاح ويمنح محاولة إضافية",
                    reasoningEn = "Known pair in memory — guarantees score and extra turn"
                )
                "EXPLORE_UNKNOWN" -> {
                    val pos = (move.metadata["pos"] as? Int) ?: 0
                    // Slight preference for central/unseen cards; if urgent, pick immediately
                    val centerBias = 10.0 - abs((pos % COLUMNS) - 2) - abs((pos / COLUMNS) - 2.5)
                    ScoredMove(
                        move = move,
                        score = (if (urgent) 650.0 else 500.0) + centerBias,
                        reasoningAr = if (urgent) {
                            "استكشاف سريع لبطاقة مجهولة قبل انتهاء مهلة 15 ثانية"
                        } else {
                            "استكشاف بطاقة مجهولة لتوسيع الذاكرة البصرية"
                        },
                        reasoningEn = if (urgent) {
                            "Urgent exploration before 15s timer expires"
                        } else {
                            "Explore unseen card to maximize board knowledge"
                        }
                    )
                }
                else -> ScoredMove(
                    move = move,
                    score = 100.0,
                    reasoningAr = "بطاقة سبق كشفها دون زوج معروف حالياً",
                    reasoningEn = "Previously seen card without a known partner yet"
                )
            }
        }.sortedByDescending { it.score }

        // Update highlighted targets for visual debug mode
        val top = scored.firstOrNull()?.move
        lastHighlightedTargets = when (top?.metadata?.get("type")) {
            "KNOWN_PAIR" -> listOfNotNull(top.metadata["posA"] as? Int, top.metadata["posB"] as? Int)
            else -> listOfNotNull(top?.metadata?.get("pos") as? Int)
        }

        return scored
    }

    override fun verifyResult(
        previousState: GameState,
        executedMove: ScoredMove,
        newState: GameState
    ): ActionVerificationResult {
        val prevScore = previousState.playerScore ?: 0
        val newScore = newState.playerScore ?: 0
        if (newScore > prevScore) {
            return ActionVerificationResult(
                verified = true,
                messageAr = "تم تأكيد تطابق الزوج! النتيجة: $newScore",
                messageEn = "Pair match verified! Score: $newScore",
                stateChanged = true
            )
        }
        val prevRevealed = (previousState.extras[EXTRA_REVEALED_IDS] as? List<*>) ?: emptyList<Int>()
        val newRevealed = (newState.extras[EXTRA_REVEALED_IDS] as? List<*>) ?: emptyList<Int>()
        val changed = prevRevealed != newRevealed || previousState.summaryEn != newState.summaryEn
        return ActionVerificationResult(
            verified = changed,
            messageAr = if (changed) "تم تنفيذ الحركة وتحديث حالة اللوحة" else "بانتظار استجابة اللوحة",
            messageEn = if (changed) "Move reflected on board" else "Waiting for board response",
            stateChanged = changed
        )
    }

    private fun matchOrRegisterSymbol(signature: VisualSignature): Int {
        var bestGroup: Int? = null
        var bestSim = 0f
        for ((groupId, proto) in symbolPrototypes) {
            val sim = vision.computeSimilarity(signature, proto)
            if (sim > bestSim) {
                bestSim = sim
                bestGroup = groupId
            }
        }
        return if (bestGroup != null && bestSim >= similarityThreshold) {
            bestGroup
        } else {
            val id = nextSymbolGroupId++
            symbolPrototypes[id] = signature
            id
        }
    }

    private fun findConsensusCardBack(signatures: List<VisualSignature>): VisualSignature {
        var bestIdx = 0
        var bestNeighbors = -1
        for (i in signatures.indices) {
            var neighbors = 0
            for (j in signatures.indices) {
                if (i != j && vision.computeSimilarity(signatures[i], signatures[j]) >= 0.85f) {
                    neighbors++
                }
            }
            if (neighbors > bestNeighbors) {
                bestNeighbors = neighbors
                bestIdx = i
            }
        }
        return signatures[bestIdx]
    }

    private fun slotCenterNormalized(positionId: Int, calibration: CalibrationProfile): NormalizedPoint {
        val row = positionId / COLUMNS
        val col = positionId % COLUMNS
        val cellW = calibration.boardRegion.width / COLUMNS
        val cellH = calibration.boardRegion.height / ROWS
        return NormalizedPoint(
            x = calibration.boardRegion.left + (col + 0.5f) * cellW,
            y = calibration.boardRegion.top + (row + 0.5f) * cellH
        )
    }

    companion object {
        const val COLUMNS = 5
        const val ROWS = 6
        const val TOTAL_CARDS = 30
        const val TOTAL_PAIRS = 15
        const val WINNING_PAIRS = 8
        const val MAX_CONSECUTIVE_TIMEOUTS = 3
        const val EXTRA_DEBUG_STATE = "memory_debug_state"
        const val EXTRA_REVEALED_IDS = "memory_revealed_ids"
        const val EXTRA_KNOWN_PAIRS = "memory_known_pairs"
    }

    private fun detectYourTurnPill(frame: FrameData): Boolean {
        val x0 = (0.39f * frame.width).toInt().coerceIn(0, frame.width - 1)
        val x1 = (0.61f * frame.width).toInt().coerceIn(x0 + 1, frame.width)
        val y0 = (0.845f * frame.height).toInt().coerceIn(0, frame.height - 1)
        val y1 = (0.882f * frame.height).toInt().coerceIn(y0 + 1, frame.height)
        var darkTeal = 0
        var total = 0
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val px = frame.pixelAt(x, y)
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                // Dark teal/slate pill background around "اقلب كارتين"
                if (r < 75 && g in 55..135 && b in 70..155) darkTeal++
                total++
                x += 3
            }
            y += 3
        }
        return total > 0 && (darkTeal.toFloat() / total) >= 0.30f
    }

    private fun cropCardThumbnail(frame: FrameData, board: NormalizedRect, slotIdx: Int): Bitmap? {
        return try {
            val col = slotIdx % COLUMNS
            val row = slotIdx / COLUMNS
            val cellW = board.width / COLUMNS
            val cellH = board.height / ROWS
            val left = ((board.left + (col + 0.10f) * cellW) * frame.width).toInt().coerceIn(0, frame.width - 2)
            val top = ((board.top + (row + 0.10f) * cellH) * frame.height).toInt().coerceIn(0, frame.height - 2)
            val right = ((board.left + (col + 0.90f) * cellW) * frame.width).toInt().coerceIn(left + 1, frame.width)
            val bottom = ((board.top + (row + 0.90f) * cellH) * frame.height).toInt().coerceIn(top + 1, frame.height)
            val cw = right - left
            val ch = bottom - top
            if (cw < 8 || ch < 8) return null
            val subPixels = IntArray(cw * ch)
            for (y in 0 until ch) {
                val srcOffset = (top + y) * frame.width + left
                System.arraycopy(frame.pixels, srcOffset, subPixels, y * cw, cw)
            }
            val raw = Bitmap.createBitmap(subPixels, cw, ch, Bitmap.Config.ARGB_8888)
            val scaled = Bitmap.createScaledBitmap(raw, 72, 72, true)
            if (scaled !== raw) raw.recycle()
            scaled
        } catch (_: Throwable) {
            null
        }
    }

    private fun computeCardWhiteRatio(frame: FrameData, board: NormalizedRect, slotIdx: Int): Float {
        val col = slotIdx % COLUMNS
        val row = slotIdx / COLUMNS
        val cellW = board.width / COLUMNS
        val cellH = board.height / ROWS
        val left = ((board.left + (col + 0.16f) * cellW) * frame.width).toInt().coerceIn(0, frame.width - 2)
        val top = ((board.top + (row + 0.16f) * cellH) * frame.height).toInt().coerceIn(0, frame.height - 2)
        val right = ((board.left + (col + 0.84f) * cellW) * frame.width).toInt().coerceIn(left + 1, frame.width)
        val bottom = ((board.top + (row + 0.84f) * cellH) * frame.height).toInt().coerceIn(top + 1, frame.height)
        var whiteCount = 0
        var total = 0
        var y = top
        while (y < bottom) {
            var x = left
            while (x < right) {
                val p = frame.pixelAt(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (r > 205 && g > 205 && b > 205) whiteCount++
                total++
                x += 2
            }
            y += 2
        }
        return if (total > 0) whiteCount.toFloat() / total.toFloat() else 0f
    }

    private fun isSkyBluePx(r: Int, g: Int, b: Int): Boolean =
        b > 175 && g > 135 && r < 105 && (b - r) > 85

    /**
     * Strictly verifies we are on the real Sawa Memory sky-blue screen (never triggers on Telegram chat!).
     */
    private fun isMemoryScreenActive(frame: FrameData): Boolean {
        if (frame.width < 80 || frame.height < 120) return false
        val pts = arrayOf(
            0.03f to 0.30f, 0.97f to 0.30f,
            0.03f to 0.55f, 0.97f to 0.55f,
            0.03f to 0.78f, 0.97f to 0.78f
        )
        var skyHits = 0
        for ((xn, yn) in pts) {
            val p = frame.pixelAt(
                (xn * frame.width).toInt().coerceIn(0, frame.width - 1),
                (yn * frame.height).toInt().coerceIn(0, frame.height - 1)
            )
            if (isSkyBluePx((p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF)) skyHits++
        }
        return skyHits >= 4
    }

    /**
     * Checks the 2D outer top/bottom border bands of a card cell (row + 0.05..0.10 and 0.90..0.95).
     * Returns true ONLY when >= 82% of that band is pure Sawa sky-blue (meaning the card truly disappeared).
     */
    private fun isCardBandPureSkyBlue(frame: FrameData, board: NormalizedRect, slotIdx: Int): Boolean {
        val col = slotIdx % COLUMNS
        val row = slotIdx / COLUMNS
        val cellW = board.width / COLUMNS
        val cellH = board.height / ROWS
        val left = ((board.left + (col + 0.16f) * cellW) * frame.width).toInt().coerceIn(0, frame.width - 2)
        val right = ((board.left + (col + 0.84f) * cellW) * frame.width).toInt().coerceIn(left + 1, frame.width)
        val yBands = listOf(
            ((board.top + (row + 0.06f) * cellH) * frame.height).toInt().coerceIn(0, frame.height - 1),
            ((board.top + (row + 0.085f) * cellH) * frame.height).toInt().coerceIn(0, frame.height - 1),
            ((board.top + (row + 0.915f) * cellH) * frame.height).toInt().coerceIn(0, frame.height - 1),
            ((board.top + (row + 0.94f) * cellH) * frame.height).toInt().coerceIn(0, frame.height - 1)
        )
        var skyHits = 0
        var total = 0
        for (y in yBands) {
            var x = left
            while (x < right) {
                val p = frame.pixelAt(x, y)
                if (isSkyBluePx((p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF)) skyHits++
                total++
                x += 2
            }
        }
        return total > 0 && (skyHits.toFloat() / total.toFloat()) >= 0.82f
    }
}
