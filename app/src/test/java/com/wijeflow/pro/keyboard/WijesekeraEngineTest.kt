package com.wijeflow.pro.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class WijesekeraEngineTest {

    private class FakeInputTarget(initial: String = "", var selected: String? = null) : InputTarget {
        val buffer = StringBuilder(initial)
        var composingStart = -1
        var composingEnd = -1

        override fun getTextBeforeCursor(n: Int): String {
            if (n <= 0 || buffer.isEmpty()) return ""
            val start = (buffer.length - n).coerceAtLeast(0)
            return buffer.substring(start)
        }

        override fun getSelectedText(): String? = selected

        override fun commitText(text: String, newCursorPosition: Int) {
            if (selected != null) {
                selected = null
                buffer.append(text)
                return
            }
            if (composingStart >= 0 && composingEnd >= composingStart) {
                buffer.replace(composingStart, composingEnd, text)
                composingStart = -1
                composingEnd = -1
            } else {
                buffer.append(text)
            }
        }

        override fun setComposingText(text: String, newCursorPosition: Int) {
            if (composingStart >= 0 && composingEnd >= composingStart) {
                buffer.replace(composingStart, composingEnd, text)
                composingEnd = composingStart + text.length
            } else {
                composingStart = buffer.length
                buffer.append(text)
                composingEnd = buffer.length
            }
        }

        override fun finishComposingText() {
            composingStart = -1
            composingEnd = -1
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) {
            if (beforeLength <= 0) return
            val del = beforeLength.coerceAtMost(buffer.length)
            buffer.delete(buffer.length - del, buffer.length)
            composingStart = -1
            composingEnd = -1
        }

        fun text(): String = buffer.toString()
    }

    private fun typeAll(engine: WijesekeraEngine, target: FakeInputTarget, vararg keys: String) {
        for (k in keys) engine.commit(target, k)
    }

    @Test
    fun kombuwaReordersBeforeConsonant() {
        val engine = WijesekeraEngine()
        val target = FakeInputTarget()
        typeAll(engine, target, "ෙ", "ක")
        assertEquals("කෙ", target.text())
    }

    @Test
    fun doubleKombuwaProducesAiSign() {
        val engine = WijesekeraEngine()
        val target = FakeInputTarget()
        typeAll(engine, target, "ෙ", "ෙ", "ක")
        assertEquals("කෛ", target.text())
    }

    @Test
    fun tripleKombuwaDoesNotDesyncPendingState() {
        val engine = WijesekeraEngine()
        val target = FakeInputTarget()
        typeAll(engine, target, "ෙ", "ෙ", "ෙ", "ක")
        assertEquals("ෙෙකෙ", target.text())
    }

    @Test
    fun kombuwaPlusIndependentEProducesAi() {
        val engine = WijesekeraEngine()
        val target = FakeInputTarget()
        typeAll(engine, target, "ෙ", "එ")
        assertEquals("ඓ", target.text())
    }

    @Test
    fun compoundVowelMergesFromKombuwa() {
        val engine = WijesekeraEngine()
        val t1 = FakeInputTarget()
        typeAll(engine, t1, "ෙ", "ක", "ා")
        assertEquals("කො", t1.text())

        val t2 = FakeInputTarget()
        typeAll(engine, t2, "ෙ", "ක", "්")
        assertEquals("කේ", t2.text())

        val t3 = FakeInputTarget()
        typeAll(engine, t3, "ෙ", "ක", "ා", "්")
        assertEquals("කෝ", t3.text())

        val t4 = FakeInputTarget()
        typeAll(engine, t4, "ෙ", "ක", "ෟ")
        assertEquals("කෞ", t4.text())
    }

    @Test
    fun independentVowelModifiersMergeCorrectly() {
        val cases = listOf(
            listOf("අ", "ා") to "ආ",
            listOf("අ", "ැ") to "ඇ",
            listOf("අ", "ෑ") to "ඈ",
            listOf("උ", "ෟ") to "ඌ",
            listOf("ඍ", "ෘ") to "ඎ",
            listOf("එ", "්") to "ඒ",
            listOf("ඔ", "්") to "ඕ",
            listOf("ඔ", "ෟ") to "ඖ"
        )
        for ((keys, expected) in cases) {
            val engine = WijesekeraEngine()
            val target = FakeInputTarget()
            typeAll(engine, target, *keys.toTypedArray())
            assertEquals("Failed for $keys", expected, target.text())
        }
    }

    @Test
    fun rakaransayaAndYansayaReorderWithKombuwaFamily() {
        val engine = WijesekeraEngine()

        val t1 = FakeInputTarget()
        typeAll(engine, t1, "ෙ", "ක", "්‍ර")
        assertEquals("ක්‍රෙ", t1.text())

        val t2 = FakeInputTarget()
        typeAll(engine, t2, "ෙ", "ක", "්‍ර", "ා", "්")
        assertEquals("ක්‍රෝ", t2.text())

        val t3 = FakeInputTarget()
        typeAll(engine, t3, "ෙ", "ක", "්‍ය")
        assertEquals("ක්‍යෙ", t3.text())

        val t4 = FakeInputTarget()
        typeAll(engine, t4, "ෙ", "ක", "්", "්‍ර")
        assertEquals("ක්‍රේ", t4.text())
    }

    @Test
    fun backspaceHandlesPendingKombuwaAndStepDown() {
        val engine = WijesekeraEngine()
        val target = FakeInputTarget()

        engine.commit(target, "ෙ")
        engine.commit(target, "ෙ")
        assertEquals("ෙෙ", target.text())

        engine.backspace(target)
        assertEquals("ෙ", target.text())

        engine.backspace(target)
        assertEquals("", target.text())
    }

    @Test
    fun backspaceDeletesRakaransayaAndYansayaAtomically() {
        val engine = WijesekeraEngine()
        val t1 = FakeInputTarget()
        typeAll(engine, t1, "ක", "්‍ර")
        engine.backspace(t1)
        assertEquals("ක", t1.text())

        val t2 = FakeInputTarget()
        typeAll(engine, t2, "ව", "්‍ය")
        engine.backspace(t2)
        assertEquals("ව", t2.text())
    }

    @Test
    fun backspaceDeletesEmojiSurrogatePairAtomically() {
        val engine = WijesekeraEngine()
        val target = FakeInputTarget("Hi 😊")
        engine.backspace(target)
        assertEquals("Hi ", target.text())
    }

    @Test
    fun backspaceClearsSelectedTextFirst() {
        val engine = WijesekeraEngine()
        val target = FakeInputTarget("hello", selected = "hel")
        engine.backspace(target)
        assertEquals(null, target.selected)
    }

    @Test
    fun deleteWordHandlesTrailingSpacesAndEmptyBuffer() {
        val engine = WijesekeraEngine()
        val empty = FakeInputTarget("")
        engine.deleteWord(empty)
        assertEquals("", empty.text())

        val sentence = FakeInputTarget("hello world   ")
        engine.deleteWord(sentence)
        assertEquals("hello ", sentence.text())

        engine.deleteWord(sentence)
        assertEquals("", sentence.text())
    }
}
