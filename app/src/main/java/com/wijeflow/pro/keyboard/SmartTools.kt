package com.wijeflow.pro.keyboard

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * 100% offline smart keyboard utilities:
 * - Safe in-chat live math calculator (e.g. "450*3+250" -> "1,600", "5000-15%" -> "4,250")
 * - Auto LKR / Rs. currency formatter (e.g. "rs5000" -> "Rs. 5,000.00")
 * - Time-aware Sinhala greeting (@hi)
 */
object SmartTools {

    private val symbols = DecimalFormatSymbols(Locale.US)
    private val nonMathPatternRegex = Regex(
        "^(\\d{4}-\\d{1,2}-\\d{1,2}|\\d{1,2}-\\d{1,2}-\\d{4}|0\\d{2}-\\d{6,7}|0\\d{2}-\\d{3}-\\d{4})$"
    )
    private val calcRegex = Regex(
        "([0-9]+(?:\\.[0-9]+)?(?:\\s*[+\\-*/×÷]\\s*[0-9]+(?:\\.[0-9]+)?%?)+)$"
    )
    private val currPrefixRegex = Regex("(?i)\\b(rs|lkr)\\.?\\s*([0-9]+(?:\\.[0-9]{1,2})?)$")
    private val currSuffixRegex = Regex("(?i)\\b([0-9]+(?:\\.[0-9]{1,2})?)\\s*(rs|lkr)$")

    data class CalcResult(val expression: String, val formatted: String)

    fun detectCalculation(textBeforeCursor: String): CalcResult? {
        val raw = textBeforeCursor.takeLast(36).trimEnd()
        val match = calcRegex.find(raw) ?: return null
        val expr = match.groupValues[1].trim()
        if (expr.length < 3 || nonMathPatternRegex.matches(expr)) return null
        val normalized = expr
            .replace("×", "*")
            .replace("÷", "/")
            .replace(" ", "")

        val value = try {
            evalExpr(normalized)
        } catch (_: Exception) {
            return null
        }

        if (value.isNaN() || value.isInfinite()) return null
        val formatted = if (value % 1.0 == 0.0 && abs(value) < 1e12) {
            DecimalFormat("#,##0", symbols).format(value)
        } else {
            DecimalFormat("#,##0.##", symbols).format(value)
        }
        return CalcResult(expr, formatted)
    }

    fun detectCurrency(textBeforeCursor: String): Pair<String, List<String>>? {
        val sliceStart = (textBeforeCursor.length - 32).coerceAtLeast(0)
        val raw = textBeforeCursor.substring(sliceStart)
        val match = currPrefixRegex.find(raw) ?: currSuffixRegex.find(raw) ?: return null

        // Guard against false mid-word match when slice truncated right before "rs"/"lkr"/digits
        if (match.range.first == 0 && sliceStart > 0 && textBeforeCursor[sliceStart - 1].isLetterOrDigit()) {
            return null
        }

        val g1 = match.groupValues[1]
        val g2 = match.groupValues[2]
        val numStr = if (g1.firstOrNull()?.isDigit() == true) g1 else g2
        val amount = numStr.toDoubleOrNull() ?: return null
        if (amount <= 0 || amount > 1e11) return null
        val rsFmt = "Rs. ${DecimalFormat("#,##0.00", symbols).format(amount)}"
        val lkrFmt = if (amount % 1.0 == 0.0) {
            "LKR ${DecimalFormat("#,##0", symbols).format(amount)}"
        } else {
            "LKR ${DecimalFormat("#,##0.00", symbols).format(amount)}"
        }
        return match.value to listOf(rsFmt, lkrFmt)
    }

    fun timeAwareGreeting(hour: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)): String {
        return when (hour) {
            in 4..11 -> "සුභ උදෑසනක්! "
            in 12..16 -> "සුභ දහවලක්! "
            in 17..20 -> "සුභ සන්ධ්‍යාවක්! "
            else -> "සුභ රාත්‍රියක්! "
        }
    }

    fun todayDate(now: Date = Date()): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now)

    fun currentTime(now: Date = Date()): String =
        SimpleDateFormat("HH:mm", Locale.US).format(now)

    // Safe recursive-descent arithmetic parser (+, -, *, /, unary minus, and percentage operands)
    private fun evalExpr(input: String): Double {
        var pos = 0
        fun peek(): Char = if (pos < input.length) input[pos] else '\u0000'
        fun consume(): Char = input[pos++]

        fun parseNumberWithPct(): Pair<Double, Boolean> {
            val start = pos
            if (peek() == '-' || peek() == '+') consume()
            val numStart = pos
            while (peek().isDigit() || peek() == '.') consume()
            if (pos == numStart) throw IllegalArgumentException("Expected number")
            val num = input.substring(start, pos).toDouble()
            val isPct = if (peek() == '%') {
                consume()
                true
            } else {
                false
            }
            return num to isPct
        }

        fun parseTerm(): Pair<Double, Boolean> {
            var (left, leftPct) = parseNumberWithPct()
            if (leftPct) left /= 100.0
            while (peek() == '*' || peek() == '/') {
                val op = consume()
                val (rightRaw, rightPct) = parseNumberWithPct()
                val right = if (rightPct) rightRaw / 100.0 else rightRaw
                if (op == '*') {
                    left *= right
                } else {
                    if (right == 0.0) throw ArithmeticException("Divide by zero")
                    left /= right
                }
            }
            return left to false
        }

        fun parseAddSub(): Double {
            var (left, _) = parseTerm()
            while (peek() == '+' || peek() == '-') {
                val op = consume()
                val savedPos = pos
                val (num, isPct) = parseNumberWithPct()
                val termVal = if (isPct && peek() != '*' && peek() != '/') {
                    left * (num / 100.0)
                } else {
                    pos = savedPos
                    parseTerm().first
                }
                left = if (op == '+') left + termVal else left - termVal
            }
            return left
        }

        val res = parseAddSub()
        if (pos != input.length) throw IllegalArgumentException("Unexpected char")
        return res
    }
}
