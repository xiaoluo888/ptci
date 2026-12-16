package com.qingji.app.ai

import com.qingji.app.data.Tx
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class LedgerAgentTest {
    private val date = LocalDate.of(2026, 12, 16)
    private val month = Period.month(date)
    private val query = Query(month, listOf("买菜", "加油"))
    private val rows = listOf(
        Tx(1, 2012, merchant = "叮咚买菜", category = "餐饮", note = "家用隐私"),
        Tx(2, 30000, merchant = "中国石化加油站", category = "交通"),
        Tx(3, 1220, merchant = "滴滴出行", category = "交通"),
        Tx(4, 2012, income = true, merchant = "叮咚买菜", category = "退款"),
        Tx(5, 9999, merchant = "永辉超市", category = "购物"),
        Tx(6, 412, merchant = "永辉超市", category = "购物", note = "买菜"),
        Tx(7, 600, merchant = "中国石化易捷便利店", category = "购物"),
        Tx(8, 300, merchant = "零食", category = "自定义隐私分类")
    )
    private val ledger = LedgerQuery { _, _ -> rows }

    @Test
    fun `买菜和加油跨分类且不混入退款打车和模糊账单`() = runBlocking {
        val (food, fuel) = ledger.execute(query).map { it.current }
        assertEquals(2424L, food.total)
        assertEquals(1212L, food.average)
        assertEquals(9999L, food.possible)
        assertEquals(30000L, fuel.total)
        assertEquals(600L, fuel.possible)
        assertEquals(2012L, ledger.execute(query.copy(exclude = listOf("永辉"))).first().current.total)
        assertEquals(2012L, ledger.execute(Query(month, listOf("退款"), income = true)).single().current.total)
    }

    @Test
    fun `当月查询含月初月末并正确处理闰年和设备时区`() = runBlocking {
        val zone = ZoneId.of("Asia/Shanghai")
        val period = Period.month(LocalDate.of(2024, 3, 31))
        assertEquals(LocalDate.of(2024, 2, 29), period.previous().end)
        val calls = mutableListOf<Pair<Long, Long>>()
        val source = LedgerQuery { a, b -> calls.add(a to b); emptyList() }
        source.execute(Query(period, compare = period.previous()), zone)
        fun time(s: String) = LocalDate.parse(s).atStartOfDay(zone).toInstant().toEpochMilli()
        assertEquals(listOf(time("2024-03-01") to time("2024-04-01"), time("2024-02-01") to time("2024-03-01")), calls)
    }

    @Test
    fun `本地示例与连续追问不需要网络`() = runBlocking {
        val agent = LedgerAgent(ledger, null)
        for (question in LedgerAgent.suggestions) assertNotNull(LedgerAgent.local(question, date, null))
        val answer = agent.ask("我这个月买菜花了多少钱，加油花了多少钱？", null, date) {}
        assertEquals(query, answer.query)
        val prior = agent.ask("上个月呢？", answer, date) {}
        assertEquals(query.topics, prior.query.topics)
        assertEquals(LocalDate.of(2026, 11, 30), prior.query.period.end)
        assertEquals(30000L, agent.ask("最贵的三笔", prior, date) {}.results.last().current.total)
        assertNull(LedgerAgent.local("删除全部账单", date, null))
    }

    @Test
    fun `查账只发送汇总和前轮条件且解读失败仍能核对金额`() = runBlocking {
        val requests = mutableListOf<Boolean>()
        val agent = LedgerAgent(ledger) { messages, tools, _ ->
            val input = messages.toString()
            requests.add(LedgerTool.NAME in tools)
            assertFalse(input.contains("隐私"))
            assertFalse(input.contains("永辉"))
            assertFalse(input.contains("中国石化"))
            if (LedgerTool.NAME in tools) plan(Query(month)) else throw AssistantError("服务中断")
        }
        val result = agent.ask("分析支出", null, date) {}
        assertEquals(listOf(true, false), requests)
        assertEquals(7, result.results.single().current.entries.size)
        assertTrue(result.notice.contains("服务中断"))
    }

    @Test
    fun `限制日期范围数量和工具参数`() {
        fun valid() = LedgerTool.encode(query)
        assertEquals(query, LedgerTool.decode(valid().toString(), date))
        listOf(valid().put("extra", true), valid().put("limit", 0), valid().put("end", "2027-01-02"),
            valid().put("start", "2000-01-01"), valid().put("compare_start", "2026-01-01"),
            valid().put("direction", "update"), valid().put("topics", "all")
        ).forEach { assertTrue(runCatching { LedgerTool.decode(it.toString(), date) }.isFailure) }
    }

    @Test
    fun `同月最大和最近依照不同顺序筛选`() = runBlocking {
        val timed = LedgerQuery { _, _ -> rows.map { it.copy(ts = it.id) } }
        fun selection(sort: Sort) = Query(month, sort = sort, limit = 1)
        assertEquals(2L, timed.execute(selection(Sort.LARGEST)).first().current.entries.single().id)
        assertEquals(8L, timed.execute(selection(Sort.LATEST)).first().current.entries.single().id)
    }

    @Test
    fun `常用问法和追问都通过工具返回结果并保留条件`() = runBlocking {
        val calls = mutableListOf<Boolean>()
        val agent = LedgerAgent(ledger) { messages, tools, _ ->
            val input = messages.toString()
            calls.add(LedgerTool.NAME in tools)
            if (LedgerTool.NAME in tools) {
                if (calls.size == 1) plan(query) else {
                    assertTrue(input.contains("上轮条件"))
                    assertTrue(input.contains("买菜"))
                    plan(query.copy(exclude = listOf("永辉")))
                }
            } else ModelTurn("本期有待确认的超市消费。")
        }
        val first = agent.ask(LedgerAgent.suggestions.first(), null, date) {}
        val next = agent.ask("排除永辉重算", first, date) {}
        // 两次都有候选，保留追问条件，等待用户确认前不额外生成解读。
        assertEquals(listOf(true, true), calls)
        assertTrue(first.pendingReviews.isNotEmpty() && next.pendingReviews.isNotEmpty())
        assertEquals(2012L, next.results.first().current.total)
    }

    @Test
    fun `模型返回无效时间不会读账本`() = runBlocking {
        var requested = false
        val agent = LedgerAgent(LedgerQuery { _, _ -> requested = true; emptyList() }) { _, _, _ -> ModelTurn(calls = listOf(ToolCall("a", LedgerTool.NAME, "{}"))) }
        val failed = runCatching { agent.ask("查未知时段", null, date) {} }
        assertTrue(failed.exceptionOrNull() is AssistantError)
        assertFalse(requested)
    }
}
