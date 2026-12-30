package com.kenjigames.ivids.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class SourceSelectionTest {
    private val links = (1..5).map { StreamSource("https://example.test/$it") }

    @Test
    fun automaticTriesAllLinksBeforeFallback() {
        val selection = SourceSelection(links)
        var step = selection.start()
        for (number in 1..5) {
            val attempt = assertIs<PlaybackStep.Attempt>(step)
            assertEquals(number, attempt.number)
            assertEquals(5, attempt.total)
            step = requireNotNull(selection.failed(attempt, "Unavailable"))
        }
        assertEquals(PlaybackStep.RefreshLinks, step)
        assertEquals(PlaybackStep.OpenWebPlayer, selection.refreshed(links))
    }

    @Test
    fun midListStartVisitsEarlierLinksBeforeFallback() {
        val selection = SourceSelection(links)
        var step = selection.start(2)
        for (number in listOf(3, 4, 5, 1, 2)) {
            val current = assertIs<PlaybackStep.Attempt>(step)
            assertEquals(number, current.number)
            step = requireNotNull(selection.failed(current, "Unavailable"))
        }
        assertEquals(PlaybackStep.RefreshLinks, step)
    }

    @Test
    fun newLinksExtendTheTotalWithoutDuplicates() {
        val selection = SourceSelection(links.take(1))
        val first = assertIs<PlaybackStep.Attempt>(selection.start())
        assertEquals(PlaybackStep.RefreshLinks, selection.failed(first, "Unavailable"))
        val next = assertIs<PlaybackStep.Attempt>(selection.refreshed(links + links))
        assertEquals(2, next.number)
        assertEquals(5, next.total)
    }

    @Test
    fun manualFailureReturnsToSelectionAndIgnoresOldCallbacks() {
        val selection = SourceSelection(links)
        val old = assertIs<PlaybackStep.Attempt>(selection.start())
        val manual = selection.select(2)
        assertNull(selection.failed(old, "Old request"))
        assertEquals(PlaybackStep.ChooseServer(2, "Timeout"), selection.failed(manual, "Timeout"))
    }
}
