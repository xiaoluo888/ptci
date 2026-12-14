package com.qingji.app.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class LedgerStatsTest {
    private fun day(date: String) =
        LocalDate.parse(date).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test
    fun monthEndIncludesFirstDayOnlyInMonthlyTotals() {
        val period = StatsPeriod(LocalDate.parse("2026-12-31"))
        val rows = listOf(
            Tx(amountCents = 100, category = "餐饮", ts = day("2026-12-01")),
            Tx(amountCents = 250, category = "购物", ts = day("2026-12-02")),
            Tx(amountCents = 300, category = "餐饮", ts = day("2026-12-31")),
            Tx(amountCents = 800, income = true, ts = day("2026-12-31"))
        )
        assertEquals(day("2026-12-01"), period.from)
        assertEquals(day("2027-01-01"), period.to)
        val daily = period.dailyExpenses(rows)
        assertEquals(30, daily.size)
        assertEquals(250f, daily.first())
        assertEquals(300f, daily.last())
        assertEquals(550f, daily.sum())
        val categories = listOf("餐饮" to 400L, "购物" to 250L)
        assertEquals(categories, rows.expenseTotalsBy { it.category })
        assertEquals(categories, period.monthExpenses(rows).expenseTotalsBy { it.category })
    }

    @Test
    fun emptyAndIncomeOnlyHaveNoExpenseTrend() {
        val period = StatsPeriod(LocalDate.parse("2026-12-14"))
        assertEquals(LocalDate.parse("2026-11-15"), period.trendStart)
        val income = Tx(amountCents = 200, income = true, ts = day("2026-12-14"))
        assertEquals(List(30) { 0f }, period.dailyExpenses(listOf(income)))
        assertEquals(List(30) { 0f }, period.dailyExpenses(emptyList()))
        assertEquals(emptyList<Tx>(), period.monthExpenses(listOf(income)))
    }

    @Test
    fun newYearIncludesDecemberOnlyInTrend() {
        val period = StatsPeriod(LocalDate.parse("2027-01-01"))
        val old = Tx(amountCents = 500, ts = day("2026-12-03"))
        val current = Tx(amountCents = 200, ts = day("2027-01-01"))
        val rows = listOf(old, current, current, current.copy(income = true))
        assertEquals(old.ts, period.from)
        assertEquals(listOf(current, current), period.monthExpenses(rows))
        assertEquals(500f, period.dailyExpenses(rows).first())
        assertEquals(400f, period.dailyExpenses(rows).last())
    }
}
