package com.aigameassistant.telegram.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aigameassistant.telegram.domain.model.AppLanguage
import com.aigameassistant.telegram.domain.model.AppSettings
import com.aigameassistant.telegram.domain.model.AppThemeMode
import com.aigameassistant.telegram.domain.model.CaptureQuality
import com.aigameassistant.telegram.domain.model.OperatingMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "assistant_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val LANGUAGE = stringPreferencesKey("language")
        val THEME = stringPreferencesKey("theme_mode")
        val CAPTURE_QUALITY = stringPreferencesKey("capture_quality")
        val PROCESSING_INTERVAL_MS = longPreferencesKey("processing_interval_ms")
        val TOUCH_DELAY_MS = longPreferencesKey("touch_delay_ms")
        val DEFAULT_MODE = stringPreferencesKey("default_mode")
        val CLOUD_AI_ENABLED = booleanPreferencesKey("cloud_ai_enabled")
        val CLOUD_CONSENT_GRANTED = booleanPreferencesKey("cloud_consent_granted")
        val DEBUG_OVERLAY = booleanPreferencesKey("debug_overlay_enabled")
        val MEMORY_SAFETY_MARGIN = floatPreferencesKey("memory_safety_margin_sec")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            language = prefs[Keys.LANGUAGE]?.let { runCatching { AppLanguage.valueOf(it) }.getOrNull() } ?: AppLanguage.ARABIC,
            themeMode = prefs[Keys.THEME]?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() } ?: AppThemeMode.DARK_GLASS,
            captureQuality = prefs[Keys.CAPTURE_QUALITY]?.let { runCatching { CaptureQuality.valueOf(it) }.getOrNull() } ?: CaptureQuality.BALANCED,
            processingIntervalMs = prefs[Keys.PROCESSING_INTERVAL_MS] ?: 450L,
            touchDelayMs = prefs[Keys.TOUCH_DELAY_MS] ?: 180L,
            defaultMode = prefs[Keys.DEFAULT_MODE]?.let { runCatching { OperatingMode.valueOf(it) }.getOrNull() } ?: OperatingMode.ASSISTED,
            cloudAiEnabled = prefs[Keys.CLOUD_AI_ENABLED] ?: false,
            cloudConsentGranted = prefs[Keys.CLOUD_CONSENT_GRANTED] ?: false,
            debugOverlayEnabled = prefs[Keys.DEBUG_OVERLAY] ?: true,
            memorySafetyMarginSec = prefs[Keys.MEMORY_SAFETY_MARGIN] ?: 2.5f
        )
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        context.settingsDataStore.edit { prefs ->
            val current = AppSettings(
                language = prefs[Keys.LANGUAGE]?.let { runCatching { AppLanguage.valueOf(it) }.getOrNull() } ?: AppLanguage.ARABIC,
                themeMode = prefs[Keys.THEME]?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() } ?: AppThemeMode.DARK_GLASS,
                captureQuality = prefs[Keys.CAPTURE_QUALITY]?.let { runCatching { CaptureQuality.valueOf(it) }.getOrNull() } ?: CaptureQuality.BALANCED,
                processingIntervalMs = prefs[Keys.PROCESSING_INTERVAL_MS] ?: 450L,
                touchDelayMs = prefs[Keys.TOUCH_DELAY_MS] ?: 180L,
                defaultMode = prefs[Keys.DEFAULT_MODE]?.let { runCatching { OperatingMode.valueOf(it) }.getOrNull() } ?: OperatingMode.ASSISTED,
                cloudAiEnabled = prefs[Keys.CLOUD_AI_ENABLED] ?: false,
                cloudConsentGranted = prefs[Keys.CLOUD_CONSENT_GRANTED] ?: false,
                debugOverlayEnabled = prefs[Keys.DEBUG_OVERLAY] ?: true,
                memorySafetyMarginSec = prefs[Keys.MEMORY_SAFETY_MARGIN] ?: 2.5f
            )
            val updated = transform(current)
            prefs[Keys.LANGUAGE] = updated.language.name
            prefs[Keys.THEME] = updated.themeMode.name
            prefs[Keys.CAPTURE_QUALITY] = updated.captureQuality.name
            prefs[Keys.PROCESSING_INTERVAL_MS] = updated.processingIntervalMs
            prefs[Keys.TOUCH_DELAY_MS] = updated.touchDelayMs
            prefs[Keys.DEFAULT_MODE] = updated.defaultMode.name
            prefs[Keys.CLOUD_AI_ENABLED] = updated.cloudAiEnabled
            prefs[Keys.CLOUD_CONSENT_GRANTED] = updated.cloudConsentGranted
            prefs[Keys.DEBUG_OVERLAY] = updated.debugOverlayEnabled
            prefs[Keys.MEMORY_SAFETY_MARGIN] = updated.memorySafetyMarginSec
        }
    }
}
