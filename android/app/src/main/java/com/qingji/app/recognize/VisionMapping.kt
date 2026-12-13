package com.qingji.app.recognize

import com.qingji.app.parse.CategoryRules
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 把模型给的字段翻译成账本能用的一笔。
 *
 * 原则跟本地解析器一致：**宁可放弃也不猜**。
 * 金额或分类对不上就返回 null，让用户手动记，不允许凑一笔错账。
 */
object VisionMapping {

    /** schema 里 amount_cents 的上限，与 iOS 版保持一致 */
    const val MAX_AMOUNT_CENTS = 999_999_999L

    private const val TIME_PATTERN = "yyyy-MM-dd HH:mm:ss"

    private val ALL_CATEGORIES: Set<String> =
        (CategoryRules.ALL + CategoryRules.INCOME).toSet()

    /** 字段级校验：结构不对就整笔作废 */
    fun validate(p: ExtractedPayment): ExtractedPayment? {
        if (p.amountCents < 0 || p.amountCents > MAX_AMOUNT_CENTS) return null
        if (p.deductCents < 0 || p.deductCents > MAX_AMOUNT_CENTS) return null
        // 抵扣大于总额说明两个数至少有一个读错了，净额会变成负数
        if (p.deductCents > p.amountCents) return null
        // 只有支出和退款存在红包、优惠券这类抵扣。收入或转账带着抵扣，说明方向判断也错了
        if (p.deductCents > 0 && p.kind != PaymentKind.Expense && p.kind != PaymentKind.Refund) return null
        if (p.category != null && p.category !in ALL_CATEGORIES) return null
        // unknown 必须是「什么都没认出来」，带着金额或分类的 unknown 自相矛盾
        if (p.kind == PaymentKind.Unknown &&
            (p.amountCents != 0L || p.deductCents != 0L || p.category != null)
        ) return null
        return p
    }

    /** 严格解析 yyyy-MM-dd HH:mm:ss；格式对但日期非法（2 月 30 日）也算失败 */
    fun parseTime(text: String?): Long? {
        val t = text?.trim().orEmpty()
        if (t.length != 19) return null
        val fmt = SimpleDateFormat(TIME_PATTERN, Locale.CHINA).apply { isLenient = false }
        return try {
            val d = fmt.parse(t) ?: return null
            if (fmt.format(d) != t) null else d.time
        } catch (_: Exception) {
            null
        }
    }

    fun toRecognized(p: ExtractedPayment): Recognized? {
        val v = validate(p) ?: return null
        // 入账用净额：页面写的是含抵扣的总额时，账本只记实际走账的那部分
        val cents = v.netCents
        val merchant = (v.merchant ?: "").trim().take(60)
        val at = parseTime(v.paidAt)

        fun need(): Long? = cents.takeIf { it > 0 }

        return when (v.kind) {
            PaymentKind.Unknown -> null

            // 划转不进账本，金额可以缺；有金额就显示出来给用户看个明白
            PaymentKind.InternalTransfer ->
                Recognized(v.kind, cents, income = false, merchant = merchant, category = "其他", paidAt = at)

            PaymentKind.Expense -> {
                val amount = need() ?: return null
                val category = v.category?.takeIf { it in CategoryRules.ALL } ?: return null
                Recognized(v.kind, amount, income = false, merchant = merchant, category = category, paidAt = at)
            }

            PaymentKind.Income -> {
                val amount = need() ?: return null
                val category = v.category?.takeIf { it in CategoryRules.INCOME } ?: return null
                Recognized(v.kind, amount, income = true, merchant = merchant, category = category, paidAt = at)
            }

            // 转账与退款的分类是固定的，模型填什么都不采信
            PaymentKind.IncomingTransfer -> {
                val amount = need() ?: return null
                Recognized(v.kind, amount, income = true, merchant = merchant, category = "转账", paidAt = at)
            }

            PaymentKind.Refund -> {
                val amount = need() ?: return null
                Recognized(v.kind, amount, income = true, merchant = merchant, category = "退款", paidAt = at)
            }
        }
    }

    /** 记账时间：认得出截图上的时间就用它，认不出用当前时间 */
    fun ledgerTime(paidAt: Long?, now: Long = System.currentTimeMillis()): Long {
        if (paidAt == null) return now
        // 明显跑偏的时间（早于 2010 或比现在晚一天以上）不能信，落回当前时间
        if (paidAt < 1_262_304_000_000L) return now
        if (paidAt > now + 24 * 3600_000L) return now
        return paidAt
    }

    fun today(now: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(now))
}
