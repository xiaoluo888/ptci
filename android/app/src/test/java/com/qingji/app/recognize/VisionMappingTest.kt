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
    fun `没有可信时间就用当前时间`() {
        val now = 1_800_000_000_000L
        assertEquals(now, VisionMapping.ledgerTime(null, now))
        assertEquals(now, VisionMapping.ledgerTime(now + 3 * 24 * 3600_000L, now))
        assertEquals(now - 3600_000L, VisionMapping.ledgerTime(now - 3600_000L, now))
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
    }
}
