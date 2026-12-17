package com.aigameassistant.telegram.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aigameassistant.telegram.games.memory.CardSlotStatus
import com.aigameassistant.telegram.games.memory.MemoryDebugBoardState
import com.aigameassistant.telegram.ui.theme.AmberWarn
import com.aigameassistant.telegram.ui.theme.CyanGlow
import com.aigameassistant.telegram.ui.theme.EmeraldOk
import com.aigameassistant.telegram.ui.theme.IndigoGlow
import com.aigameassistant.telegram.ui.theme.LocalGlassTokens
import com.aigameassistant.telegram.ui.theme.RoseDanger

/**
 * Lightweight Glassmorphism panel designed for 60fps performance on Samsung Galaxy Note 9 (API 29).
 * Uses layered translucent fills + luminous 1dp gradient borders instead of heavy GPU blurs.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    strong: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val tokens = LocalGlassTokens.current
    val shape = RoundedCornerShape(20.dp)
    val bgColor = if (strong) tokens.cardSurfaceStrong else tokens.cardSurface
    val borderBrush = Brush.linearGradient(
        listOf(tokens.cardBorder.copy(alpha = 0.7f), tokens.cardBorder.copy(alpha = 0.2f))
    )

    val cardModifier = modifier
        .clip(shape)
        .background(bgColor)
        .border(BorderStroke(1.dp, borderBrush), shape)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
        .padding(16.dp)

    Column(modifier = cardModifier, content = content)
}

@Composable
fun StatusPill(
    label: String,
    active: Boolean,
    accentColor: Color = if (active) EmeraldOk else AmberWarn
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(accentColor.copy(alpha = 0.16f))
            .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(accentColor)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = accentColor,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
fun GlassPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = CyanGlow,
    contentColor: Color = Color.White
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor
        )
    ) {
        Text(text = text, fontWeight = FontWeight.Bold, color = contentColor)
    }
}

@Composable
fun GlassOutlineButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    borderColor: Color = CyanGlow
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(46.dp),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, borderColor.copy(alpha = 0.65f))
    ) {
        Text(text = text, color = borderColor, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * Visual Debug Mode component for the 5x6 Memory (ذاكرة) board.
 * Displays all 30 slots, learned symbol IDs, collected status, and highlighted next target(s).
 */
@Composable
fun MemoryDebugBoardPreview(
    debugState: MemoryDebugBoardState,
    isArabic: Boolean,
    modifier: Modifier = Modifier
) {
    GlassCard(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isArabic) "وضع التصحيح البصري (5×6)" else "Visual Debug Grid (5x6)",
                style = MaterialTheme.typography.titleMedium,
                color = LocalGlassTokens.current.primaryText
            )
            StatusPill(
                label = if (isArabic) "أزواج معروفة: ${debugState.knownPairsCount}" else "Known Pairs: ${debugState.knownPairsCount}",
                active = debugState.knownPairsCount > 0,
                accentColor = if (debugState.knownPairsCount > 0) EmeraldOk else CyanGlow
            )
        }
        Spacer(Modifier.height(10.dp))

        for (r in 0 until debugState.rows) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                for (c in 0 until debugState.columns) {
                    val idx = r * debugState.columns + c
                    val slot = debugState.slots.getOrNull(idx)
                    val isTarget = debugState.highlightedTargetIds.contains(idx)

                    val (bg, border, text) = when (slot?.status) {
                        CardSlotStatus.COLLECTED -> Triple(
                            EmeraldOk.copy(alpha = 0.20f),
                            EmeraldOk,
                            "✓"
                        )
                        CardSlotStatus.CURRENTLY_REVEALED -> Triple(
                            CyanGlow.copy(alpha = 0.30f),
                            CyanGlow,
                            "S${slot.symbolGroupId ?: "?"}"
                        )
                        CardSlotStatus.KNOWN_FACE_DOWN -> Triple(
                            IndigoGlow.copy(alpha = 0.25f),
                            IndigoGlow,
                            "M${slot.symbolGroupId ?: "?"}"
                        )
                        else -> Triple(
                            Color.White.copy(alpha = 0.06f),
                            Color.White.copy(alpha = 0.20f),
                            "${idx + 1}"
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1.15f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(bg)
                            .border(
                                width = if (isTarget) 2.dp else 1.dp,
                                color = if (isTarget) AmberWarn else border,
                                shape = RoundedCornerShape(8.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = text,
                            fontSize = 11.sp,
                            fontWeight = if (isTarget) FontWeight.Bold else FontWeight.Medium,
                            color = LocalGlassTokens.current.primaryText
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PermissionDisclosureDialog(
    title: String,
    body: String,
    confirmText: String,
    cancelText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = { Text(body, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            Button(onClick = onConfirm) { Text(confirmText) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(cancelText) }
        }
    )
}
