package com.qingji.app.util

import java.text.DecimalFormat

object Fmt {

    private val grouped = DecimalFormat("#,##0.00")
    private val groupedShort = DecimalFormat("#,##0.##")

    /** 1234567 -> "12,345.67" */
    fun money(cents: Long): String = grouped.format(cents / 100.0)

    /** 1234000 -> "12,340" */
    fun moneyShort(cents: Long): String = groupedShort.format(cents / 100.0)

    /** 12340 -> "123.4" */
    fun compact(cents: Long): String {
        val yuan = cents / 100.0
        return when {
            kotlin.math.abs(yuan) >= 10000 -> String.format("%.1f万", yuan / 10000)
            else -> groupedShort.format(yuan)
        }
    }

    fun parseYuan(text: String): Long? {
        val cleaned = text.replace(",", "").replace("¥", "").replace("￥", "").trim()
        if (cleaned.isEmpty()) return null
        val d = cleaned.toDoubleOrNull() ?: return null
        if (d < 0 || d > 99_999_999) return null
        return Math.round(d * 100)
    }
}
