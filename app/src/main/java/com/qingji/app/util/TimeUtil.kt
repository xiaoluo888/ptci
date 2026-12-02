package com.qingji.app.util

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object TimeUtil {

    private val zone: ZoneId get() = ZoneId.systemDefault()

    fun startOfDay(ts: Long): Long =
        Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
            .atStartOfDay(zone).toInstant().toEpochMilli()

    fun endOfDay(ts: Long): Long = startOfDay(ts) + 24 * 3600_000L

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
