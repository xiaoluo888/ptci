package com.qingji.app.util

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

object TimeUtil {

    private val zone: ZoneId get() = ZoneId.systemDefault()

    fun startOfDay(ts: Long): Long =
        Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
            .atStartOfDay(zone).toInstant().toEpochMilli()

    fun dateOf(ts: Long): LocalDate = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()

    /**
     * 把 [dateTs] 的日历日与 [refTs] 的时分秒拼起来，返回本地时区的毫秒时间戳。
     * 记账只需要选日期，钟点沿用当前时间，这样同一天内的流水顺序仍然自然。
     */
    fun withDate(dateTs: Long, refTs: Long): Long {
        val day = dateOf(dateTs)
        val time = Instant.ofEpochMilli(refTs).atZone(zone).toLocalTime()
        return day.atTime(time).atZone(zone).toInstant().toEpochMilli()
    }

    /**
     * DatePicker 的 selectedDateMillis 约定是「所选日期的 UTC 零点」，
     * 直接拿本地时区零点喂进去会整体偏一天，这里显式转换。
     */
    fun toPickerMillis(ts: Long): Long =
        dateOf(ts).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    fun fromPickerMillis(utcMillis: Long): Long =
        Instant.ofEpochMilli(utcMillis).atZone(ZoneOffset.UTC).toLocalDate()
            .atStartOfDay(zone).toInstant().toEpochMilli()

    /** 日期选择行上显示的文字：今天 · 12月3日 / 2025年12月1日 */
    fun dateChip(ts: Long): String {
        val d = dateOf(ts)
        val today = LocalDate.now(zone)
        val rel = when (d) {
            today -> "今天"
            today.minusDays(1) -> "昨天"
            today.minusDays(2) -> "前天"
            else -> ""
        }
        val md = if (d.year == today.year) {
            d.format(DateTimeFormatter.ofPattern("M月d日", java.util.Locale.CHINA))
        } else {
            d.format(DateTimeFormatter.ofPattern("yyyy年M月d日", java.util.Locale.CHINA))
        }
        return if (rel.isEmpty()) md else "$rel · $md"
    }

    fun endOfDay(ts: Long): Long = dateOf(ts).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

    fun startOfWeek(ts: Long): Long {
        val d = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
        val monday = d.minusDays((d.dayOfWeek.value - 1).toLong())
        return monday.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    fun startOfMonth(ts: Long): Long {
        val d = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
        return d.withDayOfMonth(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    fun nextMonthStart(ts: Long): Long {
        val d = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate().withDayOfMonth(1)
        return d.plusMonths(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    fun prevMonthStart(ts: Long): Long {
        val d = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate().withDayOfMonth(1)
        return d.minusMonths(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    fun dayLabel(ts: Long): String {
        val d = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
        val today = LocalDate.now(zone)
        return when (d) {
            today -> "今天"
            today.minusDays(1) -> "昨天"
            today.minusDays(2) -> "前天"
            else -> {
                val fmt = if (d.year == today.year) "M月d日 EEEE" else "yyyy年M月d日"
                d.format(DateTimeFormatter.ofPattern(fmt, java.util.Locale.CHINA))
            }
        }
    }

    fun dayShort(ts: Long): String {
        val d = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
        return d.format(DateTimeFormatter.ofPattern("M/d", java.util.Locale.CHINA))
    }

    fun timeLabel(ts: Long): String =
        Instant.ofEpochMilli(ts).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm"))

    fun monthLabel(ts: Long): String =
        Instant.ofEpochMilli(ts).atZone(zone).format(DateTimeFormatter.ofPattern("M月", java.util.Locale.CHINA))

    fun monthYearLabel(ts: Long): String =
        Instant.ofEpochMilli(ts).atZone(zone).format(DateTimeFormatter.ofPattern("yyyy年M月", java.util.Locale.CHINA))

    fun dayKey(ts: Long): String =
        Instant.ofEpochMilli(ts).atZone(zone).toLocalDate().toString()

    fun now(): Long = System.currentTimeMillis()

    fun greeting(): String {
        val h = LocalDateTime.now(zone).hour
        return when {
            h < 6 -> "凌晨了"
            h < 11 -> "早上好"
            h < 14 -> "中午好"
            h < 18 -> "下午好"
            else -> "晚上好"
        }
    }
}
