package com.wijeflow.pro.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class SmartToolsTest {

    @Test
    fun detectsStandardArithmeticWithPrecedence() {
        val res = SmartTools.detectCalculation("Total 450*3+250")
        assertNotNull(res)
        assertEquals("450*3+250", res?.expression)
        assertEquals("1,600", res?.formatted)
    }

    @Test
    fun detectsUnicodeMultiplyAndDivideSymbols() {
        val mul = SmartTools.detectCalculation("12×5")
        assertEquals("60", mul?.formatted)

        val div = SmartTools.detectCalculation("1000÷4")
        assertEquals("250", div?.formatted)
    }

    @Test
    fun detectsDecimalAndPercentageCalculations() {
        assertEquals("4,250", SmartTools.detectCalculation("5000-15%")?.formatted)
        assertEquals("110", SmartTools.detectCalculation("100+10%")?.formatted)
        assertEquals("130", SmartTools.detectCalculation("100+10%+20")?.formatted)
        assertEquals("2.5", SmartTools.detectCalculation("5/2")?.formatted)
    }

    @Test
    fun rejectsDivideByZeroDatesAndPhoneNumbers() {
        assertNull(SmartTools.detectCalculation("100/0"))
        assertNull(SmartTools.detectCalculation("Date: 2026-12-28"))
        assertNull(SmartTools.detectCalculation("28-12-2026"))
        assertNull(SmartTools.detectCalculation("Call 077-1234567"))
        assertNull(SmartTools.detectCalculation("011-234-5678"))
    }

    @Test
    fun detectsCurrencyPrefixAndSuffixFormats() {
        val rs = SmartTools.detectCurrency("price rs5000")
        assertNotNull(rs)
        assertEquals("rs5000", rs?.first)
        assertEquals(listOf("Rs. 5,000.00", "LKR 5,000"), rs?.second)

        val lkr = SmartTools.detectCurrency("total 1250.5lkr")
        assertNotNull(lkr)
        assertEquals("1250.5lkr", lkr?.first)
        assertEquals(listOf("Rs. 1,250.50", "LKR 1,250.50"), lkr?.second)

        val spaced = SmartTools.detectCurrency("Rs. 2500")
        assertNotNull(spaced)
        assertEquals(listOf("Rs. 2,500.00", "LKR 2,500"), spaced?.second)
    }

    @Test
    fun rejectsInvalidOrTruncatedMidWordCurrency() {
        assertNull(SmartTools.detectCurrency("rs0"))
        assertNull(SmartTools.detectCurrency("123456789012345678901234567890cars500"))
        assertNull(SmartTools.detectCurrency("cars500"))
    }

    @Test
    fun formatsTimeAwareSinhalaGreeting() {
        assertEquals("සුභ උදෑසනක්! ", SmartTools.timeAwareGreeting(7))
        assertEquals("සුභ දහවලක්! ", SmartTools.timeAwareGreeting(14))
        assertEquals("සුභ සන්ධ්‍යාවක්! ", SmartTools.timeAwareGreeting(19))
        assertEquals("සුභ රාත්‍රියක්! ", SmartTools.timeAwareGreeting(23))
    }

    @Test
    fun formatsDateAndTimeDeterministically() {
        val cal = Calendar.getInstance(TimeZone.getDefault()).apply {
            set(2026, Calendar.DECEMBER, 28, 9, 5, 0)
        }
        assertEquals("2026-12-28", SmartTools.todayDate(cal.time))
        assertEquals("09:05", SmartTools.currentTime(cal.time))
    }
}
