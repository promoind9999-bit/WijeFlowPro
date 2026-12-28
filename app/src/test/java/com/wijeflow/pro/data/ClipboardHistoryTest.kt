package com.wijeflow.pro.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardHistoryTest {

    private val now = 10_000_000L
    private val oneHour = ClipboardRules.GHOST_EXPIRY_MS

    @Test
    fun pinnedItemsNeverExpireWhileUnpinnedExpireAfter60Minutes() {
        val items = listOf(
            ClipboardItem(id = 1, text = "Bank Acc 1234", updatedAt = now - (oneHour * 5), isPinned = true),
            ClipboardItem(id = 2, text = "Old unpinned", updatedAt = now - oneHour - 1_000L, isPinned = false),
            ClipboardItem(id = 3, text = "Fresh unpinned", updatedAt = now - 5_000L, isPinned = false)
        )
        val result = ClipboardRules.sortAndPrune(items, ghostEnabled = true, nowMs = now)
        assertEquals(listOf("Bank Acc 1234", "Fresh unpinned"), result.map { it.text })
    }

    @Test
    fun unpinnedItemsStayWhenGhostModeDisabled() {
        val items = listOf(
            ClipboardItem(id = 1, text = "Old unpinned", updatedAt = now - (oneHour * 3), isPinned = false)
        )
        val result = ClipboardRules.sortAndPrune(items, ghostEnabled = false, nowMs = now)
        assertEquals(1, result.size)
    }

    @Test
    fun deduplicatesAndPreservesPinOnRecopy() {
        val initial = listOf(
            ClipboardItem(id = 1, text = "Address Line", updatedAt = now - 5000, isPinned = true),
            ClipboardItem(id = 2, text = "Temp note", updatedAt = now - 1000, isPinned = false)
        )
        val updated = ClipboardRules.upsertCopy(initial, "Address Line", now, ghostEnabled = true)
        assertEquals(2, updated.size)
        assertEquals("Address Line", updated[0].text)
        assertTrue(updated[0].isPinned)
        assertEquals(now, updated[0].updatedAt)
    }

    @Test
    fun capsTotalItemsAt30AndEvictsOldestUnpinnedFirst() {
        val pinned = (1..3).map { i ->
            ClipboardItem(id = i.toLong(), text = "pin-$i", updatedAt = now - 10_000L * i, isPinned = true)
        }
        val unpinned = (4..35).map { i ->
            ClipboardItem(id = i.toLong(), text = "item-$i", updatedAt = now - 1_000L * i, isPinned = false)
        }
        val result = ClipboardRules.sortAndPrune(pinned + unpinned, ghostEnabled = false, nowMs = now)
        assertEquals(30, result.size)
        assertTrue(result.take(3).all { it.isPinned })
        assertFalse(result.any { it.text == "item-35" })
    }

    @Test
    fun togglePinDeleteAndClearUnpinnedWorkCleanly() {
        val items = listOf(
            ClipboardItem(id = 1, text = "A", updatedAt = now - 2000, isPinned = false),
            ClipboardItem(id = 2, text = "B", updatedAt = now - 1000, isPinned = false),
            ClipboardItem(id = 3, text = "C", updatedAt = now - 3000, isPinned = true)
        )
        val toggled = ClipboardRules.togglePin(items, id = 1, nowMs = now)
        assertEquals("A", toggled[0].text)
        assertTrue(toggled[0].isPinned)

        val cleared = ClipboardRules.clearUnpinned(toggled)
        assertEquals(listOf("A", "C"), cleared.map { it.text })

        val deleted = ClipboardRules.deleteById(cleared, id = 1)
        assertEquals(listOf("C"), deleted.map { it.text })
    }
}
