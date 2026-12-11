package com.qingji.app.parse

import com.qingji.app.data.Prefs

/**
 * 从支付结果页 / 通知里的文本行中提取一笔账。
 * 全靠本地正则与规则表，不联网、不上传。
 */
object PayParser {

    data class Result(
        val amountCents: Long,
        val income: Boolean,
        val merchant: String,
        val category: String,
        val source: String,
        val confidence: Int,
        val raw: String = ""
    )

    private val MONEY_SIGN = Regex("""[¥￥]\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""")
    private val MONEY_RMB = Regex("""(?:RMB|CNY|人民币)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""")
    private val MONEY_MINUS = Regex("""-\s*([0-9][0-9,]*\.[0-9]{2})""")
    private val MONEY_PLUS = Regex("""\+\s*([0-9][0-9,]*\.[0-9]{2})""")
    private val MONEY_YUAN = Regex("""([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s*元""")
    private val MONEY_BARE = Regex("""^([0-9][0-9,]*\.[0-9]{2})$""")

    private val PAID_LABELS = setOf("实付", "实付款", "实付金额", "实际支付", "实际支付金额", "实际付款金额")
    private val ORIGINAL_PRICE_LABELS = setOf("原价", "商品原价", "优惠前金额", "订单金额", "商品金额", "应付", "应付金额")
    private val DISCOUNT_LABELS = setOf(
        "优惠", "优惠金额", "优惠券", "商家优惠", "店铺优惠", "平台优惠", "支付优惠",
        "折扣", "满减", "立减", "碰一下立减"
    )

    private val PLUS_NEAR = listOf(
        "支付", "付款", "实付", "合计", "消费", "金额", "支出", "扣款", "总计", "应收"
    )
    /** 收入侧的金额语境：贴着这些词的数字更可能是进账 */
    private val INCOME_NEAR = listOf(
        "收款", "到账", "入账", "收到", "转入", "退款", "退回", "工资", "奖金",
        "报销", "收入", "存入", "分红", "利息", "返利", "返现", "付款方"
    )
    private val NEG_NEAR = listOf(
        "余额", "红包", "优惠", "立减", "折扣", "手续费", "积分", "额度", "可用", "免密",
        "限额", "扣款顺序", "账单", "上月", "累计", "剩余", "单号", "订单号", "交易号",
        "编号", "卡号", "尾号", "时间", "到期", "年费", "免费",
        "公积金", "收益", "理财", "利息", "返现", "返利", "预估", "参考", "上限", "广告"
    )
    private val SUCCESS = listOf("支付成功", "付款成功", "交易成功", "已完成", "已支付", "收款成功")

    /** 只有在这些语境出现时，才认为这一页“确实是一笔钱的收付” */
    private val STRONG_CTX = listOf(
        "实付", "支付金额", "付款金额", "交易金额", "订单金额", "合计", "应付",
        "收款方", "付款给", "转账给", "扣款成功", "消费", "已付款", "支付完成"
    )

    // 「商户全称」是发票抬头（四川金拱门食品有限公司），排在后面；
    // 收款方/商户名称 这类才是你认得的名字（麦当劳）
    // 付款方/付款人/汇款人 是收入页上的「谁给我转的」，方向和收款方相反，但提取方式一样
    private val MERCHANT_LABELS = listOf(
        "收款方", "收款人", "付款方", "付款人", "汇款人", "转账人", "付款给", "转账给",
        "商户全称", "商户简称", "商户名称", "商家名称", "对方", "商户"
    ).sortedByDescending { it.length }
    // 抬头是公司名时，用商品/项目名当品牌名更好认
    private val BRAND_LABELS = listOf("商品名称", "服务名称", "商品", "项目", "品名")
        .sortedByDescending { it.length }
    private val CORPORATE = listOf("公司", "有限", "集团", "商贸", "门市", "分店", "分公司", "经营部", "商行")
    // 页面标题位上的这些词不是商户名
    private val BRAND_STOP = listOf("详情", "服务", "会员", "支付", "订单", "账单", "交易", "首页", "完成", "成功", "记录")
    private val LABEL_EXCLUDE = listOf("订单号", "单号", "编号", "备注", "时间", "方式", "状态")
    /** 「付款方式」被当成「付款方」+「式」、「收款方账号」被当成「收款方」+「账号」，这类残片不是值 */
    private val VALUE_NOISE = listOf(
        "式", "账号", "卡号", "名称", "全称", "简称", "名", "时间", "状态", "说明", "备注", "类型", "信息"
    )

    private val NOT_NAME = listOf(
        "支付成功", "付款成功", "交易成功", "已完成", "已支付", "当前状态", "支付方式", "付款方式",
        "商品", "商品说明", "订单", "交易", "时间", "返回", "完成", "查看", "详情", "账单",
        "微信支付", "支付宝", "确认", "取消", "评价", "完成支付", "支付", "付款",
        // 收入页上的状态词：「收款到账」「已存入零钱」这些不是人也不是商户
        "收款到账", "收款成功", "已收款", "已收钱", "已到账", "到账", "入账",
        "转账", "微信转账", "支付宝转账", "来自", "收到红包", "退款成功", "退款到账", "退款"
    )

    // ---------------------------------------------------------------- 收支方向

    /** 退款类：付款页上不会出现，出现即判为收入 */
    private val REFUND_KW = listOf("退款", "原路退回", "已退回", "退货成功", "退回原账户")

    /** 收款类：完整的收款短语。注意不要用裸「收款」——「收款方」是支出页的商户标签 */
    private val COLLECT_KW = listOf(
        "收款成功", "收款到账", "已收款", "已收钱", "成功收款", "收款方已收款",
        "收到转账", "转账到账", "二维码收款", "收款通知"
    )

    /** 通用进账词：银行短信里的「入账」「转入」「工资」都靠这一组 */
    private val GENERIC_INCOME_KW = listOf(
        "入账", "到账", "存入", "转入", "收入", "工资", "薪", "奖金", "报销",
        "分红", "利息", "返利", "返现", "补贴", "红包"
    )

    /** 硬支出证据：出现这些词且没有更强的收款/退款证据时，判为支出 */
    private val EXPENSE_KW = listOf(
        "支付成功", "付款成功", "支付完成", "已支付", "已付款", "成功付款", "交易成功",
        "消费", "扣款", "支出", "实付", "付款给", "转账给", "扣费", "付款金额", "支付金额"
    )

    /** 用来放宽「这一页确实是一笔钱的收付」这道闸门 */
    private val INCOME_CTX = listOf(
        "收款", "到账", "入账", "退款", "退回", "存入", "转入", "转账", "收入", "工资",
        "薪", "奖金", "报销", "分红", "利息", "返利", "返现", "补贴", "红包"
    )

    /** 「2小时前」「刚刚」「15:04」这类时间文案不能当商户名 */
    private val TIME_LIKE = Regex(
        """^(刚刚|(\d+\s*(秒|分钟|分|小时|天|周|个月)前)|(今天|昨天|前天).*|(\d{1,2}[:：]\d{2}).*|(\d{1,2}月\d{1,2}日).*)$"""
    )

    // ---------------------------------------------------------------- 入口

    fun parse(lines: List<String>, pkg: String, prefs: Prefs? = null): Result? {
        val clean = lines.map { normalize(it) }.filter { it.isNotEmpty() }.distinct()
        if (clean.isEmpty()) return null

        val joined = clean.joinToString(" ")
        val income = isIncome(joined)
        val expense = !income && (hasAny(joined, SUCCESS) || hasAny(joined, EXPENSE_KW))
        val cand = pickAmount(clean, expense) ?: return null
        if (cand.cents <= 0) return null

        // 关键闸门：这一页必须有“成功/实付/收款方”这类语境。
        // 首页资讯、收益展示里的数字很像金额，但语境对不上，宁可让用户手动记。
        val strongCtx = hasAny(joined, SUCCESS) || hasAny(joined, STRONG_CTX) ||
            (expense && cand.role == AmountRole.PAID)
        // 收入语境要求两个条件同时成立：
        //   1) 语境词贴着金额出现（金额所在行 ±1 行）；
        //   2) 金额是「真实现金写法」（带 ¥ / 带角分）。
        // 否则资讯流里一句「到账太开心了」配上一个「17600元」就能造出一笔假收入。
        // 退款/收款成功这类完整短语不受此限——付款页上它们根本不会出现。
        val amountWindow = listOfNotNull(
            clean.getOrNull(cand.lineIndex - 1),
            clean.getOrNull(cand.lineIndex),
            clean.getOrNull(cand.lineIndex + 1)
        ).joinToString(" ")
        val incomeCtx = hasAny(joined, REFUND_KW) ||
            hasAny(joined, COLLECT_KW) ||
            (cand.strong && hasAny(amountWindow, INCOME_CTX))
        val amountScore = cand.score + if (strongCtx || incomeCtx) 10 else 0
        if (amountScore < 16) return null

        val merchant = pickMerchant(clean, cand.lineIndex) ?: fallbackMerchant(pkg, prefs)
        val source = prefs?.sourceName(pkg) ?: defaultSource(pkg)
        val category = when {
            // 收入有自己的分类体系；支出仍按商户关键词归到消费类别
            income -> CategoryRules.classifyIncome(merchant + " " + joined)
            prefs != null && prefs.learnedCategory(merchant) != null -> prefs.learnedCategory(merchant)!!
            else -> CategoryRules.classify(merchant + " " + joined)
        }

        var confidence = 40
        if (amountScore >= 18) confidence += 25
        if (amountScore >= 26) confidence += 15
        if (merchant.isNotBlank() && merchant != source) confidence += 15
        if (income) confidence -= 10

        return Result(
            amountCents = cand.cents,
            income = income,
            merchant = merchant,
            category = category,
            source = source,
            confidence = confidence.coerceIn(5, 99),
            raw = clean.joinToString(" / ").take(300)
        )
    }

    /** 生成 5 分钟窗口指纹，用于去重 */
    fun fingerprint(cents: Long, merchant: String, ts: Long): String =
        "$cents|${merchant.hashCode()}|${ts / (5 * 60_000L)}"

    // ---------------------------------------------------------------- 金额

    private enum class AmountRole { PAID, ORIGINAL_PRICE, DISCOUNT, UNSPECIFIED }

    private data class Cand(
        val cents: Long,
        val lineIndex: Int,
        val score: Int,
        val strong: Boolean,
        val role: AmountRole
    )

    private val amountOrder = compareBy<Cand>({ it.score }, { -it.lineIndex })

    private fun pickAmount(lines: List<String>, expense: Boolean): Cand? {
        val cands = ArrayList<Cand>()
        lines.forEachIndexed { i, line ->
            scan(line, MONEY_SIGN, 10, i, lines, cands)
            scan(line, MONEY_RMB, 8, i, lines, cands)
            scan(line, MONEY_PLUS, 9, i, lines, cands)
            scan(line, MONEY_YUAN, 6, i, lines, cands)
            scan(line, MONEY_MINUS, 5, i, lines, cands)
            scan(line, MONEY_BARE, 3, i, lines, cands)
        }
        if (!expense) return cands.maxWithOrNull(amountOrder)

        val paid = cands.filter { it.role == AmountRole.PAID }
        if (paid.isNotEmpty()) return uniqueAmount(paid)

        val discounts = cands.filter { it.role == AmountRole.DISCOUNT }.map { it.cents }.toSet()
        if (discounts.isEmpty()) return cands.maxWithOrNull(amountOrder)

        // 支付结果页有时只有顶部数字，没有「实付」标签。用页面上同时出现的原价和优惠金额核对。
        // 对不上就交给用户手动填，避免把原价、优惠金额或广告里的数字写进账本。
        val prices = cands.filter { it.role != AmountRole.DISCOUNT && it.strong && it.score >= 6 }
        val priceValues = prices.map { it.cents }.toSet()
        return uniqueAmount(prices.filter { candidate ->
            candidate.role != AmountRole.ORIGINAL_PRICE &&
                discounts.any { candidate.cents + it in priceValues }
        })
    }

    private fun uniqueAmount(candidates: List<Cand>): Cand? =
        candidates.maxWithOrNull(amountOrder)?.takeIf { best -> candidates.all { it.cents == best.cents } }

    private fun scan(
        line: String,
        re: Regex,
        base: Int,
        index: Int,
        lines: List<String>,
        out: MutableList<Cand>
    ) {
        for (m in re.findAll(line)) {
            val num = m.groupValues[1]
            val cents = toCents(num) ?: continue
            if (cents <= 0 || cents > 50_000_000L) continue

            var s = base
            if (num.contains('.')) s += 4
            // 只看数字前后一小段，避免「消费28元，余额8000元」这类长句互相污染
            val near = nearText(line, m.range.first, m.range.last)
            if (hasAny(near, PLUS_NEAR)) s += 8
            if (hasAny(near, INCOME_NEAR)) s += 8
            if (hasAny(near, NEG_NEAR)) s -= 16
            if (line.length <= 12) s += 4
            if (line.length > 30) s -= 4
            if (hasAny(lines.getOrNull(index - 1) ?: "", SUCCESS)) s += 4
            if (hasAny(lines.getOrNull(index + 1) ?: "", SUCCESS)) s += 2
            // 「真实现金写法」：带币种符号，或带角分（28.00 / +200.00）。
            // 「17600元」这种裸整数+元太容易被资讯里的数字命中，不能当进账证据。
            val strong = num.contains('.') || base >= 8
            val role = amountRole(lines, index, m.range.first)
            out.add(Cand(cents, index, s, strong, role))
        }
    }

    private fun amountRole(lines: List<String>, index: Int, start: Int): AmountRole {
        val prefix = lines[index].substring(0, start).trimAmountLabel()
        val previous = lines.getOrNull(index - 1)?.trimAmountLabel()
        val label = prefix.ifEmpty {
            // 无障碍树可能把标签、币种符号、数字拆成三个节点。
            (if (previous == "") lines.getOrNull(index - 2)?.trimAmountLabel() else previous).orEmpty()
        }
        return when (label) {
            in PAID_LABELS -> AmountRole.PAID
            in ORIGINAL_PRICE_LABELS -> AmountRole.ORIGINAL_PRICE
            in DISCOUNT_LABELS -> AmountRole.DISCOUNT
            else -> AmountRole.UNSPECIFIED
        }
    }

    private fun String.trimAmountLabel(): String = trim { it.isWhitespace() || it in "：:¥-+" }

    private fun toCents(raw: String): Long? {
        val t = raw.replace(",", "").trim()
        val d = t.toDoubleOrNull() ?: return null
        if (d.isNaN() || d.isInfinite()) return null
        return Math.round(d * 100)
    }

    /** 取数字附近的一小段作为语境，遇到逗号句号就截断，避免「消费28元,余额8000元」互相污染 */
    private fun nearText(line: String, start: Int, end: Int): String {
        var a = start
        var steps = 0
        while (a > 0 && steps < 12 && !isSep(line[a - 1])) {
            a--
            steps++
        }
        var b = end + 1
        steps = 0
        while (b < line.length && steps < 4 && !isSep(line[b - 1])) {
            b++
            steps++
        }
        return line.substring(a, b)
    }

    private fun isSep(c: Char): Boolean =
        c == ',' || c == '，' || c == '。' || c == ';' || c == '；' || c == '、' || c == '|'

    // ---------------------------------------------------------------- 商户

    private fun pickMerchant(lines: List<String>, amountIdx: Int): String? {
        for ((i, line) in lines.withIndex()) {
            for (label in MERCHANT_LABELS) {
                if (!line.startsWith(label)) continue
                val rest = line.removePrefix(label).trim().trimStart('：', ':', ' ', '-')
                if (rest.isNotEmpty()) {
                    if (VALUE_NOISE.contains(rest)) continue
                    if (LABEL_EXCLUDE.any { rest.startsWith(it) }) continue
                    if (!isLabelLine(rest) && looksLikeName(rest)) return tidy(preferBrand(tidy(rest), lines))
                }
                val next = lines.getOrNull(i + 1)?.trim().orEmpty()
                if (!isLabelLine(next) && looksLikeName(next)) return tidy(preferBrand(tidy(next), lines))
            }
        }
        for (j in amountIdx - 1 downTo 0) {
            val c = lines[j]
            if (looksLikeName(c)) return tidy(c)
        }
        for (j in amountIdx + 1 until lines.size) {
            val c = lines[j]
            if (looksLikeName(c)) return tidy(c)
        }
        return null
    }

    /** 抓到的是公司抬头（四川金拱门食品有限公司）时，改用品牌名（麦当劳），账单上更好认 */
    private fun preferBrand(name: String, lines: List<String>): String {
        if (CORPORATE.none { name.contains(it) }) return name

        // 1) 商品/项目 字段
        for ((i, line) in lines.withIndex()) {
            for (label in BRAND_LABELS) {
                if (!line.startsWith(label)) continue
                val rest = line.removePrefix(label).trim().trimStart('：', ':', ' ', '-')
                val cand = rest.ifEmpty { lines.getOrNull(i + 1)?.trim().orEmpty() }
                if (usableBrand(cand)) return cand
            }
        }
        // 2) 页面顶部那个短标题（小程序交易详情页首行就是品牌名）
        lines.firstOrNull()?.let { if (usableBrand(it)) return it }
        return name
    }

    private fun usableBrand(s: String): Boolean {
        val t = s.trim()
        if (t.length !in 2..14) return false
        if (isLabelLine(t)) return false
        if (CORPORATE.any { t.contains(it) }) return false
        if (BRAND_STOP.any { t.endsWith(it) }) return false
        return looksLikeName(t)
    }

    /** 「商户全称」这类标签本身不是值 */
    private fun isLabelLine(s: String): Boolean =
        MERCHANT_LABELS.any { s.startsWith(it) } ||
            BRAND_LABELS.any { s.startsWith(it) } ||
            LABEL_EXCLUDE.any { s.startsWith(it) }

    private fun looksLikeName(s: String): Boolean {
        val t = s.trim()
        if (t.length < 2 || t.length > 30) return false
        if (TIME_LIKE.matches(t)) return false
        if (t.all { it.isDigit() || it == '.' || it == ',' || it == '-' || it == ':' }) return false
        if (t.count { it.isDigit() } > t.length / 2) return false
        if (NOT_NAME.any { t == it || (t.startsWith(it) && t.length <= it.length + 1) }) return false
        if (hasAny(t, NEG_NEAR)) return false
        if (t.endsWith("元") || t.startsWith("¥") || t.startsWith("￥")) return false
        return t.any { it.code in 0x4e00..0x9fff } || t.any { it.isLetter() }
    }

    private fun tidy(s: String): String {
        var t = s.trim()
        // 银行通知里的「【工商银行】」去掉方括号才是名字
        t = t.trim('【', '】', '[', ']').trim()
        t = t.removePrefix("给").trim()
        t = t.trimEnd('>', '》', ' ', '：', ':')
        if (t.length > 20) t = t.take(20)
        return t
    }

    private fun fallbackMerchant(pkg: String, prefs: Prefs?): String {
        val name = prefs?.sourceName(pkg) ?: defaultSource(pkg)
        return name
    }

    // ---------------------------------------------------------------- 其他

    /**
     * 判断这笔钱是进还是出。顺序即优先级，理由写在各条注释里：
     * 1. 退款：付款页不会出现「退款」；
     * 2. 收款成功/已收款这类完整的收款短语：同理；
     * 3. 硬支出证据：有「支付成功」「实付」就一定是支出；
     * 4. 剩余进账词（入账/工资/转入…）：银行短信、工资代发走这条。
     */
    private fun isIncome(joined: String): Boolean {
        if (hasAny(joined, REFUND_KW)) return true
        if (hasAny(joined, COLLECT_KW)) return true
        if (hasAny(joined, EXPENSE_KW)) return false
        return hasAny(joined, GENERIC_INCOME_KW)
    }

    private fun hasAny(text: String, keys: List<String>): Boolean = keys.any { text.contains(it) }

    private fun normalize(src: String): String {
        val sb = StringBuilder(src.length)
        for (ch in src) {
            val c = when (ch) {
                in '０'..'９' -> '0' + (ch - '０')
                in 'Ａ'..'Ｚ' -> 'A' + (ch - 'Ａ')
                in 'ａ'..'ｚ' -> 'a' + (ch - 'ａ')
                '．' -> '.'
                '，' -> ','
                '－' -> '-'
                '￥' -> '¥'
                else -> ch
            }
            sb.append(c)
        }
        return sb.toString().trim().replace(Regex("\\s+"), " ")
    }

    private fun defaultSource(pkg: String): String = when (pkg) {
        "com.tencent.mm" -> "微信支付"
        "com.eg.android.AlipayGphone" -> "支付宝"
        "com.unionpay" -> "云闪付"
        else -> "手动"
    }
}
