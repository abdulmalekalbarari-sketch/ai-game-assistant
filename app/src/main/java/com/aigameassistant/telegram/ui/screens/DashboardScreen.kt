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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aigameassistant.telegram.domain.model.AppLanguage
import com.aigameassistant.telegram.domain.model.AppThemeMode
import com.aigameassistant.telegram.domain.model.OperatingMode
import com.aigameassistant.telegram.ui.components.GlassCard
import com.aigameassistant.telegram.ui.components.GlassOutlineButton
import com.aigameassistant.telegram.ui.components.GlassPrimaryButton
import com.aigameassistant.telegram.ui.components.StatusPill
import com.aigameassistant.telegram.ui.theme.AmberWarn
import com.aigameassistant.telegram.ui.theme.CyanGlow
import com.aigameassistant.telegram.ui.theme.EmeraldOk
import com.aigameassistant.telegram.ui.theme.LocalGlassTokens
import com.aigameassistant.telegram.ui.theme.RoseDanger
import com.aigameassistant.telegram.ui.viewmodel.MainUiState

@Composable
fun DashboardScreen(
    uiState: MainUiState,
    hasOverlayPermission: Boolean,
    onOpenLibrary: () -> Unit,
    onOpenControl: () -> Unit,
    onOpenCalibration: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onRequestStartCapture: () -> Unit,
    onStopCapture: () -> Unit,
    onSelectMode: (OperatingMode) -> Unit,
    onSpeedChange: (Long) -> Unit,
    onToggleTheme: (AppThemeMode) -> Unit,
    onToggleCurrentGameCloud: () -> Unit
) {
    val isAr = uiState.settings.language == AppLanguage.ARABIC
    val tokens = LocalGlassTokens.current
    val selectedPlugin = uiState.plugins.firstOrNull { it.id == uiState.selectedGameId }
    val isCapturing = uiState.captureStatus.isCapturing

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header Welcome Card
        item {
            Spacer(Modifier.height(8.dp))
            GlassCard(strong = true, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Psychology,
                            contentDescription = null,
                            tint = CyanGlow
                        )
                        Column {
                            Text(
                                text = if (isAr) "مساعد الألعاب الذكي" else "AI Game Assistant",
                                style = MaterialTheme.typography.headlineSmall,
                                color = tokens.primaryText
                            )
                            Text(
                                text = if (isAr) "لوحة سريعة ومبسطة لجهاز Galaxy Note 9" else "Simple Glass Dashboard for Galaxy Note 9",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.secondaryText
                            )
                        }
                    }
                    StatusPill(
                        label = if (isCapturing) {
                            if (isAr) "يعمل الآن" else "Active"
                        } else {
                            if (isAr) "جاهز" else "Ready"
                        },
                        active = isCapturing,
                        accentColor = if (isCapturing) EmeraldOk else CyanGlow
                    )
                }
            }
        }

        // Card 1: Games Card (tap anywhere to view all 23 games)
        item {
            GlassCard(
                strong = true,
                modifier = Modifier.fillMaxWidth(),
                onClick = onOpenLibrary
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Extension, contentDescription = null, tint = CyanGlow)
                        Text(
                            text = if (isAr) "الألعاب (${uiState.plugins.size} لعبة)" else "Games (${uiState.plugins.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = tokens.primaryText,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    StatusPill(
                        label = if (isAr) "اضغط للاختيار" else "Tap to Pick",
                        active = true,
                        accentColor = CyanGlow
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = selectedPlugin?.let {
                        if (isAr) "اللعبة الحالية: ${it.nameAr}" else "Selected: ${it.nameEn}"
                    } ?: "-",
                    style = MaterialTheme.typography.titleSmall,
                    color = CyanGlow,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = selectedPlugin?.let {
                        if (isAr) it.shortDescriptionAr else it.shortDescriptionEn
                    } ?: "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.secondaryText
                )
                Spacer(Modifier.height(10.dp))
                val usesCloud = uiState.settings.usesCloudFor(uiState.selectedGameId)
                GlassOutlineButton(
                    text = if (usesCloud) {
                        if (isAr) "نوع الذكاء لهذه اللعبة: 🤖 سحابي (اضغط للتبديل لمحلي)" else "AI Mode: 🤖 Cloud (Tap for Local)"
                    } else {
                        if (isAr) "نوع الذكاء لهذه اللعبة: 📱 محلي (اضغط للتبديل لسحابي)" else "AI Mode: 📱 Local (Tap for Cloud)"
                    },
                    onClick = onToggleCurrentGameCloud,
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = if (usesCloud) CyanGlow else EmeraldOk
                )
            }
        }

        // Card 2: The 3 Permissions in One Place (Toggle & Status)
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = EmeraldOk)
                    Text(
                        text = if (isAr) "الأذونات الثلاثة (تحكم مباشر)" else "Three Permissions",
                        style = MaterialTheme.typography.titleMedium,
                        color = tokens.primaryText,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.height(10.dp))

                // Permission 1: Accessibility (Auto Touch)
                PermissionToggleRow(
                    title = if (isAr) "1. إمكانية الوصول (اللمس التلقائي)" else "1. Accessibility (Auto Touch)",
                    subtitle = if (uiState.accessibilityConnected) {
                        if (isAr) "مفعّل وجاهز للعب" else "Enabled"
                    } else {
                        if (isAr) "اضغط لتفعيله من الضبط" else "Tap to enable"
                    },
                    checked = uiState.accessibilityConnected,
                    onToggle = { onOpenAccessibilitySettings() }
                )

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = tokens.cardBorder.copy(alpha = 0.25f)
                )

                // Permission 2: Appear on Top (Floating Pill)
                PermissionToggleRow(
                    title = if (isAr) "2. الاختصار العائم (فوق تيليجرام)" else "2. Floating Pill (Appear on Top)",
                    subtitle = if (hasOverlayPermission) {
                        if (isAr) "مفعّل — سيظهر الاختصار فوق تيليجرام" else "Enabled"
                    } else {
                        if (isAr) "اضغط للسماح بالظهور فوق التطبيقات" else "Tap to allow overlay"
                    },
                    checked = hasOverlayPermission,
                    onToggle = { onOpenOverlaySettings() }
                )

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = tokens.cardBorder.copy(alpha = 0.25f)
                )

                // Permission 3: Screen Capture (Start/Stop Assistant + Floating Pill)
                PermissionToggleRow(
                    title = if (isAr) "3. تصوير الشاشة وتشغيل المساعد" else "3. Screen Capture & Assistant",
                    subtitle = if (isCapturing) {
                        if (isAr) "يعمل الآن ويقرأ الشاشة" else "Capturing now"
                    } else {
                        if (isAr) "اضغط لبدء القراءة وإظهار الاختصار العائم" else "Tap to start capture"
                    },
                    checked = isCapturing,
                    onToggle = { enabled ->
                        if (enabled) onRequestStartCapture() else onStopCapture()
                    }
                )
            }
        }

        // Card 3: Quick Control (Mode, Speed & Big Start/Stop Button)
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Speed, contentDescription = null, tint = CyanGlow)
                    Text(
                        text = if (isAr) "التحكم السريع والسرعة" else "Quick Control & Speed",
                        style = MaterialTheme.typography.titleMedium,
                        color = tokens.primaryText,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val autoSelected = uiState.operatingMode == OperatingMode.AUTOMATIC
                    val assistedSelected = uiState.operatingMode == OperatingMode.ASSISTED
                    GlassPrimaryButton(
                        text = if (isAr) "الوضع التلقائي" else "Automatic",
                        onClick = { onSelectMode(OperatingMode.AUTOMATIC) },
                        modifier = Modifier.weight(1f),
                        containerColor = if (autoSelected) EmeraldOk else tokens.cardSurfaceStrong,
                        contentColor = if (autoSelected) Color.White else tokens.primaryText
                    )
                    GlassPrimaryButton(
                        text = if (isAr) "الوضع المساعد" else "Assisted",
                        onClick = { onSelectMode(OperatingMode.ASSISTED) },
                        modifier = Modifier.weight(1f),
                        containerColor = if (assistedSelected) CyanGlow else tokens.cardSurfaceStrong,
                        contentColor = if (assistedSelected) Color.White else tokens.primaryText
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (isAr) "سرعة اللعب" else "Play Speed",
                        color = tokens.primaryText,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "${uiState.settings.processingIntervalMs} ms",
                        color = CyanGlow,
                        fontWeight = FontWeight.Bold
                    )
                }
                Slider(
                    value = uiState.settings.processingIntervalMs.toFloat(),
                    onValueChange = { onSpeedChange(it.toLong()) },
                    valueRange = 60f..900f
                )

                Spacer(Modifier.height(8.dp))
                if (!isCapturing) {
                    GlassPrimaryButton(
                        text = if (isAr) "تشغيل المساعد وإظهار الاختصار العائم" else "Start Assistant & Floating Pill",
                        onClick = onRequestStartCapture,
                        modifier = Modifier.fillMaxWidth(),
                        containerColor = EmeraldOk,
                        contentColor = Color.White
                    )
                } else {
                    GlassPrimaryButton(
                        text = if (isAr) "إيقاف المساعد فوراً" else "Stop Assistant",
                        onClick = onStopCapture,
                        modifier = Modifier.fillMaxWidth(),
                        containerColor = RoseDanger,
                        contentColor = Color.White
                    )
                }
            }
        }

        // Card 4: Appearance & Quick Tools
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Tune, contentDescription = null, tint = CyanGlow)
                    Text(
                        text = if (isAr) "المظهر والأدوات" else "Theme & Tools",
                        style = MaterialTheme.typography.titleMedium,
                        color = tokens.primaryText,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isAr) "المظهر الزجاجي الداكن" else "Dark Glass Theme",
                        color = tokens.primaryText
                    )
                    Switch(
                        checked = uiState.settings.themeMode == AppThemeMode.DARK_GLASS,
                        onCheckedChange = { dark ->
                            onToggleTheme(if (dark) AppThemeMode.DARK_GLASS else AppThemeMode.LIGHT_GLASS)
                        }
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlassOutlineButton(
                        text = if (isAr) "شاشة المراقبة" else "Monitor",
                        onClick = onOpenControl,
                        modifier = Modifier.weight(1f)
                    )
                    GlassOutlineButton(
                        text = if (isAr) "معايرة اللوحة" else "Calibrate",
                        onClick = onOpenCalibration,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        item { Spacer(Modifier.height(20.dp)) }
    }
}

@Composable
private fun PermissionToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val tokens = LocalGlassTokens.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = title,
                color = tokens.primaryText,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.bodyLarge
            )
            Text(
                text = subtitle,
                color = if (checked) EmeraldOk else AmberWarn,
                style = MaterialTheme.typography.bodySmall
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onToggle
        )
    }
}
