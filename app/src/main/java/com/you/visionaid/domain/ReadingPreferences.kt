package com.you.visionaid.domain

enum class AppFontSize(val scaleFactor: Float) {
    SMALL(0.85f),
    STANDARD(1.0f),
    MEDIUM(1.15f),
    LARGE(1.30f),
}

enum class ReadingLineSpacing(val multiplier: Float) {
    COMPACT(1.1f),
    STANDARD(1.3f),
    WIDE(1.6f),
}

interface FontPreferences {
    val appFontSize: AppFontSize
    val readingFontSizeSp: Int
    val readingLineSpacing: ReadingLineSpacing
    val speechSpeed: SpeechSpeed
    val autoSpeak: Boolean
    val visualMode: ImageEnhanceMode

    fun setAppFontSize(fontSize: AppFontSize)
    fun setReadingFontSizeSp(fontSizeSp: Int)
    fun setReadingLineSpacing(spacing: ReadingLineSpacing)
    fun setSpeechSpeed(speed: SpeechSpeed)
    fun setAutoSpeak(enabled: Boolean)
    fun setVisualMode(mode: ImageEnhanceMode)
}

const val DEFAULT_READING_FONT_SIZE_SP = 48
const val MIN_READING_FONT_SIZE_SP = 24
const val MAX_READING_FONT_SIZE_SP = 96
const val READING_FONT_SIZE_STEP_SP = 2

enum class RecognitionLanguage {
    SIMPLIFIED_CHINESE,
    ENGLISH,
}

enum class SpeechSpeed(val rate: Float) {
    SLOW(0.75f),
    NORMAL(1.0f),
    FAST(1.25f),
}
