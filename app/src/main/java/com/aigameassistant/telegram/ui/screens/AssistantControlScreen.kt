package com.aigameassistant.telegram.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aigameassistant.telegram.domain.model.AppLanguage
import com.aigameassistant.telegram.domain.model.OperatingMode
import com.aigameassistant.telegram.ui.components.GlassCard
import com.aigameassistant.telegram.ui.components.GlassOutlineButton
import com.aigameassistant.telegram.ui.components.GlassPrimaryButton
import com.aigameassistant.telegram.ui.components.MemoryDebugBoardPreview
import com.aigameassistant.telegram.ui.components.StatusPill
import com.aigameassistant.telegram.ui.theme.AmberWarn
import com.aigameassistant.telegram.ui.theme.CyanGlow
import com.aigameassistant.telegram.ui.theme.EmeraldOk
import com.aigameassistant.telegram.ui.theme.LocalGlassTokens
import com.aigameassistant.telegram.ui.theme.RoseDanger
import com.aigameassistant.telegram.ui.viewmodel.MainUiState

@Composable
fun AssistantControlScreen(
    uiState: MainUiState,
    onRequestStartCapture: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onSelectMode: (OperatingMode) -> Unit,
    onConfirmAssistedMove: () -> Unit,
    onRequestAccessibility: () -> Unit
) {
    val isAr = uiState.settings.language == AppLanguage.ARABIC
    val tokens = LocalGlassTokens.current
    val plugin = uiState.plugins.firstOrNull { it.id == uiState.selectedGameId }
    val gs = uiState.currentGameState

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            GlassCard(strong = true, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = if (isAr) "لوحة التحكم بالمساعد" else "Assistant Control",
                            style = MaterialTheme.typography.headlineSmall,
                            color = tokens.primaryText
                        )
                        Text(
                            text = plugin?.let { if (isAr) "اللعبة: ${it.nameAr}" else "Game: ${it.nameEn}" } ?: "",
                            color = CyanGlow,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    StatusPill(
                        label = if (uiState.captureStatus.isCapturing) {
                            if (uiState.captureStatus.isPaused) {
                                if (isAr) "متوقف مؤقتاً" else "Paused"
                            } else {
                                if (isAr) "يلتقط الشاشة" else "Capturing"
                            }
                        } else {
                            if (isAr) "متوقف" else "Stopped"
                        },
                        active = uiState.captureStatus.isCapturing && !uiState.captureStatus.isPaused
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    GlassPrimaryButton(
                        text = if (isAr) OperatingMode.ASSISTED.labelAr else OperatingMode.ASSISTED.labelEn,
                        onClick = { onSelectMode(OperatingMode.ASSISTED) },
                        modifier = Modifier.weight(1f),
                        containerColor = if (uiState.operatingMode == OperatingMode.ASSISTED) CyanGlow else tokens.cardSurfaceStrong,
                        contentColor = if (uiState.operatingMode == OperatingMode.ASSISTED) Color.White else tokens.primaryText
                    )
                    GlassPrimaryButton(
                        text = if (isAr) OperatingMode.AUTOMATIC.labelAr else OperatingMode.AUTOMATIC.labelEn,
                        onClick = { onSelectMode(OperatingMode.AUTOMATIC) },
                        modifier = Modifier.weight(1f),
                        containerColor = if (uiState.operatingMode == OperatingMode.AUTOMATIC) EmeraldOk else tokens.cardSurfaceStrong,
                        contentColor = if (uiState.operatingMode == OperatingMode.AUTOMATIC) Color.White else tokens.primaryText
                    )
                }
            }
        }

        if (!uiState.accessibilityConnected) {
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (isAr) "خدمة إمكانية الوصول مطلوبة لأتمتة اللمس" else "Accessibility Service Required for Touch",
                        color = AmberWarn,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (isAr) "تُستخدم فقط لتنفيذ النقرات المصرح بها على لوحة اللعبة ولا تقرأ رسائل تيليجرام." else "Used solely to dispatch authorized taps on the game board; never reads Telegram chats.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.secondaryText
                    )
                    Spacer(Modifier.height(8.dp))
                    GlassOutlineButton(
                        text = if (isAr) "تفعيل خدمة إمكانية الوصول" else "Enable Accessibility Service",
                        onClick = onRequestAccessibility,
                        modifier = Modifier.fillMaxWidth(),
                        borderColor = AmberWarn
                    )
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (isAr) "حالة اللعبة المكتشفة" else "Detected Game State",
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.primaryText
                )
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = if (isAr) "الدور: ${gs?.turnOwner?.labelAr ?: "-"}" else "Turn: ${gs?.turnOwner?.labelEn ?: "-"}",
                        color = tokens.primaryText
                    )
                    Text(
                        text = if (isAr) "النتيجة: ${gs?.playerScore ?: 0} - ${gs?.opponentScore ?: 0}" else "Score: ${gs?.playerScore ?: 0} - ${gs?.opponentScore ?: 0}",
                        color = CyanGlow,
                        fontWeight = FontWeight.Bold
                    )
                }
                gs?.remainingTimeSeconds?.let { sec ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (isAr) "الوقت المتبقي: ${"%.1f".format(sec)} ثانية" else "Remaining Time: ${"%.1f".format(sec)}s",
                        color = if (sec <= uiState.settings.memorySafetyMarginSec) RoseDanger else tokens.secondaryText
                    )
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { (sec / 15f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = if (sec <= uiState.settings.memorySafetyMarginSec) RoseDanger else CyanGlow
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (isAr) uiState.statusMessageAr else uiState.statusMessageEn,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.secondaryText
                )
                uiState.lastVerificationMessage?.let { v ->
                    Spacer(Modifier.height(4.dp))
                    Text(text = v, style = MaterialTheme.typography.labelMedium, color = EmeraldOk)
                }
            }
        }

        uiState.pendingRecommendation?.let { rec ->
            item {
                GlassCard(strong = true, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (isAr) "الإجراء المقترح" else "Recommended Action",
                        style = MaterialTheme.typography.titleMedium,
                        color = CyanGlow
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (isAr) rec.selectedMove.move.labelAr else rec.selectedMove.move.labelEn,
                        color = tokens.primaryText,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (isAr) rec.selectedMove.reasoningAr else rec.selectedMove.reasoningEn,
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.secondaryText
                    )
                    if (rec.requiresUserConfirmation) {
                        Spacer(Modifier.height(10.dp))
                        GlassPrimaryButton(
                            text = if (isAr) "تأكيد وتنفيذ الحركة" else "Confirm & Execute Move",
                            onClick = onConfirmAssistedMove,
                            modifier = Modifier.fillMaxWidth(),
                            containerColor = EmeraldOk
                        )
                    }
                }
            }
        }

        if (uiState.settings.debugOverlayEnabled && uiState.memoryDebugState != null) {
            item {
                MemoryDebugBoardPreview(
                    debugState = uiState.memoryDebugState,
                    isArabic = isAr
                )
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!uiState.captureStatus.isCapturing) {
                    GlassPrimaryButton(
                        text = if (isAr) "بدء المساعد" else "Start",
                        onClick = onRequestStartCapture,
                        modifier = Modifier.weight(1f),
                        containerColor = EmeraldOk
                    )
                } else if (uiState.captureStatus.isPaused) {
                    GlassPrimaryButton(
                        text = if (isAr) "استئناف" else "Resume",
                        onClick = onResume,
                        modifier = Modifier.weight(1f),
                        containerColor = CyanGlow
                    )
                } else {
                    GlassPrimaryButton(
                        text = if (isAr) "إيقاف مؤقت" else "Pause",
                        onClick = onPause,
                        modifier = Modifier.weight(1f),
                        containerColor = AmberWarn
                    )
                }

                GlassPrimaryButton(
                    text = if (isAr) "إيقاف فوري" else "Stop",
                    onClick = onStop,
                    modifier = Modifier.weight(1f),
                    containerColor = RoseDanger
                )
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}
