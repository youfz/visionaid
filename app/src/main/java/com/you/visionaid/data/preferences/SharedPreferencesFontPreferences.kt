package com.you.visionaid.data.preferences

import android.content.Context
import com.you.visionaid.domain.AppFontSize
import com.you.visionaid.domain.DEFAULT_READING_FONT_SIZE_SP
import com.you.visionaid.domain.FontPreferences
import com.you.visionaid.domain.ImageEnhanceMode
import com.you.visionaid.domain.MAX_READING_FONT_SIZE_SP
import com.you.visionaid.domain.MIN_READING_FONT_SIZE_SP
import com.you.visionaid.domain.ReadingLineSpacing
import com.you.visionaid.domain.SpeechSpeed

class SharedPreferencesFontPreferences(context: Context) : FontPreferences {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, 0)

    override val appFontSize: AppFontSize
        get() = runCatching {
            AppFontSize.valueOf(
                preferences.getString(KEY_APP_FONT_SIZE, null).orEmpty(),
            )
        }.getOrDefault(AppFontSize.STANDARD)

    override val readingFontSizeSp: Int
        get() = preferences.getInt(KEY_READING_FONT_SIZE_SP, DEFAULT_READING_FONT_SIZE_SP)
            .takeIf { it in MIN_READING_FONT_SIZE_SP..MAX_READING_FONT_SIZE_SP && it % 2 == 0 }
            ?: DEFAULT_READING_FONT_SIZE_SP

    override val readingLineSpacing: ReadingLineSpacing
        get() = readEnum(KEY_LINE_SPACING, ReadingLineSpacing.STANDARD)

    override val speechSpeed: SpeechSpeed
        get() = readEnum(KEY_SPEECH_SPEED, SpeechSpeed.NORMAL)

    override val autoSpeak: Boolean
        get() = preferences.getBoolean(KEY_AUTO_SPEAK, false)

    override val visualMode: ImageEnhanceMode
        get() = readEnum(KEY_VISUAL_MODE, ImageEnhanceMode.ORIGINAL)

    override fun setAppFontSize(fontSize: AppFontSize) {
        preferences.edit().putString(KEY_APP_FONT_SIZE, fontSize.name).apply()
    }

    override fun setReadingFontSizeSp(fontSizeSp: Int) {
        preferences.edit().putInt(KEY_READING_FONT_SIZE_SP, fontSizeSp).apply()
    }

    override fun setReadingLineSpacing(spacing: ReadingLineSpacing) {
        preferences.edit().putString(KEY_LINE_SPACING, spacing.name).apply()
    }

    override fun setSpeechSpeed(speed: SpeechSpeed) {
        preferences.edit().putString(KEY_SPEECH_SPEED, speed.name).apply()
    }

    override fun setAutoSpeak(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_AUTO_SPEAK, enabled).apply()
    }

    override fun setVisualMode(mode: ImageEnhanceMode) {
        preferences.edit().putString(KEY_VISUAL_MODE, mode.name).apply()
    }

    private inline fun <reified T : Enum<T>> readEnum(key: String, fallback: T): T {
        val saved = preferences.getString(key, null)
        return enumValues<T>().firstOrNull { it.name == saved } ?: fallback
    }

    private companion object {
        const val PREFERENCES_NAME = "qingyue"
        const val KEY_APP_FONT_SIZE = "app_font_size"
        const val KEY_READING_FONT_SIZE_SP = "reading_font_size_sp"
        const val KEY_LINE_SPACING = "reading_line_spacing"
        const val KEY_SPEECH_SPEED = "speech_speed"
        const val KEY_AUTO_SPEAK = "auto_speak"
        const val KEY_VISUAL_MODE = "visual_mode"
    }
}
