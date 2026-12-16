package com.aigameassistant.telegram.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aigameassistant.telegram.domain.model.AppLanguage
import com.aigameassistant.telegram.domain.model.CalibrationProfile
import com.aigameassistant.telegram.domain.model.GameId
import com.aigameassistant.telegram.domain.model.NormalizedRect
import com.aigameassistant.telegram.ui.components.GlassCard
import com.aigameassistant.telegram.ui.components.GlassPrimaryButton
import com.aigameassistant.telegram.ui.theme.LocalGlassTokens
import com.aigameassistant.telegram.ui.viewmodel.MainUiState

@Composable
fun CalibrationScreen(
    uiState: MainUiState,
    onSaveCalibration: (GameId, CalibrationProfile) -> Unit
) {
    val isAr = uiState.settings.language == AppLanguage.ARABIC
    val tokens = LocalGlassTokens.current
    val current = uiState.calibrations[uiState.selectedGameId]
        ?: CalibrationProfile(uiState.selectedGameId)

    var left by remember(uiState.selectedGameId) { mutableFloatStateOf(current.boardRegion.left) }
    var top by remember(uiState.selectedGameId) { mutableFloatStateOf(current.boardRegion.top) }
    var right by remember(uiState.selectedGameId) { mutableFloatStateOf(current.boardRegion.right) }
    var bottom by remember(uiState.selectedGameId) { mutableFloatStateOf(current.boardRegion.bottom) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlassCard(strong = true, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = if (isAr) "معايرة منطقة اللعب (إحداثيات نسبية)" else "Board Region Calibration (Normalized)",
                style = MaterialTheme.typography.headlineSmall,
                color = tokens.primaryText
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (isAr) "تتيح هذه المعايرة ضبط حدود اللوحة لتتطابق مع دقة Samsung Galaxy Note 9 أو أي جهاز آخر دون إحداثيات ثابتة." else "Align board bounds to your Telegram Mini App layout on Galaxy Note 9 without hardcoded pixels.",
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.secondaryText
            )

            Spacer(Modifier.height(12.dp))
            Text("${if (isAr) "الحد الأيسر" else "Left"}: ${(left * 100).toInt()}%", color = tokens.primaryText)
            Slider(value = left, onValueChange = { left = it.coerceAtMost(right - 0.1f) }, valueRange = 0f..0.45f)

            Text("${if (isAr) "الحد العلوي" else "Top"}: ${(top * 100).toInt()}%", color = tokens.primaryText)
            Slider(value = top, onValueChange = { top = it.coerceAtMost(bottom - 0.1f) }, valueRange = 0.05f..0.60f)

            Text("${if (isAr) "الحد الأيمن" else "Right"}: ${(right * 100).toInt()}%", color = tokens.primaryText)
            Slider(value = right, onValueChange = { right = it.coerceAtLeast(left + 0.1f) }, valueRange = 0.55f..1.0f)

            Text("${if (isAr) "الحد السفلي" else "Bottom"}: ${(bottom * 100).toInt()}%", color = tokens.primaryText)
            Slider(value = bottom, onValueChange = { bottom = it.coerceAtLeast(top + 0.1f) }, valueRange = 0.40f..0.98f)

            Spacer(Modifier.height(12.dp))
            GlassPrimaryButton(
                text = if (isAr) "حفظ المعايرة" else "Save Calibration",
                onClick = {
                    onSaveCalibration(
                        uiState.selectedGameId,
                        current.copy(boardRegion = NormalizedRect(left, top, right, bottom))
                    )
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
