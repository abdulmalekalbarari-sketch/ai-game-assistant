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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aigameassistant.telegram.domain.model.AppLanguage
import com.aigameassistant.telegram.ui.components.GlassCard
import com.aigameassistant.telegram.ui.components.GlassOutlineButton
import com.aigameassistant.telegram.ui.components.GlassPrimaryButton
import com.aigameassistant.telegram.ui.components.StatusPill
import com.aigameassistant.telegram.ui.theme.AmberWarn
import com.aigameassistant.telegram.ui.theme.CyanGlow
import com.aigameassistant.telegram.ui.theme.EmeraldOk
import com.aigameassistant.telegram.ui.theme.IndigoGlow
import com.aigameassistant.telegram.ui.theme.LocalGlassTokens
import com.aigameassistant.telegram.ui.viewmodel.MainUiState

@Composable
fun DashboardScreen(
    uiState: MainUiState,
    onQuickStart: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenCalibration: () -> Unit,
    onOpenDiscovery: () -> Unit
) {
    val isAr = uiState.settings.language == AppLanguage.ARABIC
    val tokens = LocalGlassTokens.current
    val selectedPlugin = uiState.plugins.firstOrNull { it.id == uiState.selectedGameId }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            GlassCard(strong = true, modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(
                        imageVector = Icons.Default.Psychology,
                        contentDescription = null,
                        tint = CyanGlow
                    )
                    Column {
                        Text(
                            text = if (isAr) "مساعد ألعاب تيليجرام الذكي" else "AI Telegram Game Assistant",
                            style = MaterialTheme.typography.headlineSmall,
                            color = tokens.primaryText
                        )
                        Text(
                            text = if (isAr) "مرحباً بك — هجين محلي/سحابي محسّن لجهاز Galaxy Note 9" else "Welcome — Hybrid Local/Cloud Engine optimized for Galaxy Note 9",
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.secondaryText
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusPill(
                        label = if (uiState.captureStatus.isCapturing) {
                            if (isAr) "المساعد نشط" else "Active"
                        } else {
                            if (isAr) "في وضع الاستعداد" else "Standby"
                        },
                        active = uiState.captureStatus.isCapturing
                    )
                    StatusPill(
                        label = if (isAr) "الذكاء المحلي: متصل" else "Local AI: Ready",
                        active = true,
                        accentColor = EmeraldOk
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusPill(
                        label = if (uiState.settings.cloudAiEnabled) {
                            if (isAr) "السحابي: مفعّل" else "Cloud AI: On"
                        } else {
                            if (isAr) "السحابي: معطّل (محلي فقط)" else "Cloud AI: Off (Offline)"
                        },
                        active = uiState.settings.cloudAiEnabled,
                        accentColor = if (uiState.settings.cloudAiEnabled) IndigoGlow else tokens.secondaryText
                    )
                    StatusPill(
                        label = if (uiState.accessibilityConnected) {
                            if (isAr) "اللمس: مصرح" else "Touch: Authorized"
                        } else {
                            if (isAr) "اللمس: غير مفعّل" else "Touch: Not Enabled"
                        },
                        active = uiState.accessibilityConnected,
                        accentColor = if (uiState.accessibilityConnected) EmeraldOk else AmberWarn
                    )
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (isAr) "اللعبة المختارة حالياً" else "Selected Game",
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.secondaryText
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = selectedPlugin?.let { if (isAr) "${it.nameAr} (${it.nameEn})" else "${it.nameEn} (${it.nameAr})" } ?: "-",
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.primaryText
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = selectedPlugin?.let { if (isAr) it.shortDescriptionAr else it.shortDescriptionEn } ?: "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.secondaryText
                )
                Spacer(Modifier.height(14.dp))
                GlassPrimaryButton(
                    text = if (isAr) "بدء سريع للمساعد" else "Quick Start Assistant",
                    onClick = onQuickStart,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlassOutlineButton(
                        text = if (isAr) "معايرة اللوحة" else "Calibrate",
                        onClick = onOpenCalibration,
                        modifier = Modifier.weight(1f)
                    )
                    GlassOutlineButton(
                        text = if (isAr) "اكتشاف لعبة جديدة" else "Discover Game",
                        onClick = onOpenDiscovery,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isAr) "محركات الألعاب المثبتة (${uiState.plugins.size})" else "Installed Engines (${uiState.plugins.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.primaryText
                )
                GlassOutlineButton(
                    text = if (isAr) "المكتبة" else "Library",
                    onClick = onOpenLibrary
                )
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (isAr) "آخر المباريات المسجلة محلياً" else "Recent Local Matches",
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.primaryText
                )
                Spacer(Modifier.height(8.dp))
                if (uiState.recentMatches.isEmpty()) {
                    Text(
                        text = if (isAr) "لا توجد مباريات مسجلة بعد — ابدأ جولة ذاكرة لتسجيل النتائج محلياً." else "No recorded matches yet. Start a Memory session to log history locally.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.secondaryText
                    )
                } else {
                    uiState.recentMatches.take(5).forEach { match ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${match.gameNameAr} (${match.modeUsed.labelAr})",
                                color = tokens.primaryText,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "${match.playerScore} - ${match.opponentScore} | ${match.durationSeconds}s",
                                color = CyanGlow
                            )
                        }
                    }
                }
            }
        }

        items(uiState.plugins.take(3)) { plugin ->
            GlassCard(modifier = Modifier.fillMaxWidth(), onClick = onOpenLibrary) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isAr) plugin.nameAr else plugin.nameEn,
                        style = MaterialTheme.typography.titleMedium,
                        color = tokens.primaryText
                    )
                    StatusPill(
                        label = if (isAr) plugin.status.labelAr else plugin.status.labelEn,
                        active = true,
                        accentColor = CyanGlow
                    )
                }
            }
        }

        item { Spacer(Modifier.height(18.dp)) }
    }
}
