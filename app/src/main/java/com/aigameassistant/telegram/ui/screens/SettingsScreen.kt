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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.aigameassistant.telegram.domain.model.AppLanguage
import com.aigameassistant.telegram.domain.model.AppThemeMode
import com.aigameassistant.telegram.domain.model.CaptureQuality
import com.aigameassistant.telegram.ui.components.GlassCard
import com.aigameassistant.telegram.ui.components.GlassOutlineButton
import com.aigameassistant.telegram.ui.components.GlassPrimaryButton
import com.aigameassistant.telegram.ui.components.StatusPill
import com.aigameassistant.telegram.ui.theme.AmberWarn
import com.aigameassistant.telegram.ui.theme.CyanGlow
import com.aigameassistant.telegram.ui.theme.EmeraldOk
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
    onCloudToggle: (Boolean) -> Unit,
    onSaveApiKey: (String) -> Unit,
    onTestApiKey: (String) -> Unit
) {
    val s = uiState.settings
    val isAr = s.language == AppLanguage.ARABIC
    val tokens = LocalGlassTokens.current
    var apiKeyInput by remember(s.cloudApiKey) { mutableStateOf(s.cloudApiKey) }
    var savedBanner by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (isAr) "الإعدادات والذكاء السحابي" else "Settings & Cloud AI",
                style = MaterialTheme.typography.headlineSmall,
                color = tokens.primaryText
            )
        }

        // Gemini API Key Card
        item {
            GlassCard(strong = true, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isAr) "مفتاح Gemini API (للألعاب السحابية)" else "Gemini API Key",
                        style = MaterialTheme.typography.titleMedium,
                        color = tokens.primaryText,
                        fontWeight = FontWeight.Bold
                    )
                    StatusPill(
                        label = if (s.cloudApiKey.isNotBlank()) {
                            if (isAr) "محفوظ ✓" else "Saved ✓"
                        } else {
                            if (isAr) "غير مضاف" else "Not Set"
                        },
                        active = s.cloudApiKey.isNotBlank(),
                        accentColor = if (s.cloudApiKey.isNotBlank()) EmeraldOk else AmberWarn
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (isAr) "يُحفظ المفتاح محلياً وسرياً على جوالك فقط، ويُستخدم عند الضغط على زر (🤖 ذكاء) في الاختصار العائم." else "Stored locally on your device only and used when tapping 🤖 on the floating bar.",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.secondaryText
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = {
                        apiKeyInput = it
                        savedBanner = false
                    },
                    label = { Text(if (isAr) "الصق مفتاح Gemini API هنا" else "Paste Gemini API Key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    GlassPrimaryButton(
                        text = if (savedBanner) {
                            if (isAr) "تم الحفظ ✓" else "Saved ✓"
                        } else {
                            if (isAr) "حفظ المفتاح" else "Save Key"
                        },
                        onClick = {
                            onSaveApiKey(apiKeyInput)
                            savedBanner = true
                        },
                        modifier = Modifier.weight(1f),
                        containerColor = EmeraldOk,
                        contentColor = Color.White
                    )
                    GlassOutlineButton(
                        text = if (uiState.cloudTestLoading) {
                            if (isAr) "جاري الفحص..." else "Testing..."
                        } else {
                            if (isAr) "اختبار الاتصال" else "Test Connection"
                        },
                        onClick = { onTestApiKey(apiKeyInput) },
                        modifier = Modifier.weight(1f),
                        borderColor = CyanGlow
                    )
                }
                uiState.cloudTestResult?.let { msg ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (msg.startsWith("✅")) EmeraldOk else AmberWarn,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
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
                            text = q.name,
                            onClick = { onQualityChange(q) },
                            modifier = Modifier.weight(1f),
                            borderColor = if (s.captureQuality == q) CyanGlow else tokens.secondaryText
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("${if (isAr) "سرعة اللعب المحلي" else "Local Speed"}: ${s.processingIntervalMs} ms", color = tokens.primaryText)
                Slider(
                    value = s.processingIntervalMs.toFloat(),
                    onValueChange = { onIntervalChange(it.toLong()) },
                    valueRange = 60f..1200f
                )
                Text("${if (isAr) "تأخير اللمس" else "Touch Delay"}: ${s.touchDelayMs} ms", color = tokens.primaryText)
                Slider(
                    value = s.touchDelayMs.toFloat(),
                    onValueChange = { onTouchDelayChange(it.toLong()) },
                    valueRange = 0f..500f
                )
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(if (isAr) "معلومات الجهاز" else "Device Info", style = MaterialTheme.typography.titleMedium, color = tokens.primaryText)
                Spacer(Modifier.height(6.dp))
                Text("Device: ${Build.MANUFACTURER} ${Build.MODEL}", color = tokens.secondaryText)
                Text("Android API: ${Build.VERSION.SDK_INT} (Release ${Build.VERSION.RELEASE})", color = tokens.secondaryText)
                Text("Cloud Games: ${s.cloudGameIds.size} | Total Plugins: ${uiState.plugins.size}", color = tokens.secondaryText)
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}
