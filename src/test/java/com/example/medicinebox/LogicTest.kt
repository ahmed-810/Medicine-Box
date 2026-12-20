package com.example.medicinebox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 7.10 — اختبارات منطق التواريخ والجرعات (بتشتغل على الكمبيوتر بدون موبايل). */
class LogicTest {

    // ---------- قراءة تاريخ الصلاحية ----------

    @Test fun expiry_withKeyword() {
        assertEquals(203010, CodeScan.expiryFromText("EXP 10/2030"))
        assertEquals(203010, CodeScan.expiryFromText("EXP: 10-2030"))
    }

    @Test fun expiry_prefersExpOverMfg() {
        assertEquals(202801, CodeScan.expiryFromText("MFG 01/2025 EXP 01/2028"))
        assertEquals(202801, CodeScan.expiryFromText("EXP 01/2028 MFG 01/2025"))
    }

    @Test fun expiry_fullDate() {
        assertEquals(203012, CodeScan.expiryFromText("EXP 15/12/2030"))
    }

    @Test fun expiry_monthName() {
        assertEquals(203010, CodeScan.expiryFromText("EXP OCT 2030"))
    }

    @Test fun expiry_arabicDigits() {
        assertEquals(203010, CodeScan.expiryFromText("EXP ١٠/٢٠٣٠"))
    }

    @Test fun expiry_noDate() {
        assertNull(CodeScan.expiryFromText("Paracetamol 500 mg tablets"))
        assertNull(CodeScan.expiryFromText(""))
    }

    // ---------- الباركود ----------

    @Test fun gtin_validAndInvalid() {
        assertTrue(CodeScan.validGtin("4006381333931"))
        assertFalse(CodeScan.validGtin("4006381333932"))
        assertFalse(CodeScan.validGtin("123"))
    }

    // ---------- التواريخ ----------

    @Test fun weekday_epochIsThursday() {
        assertEquals(4, MedStore.weekday(0))
        assertEquals(5, MedStore.weekday(1))
        assertEquals(3, MedStore.weekday(-1))
    }

    @Test fun expiryText_format() {
        assertEquals("06/2027", MedStore.expiryText(202706))
    }

    // ---------- جدول الدواء ----------

    @Test fun daily_alwaysActive() {
        assertTrue(Medicine(1, "x").isActiveOn(20000))
    }

    @Test fun course_boundaries() {
        val m = Medicine(1, "x", startDay = 100, courseDays = 5)
        assertFalse(m.isActiveOn(99))
        assertTrue(m.isActiveOn(100))
        assertTrue(m.isActiveOn(104))
        assertFalse(m.isActiveOn(105))
        assertEquals(104L, m.courseLastDay())
    }

    @Test fun weekdays_onlyThursday() {
        val m = Medicine(1, "x", schedType = SCHED_WEEKDAYS, daysMask = 1 shl 4)
        assertTrue(m.isActiveOn(0))
        assertFalse(m.isActiveOn(1))
        assertTrue(m.isActiveOn(7))
    }

    @Test fun everyN_days() {
        val m = Medicine(1, "x", schedType = SCHED_EVERY_N, everyN = 3, startDay = 10)
        assertTrue(m.isActiveOn(10))
        assertFalse(m.isActiveOn(11))
        assertTrue(m.isActiveOn(13))
        assertFalse(m.isActiveOn(9))
    }
}
