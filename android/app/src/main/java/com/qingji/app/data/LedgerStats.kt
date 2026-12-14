package com.qingji.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private const val TREND_DAYS = 30

internal fun List<Tx>.expenseTotalsBy(key: (Tx) -> String): List<Pair<String, Long>> =
    asSequence().filterNot { it.income }
        .groupingBy(key)
        .fold(0L) { total, tx -> total + tx.amountCents }
        .toList()
        .sortedByDescending { it.second }

/** 一次查询覆盖本月至今和近 30 天。31 日的月报仍要包含 1 日。 */
internal class StatsPeriod(today: LocalDate) {
    val trendStart = today.minusDays(TREND_DAYS - 1L)
    private val monthStart = today.withDayOfMonth(1)
    private val zone = ZoneId.systemDefault()

    val from = minOf(trendStart, monthStart).atStartOfDay(zone).toInstant().toEpochMilli()
    val to = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

    fun monthExpenses(rows: List<Tx>): List<Tx> {
        val start = monthStart.atStartOfDay(zone).toInstant().toEpochMilli()
        return rows.filter { !it.income && it.ts in start until to }
    }

    fun dailyExpenses(rows: List<Tx>): List<Float> {
        val totals = LongArray(TREND_DAYS)
        for (tx in rows) {
            if (tx.income) continue
            val date = Instant.ofEpochMilli(tx.ts).atZone(zone).toLocalDate()
            val day = date.toEpochDay() - trendStart.toEpochDay()
            if (day in 0L until TREND_DAYS) totals[day.toInt()] += tx.amountCents
        }
        return totals.map { it.toFloat() }
    }
}
