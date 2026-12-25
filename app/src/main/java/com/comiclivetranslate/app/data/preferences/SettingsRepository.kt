package com.comiclivetranslate.app.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.comiclivetranslate.app.domain.detector.ScreenStabilityTracker
import com.comiclivetranslate.app.domain.model.OcrEngineMode
import com.comiclivetranslate.app.domain.model.ReadingZonePreset
import com.comiclivetranslate.app.domain.model.SourceLanguage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "comic_live_translate_prefs",
)

data class UserSettings(
    val sourceLanguage: SourceLanguage = SourceLanguage.JAPANESE,
    val ocrEngineMode: OcrEngineMode = OcrEngineMode.FAST_MLKIT,
    val settleDelayMs: Long = ScreenStabilityTracker.DEFAULT_SETTLE_DELAY_MS,
    val readingZonePreset: ReadingZonePreset = ReadingZonePreset.FULLSCREEN,
    val topCropPercent: Int = 0,
    val bottomCropPercent: Int = 0,
    val fontScalePercent: Int = SettingsRepository.DEFAULT_FONT_SCALE_PERCENT,
    val pillOnRight: Boolean = false,
    val pillYFraction: Float = SettingsRepository.DEFAULT_PILL_Y_FRACTION,
    val compatibilityMediaProjection: Boolean = false,
    val restrictToSelectedApps: Boolean = false,
    val allowedPackages: Set<String> = emptySet(),
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val SOURCE_LANGUAGE = stringPreferencesKey("source_language")
        val OCR_ENGINE_MODE = stringPreferencesKey("ocr_engine_mode")
        val SETTLE_DELAY_MS = longPreferencesKey("settle_delay_ms")
        val READING_ZONE_PRESET = stringPreferencesKey("reading_zone_preset")
        val TOP_CROP_PERCENT = intPreferencesKey("top_crop_percent")
        val BOTTOM_CROP_PERCENT = intPreferencesKey("bottom_crop_percent")
        val FONT_SCALE_PERCENT = intPreferencesKey("font_scale_percent")
        val PILL_ON_RIGHT = booleanPreferencesKey("pill_on_right")
        val PILL_Y_FRACTION = floatPreferencesKey("pill_y_fraction")
        val COMPATIBILITY_MEDIA_PROJECTION = booleanPreferencesKey("compatibility_media_projection")
        val RESTRICT_TO_SELECTED_APPS = booleanPreferencesKey("restrict_to_selected_apps")
        val ALLOWED_PACKAGES = stringSetPreferencesKey("allowed_packages")
    }

    val settingsFlow: Flow<UserSettings> = context.settingsDataStore.data.map { prefs ->
        val language = SourceLanguage.fromCode(prefs[Keys.SOURCE_LANGUAGE])
        val ocrMode = OcrEngineMode.fromKey(prefs[Keys.OCR_ENGINE_MODE])
        val delay = (prefs[Keys.SETTLE_DELAY_MS] ?: ScreenStabilityTracker.DEFAULT_SETTLE_DELAY_MS)
            .coerceIn(ScreenStabilityTracker.MIN_SETTLE_DELAY_MS, ScreenStabilityTracker.MAX_SETTLE_DELAY_MS)
        val topCrop = (prefs[Keys.TOP_CROP_PERCENT] ?: 0)
            .coerceIn(0, MAX_TOP_CROP_PERCENT)
        val bottomCrop = (prefs[Keys.BOTTOM_CROP_PERCENT] ?: 0)
            .coerceIn(0, MAX_BOTTOM_CROP_PERCENT)
        val preset = ReadingZonePreset.fromKey(prefs[Keys.READING_ZONE_PRESET], topCrop, bottomCrop)
        val fontScale = (prefs[Keys.FONT_SCALE_PERCENT] ?: DEFAULT_FONT_SCALE_PERCENT)
            .coerceIn(MIN_FONT_SCALE_PERCENT, MAX_FONT_SCALE_PERCENT)
        val pillOnRight = prefs[Keys.PILL_ON_RIGHT] ?: false
        val pillYFraction = (prefs[Keys.PILL_Y_FRACTION] ?: DEFAULT_PILL_Y_FRACTION)
            .coerceIn(0.05f, 0.88f)
        val compatibilityMp = prefs[Keys.COMPATIBILITY_MEDIA_PROJECTION] ?: false
        val restrictToSelected = prefs[Keys.RESTRICT_TO_SELECTED_APPS] ?: false
        val allowedPkgs = prefs[Keys.ALLOWED_PACKAGES] ?: emptySet()
        UserSettings(
            sourceLanguage = language,
            ocrEngineMode = ocrMode,
            settleDelayMs = delay,
            readingZonePreset = preset,
            topCropPercent = topCrop,
            bottomCropPercent = bottomCrop,
            fontScalePercent = fontScale,
            pillOnRight = pillOnRight,
            pillYFraction = pillYFraction,
            compatibilityMediaProjection = compatibilityMp,
            restrictToSelectedApps = restrictToSelected,
            allowedPackages = allowedPkgs,
        )
    }

    suspend fun setOcrEngineMode(mode: OcrEngineMode) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.OCR_ENGINE_MODE] = mode.key
        }
    }

    suspend fun setSourceLanguage(language: SourceLanguage) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.SOURCE_LANGUAGE] = language.code
        }
    }

    suspend fun setSettleDelayMs(delayMs: Long) {
        val clamped = delayMs.coerceIn(
            ScreenStabilityTracker.MIN_SETTLE_DELAY_MS,
            ScreenStabilityTracker.MAX_SETTLE_DELAY_MS,
        )
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.SETTLE_DELAY_MS] = clamped
        }
    }

    suspend fun selectReadingZonePreset(preset: ReadingZonePreset) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.READING_ZONE_PRESET] = preset.key
            when (preset) {
                ReadingZonePreset.FULLSCREEN -> {
                    prefs[Keys.TOP_CROP_PERCENT] = 0
                    prefs[Keys.BOTTOM_CROP_PERCENT] = 0
                }
                ReadingZonePreset.BROWSER_ADAPTIVE -> {
                    prefs[Keys.TOP_CROP_PERCENT] = ReadingZonePreset.BROWSER_LANDSCAPE_TOP_PERCENT
                    prefs[Keys.BOTTOM_CROP_PERCENT] = 0
                }
                ReadingZonePreset.CUSTOM -> Unit
            }
        }
    }

    suspend fun setTopCropPercent(percent: Int) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.READING_ZONE_PRESET] = ReadingZonePreset.CUSTOM.key
            prefs[Keys.TOP_CROP_PERCENT] = percent.coerceIn(0, MAX_TOP_CROP_PERCENT)
        }
    }

    suspend fun setBottomCropPercent(percent: Int) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.READING_ZONE_PRESET] = ReadingZonePreset.CUSTOM.key
            prefs[Keys.BOTTOM_CROP_PERCENT] = percent.coerceIn(0, MAX_BOTTOM_CROP_PERCENT)
        }
    }

    suspend fun setFontScalePercent(percent: Int) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.FONT_SCALE_PERCENT] = percent.coerceIn(MIN_FONT_SCALE_PERCENT, MAX_FONT_SCALE_PERCENT)
        }
    }

    suspend fun savePillPosition(onRight: Boolean, yFraction: Float) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.PILL_ON_RIGHT] = onRight
            prefs[Keys.PILL_Y_FRACTION] = yFraction.coerceIn(0.05f, 0.88f)
        }
    }

    suspend fun setCompatibilityMediaProjection(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.COMPATIBILITY_MEDIA_PROJECTION] = enabled
        }
    }

    suspend fun setRestrictToSelectedApps(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.RESTRICT_TO_SELECTED_APPS] = enabled
        }
    }

    suspend fun setAllowedPackages(packages: Set<String>) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.ALLOWED_PACKAGES] = packages
        }
    }

    suspend fun toggleAllowedPackage(packageName: String) {
        context.settingsDataStore.edit { prefs ->
            val current = prefs[Keys.ALLOWED_PACKAGES] ?: emptySet()
            prefs[Keys.ALLOWED_PACKAGES] = if (packageName in current) {
                current - packageName
            } else {
                current + packageName
            }
        }
    }

    companion object {
        const val DEFAULT_BROWSER_TOP_CROP_PERCENT = ReadingZonePreset.BROWSER_LANDSCAPE_TOP_PERCENT
        const val MAX_TOP_CROP_PERCENT = ReadingZonePreset.MAX_TOP_CROP_PERCENT
        const val MAX_BOTTOM_CROP_PERCENT = ReadingZonePreset.MAX_BOTTOM_CROP_PERCENT
        const val MIN_FONT_SCALE_PERCENT = 85
        const val MAX_FONT_SCALE_PERCENT = 125
        const val DEFAULT_FONT_SCALE_PERCENT = 100
        const val DEFAULT_PILL_Y_FRACTION = 0.22f
    }
}
