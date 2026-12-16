package com.qingji.app.ai

import java.time.LocalDate

/** 明确的单笔排除指令由本机识别。更复杂的时间、分类和比较交给模型。 */
internal object ExpenseFollowUp {
    private const val ACTION = "除去|去掉|扣除|排除|剔除|减去|不算|不计入"
    private val action = Regex(ACTION)
    private val amount = Regex("""(?:^|[^\d.])(\d{1,8}(?:\.\d{1,2})?)(?![\d.]|年|月|日|号|笔|天|%|万|千)""")
    private val explicitDate = Regex("""今天|昨天|前天|最近|过去|近\d|[本这上下当去每](?:个)?[月周天年季]|\d+[年月日号周天]|\d+[-/.]\d+[-/.]\d+""")
    private val direct = Regex(
        """(?:我是说|帮我|请|再|如果)?(?:$ACTION)(?:这|那)?(?:一?笔)?[￥¥]?(\d{1,8}(?:\.\d{1,2})?)(?:元|块钱|块)?的?""" +
            """([一-龥a-zA-Z]{0,18}?)(?:(?:之外|以外|之后|以后|后|，|,)(?:的|，|,)?(?:其他|其余|剩下)?的?(?:开销|开支|支出|消费)?(?:情况|怎么样|如何|是多少|还剩多少|还有多少)?[，,]?(?:分析一下|分析下|重算|重新算一下)?)?[。？?]?"""
    )

    private fun normalize(text: String) = text.replace(Regex("""\s|(?<=\d),(?=\d{3}(?:\D|$))"""), "")
    private fun cents(value: String) = value.toBigDecimal().movePointRight(2).longValueExact().also {
        if (it <= 0) throw AssistantError("请说明要排除的单笔金额。")
    }

    fun context(question: String, last: Answer?): Query? {
        val text = normalize(question)
        if (!action.containsMatchIn(text) || explicitDate.containsMatchIn(text)) return last?.query
        return last?.lastPopulated ?: last?.query
    }

    fun resolve(question: String, last: Answer?, today: LocalDate): Query? {
        val text = normalize(question)
        if (!action.containsMatchIn(text) || explicitDate.containsMatchIn(text)) return null
        val match = direct.matchEntire(text) ?: return null
        val value = cents(match.groupValues[1])
        val name = match.groupValues[2]
        if (name.contains(Regex("对比|比较|多少|其他|开销|支出|分析|收入|所有|全部|超过|以上|以下"))) return null
        val base = context(question, last) ?: Query(Period.month(today))
        if (base.income || base.compare != null || base.sort != Sort.ALL) return null
        val keywords = when {
            name.isNotBlank() -> listOf(name)
            base.excludeCents == value -> base.exclude
            else -> emptyList()
        }
        return base.copy(excludeCents = value, exclude = keywords)
    }

    // 用户说了金额时，即使模型只提取了关键词，也不能把该商户的整月支出全部排除。
    fun check(question: String, query: Query): Query {
        val text = normalize(question)
        if (!action.containsMatchIn(text)) return query
        val numbers = amount.findAll(text).map { cents(it.groupValues[1]) }.toList()
        if (numbers.size > 1) throw AssistantError("请一次指定一笔要排除的金额。")
        val value = numbers.singleOrNull() ?: return query
        return query.copy(excludeCents = value)
    }
}
