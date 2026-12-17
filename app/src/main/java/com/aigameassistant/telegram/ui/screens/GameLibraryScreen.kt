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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aigameassistant.telegram.domain.model.AppLanguage
import com.aigameassistant.telegram.domain.model.GameId
import com.aigameassistant.telegram.ui.components.GlassCard
import com.aigameassistant.telegram.ui.components.GlassOutlineButton
import com.aigameassistant.telegram.ui.components.GlassPrimaryButton
import com.aigameassistant.telegram.ui.theme.CyanGlow
import com.aigameassistant.telegram.ui.theme.EmeraldOk
import com.aigameassistant.telegram.ui.theme.IndigoGlow
import com.aigameassistant.telegram.ui.theme.LocalGlassTokens
import com.aigameassistant.telegram.ui.viewmodel.MainUiState

@Composable
fun GameLibraryScreen(
    uiState: MainUiState,
    onSelectAndOpen: (GameId) -> Unit,
    onToggleGameCloudMode: (GameId) -> Unit,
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
                text = if (isAr) "مكتبة الألعاب (${uiState.plugins.size} لعبة)" else "Game Library (${uiState.plugins.size} Games)",
                style = MaterialTheme.typography.headlineSmall,
                color = tokens.primaryText
            )
            Text(
                text = if (isAr) "يمكنك تبديل أي لعبة بين الذكاء المحلي (📱 سريع بدون إنترنت) أو الذكاء السحابي (🤖 Gemini) في أي وقت." else "Switch any game between Local AI (fast offline) and Cloud AI (Gemini) anytime.",
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.secondaryText
            )
        }

        items(uiState.plugins) { plugin ->
            val usesCloud = uiState.settings.usesCloudFor(plugin.id)
            val isSelected = uiState.selectedGameId == plugin.id

            GlassCard(strong = isSelected, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (isAr) "${plugin.nameAr} — ${plugin.nameEn}" else "${plugin.nameEn} — ${plugin.nameAr}",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isSelected) CyanGlow else tokens.primaryText,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (isAr) plugin.shortDescriptionAr else plugin.shortDescriptionEn,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.secondaryText
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlassOutlineButton(
                        text = if (usesCloud) {
                            if (isAr) "🤖 ذكاء سحابي" else "🤖 Cloud AI"
                        } else {
                            if (isAr) "📱 ذكاء محلي" else "📱 Local AI"
                        },
                        onClick = { onToggleGameCloudMode(plugin.id) },
                        modifier = Modifier.weight(1f),
                        borderColor = if (usesCloud) IndigoGlow else EmeraldOk
                    )
                    GlassPrimaryButton(
                        text = if (isSelected) {
                            if (isAr) "مختارة ✓" else "Selected ✓"
                        } else {
                            if (isAr) "اختيار اللعبة" else "Select"
                        },
                        onClick = { onSelectAndOpen(plugin.id) },
                        modifier = Modifier.weight(1f),
                        containerColor = if (isSelected) EmeraldOk else CyanGlow,
                        contentColor = Color.White
                    )
                }
            }
        }

        item {
            Spacer(Modifier.height(18.dp))
        }
    }
}
