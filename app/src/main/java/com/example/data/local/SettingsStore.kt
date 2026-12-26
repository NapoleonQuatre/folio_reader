package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.ReaderFont
import com.example.data.model.ReaderSettings
import com.example.data.model.ReadingBackground
import com.example.data.model.ReadingMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.folioSettingsDataStore by preferencesDataStore(name = "folio_reader_settings")

class SettingsStore(private val context: Context) {
    private object Keys {
        val FONT = stringPreferencesKey("font_family")
        val FONT_SIZE = floatPreferencesKey("font_size_sp")
        val READING_MODE = stringPreferencesKey("reading_mode")
        val BACKGROUND = stringPreferencesKey("reading_background")
        val PAPER_INTENSITY = floatPreferencesKey("paper_intensity")
        val BLUE_LIGHT = floatPreferencesKey("blue_light_filter")
        val RSVP_WPM = intPreferencesKey("rsvp_wpm")
        val READER_BRIGHTNESS = floatPreferencesKey("reader_brightness")
    }

    val settings: Flow<ReaderSettings> = context.folioSettingsDataStore.data.map { prefs ->
        ReaderSettings(
            font = ReaderFont.fromString(prefs[Keys.FONT] ?: ReaderFont.SERIF.name),
            fontSizeSp = (prefs[Keys.FONT_SIZE] ?: 18f).coerceIn(13f, 28f),
            readingMode = ReadingMode.fromString(prefs[Keys.READING_MODE] ?: ReadingMode.SCROLL.name),
            background = ReadingBackground.fromString(prefs[Keys.BACKGROUND] ?: ReadingBackground.PAPER.name),
            paperIntensity = (prefs[Keys.PAPER_INTENSITY] ?: 0.45f).coerceIn(0f, 1f),
            blueLightFilter = (prefs[Keys.BLUE_LIGHT] ?: 0.12f).coerceIn(0f, 1f),
            rsvpWpm = (prefs[Keys.RSVP_WPM] ?: 320).coerceIn(100, 900),
            readerBrightness = prefs[Keys.READER_BRIGHTNESS]?.coerceIn(-0.75f, 1f),
        )
    }

    suspend fun updateFont(font: ReaderFont) {
        context.folioSettingsDataStore.edit { it[Keys.FONT] = font.name }
    }

    suspend fun updateFontSize(sizeSp: Float) {
        context.folioSettingsDataStore.edit { it[Keys.FONT_SIZE] = sizeSp.coerceIn(13f, 28f) }
    }

    suspend fun updateReadingMode(mode: ReadingMode) {
        context.folioSettingsDataStore.edit { it[Keys.READING_MODE] = mode.name }
    }

    suspend fun updateBackground(background: ReadingBackground) {
        context.folioSettingsDataStore.edit { it[Keys.BACKGROUND] = background.name }
    }

    suspend fun updatePaperIntensity(intensity: Float) {
        context.folioSettingsDataStore.edit { it[Keys.PAPER_INTENSITY] = intensity.coerceIn(0f, 1f) }
    }

    suspend fun updateBlueLightFilter(intensity: Float) {
        context.folioSettingsDataStore.edit { it[Keys.BLUE_LIGHT] = intensity.coerceIn(0f, 1f) }
    }

    suspend fun updateRsvpWpm(wpm: Int) {
        context.folioSettingsDataStore.edit { it[Keys.RSVP_WPM] = wpm.coerceIn(100, 900) }
    }

    suspend fun updateReaderBrightness(brightness: Float?) {
        context.folioSettingsDataStore.edit { prefs ->
            if (brightness == null) prefs.remove(Keys.READER_BRIGHTNESS)
            else prefs[Keys.READER_BRIGHTNESS] = brightness.coerceIn(-0.75f, 1f)
        }
    }
}
