package com.wijeflow.pro.keyboard

import android.view.inputmethod.InputConnection

/**
 * Minimal text-editing abstraction so WijesekeraEngine can be thoroughly
 * unit-tested on the JVM without Robolectric or Mockito.
 */
interface InputTarget {
    fun getTextBeforeCursor(n: Int): String
    fun getSelectedText(): String?
    fun commitText(text: String, newCursorPosition: Int = 1)
    fun setComposingText(text: String, newCursorPosition: Int = 1)
    fun finishComposingText()
    fun deleteSurroundingText(beforeLength: Int, afterLength: Int)
}

class InputConnectionTarget(private val ic: InputConnection) : InputTarget {
    override fun getTextBeforeCursor(n: Int): String =
        ic.getTextBeforeCursor(n, 0)?.toString() ?: ""

    override fun getSelectedText(): String? = ic.getSelectedText(0)?.toString()

    override fun commitText(text: String, newCursorPosition: Int) {
        ic.commitText(text, newCursorPosition)
    }

    override fun setComposingText(text: String, newCursorPosition: Int) {
        ic.setComposingText(text, newCursorPosition)
    }

    override fun finishComposingText() {
        ic.finishComposingText()
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) {
        ic.deleteSurroundingText(beforeLength, afterLength)
    }
}

/**
 * Handles authentic Sinhala Wijesekera Unicode composition:
 * - Visual-to-logical Kombuwa (ෙ) reordering: ෙ + ක -> කෙ
 * - Compound vowel merging:
 *     කෙ + ා -> කො (ො)
 *     කෙ + ් -> කේ (ේ)
 *     කො + ් -> කෝ (ෝ)
 *     කෙ + ෟ -> කෞ (ෞ)
 *     ෙ + ෙ + ක -> කෛ (ෛ)
 * - Rakaransaya (්‍ර) & Yansaya (්‍ය), including visual-order reordering:
 *     ෙ + ක + ්‍ර -> ක්‍රෙ (and කෙ + ්‍ර + ා -> ක්‍රො -> ක්‍රෝ)
 * - Independent vowel modifiers (අ+ා=ආ, අ+ැ=ඇ, අ+ෑ=ඈ, උ+ෟ=ඌ, ඍ+ෘ=ඎ, එ+්=ඒ, ඔ+්=ඕ, ඔ+ෟ=ඖ)
 * - Smart backspace (kombuwa, rakaransaya/yansaya, ZWJ, UTF-16 surrogate pairs/emojis) & word delete
 */
class WijesekeraEngine {

    private var pendingKombuwaCount = 0

    companion object {
        const val KOMBUWA = 'ෙ'
        const val KOMBUWA_DEKA = 'ෛ'
        const val AELA_PILLA = 'ා'
        const val AL_LAKUNA = '්'
        const val DIGA_KOMBUWA = 'ේ'
        const val KOMBUWA_AELA = 'ො'
        const val KOMBUWA_AELA_AL = 'ෝ'
        const val GAYANUKITTA = 'ෟ'
        const val KOMBUWA_GAYANU = 'ෞ'
        const val ZWJ = '\u200D'
        const val RAKARANSAYA = "්‍ර"
        const val YANSAYA = "්‍ය"
        const val REPAYA = "\u0DBB\u0DCA\u200D"

        private val KOMBUWA_FAMILY = setOf(
            KOMBUWA,
            KOMBUWA_DEKA,
            DIGA_KOMBUWA,
            KOMBUWA_AELA,
            KOMBUWA_AELA_AL,
            KOMBUWA_GAYANU
        )
    }

    fun reset() {
        pendingKombuwaCount = 0
    }

    private fun isSinhalaConsonant(ch: Char): Boolean {
        val code = ch.code
        return code in 0x0D9A..0x0DC6
    }

    fun commit(ic: InputConnection, key: String) = commit(InputConnectionTarget(ic), key)
    fun backspace(ic: InputConnection) = backspace(InputConnectionTarget(ic))
    fun deleteWord(ic: InputConnection) = deleteWord(InputConnectionTarget(ic))

    fun commit(target: InputTarget, key: String) {
        if (key.isEmpty()) return

        if (key == REPAYA) {
            flushPendingKombuwa(target)
            target.commitText(REPAYA, 1)
            return
        }

        if (key == RAKARANSAYA || key == YANSAYA) {
            flushPendingKombuwa(target)
            // Reorder visual "ෙ + ක + ්‍ර" -> logical "ක්‍රෙ" (and same for ේ/ො/ෝ/ෛ/ෞ, ්‍ය)
            val before = target.getTextBeforeCursor(2)
            if (before.length == 2 && isSinhalaConsonant(before[0]) && before[1] in KOMBUWA_FAMILY) {
                val vowelSign = before[1]
                target.deleteSurroundingText(1, 0)
                target.commitText("$key$vowelSign", 1)
            } else {
                target.commitText(key, 1)
            }
            return
        }

        if (key == KOMBUWA.toString()) {
            when (pendingKombuwaCount) {
                0 -> {
                    pendingKombuwaCount = 1
                    target.setComposingText(KOMBUWA.toString(), 1)
                }
                1 -> {
                    pendingKombuwaCount = 2
                    target.setComposingText("$KOMBUWA$KOMBUWA", 1)
                }
                else -> {
                    target.commitText("$KOMBUWA$KOMBUWA", 1)
                    pendingKombuwaCount = 1
                    target.setComposingText(KOMBUWA.toString(), 1)
                }
            }
            return
        }

        if (pendingKombuwaCount > 0) {
            val ch = key[0]
            if (key.length == 1 && isSinhalaConsonant(ch)) {
                val sign = if (pendingKombuwaCount == 1) KOMBUWA else KOMBUWA_DEKA
                pendingKombuwaCount = 0
                target.commitText("$ch$sign", 1)
                return
            } else if (key == "එ" && pendingKombuwaCount == 1) {
                pendingKombuwaCount = 0
                target.commitText("ඓ", 1)
                return
            } else {
                flushPendingKombuwa(target)
            }
        }

        val prev = target.getTextBeforeCursor(1)
        val last = prev.lastOrNull()

        if (last != null) {
            val merged = mergeWithPrevious(last, key)
            if (merged != null) {
                target.deleteSurroundingText(1, 0)
                target.commitText(merged, 1)
                return
            }
        }

        target.commitText(key, 1)
    }

    private fun mergeWithPrevious(last: Char, next: String): String? {
        return when {
            last == KOMBUWA && next == AELA_PILLA.toString() -> KOMBUWA_AELA.toString()
            last == KOMBUWA && next == AL_LAKUNA.toString() -> DIGA_KOMBUWA.toString()
            last == KOMBUWA && next == GAYANUKITTA.toString() -> KOMBUWA_GAYANU.toString()
            last == KOMBUWA_AELA && next == AL_LAKUNA.toString() -> KOMBUWA_AELA_AL.toString()
            last == 'අ' && next == AELA_PILLA.toString() -> "ආ"
            last == 'අ' && next == 'ැ'.toString() -> "ඇ"
            last == 'අ' && next == 'ෑ'.toString() -> "ඈ"
            last == 'උ' && next == GAYANUKITTA.toString() -> "ඌ"
            last == 'ඍ' && next == 'ෘ'.toString() -> "ඎ"
            last == 'එ' && next == AL_LAKUNA.toString() -> "ඒ"
            last == 'ඔ' && next == AL_LAKUNA.toString() -> "ඕ"
            last == 'ඔ' && next == GAYANUKITTA.toString() -> "ඖ"
            else -> null
        }
    }

    fun backspace(target: InputTarget) {
        if (pendingKombuwaCount > 0) {
            pendingKombuwaCount--
            if (pendingKombuwaCount == 0) {
                target.setComposingText("", 1)
                target.finishComposingText()
            } else {
                target.setComposingText(KOMBUWA.toString(), 1)
            }
            return
        }

        val selected = target.getSelectedText()
        if (!selected.isNullOrEmpty()) {
            target.commitText("", 1)
            return
        }

        val before = target.getTextBeforeCursor(3)
        when {
            before.endsWith(RAKARANSAYA) || before.endsWith(YANSAYA) || before.endsWith(REPAYA) -> {
                target.deleteSurroundingText(3, 0)
            }
            before.length >= 2 && before[before.length - 2] == ZWJ -> {
                target.deleteSurroundingText(2, 0)
            }
            before.length >= 2 &&
                Character.isLowSurrogate(before.last()) &&
                Character.isHighSurrogate(before[before.length - 2]) -> {
                target.deleteSurroundingText(2, 0)
            }
            else -> {
                target.deleteSurroundingText(1, 0)
            }
        }
    }

    fun deleteWord(target: InputTarget) {
        reset()
        val before = target.getTextBeforeCursor(64)
        if (before.isEmpty()) return
        var i = before.length
        while (i > 0 && before[i - 1].isWhitespace()) i--
        while (i > 0 && !before[i - 1].isWhitespace()) i--
        val delCount = before.length - i
        if (delCount > 0) {
            target.deleteSurroundingText(delCount, 0)
        }
    }

    private fun flushPendingKombuwa(target: InputTarget) {
        if (pendingKombuwaCount > 0) {
            val raw = KOMBUWA.toString().repeat(pendingKombuwaCount)
            pendingKombuwaCount = 0
            target.commitText(raw, 1)
        }
    }
}
