package com.qingji.app.ai

import com.qingji.app.data.Tx
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class AgentLoopTest {
    private val today = LocalDate.of(2025, 6, 20)
    private val query = Query(Period.month(today))
    private val ledger = LedgerQuery { _, _ ->
        listOf(Tx(1, 377, merchant = "某商户", note = "私人备注", category = "其他",
            ts = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()))
    }

    @Test fun `模型观察后按周和分类统计 多个工具按调用编号回传`() = runBlocking {
        var turn = 0
        val agent = LedgerAgent(ledger) { messages, tools, _ ->
            val wire = messages.toString()
            assertFalse(wire.contains("某商户"))
            assertFalse(wire.contains("私人备注"))
            when (++turn) {
                1 -> {
                    assertEquals(setOf("query_ledger"), tools)
                    plan(query)
                }
                2 -> {
                    assertTrue("group_expenses" in tools)
                    assertEquals("assistant", messages.getJSONObject(2).getString("role"))
                    assertEquals("lookup", messages.getJSONObject(3).getString("tool_call_id"))
                    assertEquals(377, JSONObject(messages.lastContent()).getJSONArray("汇总")
                        .getJSONObject(0).getJSONObject("current").getInt("total"))
                    ModelTurn(calls = listOf(
                        ToolCall("week", "group_expenses", """{"by":"week"}"""),
                        ToolCall("cat", "group_expenses", """{"by":"category"}""")
                    ))
                }
                else -> {
                    assertEquals(7, messages.length())
                    assertEquals("week", messages.getJSONObject(5).getString("tool_call_id"))
                    assertEquals("cat", messages.getJSONObject(6).getString("tool_call_id"))
                    assertTrue(messages.getJSONObject(5).getString("content").contains("2025-06-15"))
                    assertTrue(messages.lastContent().contains("其他"))
                    ModelTurn("开销集中在第三周。")
                }
            }
        }
        val result = agent.ask("按周和分类看看开销", null, today) {}
        assertEquals("开销集中在第三周。", result.insight)
        assertEquals(listOf("week", "category"), result.groupings)
        assertEquals(3, turn)
    }

    @Test fun `模型能看到参数错误并更正 未开放的工具不会执行`() = runBlocking {
        var reads = 0
        var turns = 0
        val agent = LedgerAgent(LedgerQuery { _, _ -> reads++; emptyList() }) { messages, _, _ ->
            when (++turns) {
                1 -> ModelTurn(calls = listOf(ToolCall("bad", "clear", "{}"), ToolCall("bad2", "query_ledger", "{}")))
                2 -> {
                    assertEquals(0, reads)
                    assertTrue(JSONObject(messages.getJSONObject(3).getString("content")).has("error"))
                    assertTrue(JSONObject(messages.lastContent()).has("error"))
                    plan(query)
                }
                else -> ModelTurn("这段时间没有找到记录。")
            }
        }
        agent.ask("帮我看看消费", null, today) {}
        assertEquals(1, reads)
    }

    @Test fun `重复编号和无限循环都会停止 且保留已核对的统计`() = runBlocking {
        for (repeatId in listOf(false, true)) {
            var turns = 0
            val agent = LedgerAgent(ledger) { _, _, _ ->
                turns++
                plan(query, if (repeatId) "same" else "call-$turns")
            }
            val result = agent.ask("分析支出", null, today) {}
            assertEquals(if (repeatId) 2 else 4, turns)
            assertTrue(result.notice.contains("停止"))
            assertEquals(377L, result.results.single().current.total)
        }
    }

    @Test fun `取消等候不会触发查询或重试`() = runBlocking {
        var reads = 0
        val agent = LedgerAgent(LedgerQuery { _, _ -> reads++; emptyList() }) { _, _, _ -> throw CancellationException() }
        val result = runCatching { agent.ask("本月买菜", null, today) {} }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(0, reads)
    }

    @Test fun `流式交错分片按编号拼接思考内容不显示`() {
        val stream = """
            data: {"choices":[{"delta":{"reasoning_content":"hidden","tool_calls":[{"index":0,"id":"a","function":{"name":"group_expenses","arguments":"{"}},{"index":1,"id":"b","function":{"name":"find_related","arguments":"["}}]}}]}
            data: {"choices":[{"delta":{"tool_calls":[{"index":1,"function":{"arguments":"]"}},{"index":0,"function":{"arguments":"}"}}]},"finish_reason":"tool_calls"}]}
            data: [DONE]
        """.trimIndent()
        val result = LedgerClient.read(stream.reader().buffered(), true) { fail() }
        assertEquals(listOf("a", "b"), result.calls.map { it.id })
        assertEquals(listOf("{}", "[]"), result.calls.map { it.arguments })
        assertEquals("", result.text)
        assertEquals("hidden", result.assistantMessage().getString("reasoning_content"))
    }
}
