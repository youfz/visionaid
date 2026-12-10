package com.you.visionaid.ui.reader

import android.graphics.Rect
import android.os.Bundle
import android.text.Spannable
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import com.you.visionaid.R
import com.you.visionaid.util.PlaybackStatus
import com.you.visionaid.util.TextToSpeechManager
import com.you.visionaid.util.setReadingTextSizeSp
import com.you.visionaid.viewmodel.ReadingUiState

internal class ReadingPlaybackControls(
    private val readingText: TextView,
    private val playbackButton: TextView,
    @StringRes private val startLabel: Int,
    savedState: Bundle?,
) {
    private val highlight = BackgroundColorSpan(
        ContextCompat.getColor(readingText.context, R.color.yellow_high_contrast),
    )
    private val highlightedText = ForegroundColorSpan(
        ContextCompat.getColor(readingText.context, R.color.reference_text_primary),
    )
    private var currentParagraph: IntRange? = null
    private var document: String? = null
    private var restoredOffset = savedState?.getInt(KEY_OFFSET, -1) ?: -1
    private val restoredTextHash = savedState?.getInt(KEY_TEXT_HASH)
    private val speech = TextToSpeechManager(
        readingText.context,
        onStateChanged = ::renderPlayback,
        onError = {
            Toast.makeText(readingText.context, R.string.speech_unavailable, Toast.LENGTH_SHORT).show()
        },
    )

    init {
        playbackButton.setOnClickListener { speech.toggle() }
    }

    fun render(state: ReadingUiState) {
        if (document != state.text) {
            document = state.text
            currentParagraph = null
            readingText.setText(state.text, TextView.BufferType.SPANNABLE)
            playbackButton.isEnabled = state.text.isNotBlank()
        }
        readingText.setReadingTextSizeSp(state.readingFontSizeSp)
        readingText.setLineSpacing(0f, state.readingLineSpacing.multiplier)
        speech.setDocument(state.text, state.recognitionLanguage, state.speechSpeed)
        if (restoredOffset >= 0) {
            if (state.text.hashCode() == restoredTextHash) speech.restorePaused(restoredOffset)
            restoredOffset = -1
        }
    }

    fun start() = speech.start()

    fun pause() = speech.pause()

    fun save(outState: Bundle) {
        val offset = speech.resumeOffset ?: return
        outState.putInt(KEY_OFFSET, offset)
        outState.putInt(KEY_TEXT_HASH, document.hashCode())
    }

    fun close() = speech.shutdown()

    private fun renderPlayback(status: PlaybackStatus, paragraph: IntRange?) {
        val label = when (status) {
            PlaybackStatus.IDLE -> startLabel
            PlaybackStatus.PLAYING -> R.string.pause
            PlaybackStatus.PAUSED -> R.string.continue_reading
        }
        if (playbackButton.text != playbackButton.resources.getText(label)) {
            playbackButton.setText(label)
        }
        if (currentParagraph == paragraph) return
        currentParagraph = paragraph
        val text = readingText.text as? Spannable ?: return
        text.removeSpan(highlight)
        text.removeSpan(highlightedText)
        if (paragraph == null) return
        text.setSpan(highlight, paragraph.first, paragraph.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.setSpan(highlightedText, paragraph.first, paragraph.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        readingText.doOnLayout { view ->
            if (currentParagraph == paragraph) {
                val layout = readingText.layout ?: return@doOnLayout
                val line = layout.getLineForOffset(paragraph.first)
                val top = readingText.totalPaddingTop + layout.getLineTop(line)
                val bottom = readingText.totalPaddingTop + layout.getLineBottom(line)
                view.requestRectangleOnScreen(Rect(0, top, 1, bottom))
            }
        }
    }

    private companion object {
        const val KEY_OFFSET = "speech_offset"
        const val KEY_TEXT_HASH = "speech_text_hash"
    }
}
