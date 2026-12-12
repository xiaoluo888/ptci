package com.qingji.app.data

/**
 * 一笔交易的「身份」，用来判断是不是同一笔被记了两遍。
 *
 * 关键点：**用交易本身的信息做身份，不要用记录的时刻**。
 * 同一张支付截图，早上点一次、晚上再点一次，只要截图里写的是同一笔交易，
 * 算出来的身份就必须一样——所以时间取的是截图上的交易时间（paid_at）。
 *
 * 认不出交易时间时（通知、读屏文字这类），退化成「同金额 + 同商户 + 同方向，
 * 在 [FALLBACK_WINDOW_MS] 内算同一笔」。窗口太短会漏判，太长会误判；
 * 误判的代价只是多问一句，用户点「仍然记一笔」就行，所以宁可宽一点。
 */
object Dedup {

    /** 没有交易时间时的判定窗口 */
    const val FALLBACK_WINDOW_MS = 30 * 60_000L

    /**
     * @param paidAt 截图/短信上明确写着的交易时间，没有就传 null
     * @param now    记录时刻，只在 paidAt 缺失时参与计算
     */
    fun identity(cents: Long, merchant: String, income: Boolean, paidAt: Long?, now: Long): String {
        val kind = if (income) "in" else "out"
        val name = normalize(merchant)
        // v2：老版本指纹是「金额|商户hash|5分钟桶」，格式不同，天然不会互相撞
        val tail = if (paidAt != null && paidAt > 0) {
            "t${paidAt / 1000}"
        } else {
            "b${now / FALLBACK_WINDOW_MS}"
        }
        return "v2|$kind|$cents|$name|$tail"
    }

    /** 商户名归一：去空白、转小写。同一家店不同写法不该算两笔 */
    fun normalize(merchant: String): String =
        merchant.trim().lowercase().replace(WHITESPACE, "").take(24)

    private val WHITESPACE = Regex("\\s+")
}
