package com.kenjigames.ivids.player

import kotlin.test.Test
import kotlin.test.assertEquals

class SubtitleCueParserTest {
    @Test
    fun parsesSrtWithBomCrlfAndInlineMarkup() {
        val srt = "\uFEFF1\r\n00:00:01,500 --> 00:00:04,000\r\n<i>{\\an8}Hello</i>\r\nWorld!\r\n\r\n" +
            "2\r\n00:00:05,000 --> 00:00:07,250\r\nSecond line\r\n"
        val cues = SubtitleCueParser.parse(srt)
        assertEquals(2, cues.size)
        assertEquals(SubtitleCue(1500L, 4000L, "Hello\nWorld!"), cues[0])
        assertEquals(SubtitleCue(5000L, 7250L, "Second line"), cues[1])
        assertEquals(listOf(cues[0]), SubtitleCueParser.activeCues(cues, 1500L))
        assertEquals(emptyList(), SubtitleCueParser.activeCues(cues, 4000L))
    }

    @Test
    fun parsesWebVttWithNotesSettingsAndShortTimestamps() {
        val vtt = """
            WEBVTT

            NOTE ignore this comment block

            01:10.500 --> 01:12.000 align:start position:0%
            <c.yellow>Later cue</c>

            intro
            00:02.000 --> 00:04.500
            First cue
        """.trimIndent()
        val cues = SubtitleCueParser.parse(vtt)
        assertEquals(2, cues.size)
        assertEquals(SubtitleCue(2000L, 4500L, "First cue"), cues[0])
        assertEquals(SubtitleCue(70500L, 72000L, "Later cue"), cues[1])
    }
}
