package com.qingji.app.ai

import com.qingji.app.data.Tx
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ExpenseFollowUpTest {
    private val today = LocalDate.of(2025, 5, 19)
    private val month = Period.month(today)
    private val first = month.start.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val bills = listOf(
        Tx(1, 91000, merchant = "车险"),
        Tx(2, 22345, merchant = "车险"),
        Tx(3, 91000, merchant = "房租", category = "居住"),
        Tx(4, 91000, merchant = "车险", income = true),
        Tx(5, 625, merchant = "早餐", category = "餐饮")
    )
    private val ledger = LedgerQuery { start, _ -> if (start == first) bills else emptyList() }
    private val agent = LedgerAgent(ledger, null)

    @Test fun `空月份之后排除上一份报告中给定金额的车辆保险再追问`() = runBlocking {
        val report = agent.ask(LedgerAgent.suggestions[1], null, today) {}
        val empty = agent.ask("上个月呢？", report, today) {}
        assertTrue(empty.results.single().current.entries.isEmpty())
        val next = agent.ask("除去910的车辆保险之外的开销情况", empty, today) {}
        assertEquals(month, next.query.period)
        assertTrue(next.notice.isNotEmpty())
        assertEquals(listOf(1L), next.results.single().current.excluded.map { it.id })
        assertEquals(113970L, next.results.single().current.total)
        val again = agent.ask("我是说除去这910之后，其他的开销怎么样，分析一下", next, today) {}
        assertEquals(next.query, again.query)
        assertEquals(listOf(2L,3L,5L), again.results.single().current.entries.map { it.id })
    }

    @Test fun `单笔金额有多个候选时不猜 不存在时不声称已排除`() = runBlocking {
        for (text in listOf("排除910元", "去掉800的车险", "除去910的咖啡")) {
            val result = runCatching { agent.ask(text, null, today) {} }
            assertTrue(text, result.exceptionOrNull() is AssistantError)
        }
    }

    @Test fun `明确指定的月份不能回退 解析省略的金额时保留精确分`() = runBlocking {
        val report = agent.ask(LedgerAgent.suggestions[1], null, today) {}
        val ai = LedgerAgent(ledger) { _, tools, _ ->
            if (LedgerTool.NAME in tools) plan(Query(Period.month(month.start.minusDays(1)), exclude = listOf("车险")))
            else error("未匹配不应分析")
        }
        val error = runCatching { ai.ask("上月排除车险223.45元", report, today) {} }
        assertTrue(error.exceptionOrNull() is AssistantError)
        val adjusted = agent.ask("去掉223.45元的汽车保险", report, today) {}
        assertEquals(22345L, adjusted.query.excludeCents)
        assertEquals(182625L, adjusted.results.single().current.total)
    }

    @Test fun `解读拿到的是扣减后的分类汇总 不发送明细`() = runBlocking {
        val ai = LedgerAgent(ledger) { messages, tools, _ ->
            val input = messages.lastContent()
            if (LedgerTool.NAME in tools) return@LedgerAgent plan(Query(month))
            assertFalse(input.contains("房租"))
            assertTrue(input.contains("\"total\":113970"))
            assertTrue(input.contains("\"excluded_count\":1"))
            ModelTurn("居住类为主。")
        }
        assertEquals("居住类为主。", ai.ask("扣除910元的车险", null, today) {}.insight)
    }

    @Test fun `无匹配关键字不产生虚假扣减 金额参数校验`() = runBlocking {
        val filtered = ledger.execute(Query(month, exclude = listOf("咖啡"))).single().current
        assertTrue(filtered.excluded.isEmpty())
        assertEquals(204970L, filtered.total)
        val query = Query(month, excludeCents = 625)
        assertEquals(query, LedgerTool.decode(LedgerTool.encode(query).toString(), today))
        for (n in listOf(-1, 1.2, "625")) {
            assertTrue(runCatching {
                LedgerTool.decode(LedgerTool.encode(query).put("exclude_cents", n).toString(), today)
            }.isFailure)
        }
    }

    @Test fun `模型解析的排除追问也继承有记录的月份 明确说上月时保持上月`() = runBlocking {
        val report = agent.ask(LedgerAgent.suggestions[1], null, today) {}
        val empty = agent.ask("上个月呢？", report, today) {}
        val ai = LedgerAgent(ledger) { messages, tools, _ ->
            val input = messages.lastContent()
            if (LedgerTool.NAME in tools) {
                val conditions = org.json.JSONObject(input).getJSONObject("上轮条件")
                assertEquals(month.start.toString(), conditions.getString("start"))
                plan(Query(month, exclude = listOf("车辆保险")))
            } else ModelTurn("已按排除后的金额分析。")
        }
        val answer = ai.ask("车险那笔910元不算，看看还有哪些支出", empty, today) {}
        assertEquals(113970L, answer.results.single().current.total)
        assertEquals(empty.query, ExpenseFollowUp.context("上月不算车险", empty))
    }
}
