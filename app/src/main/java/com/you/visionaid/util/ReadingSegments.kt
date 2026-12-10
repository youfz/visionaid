package com.you.visionaid.util

import java.text.BreakIterator
import java.util.Locale

internal data class ReadingSegment(val start: Int, val end: Int, val paragraph: IntRange)

private val paragraphBreak = Regex("\\R[^\\S\\r\\n]*\\R(?:[^\\S\\r\\n]*\\R)*")
private val lineBreak = Regex("\\R")
private const val MAX_SEGMENT_LENGTH = 1000

internal fun readingSegments(text: String, locale: Locale): List<ReadingSegment> {
    val iterator = BreakIterator.getSentenceInstance(locale)
    val separator = if (paragraphBreak.containsMatchIn(text)) paragraphBreak else lineBreak
    return buildList {
        var start = 0
        fun addParagraph(end: Int) {
            val paragraph = text.substring(start, end)
            if (paragraph.isBlank()) return
            val range = start until end
            iterator.setText(paragraph)
            var from = iterator.first()
            var sentenceEnd = iterator.next()
            while (sentenceEnd != BreakIterator.DONE) {
                while (from < sentenceEnd) {
                    var to = minOf(from + MAX_SEGMENT_LENGTH, sentenceEnd)
                    if (to < sentenceEnd && paragraph[to].isLowSurrogate()) to--
                    val spokenStart = (from until to).firstOrNull { !paragraph[it].isWhitespace() }
                    if (spokenStart != null) add(ReadingSegment(start + spokenStart, start + to, range))
                    from = to
                }
                sentenceEnd = iterator.next()
            }
        }
        for (match in separator.findAll(text)) {
            addParagraph(match.range.first)
            start = match.range.last + 1
        }
        addParagraph(text.length)
    }
}
