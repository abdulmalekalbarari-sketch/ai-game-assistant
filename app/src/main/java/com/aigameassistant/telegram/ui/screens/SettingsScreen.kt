package com.aigameassistant.telegram.ui.screens

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aigameassistant.telegram.domain.model.AppLanguage
import com.aigameassistant.telegram.domain.model.AppThemeMode
import com.aigameassistant.telegram.domain.model.CaptureQuality
import com.aigameassistant.telegram.ui.components.GlassCard
import com.aigameassistant.telegram.ui.components.GlassOutlineButton
import com.aigameassistant.telegram.ui.theme.CyanGlow
import com.aigameassistant.telegram.ui.theme.LocalGlassTokens
import com.aigameassistant.telegram.ui.viewmodel.MainUiState

@Composable
fun SettingsScreen(
    uiState: MainUiState,
    onLanguageChange: (AppLanguage) -> Unit,
    onThemeChange: (AppThemeMode) -> Unit,
    onQualityChange: (CaptureQuality) -> Unit,
    onIntervalChange: (Long) -> Unit,
    onTouchDelayChange: (Long) -> Unit,
    onCloudToggle: (Boolean) -> Unit
) {
    val s = uiState.settings
    val isAr = s.language == AppLanguage.ARABIC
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
                text = if (isAr) "الإعدادات والخصوصية" else "Settings & Privacy",
                style = MaterialTheme.typography.headlineSmall,
                color = tokens.primaryText
            )
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(if (isAr) "اللغة والمظهر" else "Language & Theme", style = MaterialTheme.typography.titleMedium, color = tokens.primaryText)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    GlassOutlineButton(
                        text = "العربية (RTL)",
                        onClick = { onLanguageChange(AppLanguage.ARABIC) },
                        modifier = Modifier.weight(1f),
                        borderColor = if (isAr) CyanGlow else tokens.secondaryText
                    )
                    GlassOutlineButton(
                        text = "English",
                        onClick = { onLanguageChange(AppLanguage.ENGLISH) },
                        modifier = Modifier.weight(1f),
                        borderColor = if (!isAr) CyanGlow else tokens.secondaryText
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isAr) "سمة الزجاج الداكن (Dark Glass)" else "Dark Glass Theme",
                        color = tokens.primaryText
                    )
                    Switch(
                        checked = s.themeMode == AppThemeMode.DARK_GLASS,
                        onCheckedChange = { dark ->
                            onThemeChange(if (dark) AppThemeMode.DARK_GLASS else AppThemeMode.LIGHT_GLASS)
                        }
                    )
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(if (isAr) "أداء التقاط الشاشة واللمس (Note 9)" else "Capture & Touch Performance", style = MaterialTheme.typography.titleMedium, color = tokens.primaryText)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    CaptureQuality.entries.forEach { q ->
                        GlassOutlineButton(
                            text = if (isAr) q.name else q.name,
                            onClick = { onQualityChange(q) },
                            modifier = Modifier.weight(1f),
                            borderColor = if (s.captureQuality == q) CyanGlow else tokens.secondaryText
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("${if (isAr) "تردد المعالجة" else "Processing Interval"}: ${s.processingIntervalMs} ms", color = tokens.primaryText)
                Slider(
                    value = s.processingIntervalMs.toFloat(),
                    onValueChange = { onIntervalChange(it.toLong()) },
                    valueRange = 200f..1200f
                )
                Text("${if (isAr) "تأخير اللمس" else "Touch Delay"}: ${s.touchDelayMs} ms", color = tokens.primaryText)
                Slider(
                    value = s.touchDelayMs.toFloat(),
                    onValueChange = { onTouchDelayChange(it.toLong()) },
                    valueRange = 50f..600f
                )
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(if (isAr) "الذكاء السحابي والخصوصية" else "Cloud AI & Privacy", style = MaterialTheme.typography.titleMedium, color = tokens.primaryText)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isAr) "تفعيل الذكاء السحابي (اختياري)" else "Enable Cloud AI (Optional)",
                        color = tokens.primaryText
                    )
                    Switch(checked = s.cloudAiEnabled, onCheckedChange = onCloudToggle)
                }
                Text(
                    text = if (isAr) "لا يتم إرسال أي لقطة شاشة كاملة أبداً. يتم قص منطقة اللعبة فقط بعد موافقتك الصريحة، ولا تُحفظ مفاتيح API داخل التطبيق." else "Full-screen captures are never uploaded. Only cropped game ROIs are sent with explicit consent; no hardcoded API keys.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.secondaryText
                )
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(if (isAr) "معلومات التشخيص للجهاز" else "Device Diagnostics", style = MaterialTheme.typography.titleMedium, color = tokens.primaryText)
                Spacer(Modifier.height(6.dp))
                Text("Device: ${Build.MANUFACTURER} ${Build.MODEL}", color = tokens.secondaryText)
                Text("Android API: ${Build.VERSION.SDK_INT} (Release ${Build.VERSION.RELEASE})", color = tokens.secondaryText)
                Text("Frames Processed: ${uiState.captureStatus.framesProcessed} | Skipped Static: ${uiState.captureStatus.framesSkippedStatic}", color = tokens.secondaryText)
                Text("Registered Plugins: ${uiState.plugins.size}", color = tokens.secondaryText)
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}
