package com.qingji.app.recognize

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * 视觉模型返回值的落地规则。这些断言就是「宁可放弃也不猜」的边界：
 * 金额、分类、方向任何一项对不上，都必须返回 null，不许凑一笔错账。
 */
class VisionMappingTest {

    private fun expense(cents: Long, category: String?, merchant: String? = "麦当劳") =
        ExtractedPayment(PaymentKind.Expense, cents, merchant, "2026-12-12 12:30:00", category)

    @Test
    fun `支出按模型给的分类落账`() {
        val r = VisionMapping.toRecognized(expense(5680, "餐饮"))!!
        assertEquals(5680L, r.amountCents)
        assertEquals(false, r.income)
        assertEquals("餐饮", r.category)
        assertEquals("麦当劳", r.merchant)
    }

    @Test
    fun `支出不许用收入分类`() {
        assertNull(VisionMapping.toRecognized(expense(5680, "工资")))
    }

    @Test
    fun `支出没分类就不记`() {
        assertNull(VisionMapping.toRecognized(expense(5680, null)))
    }

    @Test
    fun `金额为 0 的支出不记`() {
        assertNull(VisionMapping.toRecognized(expense(0, "餐饮")))
    }

    @Test
    fun `金额超过上限不记`() {
        assertNull(VisionMapping.toRecognized(expense(VisionMapping.MAX_AMOUNT_CENTS + 1, "餐饮")))
    }

    @Test
    fun `收入按收入分类落账`() {
        val r = VisionMapping.toRecognized(
            ExtractedPayment(PaymentKind.Income, 128_000, "某某公司", null, "工资")
        )!!
        assertTrue(r.income)
        assertEquals("工资", r.category)
    }

    @Test
    fun `收入不许用支出分类`() {
        assertNull(
            VisionMapping.toRecognized(
                ExtractedPayment(PaymentKind.Income, 128_000, "某某公司", null, "餐饮")
            )
        )
    }

    @Test
    fun `他人转账收进来算转账收入`() {
        val r = VisionMapping.toRecognized(
            ExtractedPayment(PaymentKind.IncomingTransfer, 20_000, null, null, "餐饮")
        )!!
        assertTrue(r.income)
        // 分类固定，模型填什么都不采信
        assertEquals("转账", r.category)
    }

    @Test
    fun `退款固定归到退款`() {
        val r = VisionMapping.toRecognized(
            ExtractedPayment(PaymentKind.Refund, 3_500, "美团", null, "购物")
        )!!
        assertTrue(r.income)
        assertEquals("退款", r.category)
    }

    @Test
    fun `本人划转只提示不入账`() {
        val r = VisionMapping.toRecognized(
            ExtractedPayment(PaymentKind.InternalTransfer, 100_000, null, null, null)
        )!!
        assertTrue(r.isInternalTransfer)
        assertEquals(100_000L, r.amountCents)
    }

    @Test
    fun `认不出来的画面一律不记`() {
        assertNull(VisionMapping.toRecognized(ExtractedPayment(PaymentKind.Unknown, 0, null, null, null)))
    }

    @Test
    fun `unknown 带金额是自相矛盾`() {
        assertNull(VisionMapping.toRecognized(ExtractedPayment(PaymentKind.Unknown, 100, null, null, null)))
    }

    @Test
    fun `商户名截断到 60 字`() {
        val long = "阿".repeat(120)
        val r = VisionMapping.toRecognized(expense(100, "其他", long))!!
        assertEquals(60, r.merchant.length)
    }

    @Test
    fun `时间按 yyyy-MM-dd HH mm ss 解析`() {
        val expected = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
            .parse("2026-12-12 12:30:00")!!.time
        assertEquals(expected, VisionMapping.parseTime("2026-12-12 12:30:00"))
    }

    @Test
    fun `时间格式不对就丢掉`() {
        assertNull(VisionMapping.parseTime("12月12日 12:30"))
        assertNull(VisionMapping.parseTime("2026-12-12"))
        assertNull(VisionMapping.parseTime(null))
        // 格式对、日期非法
        assertNull(VisionMapping.parseTime("2026-02-30 10:00:00"))
    }

    @Test
    fun `缺失或不可信时间保持为空以免把识别时刻当成交易时间`() {
        val now = VisionMapping.parseTime("2026-12-12 13:30:00")!!
        val payment = expense(400, "餐饮")
        for (time in listOf(null, "12:30", "2009-12-01 00:00:00", "2026-12-15 12:30:00")) {
            assertNull(VisionMapping.toRecognized(payment.copy(paidAt = time), now)!!.paidAt)
        }
        assertEquals(now - 3600_000L, VisionMapping.toRecognized(payment, now)!!.paidAt)
    }

    @Test
    fun `提示词里的分类清单与本地分类表一致`() {
        val text = VisionPrompt.instructions()
        com.qingji.app.parse.CategoryRules.ALL.forEach { assertTrue("缺支出分类 $it", text.contains(it)) }
        com.qingji.app.parse.CategoryRules.INCOME.forEach { assertTrue("缺收入分类 $it", text.contains(it)) }
    }

    @Test
    fun `schema 声明了全部字段且不许额外字段`() {
        val schema = VisionPrompt.schema()
        VisionPrompt.FIELDS.forEach { assertTrue("缺字段 $it", schema.contains("\"$it\"")) }
        assertTrue(schema.contains("\"additionalProperties\": false"))
        // strict 模式要求所有属性都在 required 里
        VisionPrompt.FIELDS.forEach { assertTrue("required 缺 $it", schema.contains("\"$it\"")) }
    }

    // ------------------------------------------------------------ 抵扣（红包、优惠券、立减）

    private fun refund(amount: Long, deduct: Long = 0L, category: String? = "购物") =
        ExtractedPayment(PaymentKind.Refund, amount, "淘宝店", null, category, deductCents = deduct)

    @Test
    fun `退款页只给总额时按净额入账`() {
        // 页面写「退款金额 ¥7.50」，另列「红包 ¥0.20」，实际退回 7.30
        val r = VisionMapping.toRecognized(refund(750, deduct = 20))!!
        assertEquals(730L, r.amountCents)
        assertTrue(r.income)
        assertEquals("退款", r.category)
    }

    @Test
    fun `支出页的优惠券同样按净额入账`() {
        val r = VisionMapping.toRecognized(
            ExtractedPayment(PaymentKind.Expense, 10_000, "某店", null, "购物", deductCents = 1_500)
        )!!
        assertEquals(8_500L, r.amountCents)
    }

    @Test
    fun `页面给的是净额时抵扣为 0，不许重复扣减`() {
        val r = VisionMapping.toRecognized(refund(730, deduct = 0))!!
        assertEquals(730L, r.amountCents)
    }

    @Test
    fun `抵扣大于总额不记`() {
        assertNull(VisionMapping.toRecognized(refund(750, deduct = 800)))
    }

    @Test
    fun `抵扣等于总额不记`() {
        // 净额为 0，等于没认出来
        assertNull(VisionMapping.toRecognized(refund(750, deduct = 750)))
    }

    @Test
    fun `抵扣为负不记`() {
        assertNull(VisionMapping.toRecognized(refund(750, deduct = -1)))
    }

    @Test
    fun `抵扣超过上限不记`() {
        assertNull(
            VisionMapping.toRecognized(
                refund(VisionMapping.MAX_AMOUNT_CENTS + 1, deduct = 1)
            )
        )
    }

    @Test
    fun `收入带抵扣不记`() {
        // 红包、优惠只可能出现在支出和退款上，收入带着抵扣说明方向也认错了
        assertNull(
            VisionMapping.toRecognized(
                ExtractedPayment(PaymentKind.Income, 128_000, "某某公司", null, "工资", deductCents = 2_000)
            )
        )
    }

    @Test
    fun `转账带抵扣不记`() {
        assertNull(
            VisionMapping.toRecognized(
                ExtractedPayment(PaymentKind.IncomingTransfer, 20_000, null, null, null, deductCents = 100)
            )
        )
    }

    @Test
    fun `unknown 带抵扣不记`() {
        assertNull(
            VisionMapping.toRecognized(
                ExtractedPayment(PaymentKind.Unknown, 0, null, null, null, deductCents = 100)
            )
        )
    }

    @Test
    fun `净额由总额减抵扣得到`() {
        assertEquals(730L, ExtractedPayment(PaymentKind.Refund, 750, null, null, null, 20).netCents)
        assertEquals(750L, ExtractedPayment(PaymentKind.Refund, 750, null, null, null).netCents)
    }

    @Test
    fun `提示词交代了抵扣怎么填`() {
        val text = VisionPrompt.instructions()
        assertTrue("没交代 deduct_cents", text.contains("deduct_cents"))
        assertTrue("缺红包例子", text.contains("退款金额 ¥7.50"))
        assertTrue("缺实付例子", text.contains("实付款 ¥7.30"))
        // 转出判定：这两句是 iOS 那次修复补的，缺了会把转账给朋友记成收入
        assertTrue("缺「等待对方接收」", text.contains("等待对方接收"))
        assertTrue("缺「只看到转账不能算」", text.contains("不能算"))
    }

    @Test
    fun `字段齐全或只缺抵扣都收，其余一律不收`() {
        assertTrue(VisionPrompt.acceptsFields(VisionPrompt.FIELDS))
        assertTrue(VisionPrompt.acceptsFields(VisionPrompt.FIELDS - "deduct_cents"))
        // 少了别的字段
        assertTrue(!VisionPrompt.acceptsFields(VisionPrompt.FIELDS - "amount_cents"))
        // 模型自创字段
        assertTrue(!VisionPrompt.acceptsFields(VisionPrompt.FIELDS + "discount"))
    }
}
