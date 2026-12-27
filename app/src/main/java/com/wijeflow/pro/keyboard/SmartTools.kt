package com.wijeflow.pro.keyboard

import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 100% offline smart keyboard utilities:
 * - Safe in-chat live math calculator (e.g. "450*3+250" -> "1,600", "5000-15%" -> "4,250")
 * - Auto LKR / Rs. currency formatter (e.g. "rs5000" -> "Rs. 5,000.00")
 * - Time-aware Sinhala greeting (@hi)
 */
object SmartTools {

    private val intFmt = DecimalFormat("#,##0")
    private val decFmt = DecimalFormat("#,##0.##")
    private val moneyFmt = DecimalFormat("#,##0.00")

    data class CalcResult(val expression: String, val formatted: String)

    fun detectCalculation(textBeforeCursor: String): CalcResult? {
        val raw = textBeforeCursor.takeLast(36).trimEnd()
        // Match trailing math expression containing at least one operator and ending with digit or % or )
        val match = Regex("([0-9]+(?:\\.[0-9]+)?(?:\\s*[+\\-*/×÷]\\s*[0-9]+(?:\\.[0-9]+)?%?)+)$").find(raw)
            ?: return null
        val expr = match.groupValues[1].trim()
        if (expr.length < 3) return null
        val normalized = expr
            .replace("×", "*")
            .replace("÷", "/")
            .replace(" ", "")

        val value = try {
            // Handle simple "A - B%" or "A + B%"
            val pctMatch = Regex("^([0-9]+(?:\\.[0-9]+)?)([+\\-])([0-9]+(?:\\.[0-9]+)?)%$").find(normalized)
            if (pctMatch != null) {
                val base = pctMatch.groupValues[1].toDouble()
                val op = pctMatch.groupValues[2]
                val pct = pctMatch.groupValues[3].toDouble()
                if (op == "+") base + (base * pct / 100.0) else base - (base * pct / 100.0)
            } else {
                evalExpr(normalized)
            }
        } catch (_: Exception) {
            return null
        }

        if (value.isNaN() || value.isInfinite()) return null
        val formatted = if (value % 1.0 == 0.0 && kotlin.math.abs(value) < 1e12) {
            intFmt.format(value)
        } else {
            decFmt.format(value)
        }
        return CalcResult(expr, formatted)
    }

    fun detectCurrency(textBeforeCursor: String): Pair<String, List<String>>? {
        val raw = textBeforeCursor.takeLast(24)
        val match = Regex("(?i)\\b(rs|lkr)\\.?\\s*([0-9]+(?:\\.[0-9]{1,2})?)$").find(raw)
            ?: Regex("(?i)\\b([0-9]+(?:\\.[0-9]{1,2})?)\\s*(rs|lkr)$").find(raw)
            ?: return null
        val g1 = match.groupValues[1]
        val g2 = match.groupValues[2]
        val numStr = if (g1.firstOrNull()?.isDigit() == true) g1 else g2
        val amount = numStr.toDoubleOrNull() ?: return null
        if (amount <= 0 || amount > 1e11) return null
        val rsFmt = "Rs. ${moneyFmt.format(amount)}"
        val lkrFmt = if (amount % 1.0 == 0.0) "LKR ${intFmt.format(amount)}" else "LKR ${moneyFmt.format(amount)}"
        return match.value to listOf(rsFmt, lkrFmt)
    }

    fun timeAwareGreeting(): String {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when (hour) {
            in 4..11 -> "සුභ උදෑසනක්! "
            in 12..16 -> "සුභ දහවලක්! "
            in 17..20 -> "සුභ සන්ධ්‍යාවක්! "
            else -> "සුභ රාත්‍රියක්! "
        }
    }

    fun todayDate(): String = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
    fun currentTime(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

    // Safe recursive-descent arithmetic parser (+, -, *, /, unary minus)
    private fun evalExpr(input: String): Double {
        var pos = 0
        fun peek(): Char = if (pos < input.length) input[pos] else '\u0000'
        fun consume(): Char = input[pos++]

        fun parseNumber(): Double {
            val start = pos
            if (peek() == '-' || peek() == '+') consume()
            while (peek().isDigit() || peek() == '.') consume()
            if (pos == start) throw IllegalArgumentException("Expected number")
            return input.substring(start, pos).toDouble()
        }

        fun parseTerm(): Double {
            var left = parseNumber()
            while (peek() == '*' || peek() == '/') {
                val op = consume()
                val right = parseNumber()
                if (op == '*') left *= right
                else {
                    if (right == 0.0) throw ArithmeticException("Divide by zero")
                    left /= right
                }
            }
            return left
        }

        fun parseAddSub(): Double {
            var left = parseTerm()
            while (peek() == '+' || peek() == '-') {
                val op = consume()
                val right = parseTerm()
                left = if (op == '+') left + right else left - right
            }
            return left
        }

        val res = parseAddSub()
        if (pos != input.length) throw IllegalArgumentException("Unexpected char")
        return res
    }
}
