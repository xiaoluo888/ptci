package com.qingji.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * 记账日期选择的两个易错点：日期与钟点的拼接、DatePicker 的 UTC 零点约定。
 * 跑法：./gradlew :app:testDebugUnitTest
 */
class TimeUtilTest {

    private fun tsOf(y: Int, m: Int, d: Int, h: Int, min: Int): Long =
        LocalDate.of(y, m, d).atTime(h, min)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test
    fun withDate_takesDayFromDateAndClockFromRef() {
        val picked = tsOf(2026, 11, 20, 9, 0)   // 用户选的日期（钟点无意义）
        val ref = tsOf(2026, 12, 3, 15, 30)     // 原记录的时分秒
        val out = TimeUtil.withDate(picked, ref)
        assertEquals("2026-11-20", TimeUtil.dateOf(out).toString())
        assertEquals("15:30", TimeUtil.timeLabel(out))
    }

    @Test
    fun pickerMillis_roundTripsToLocalStartOfDay() {
        val ts = tsOf(2026, 12, 3, 15, 30)
        val back = TimeUtil.fromPickerMillis(TimeUtil.toPickerMillis(ts))
        // 不做时区换算会整体偏一天，这里卡住
        assertEquals(TimeUtil.startOfDay(ts), back)
        assertEquals("2026-12-03", TimeUtil.dateOf(back).toString())
    }

    @Test
    fun nextWeekStartsAtLocalMondayAcrossYears() {
        val sunday = tsOf(2027, 1, 3, 23, 59)
        val monday = tsOf(2027, 1, 4, 0, 0)
        assertEquals(monday, TimeUtil.nextWeekStart(sunday))
        assertEquals(monday, TimeUtil.startOfWeek(monday))
        assertEquals(tsOf(2027, 1, 11, 0, 0), TimeUtil.nextWeekStart(monday))
    }

    @Test
    fun dateChip_marksToday() {
        assertTrue(TimeUtil.dateChip(System.currentTimeMillis()).startsWith("今天"))
    }

    @Test
    fun dateChip_usesRelativeWordForYesterday() {
        val yesterday = System.currentTimeMillis() - 24 * 3600_000L
        assertTrue(TimeUtil.dateChip(yesterday).startsWith("昨天"))
    }
}
