package com.qingji.app.data

import com.qingji.app.util.TimeUtil
import kotlin.math.abs

/**
 * 一笔交易的「身份」，用来判断是不是同一笔被记了两遍。
 *
 * 关键点：**用交易本身的信息做身份，不要用记录的时刻**。
 * 同一张支付截图，早上点一次、晚上再点一次，只要截图里写的是同一笔交易，
 * 算出来的身份就必须一样——所以时间取的是截图上的交易时间（paid_at）。
 *
 * 只知道交易日期时按账单日提醒；连日期也没有时才使用滚动时间窗口。
 */
object Dedup {

    /** 没有交易时间时的判定窗口 */
    const val FALLBACK_WINDOW_MS = 30 * 60_000L

    /**
     * @param paidAt 截图/短信上明确写着的交易时间，没有就传 null
     * @param now    记录时刻，只在 paidAt 缺失时参与计算
     */
    fun identity(
        cents: Long, merchant: String, income: Boolean, paidAt: Long?, now: Long,
        dateOnly: Boolean = false
    ): String {
        val kind = if (income) "in" else "out"
        val name = normalize(merchant)
        // v2：老版本指纹是「金额|商户hash|5分钟桶」，格式不同，天然不会互相撞
        val tail = when {
            dateOnly -> "d${TimeUtil.dateOf(now)}"
            paidAt != null && paidAt > 0 -> "t${paidAt / 1000}"
            else -> "b${now / FALLBACK_WINDOW_MS}"
        }
        return "v2|$kind|$cents|$name|$tail"
    }

    private enum class Precision { SECOND, DAY, WINDOW }

    private fun precision(fp: String): Precision {
        if (!fp.startsWith("v2|")) return Precision.DAY
        return when (fp.substringAfterLast('|').firstOrNull()) {
            't' -> Precision.SECOND
            'b' -> Precision.WINDOW
            else -> Precision.DAY
        }
    }

    fun isDateOnly(fp: String): Boolean = precision(fp) == Precision.DAY

    fun matches(current: Tx, previous: Tx): Boolean {
        if (current.amountCents != previous.amountCents || current.income != previous.income) return false
        val incoming = precision(current.fingerprint)
        val saved = precision(previous.fingerprint)
        if (normalize(current.merchant) != normalize(previous.merchant)) return false
        return when {
            incoming == Precision.DAY || saved == Precision.DAY ->
                TimeUtil.dateOf(current.ts) == TimeUtil.dateOf(previous.ts)
            incoming == Precision.SECOND && saved == Precision.SECOND -> current.ts / 1000 == previous.ts / 1000
            else -> abs(current.ts - previous.ts) <= FALLBACK_WINDOW_MS
        }
    }

    fun afterEdit(original: Tx, edited: Tx): Tx {
        val sameDay = TimeUtil.dateOf(original.ts) == TimeUtil.dateOf(edited.ts)
        if (sameDay && original.amountCents == edited.amountCents && original.income == edited.income &&
            normalize(original.merchant) == normalize(edited.merchant)) return edited
        val precision = if (sameDay) precision(original.fingerprint) else Precision.DAY
        return edited.copy(fingerprint = identity(
            edited.amountCents, edited.merchant, edited.income,
            paidAt = edited.ts.takeIf { precision == Precision.SECOND },
            now = edited.ts, dateOnly = precision == Precision.DAY
        ))
    }

    /** 商户名归一：去空白、转小写。同一家店不同写法不该算两笔 */
    fun normalize(merchant: String): String =
        merchant.trim().lowercase().replace(WHITESPACE, "").take(24)

    private val WHITESPACE = Regex("\\s+")
}
