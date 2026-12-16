package com.aigameassistant.telegram.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aigameassistant.telegram.domain.model.AppLanguage
import com.aigameassistant.telegram.domain.model.CustomGameProfile
import com.aigameassistant.telegram.ui.components.GlassCard
import com.aigameassistant.telegram.ui.components.GlassOutlineButton
import com.aigameassistant.telegram.ui.components.GlassPrimaryButton
import com.aigameassistant.telegram.ui.components.StatusPill
import com.aigameassistant.telegram.ui.theme.AmberWarn
import com.aigameassistant.telegram.ui.theme.EmeraldOk
import com.aigameassistant.telegram.ui.theme.LocalGlassTokens
import com.aigameassistant.telegram.ui.viewmodel.MainUiState

@Composable
fun GameDiscoveryScreen(
    uiState: MainUiState,
    onScanFrame: () -> Unit,
    onSaveProfile: (String, String) -> Unit,
    onMarkValidated: (CustomGameProfile) -> Unit
) {
    val isAr = uiState.settings.language == AppLanguage.ARABIC
    val tokens = LocalGlassTokens.current
    var gameName by remember { mutableStateOf("") }
    var rulesText by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            GlassCard(strong = true, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (isAr) "وضع اكتشاف الألعاب غير المعروفة" else "Unknown Game Discovery",
                    style = MaterialTheme.typography.headlineSmall,
                    color = tokens.primaryText
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (isAr) "لا يتم تنفيذ أي حركة تلقائية في لعبة غير معروفة قبل اختبار ملفها في الوضع المساعد." else "Automatic execution is blocked on unfamiliar games until validated in Assisted Mode.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.secondaryText
                )
                Spacer(Modifier.height(10.dp))
                GlassOutlineButton(
                    text = if (isAr) "مسح الواجهة ورصد المناطق التفاعلية (${uiState.discoveredZones.size})" else "Scan Interface Zones (${uiState.discoveredZones.size})",
                    onClick = onScanFrame,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = gameName,
                    onValueChange = { gameName = it },
                    label = { Text(if (isAr) "اسم اللعبة" else "Game Name") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = rulesText,
                    onValueChange = { rulesText = it },
                    label = { Text(if (isAr) "وصف قواعد اللعبة" else "Describe Game Rules") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                GlassPrimaryButton(
                    text = if (isAr) "حفظ ملف اللعبة" else "Save Game Profile",
                    onClick = {
                        onSaveProfile(gameName, rulesText)
                        gameName = ""
                        rulesText = ""
                    },
                    enabled = gameName.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        items(uiState.customProfiles) { profile ->
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(text = profile.name, style = MaterialTheme.typography.titleMedium, color = tokens.primaryText)
                Text(text = profile.rulesDescription, style = MaterialTheme.typography.bodyMedium, color = tokens.secondaryText)
                Spacer(Modifier.height(8.dp))
                StatusPill(
                    label = if (profile.validatedInAssistedMode) {
                        if (isAr) "تم التحقق في الوضع المساعد" else "Validated in Assisted Mode"
                    } else {
                        if (isAr) "يحتاج اختبار الوضع المساعد" else "Needs Assisted Validation"
                    },
                    active = profile.validatedInAssistedMode,
                    accentColor = if (profile.validatedInAssistedMode) EmeraldOk else AmberWarn
                )
                if (!profile.validatedInAssistedMode) {
                    Spacer(Modifier.height(8.dp))
                    GlassOutlineButton(
                        text = if (isAr) "تأكيد نجاح الاختبار في الوضع المساعد" else "Mark Assisted Test Passed",
                        onClick = { onMarkValidated(profile) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
        item { Spacer(Modifier.height(18.dp)) }
    }
}
