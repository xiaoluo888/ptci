package com.qingji.app.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun paymentKeepsSourceAndCategoryWithoutLearnedRules() {
        val payment = parse("付款成功", "¥28.00", "收款方", "瑞幸咖啡(国贸店)")!!
        assertEquals("支付宝", payment.source)
        assertEquals("餐饮", payment.category)
        assertFalse(payment.income)
        assertTrue(payment.canAutoSave)
    }

    @Test
    fun automaticSavingRequiresAtLeast55Confidence() {
        val result = PayParser.Result(500, false, "咖啡店", "餐饮", "微信支付", 54)
        assertFalse(result.canAutoSave)
        assertTrue(result.copy(confidence = 55).canAutoSave)
    }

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
    fun alipaySuccessPageWithDiscountUsesAmountAtTop() {
        val r = parse(
            "支付成功",
            "¥",
            "13.38",
            "获得森林能量",
            "满彭菜场",
            "¥13.50",
            "碰一下立减",
            "-¥0.12",
            "交易方式",
            "花呗",
            "限时抢最高88元点餐权益"
        )
        assertEquals("parsed=$r", 1338L, r?.amountCents)
        assertFalse(r!!.income)
    }

    @Test
    fun labeledActualPaymentTakesPriorityOverOrderTotal() {
        val r = parse(
            "订单支付成功",
            "订单金额：¥60.00",
            "优惠券：-¥40.00",
            "实付金额",
            "20.00"
        )
        assertEquals("parsed=$r", 2000L, r?.amountCents)
    }

    @Test
    fun discountWithOnlyOriginalPriceDoesNotCreateExpense() {
        val r = parse(
            "支付成功",
            "原价：¥60.00",
            "优惠券",
            "-¥40.00"
        )
        assertNull(r)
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

    // ------------------------------------------------------------ 收入

    @Test
    fun alipayCollectSuccess() {
        val r = parse(
            "收款成功",
            "¥50.00",
            "付款方",
            "王五",
            "收款时间",
            "2026年12月02日 20:10:33"
        )
        assertEquals("parsed=$r", 5000L, r?.amountCents)
        assertTrue("should be income: $r", r!!.income)
        assertEquals("王五", r.merchant)
        assertEquals("转账", r.category)
    }

    @Test
    fun wechatTransferReceived() {
        val r = parse(
            "微信支付",
            "转账",
            "+200.00",
            "已存入零钱",
            "收款方",
            "张三",
            pkg = "com.tencent.mm"
        )
        assertEquals("parsed=$r", 20000L, r?.amountCents)
        assertTrue("should be income: $r", r!!.income)
        assertEquals("张三", r.merchant)
        assertEquals("转账", r.category)
    }

    @Test
    fun bankSalarySmsIsIncome() {
        val r = parse(
            "【工商银行】",
            "您尾号1234卡于12月2日09:30入账工资12,000.00元，可用余额20,000.00元",
            pkg = "com.icbc"
        )
        assertEquals("parsed=$r", 1_200_000L, r?.amountCents)
        assertTrue("should be income: $r", r!!.income)
        assertEquals("工资", r.category)
        assertEquals("工商银行", r.merchant)
    }

    @Test
    fun wechatRedPacketIsIncome() {
        val r = parse(
            "收到红包",
            "¥8.88",
            "来自",
            "张三",
            pkg = "com.tencent.mm"
        )
        assertEquals("parsed=$r", 888L, r?.amountCents)
        assertTrue("should be income: $r", r!!.income)
        assertEquals("红包", r.category)
    }

    /** 支出页上的「收款方」是商户标签，不能把整笔账判成收入 */
    @Test
    fun payeeLabelOnPaymentStaysExpense() {
        val r = parse(
            "付款成功",
            "¥66.00",
            "收款方",
            "老王烧烤"
        )
        assertEquals("parsed=$r", 6600L, r?.amountCents)
        assertFalse("should be expense: $r", r!!.income)
        assertEquals("老王烧烤", r.merchant)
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

    @Test
    fun wechatMiniProgramMcDonalds() {
        // 微信小程序「交易详情」页，真实抓到的文字顺序
        val r = parse(
            "麦当劳",
            "服务",
            "会员",
            "交易详情",
            "-14.90",
            "麦当劳",
            "当前状态",
            "支付成功",
            "支付时间",
            "2026年12月02日 12:36:37",
            "商品",
            "麦当劳",
            "商户全称",
            "四川金拱门食品有限公司",
            "收单机构",
            "财付通支付科技有限公司",
            "支付方式",
            "建设银行储蓄卡(8453)",
            "交易单号",
            "4500000599202612026195781544",
            pkg = "com.tencent.mm"
        )
        assertEquals("parsed=$r", 1490L, r?.amountCents)
        assertEquals("麦当劳", r?.merchant)
        assertEquals("餐饮", r?.category)
    }

    @Test
    fun corporateNameFallsBackToBrand() {
        val r = parse(
            "付款成功",
            "¥32.50",
            "商户全称",
            "北京三快在线科技有限公司",
            "商品",
            "美团外卖"
        )
        assertEquals("美团外卖", r?.merchant)
    }

    @Test
    fun keepCorporateNameWhenNoBrand() {
        val r = parse(
            "付款成功",
            "¥8.00",
            "商户全称",
            "上海市黄浦区老张便利店"
        )
        assertEquals("上海市黄浦区老张便利店", r?.merchant)
    }
}
