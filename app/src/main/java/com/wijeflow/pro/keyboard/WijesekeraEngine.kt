package com.wijeflow.pro.keyboard

import android.view.inputmethod.InputConnection

/**
 * Handles authentic Sinhala Wijesekera Unicode composition:
 * - Visual-to-logical Kombuwa (ෙ) reordering: ෙ + ක -> කෙ
 * - Compound vowel merging:
 *     කෙ + ා -> කො (ො)
 *     කෙ + ් -> කේ (ේ)
 *     කො + ් -> කෝ (ෝ)
 *     කෙ + ෟ -> කෞ (ෞ)
 *     ෙ + ෙ + ක -> කෛ (ෛ)
 * - Rakaransaya (්‍ර) & Yansaya (්‍ය)
 * - Independent vowel modifiers (අ+ා=ආ, අ+ැ=ඇ, අ+ෑ=ඈ, උ+ෟ=ඌ, එ+්=ඒ, ඔ+්=ඕ)
 * - Smart backspace & swipe-to-delete whole word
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
    }

    fun reset() {
        pendingKombuwaCount = 0
    }

    private fun isSinhalaConsonant(ch: Char): Boolean {
        val code = ch.code
        return code in 0x0D9A..0x0DC6
    }

    fun commit(ic: InputConnection, key: String) {
        if (key.isEmpty()) return

        if (key == "්‍ර") {
            flushPendingKombuwa(ic)
            ic.commitText(RAKARANSAYA, 1)
            return
        }
        if (key == "්‍ය") {
            flushPendingKombuwa(ic)
            ic.commitText(YANSAYA, 1)
            return
        }

        if (key == KOMBUWA.toString()) {
            if (pendingKombuwaCount == 0) {
                pendingKombuwaCount = 1
                ic.setComposingText(KOMBUWA.toString(), 1)
            } else if (pendingKombuwaCount == 1) {
                pendingKombuwaCount = 2
                ic.setComposingText("$KOMBUWA$KOMBUWA", 1)
            } else {
                ic.commitText(KOMBUWA.toString(), 1)
            }
            return
        }

        if (pendingKombuwaCount > 0) {
            val ch = key[0]
            if (key.length == 1 && isSinhalaConsonant(ch)) {
                val sign = if (pendingKombuwaCount == 1) KOMBUWA else KOMBUWA_DEKA
                pendingKombuwaCount = 0
                ic.commitText("$ch$sign", 1)
                return
            } else if (key == "එ" && pendingKombuwaCount == 1) {
                pendingKombuwaCount = 0
                ic.commitText("ඓ", 1)
                return
            } else {
                flushPendingKombuwa(ic)
            }
        }

        val prev = ic.getTextBeforeCursor(2, 0)?.toString() ?: ""
        val last = prev.lastOrNull()

        if (last != null) {
            val merged = mergeWithPrevious(last, key)
            if (merged != null) {
                ic.deleteSurroundingText(1, 0)
                ic.commitText(merged, 1)
                return
            }
        }

        ic.commitText(key, 1)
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

    fun backspace(ic: InputConnection) {
        if (pendingKombuwaCount > 0) {
            pendingKombuwaCount--
            if (pendingKombuwaCount == 0) {
                ic.setComposingText("", 1)
                ic.finishComposingText()
            } else {
                ic.setComposingText(KOMBUWA.toString(), 1)
            }
            return
        }

        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            ic.commitText("", 1)
            return
        }

        val before = ic.getTextBeforeCursor(3, 0)?.toString() ?: ""
        if (before.endsWith(RAKARANSAYA) || before.endsWith(YANSAYA)) {
            ic.deleteSurroundingText(3, 0)
        } else if (before.length >= 2 && before[before.length - 2] == ZWJ) {
            ic.deleteSurroundingText(2, 0)
        } else {
            ic.deleteSurroundingText(1, 0)
        }
    }

    fun deleteWord(ic: InputConnection) {
        reset()
        val before = ic.getTextBeforeCursor(40, 0)?.toString() ?: return
        if (before.isEmpty()) return
        var i = before.length
        while (i > 0 && before[i - 1].isWhitespace()) i--
        while (i > 0 && !before[i - 1].isWhitespace()) i--
        val delCount = before.length - i
        if (delCount > 0) {
            ic.deleteSurroundingText(delCount, 0)
        }
    }

    private fun flushPendingKombuwa(ic: InputConnection) {
        if (pendingKombuwaCount > 0) {
            val raw = KOMBUWA.toString().repeat(pendingKombuwaCount)
            pendingKombuwaCount = 0
            ic.commitText(raw, 1)
        }
    }
}
