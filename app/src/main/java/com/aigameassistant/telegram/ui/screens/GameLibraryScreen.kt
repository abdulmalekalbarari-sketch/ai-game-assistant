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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aigameassistant.telegram.domain.model.AppLanguage
import com.aigameassistant.telegram.domain.model.EngineStatus
import com.aigameassistant.telegram.domain.model.GameId
import com.aigameassistant.telegram.ui.components.GlassCard
import com.aigameassistant.telegram.ui.components.GlassPrimaryButton
import com.aigameassistant.telegram.ui.components.StatusPill
import com.aigameassistant.telegram.ui.theme.AmberWarn
import com.aigameassistant.telegram.ui.theme.CyanGlow
import com.aigameassistant.telegram.ui.theme.EmeraldOk
import com.aigameassistant.telegram.ui.theme.IndigoGlow
import com.aigameassistant.telegram.ui.theme.LocalGlassTokens
import com.aigameassistant.telegram.ui.viewmodel.MainUiState

@Composable
fun GameLibraryScreen(
    uiState: MainUiState,
    onSelectAndOpen: (GameId) -> Unit,
    onOpenDiscovery: () -> Unit
) {
    val isAr = uiState.settings.language == AppLanguage.ARABIC
    val tokens = LocalGlassTokens.current

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (isAr) "مكتبة محركات الألعاب (9 ألعاب)" else "Game Engine Library (9 Games)",
                style = MaterialTheme.typography.headlineSmall,
                color = tokens.primaryText
            )
            Text(
                text = if (isAr) "يتم التمييز بوضوح بين المحركات المكتملة والتجريبية والتي تحتاج معايرة." else "Clearly distinguishes implemented, experimental, and calibration-required engines.",
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.secondaryText
            )
        }

        items(uiState.plugins) { plugin ->
            val badgeColor = when (plugin.status) {
                EngineStatus.IMPLEMENTED, EngineStatus.TESTED_ON_DEVICE -> EmeraldOk
                EngineStatus.EXPERIMENTAL -> CyanGlow
                EngineStatus.CALIBRATION_REQUIRED -> AmberWarn
                EngineStatus.PLANNED -> IndigoGlow
            }
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isAr) "${plugin.nameAr} — ${plugin.nameEn}" else "${plugin.nameEn} — ${plugin.nameAr}",
                            style = MaterialTheme.typography.titleMedium,
                            color = tokens.primaryText
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (isAr) plugin.shortDescriptionAr else plugin.shortDescriptionEn,
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.secondaryText
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusPill(
                        label = if (isAr) plugin.status.labelAr else plugin.status.labelEn,
                        active = true,
                        accentColor = badgeColor
                    )
                    GlassPrimaryButton(
                        text = if (isAr) "فتح المحرك" else "Open",
                        onClick = { onSelectAndOpen(plugin.id) }
                    )
                }
            }
        }

        item {
            GlassCard(strong = true, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (isAr) "وضع اكتشاف الألعاب غير المعروفة" else "Unknown Game Discovery Mode",
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.primaryText
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (isAr) "تحليل واجهة لعبة جديدة وإنشاء ملف قواعد قابل للتجربة في الوضع المساعد." else "Inspect an unfamiliar game UI, define rules, and validate in Assisted Mode.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.secondaryText
                )
                Spacer(Modifier.height(10.dp))
                GlassPrimaryButton(
                    text = if (isAr) "فتح وضع الاكتشاف" else "Open Discovery",
                    onClick = onOpenDiscovery,
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = IndigoGlow
                )
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}
