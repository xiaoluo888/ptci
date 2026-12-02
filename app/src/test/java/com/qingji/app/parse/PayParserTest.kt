package com.qingji.app.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 用真实页面里出现过的文本片段回归识别引擎。
 * 跑法：./gradlew :app:testDebugUnitTest
 */
class PayParserTest {

    private fun parse(vararg lines: String, pkg: String = "com.eg.android.AlipayGphone") =
        PayParser.parse(lines.toList(), pkg, null)

    // ------------------------------------------------------------ 该认出来的

    @Test
    fun alipaySuccessPage() {
        val r = parse(
            "付款成功",
            "¥28.00",
            "收款方",
            "瑞幸咖啡(国贸店)",
            "支付方式",
            "余额宝",
            "账单分类",
            "餐饮美食"
        )
        assertNotNull(r)
        assertEquals(2800L, r!!.amountCents)
        assertTrue(r.merchant.contains("瑞幸"))
    }

    @Test
    fun wechatSuccessPage() {
        val r = parse(
            "微信支付",
            "支付成功",
            "¥18.50",
            "星巴克咖啡",
            "当前状态",
            "支付成功"
        )
        assertNotNull(r)
        assertEquals(1850L, r!!.amountCents)
    }

    @Test
    fun bankSmsNotification() {
        val r = parse(
            "【招商银行】",
            "您尾号1234卡于12月2日15:04消费28.00元，可用余额8,000.00元",
            pkg = "cmb.pb"
        )
        assertEquals("parsed=$r", 2800L, r?.amountCents)
    }

    @Test
    fun jdOrderPaid() {
        val r = parse(
            "京东",
            "订单支付成功",
            "实付",
            "¥59.90",
            "白条支付",
            pkg = "com.jingdong.app.mall"
        )
        assertNotNull(r)
        assertEquals(5990L, r!!.amountCents)
    }

    @Test
    fun refundIsIncome() {
        val r = parse(
            "退款成功",
            "¥32.00",
            "退款已原路退回"
        )
        assertNotNull(r)
        assertTrue(r!!.income)
    }

    // ------------------------------------------------------------ 不该认的

    @Test
    fun newsFeedNumberIsIgnored() {
        val r = parse(
            "公积金提",
            "17600元",
            "到账太开心了",
            "股神巴菲特逝世",
            "推荐"
        )
        assertNull(r)
    }

    @Test
    fun profitAndBalanceAreIgnored() {
        val r = parse(
            "昨日收益",
            "-6.64",
            "灵活取用",
            "0.00",
            "稳健理财",
            "0.00"
        )
        assertNull(r)
    }

    @Test
    fun couponNoiseIsIgnored() {
        val r = parse(
            "[提醒] 京豆过期",
            "1.00",
            "京豆即将过期",
            pkg = "com.jingdong.app.mall"
        )
        assertNull(r)
    }

    @Test
    fun plainChatLinesAreIgnored() {
        val r = parse(
            "在吗",
            "晚上吃饭",
            "大概100",
            pkg = "com.tencent.mm"
        )
        assertNull(r)
    }

    @Test
    fun timeLabelIsNotMerchant() {
        val r = parse(
            "支付成功",
            "¥12.00",
            "2小时前",
            "收款方",
            "便利蜂"
        )
        assertNotNull(r)
        assertEquals(1200L, r!!.amountCents)
        assertTrue(r.merchant != "2小时前")
    }
}
