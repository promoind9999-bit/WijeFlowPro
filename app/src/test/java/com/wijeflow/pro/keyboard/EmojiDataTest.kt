package com.wijeflow.pro.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmojiDataTest {

    @Test
    fun containsAtLeast1500UniqueEmojisWithZeroDuplicates() {
        val all = EmojiData.allEmojis
        val unique = all.toSet()
        assertTrue("Expected >= 1500 unique emojis, found ${unique.size}", unique.size >= 1500)
        assertEquals("Found duplicate emojis across categories", unique.size, all.size)
    }

    @Test
    fun allCategoriesArePopulatedAndContainNoWhitespaceOrAscii() {
        assertEquals(8, EmojiData.categories.size)
        EmojiData.categories.forEach { cat ->
            assertTrue("Category ${cat.id} should not be empty", cat.emojis.isNotEmpty())
            cat.emojis.forEach { e ->
                assertTrue("Emoji in ${cat.id} is blank: '$e'", e.isNotBlank())
                assertTrue("Emoji in ${cat.id} contains space: '$e'", !e.contains(' '))
                assertTrue("Emoji in ${cat.id} should not be pure ASCII: '$e'", e.any { it.code > 127 })
            }
        }
    }

    @Test
    fun keywordSearchFindsSriLankaAndCommonGroups() {
        val lanka = EmojiData.search("lanka")
        assertTrue("Expected Sri Lanka flag in 'lanka' search", lanka.contains("🇱🇰"))
        assertTrue("Expected elephant in 'lanka' search", lanka.contains("🐘"))

        val money = EmojiData.search("money")
        assertTrue("Expected money bag in 'money' search", money.contains("💰"))

        val empty = EmojiData.search("")
        assertEquals(EmojiData.allEmojis.size, empty.size)
    }
}
