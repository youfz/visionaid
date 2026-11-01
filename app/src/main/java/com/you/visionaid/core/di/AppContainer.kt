package com.you.visionaid.core.di

import android.content.Context
import com.you.visionaid.data.enhance.EyeAlgoImageEnhancer
import com.you.visionaid.data.ocr.TesseractOcrEngine
import com.you.visionaid.data.preferences.SharedPreferencesFontPreferences
import com.you.visionaid.domain.FontPreferences
import com.you.visionaid.domain.ImageEnhancer
import com.you.visionaid.domain.OcrEngine

/**
 * 应用级手动依赖容器。
 *
 * 集中提供 Tesseract OCR 引擎，ViewModel 与页面层只依赖领域接口。
 */
class AppContainer(context: Context) {
    private val applicationContext = context.applicationContext

    val ocrEngine: OcrEngine by lazy { TesseractOcrEngine(applicationContext) }
    val fontPreferences: FontPreferences by lazy {
        SharedPreferencesFontPreferences(applicationContext)
    }
    fun createImageEnhancer(): ImageEnhancer = EyeAlgoImageEnhancer()
}
