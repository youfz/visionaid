package com.you.visionaid.data.ocr

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import com.you.visionaid.data.enhance.RgbaPixels
import com.you.visionaid.domain.OcrEngine
import com.you.visionaid.domain.RecognitionLanguage
import com.you.visionaid.domain.RgbaImage
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Application-scoped adapter. Installation and serialized native inference run off the UI thread. */
class TesseractOcrEngine(
    context: Context,
    private val inferenceDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : OcrEngine {
    private val applicationContext = context.applicationContext
    // Version the directory when bundled models change; an older installed model cannot be reused.
    private val dataDirectory = File(applicationContext.filesDir, "tesseract/tessdata-fast-4.1.0")
    private val mutex = Mutex()
    private var tess: TessBaseAPI? = null
    private var initializedLanguage: RecognitionLanguage? = null

    override suspend fun recognize(
        image: RgbaImage,
        language: RecognitionLanguage,
    ): String = withContext(inferenceDispatcher) {
        mutex.withLock {
            currentCoroutineContext().ensureActive()
            val engine = engineFor(language)
            val bitmap = Bitmap.createBitmap(
                RgbaPixels.toArgb(image),
                image.width,
                image.height,
                Bitmap.Config.ARGB_8888,
            )
            try {
                engine.setImage(bitmap)
                currentCoroutineContext().ensureActive()
                engine.getUTF8Text().orEmpty()
            } finally {
                // Retain language data, but release the image and recognition results after every call.
                engine.clear()
                bitmap.recycle()
            }
        }
    }

    private fun engineFor(language: RecognitionLanguage): TessBaseAPI {
        tess?.let { if (initializedLanguage == language) return it }
        tess?.recycle()
        tess = null
        initializedLanguage = null

        val model = when (language) {
            RecognitionLanguage.SIMPLIFIED_CHINESE -> "chi_sim"
            RecognitionLanguage.ENGLISH -> "eng"
        }
        installModel(model)
        val engine = TessBaseAPI()
        try {
            check(engine.init(dataDirectory.absolutePath, model, TessBaseAPI.OEM_LSTM_ONLY)) {
                "Tesseract initialization failed for $model"
            }
            engine.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
        } catch (failure: Throwable) {
            engine.recycle()
            throw failure
        }
        tess = engine
        initializedLanguage = language
        return engine
    }

    private fun installModel(language: String) {
        val modelDirectory = File(dataDirectory, "tessdata")
        check(modelDirectory.isDirectory || modelDirectory.mkdirs()) {
            "Unable to create Tesseract model directory"
        }
        val modelFile = File(modelDirectory, "$language.traineddata")
        if (modelFile.isFile && modelFile.length() > 0L) return

        // Interrupted copies never become installed models; a subsequent recognition can retry.
        val temporaryFile = File(modelDirectory, "$language.traineddata.tmp")
        try {
            applicationContext.assets.open("tessdata/$language.traineddata").use { input ->
                temporaryFile.outputStream().use { output -> input.copyTo(output) }
            }
            check(temporaryFile.length() > 0L && temporaryFile.renameTo(modelFile)) {
                "Unable to install Tesseract model for $language"
            }
        } finally {
            temporaryFile.delete()
        }
    }
}
