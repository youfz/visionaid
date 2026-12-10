package com.you.visionaid.util

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.you.visionaid.domain.RecognitionLanguage
import com.you.visionaid.domain.SpeechSpeed
import java.util.Locale

internal enum class PlaybackStatus { IDLE, PLAYING, PAUSED }

internal class TextToSpeechManager(
    context: Context,
    private val onStateChanged: (PlaybackStatus, IntRange?) -> Unit,
    private val onError: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private var failed = false
    private var closed = false
    private var text = ""
    private var locale = Locale.ROOT
    private var appliedLocale: Locale? = null
    private var speed = SpeechSpeed.NORMAL
    private var segments = emptyList<ReadingSegment>()
    private var index = 0
    private var offset = 0
    private var utteranceStart = 0
    private var serial = 0L
    private var activeId: String? = null
    private var status = PlaybackStatus.IDLE

    val resumeOffset: Int?
        get() = offset.takeUnless { status == PlaybackStatus.IDLE }

    private val tts = TextToSpeech(context.applicationContext) { result ->
        main.post {
            if (!closed) {
                ready = result == TextToSpeech.SUCCESS
                failed = !ready
                if (status == PlaybackStatus.PLAYING) speakSegment()
            }
        }
    }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = Unit

            override fun onRangeStart(utteranceId: String, start: Int, end: Int, frame: Int) {
                main.post {
                    if (activeId == utteranceId) {
                        offset = (utteranceStart + start).coerceIn(offset, segments[index].end - 1)
                        if (text[offset].isLowSurrogate() && offset > utteranceStart) offset--
                    }
                }
            }

            override fun onDone(utteranceId: String) {
                main.post {
                    if (activeId == utteranceId) {
                        activeId = null
                        index++
                        val next = segments.getOrNull(index)
                        if (next == null) {
                            stop()
                        } else {
                            offset = next.start
                            speakSegment()
                        }
                    }
                }
            }

            @Deprecated("Required for older speech engines")
            override fun onError(utteranceId: String) {
                main.post { if (activeId == utteranceId) fail() }
            }

            override fun onError(utteranceId: String, errorCode: Int) {
                main.post { if (activeId == utteranceId) fail() }
            }
        })
    }

    fun setDocument(text: String, language: RecognitionLanguage, speed: SpeechSpeed) {
        this.speed = speed
        val locale = when (language) {
            RecognitionLanguage.SIMPLIFIED_CHINESE -> Locale.SIMPLIFIED_CHINESE
            RecognitionLanguage.ENGLISH -> Locale.US
        }
        if (this.text == text && this.locale == locale) return
        stop()
        this.text = text
        this.locale = locale
        segments = readingSegments(text, locale)
    }

    fun restorePaused(position: Int) {
        val segmentIndex = segments.indexOfFirst { position >= it.start && position < it.end }
        if (segmentIndex < 0) return
        index = segmentIndex
        offset = position
        status = PlaybackStatus.PAUSED
        publish()
    }

    fun toggle() {
        when (status) {
            PlaybackStatus.IDLE -> start()
            PlaybackStatus.PLAYING -> pause()
            PlaybackStatus.PAUSED -> play()
        }
    }

    fun start() {
        val first = segments.firstOrNull() ?: return
        stop()
        offset = first.start
        play()
    }

    private fun play() {
        status = PlaybackStatus.PLAYING
        publish()
        speakSegment()
    }

    fun pause() {
        if (status != PlaybackStatus.PLAYING) return
        activeId = null
        status = PlaybackStatus.PAUSED
        if (ready) tts.stop()
        publish()
    }

    private fun speakSegment() {
        if (failed) {
            fail()
            return
        }
        if (!ready) return
        val segment = segments[index]
        val id = (++serial).toString()
        activeId = id
        utteranceStart = offset
        if (appliedLocale != locale) {
            if (tts.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) {
                fail()
                return
            }
            appliedLocale = locale
        }
        tts.setSpeechRate(speed.rate)
        if (tts.speak(text.substring(utteranceStart, segment.end), TextToSpeech.QUEUE_FLUSH, null, id) ==
            TextToSpeech.ERROR
        ) {
            fail()
            return
        }
        publish()
    }

    private fun publish() {
        val paragraph = segments.getOrNull(index)?.paragraph.takeUnless { status == PlaybackStatus.IDLE }
        onStateChanged(status, paragraph)
    }

    private fun stop() {
        val wasActive = status != PlaybackStatus.IDLE
        activeId = null
        status = PlaybackStatus.IDLE
        index = 0
        offset = 0
        if (wasActive && ready) tts.stop()
        if (wasActive) publish()
    }

    private fun fail() {
        stop()
        onError()
    }

    fun shutdown() {
        closed = true
        activeId = null
        tts.stop()
        tts.shutdown()
    }
}
