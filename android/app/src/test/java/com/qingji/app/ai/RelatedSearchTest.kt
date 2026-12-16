package com.qingji.app.ai

import com.qingji.app.data.Tx
import com.qingji.app.recognize.VisionModel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class RelatedSearchTest {
    private val today = LocalDate.of(2025, 8, 10)
    private val rows = listOf(
        Tx(1, 325, merchant = "成都天府通数字科技有限公司", category = "交通"),
        Tx(2, 575, merchant = "天府通", category = "其他"),
        Tx(3, 450, merchant = "天府通", category = "交通", note = "公交车"),
        Tx(4, 2200, merchant = "滴滴出行", category = "交通"),
        Tx(5, 5000, merchant = "天府通充值", category = "交通"),
        Tx(6, 575, income = true, merchant = "天府通", category = "退款"),
        Tx(7, 3000, merchant = "地铁站便利店", category = "购物")
    )
    private val question = "这个月坐地铁花了多少钱"

    @Test fun `新对话按账单标签识别 跨月查询不用重问 同商户未选中记录仍待确认`() = runBlocking {
        val first = rows.first().withTag("地铁")
        val second = first.copy(id = 20, assistantTags = "")
        val ledger = LedgerQuery { _, _ -> listOf(first, second) }
        val agent = LedgerAgent(ledger, null)
        val answer = agent.ask(question, null, today) {}
        assertEquals(325L, answer.results.single().current.total)
        assertEquals(listOf(second), answer.pendingReviews.single().uncertain)
        val excluded = ledger.execute(answer.query.copy(exclude = listOf("地铁"))).single().current
        assertEquals(listOf(first), excluded.excluded)
        val next = LedgerAgent(LedgerQuery { _, _ -> listOf(first) }, null)
            .ask("上个月地铁花了多少", null, today) {}
        assertTrue(next.pendingReviews.isEmpty())
        assertEquals(325L, next.results.single().current.total)
        val removed = first.copy(assistantTags = "")
        assertTrue(LedgerAgent(LedgerQuery { _, _ -> listOf(removed) }, null)
            .ask(question, null, today) {}.canConfirm)
    }

    @Test fun `补查得到的自定义标签可直接命中 只传汇总不传个人标签`() = runBlocking {
        val tagged = Tx(12, 1280, merchant = "商户甲").withTag("通勤").withTag("个人标签")
        val ledger = LedgerQuery { _, _ -> listOf(tagged) }
        val query = Query(Period.month(today), listOf("通勤"))
        val results = ledger.execute(query)
        assertEquals(1280L, results.single().current.total)
        assertFalse(LedgerTool.aggregate(results, today, query).toString().contains("个人标签"))
    }

    @Test fun `公共交通卡只列候选 确认两笔后才合计且不重复入账`() = runBlocking {
        val agent = LedgerAgent(LedgerQuery { _, _ -> rows }, null)
        val answer = agent.ask(question, null, today) {}
        val data = answer.results.single().current
        assertEquals("地铁", data.topic)
        assertEquals(0L, data.total)
        assertEquals(900L, data.possible)
        assertEquals(listOf(1L, 2L), data.uncertain.map { it.id })
        assertTrue(answer.canConfirm)
        assertFalse(answer.confirmsAll("这三笔都是地铁"))
        assertFalse(answer.confirmsAll("这两笔都是公交"))
        val yes = agent.ask("这两笔都是地铁", answer, today) {}
        assertEquals(900L, yes.results.single().current.total)
        assertFalse(yes.canConfirm)
        assertEquals(0L, answer.results.single().current.total)
        assertEquals(0L, agent.ask(question, yes, today) {}.results.single().current.total)
    }

    @Test fun `回复确认或不计入只用上轮快照 不再请求模型和账本`() = runBlocking {
        val source = LedgerQuery { _, _ -> rows }
        val original = LedgerAgent(source, null).ask(question, null, today) {}
        val agent = LedgerAgent(LedgerQuery { _, _ -> error("不应重查") }) { _, _, _ -> error("无需联网") }
        val yes = agent.ask("确认。", original, today) {}
        assertEquals(900L, yes.results.single().current.total)
        val no = agent.ask("不计入", original, today) {}
        assertTrue(no.results.single().current.reviewed)
        assertEquals(0L, no.results.single().current.total)
        assertTrue(no.pendingReviews.isEmpty())
        assertFalse(original.confirmsAll("确认吗？"))
        assertFalse(original.declinesAll("不计入昨天的记录"))
        assertFalse(yes.confirmsAll("确认"))
    }

    @Test fun `逐笔确认只计入勾选的候选 保留已知支出 拒绝旧快照和无关编号`() = runBlocking {
        val source = LedgerQuery { _, _ -> rows + Tx(8, 350, merchant = "地铁乘车码", category = "交通") }
        val original = LedgerAgent(source, null).ask(question, null, today) {}.copy(insight = "请核对")
        val item = original.pendingReviews.single()
        assertNull(original.review(item.copy(), setOf(1L)))
        assertNull(original.review(item, setOf(1L, 8L)))
        val next = original.review(item, setOf(2L))!!
        assertEquals(925L, next.results.single().current.total)
        assertEquals(setOf(8L, 2L), next.results.single().current.entries.map { it.id }.toSet())
        assertEquals("", next.insight)
        assertNull(next.review(item, setOf(2L)))
        assertEquals(350L, original.results.single().current.total)
        assertEquals(350L, original.review(item, emptySet())!!.results.single().current.total)
    }

    @Test fun `多主题和对比时段分别确认 不把一句确认套给多组`() = runBlocking {
        val agent = LedgerAgent(LedgerQuery { _, _ -> rows + Tx(9, 620, merchant = "超市", category = "购物") }, null)
        val result = agent.ask("这个月地铁和买菜各花了多少钱", null, today) {}
        assertEquals(2, result.pendingReviews.size)
        assertFalse(result.confirmsAll("确认"))
        val first = result.review(result.pendingReviews.first(), setOf(1L, 2L))!!
        assertEquals(900L, first.results.first().current.total)
        assertEquals("买菜", first.pendingReviews.single().topic)
        val compared = agent.ask("和上月同期比", result, today) {}
        val old = compared.results.first().previous!!
        val updated = compared.review(old, setOf(1L))!!
        assertEquals(325L, updated.results.first().previous!!.total)
        assertEquals(0L, updated.results.first().current.total)
        assertEquals(3, updated.pendingReviews.size)
    }

    @Test fun `查账工具只提示有候选可核对 不返回交易明细或用回复文字生成按钮`() = runBlocking {
        val session = LedgerSession(LedgerQuery { _, _ -> rows }, question, null, today, null)
        val data = session.execute(plan(Query(Period.month(today), listOf("地铁"))).calls.single())
        assertTrue(data.getBoolean("can_review"))
        assertFalse(data.toString().contains("天府通"))
        val other = LedgerAgent(LedgerQuery { _, _ -> emptyList() }, null).ask(question, null, today) {}
        assertTrue(other.copy(insight = "确认计入 2 笔").pendingReviews.isEmpty())
    }

    @Test fun `地铁确认卡直接返回 不再为未确认金额请求解读`() = runBlocking {
        var requests = 0
        val agent = LedgerAgent(LedgerQuery { _, _ -> rows }) { _, _, _ ->
            requests++
            plan(Query(Period.month(today), listOf("地铁")))
        }
        val result = agent.ask(question, null, today) { assertEquals("", it.insight) }
        assertEquals(1, requests)
        assertEquals(900L, result.pendingReviews.single().possible)
        assertEquals("", result.insight)
    }

    @Test fun `有待确认项目时仍允许补查别的项目 流式和最终解读均不展示`() = runBlocking {
        val query = Query(Period.month(today), listOf("地铁", "买菜"))
        var requests = 0
        val agent = LedgerAgent(LedgerQuery { _, _ -> rows }) { _, tools, progress ->
            if (++requests == 1) plan(query) else {
                assertEquals(setOf(RelatedSearch.NAME), tools)
                progress("先给出结论")
                ModelTurn("请再次核对地铁。")
            }
        }
        val result = agent.ask("分析这两种开支", null, today) { assertTrue(it.insight.isEmpty()) }
        assertEquals(2, requests)
        assertEquals("", result.insight)
        assertEquals("地铁", result.pendingReviews.single().topic)
    }

    @Test fun `确认后问最贵三笔保留本次核对 更新过的账单和新查询不能套用`() = runBlocking {
        var current = rows
        val agent = LedgerAgent(LedgerQuery { _, _ -> current }, null)
        val asked = agent.ask(question, null, today) {}
        val approved = agent.ask("确认", asked, today) {}
        val top = agent.ask("最贵的三笔", approved, today) {}
        assertEquals(listOf(2L, 1L), top.results.single().current.entries.map { it.id })
        assertEquals(900L, top.results.single().current.total)
        assertFalse(top.canConfirm)
        val compared = agent.ask("和上月同期比", approved, today) {}.results.single()
        assertEquals(900L, compared.current.total)
        assertEquals(0L, compared.previous!!.total)
        val partial = asked.review(asked.pendingReviews.single(), setOf(1L))!!
        val selected = agent.ask("最贵的三笔", partial, today) {}
        assertEquals(325L, selected.results.single().current.total)
        assertFalse(selected.canConfirm)
        assertTrue(agent.ask(question, approved, today) {}.canConfirm)
        current = rows.map { if (it.id == 1L) it.copy(amountCents = 111L) else it }
        val changed = agent.ask("最贵的三笔", top, today) {}
        assertEquals(575L, changed.results.single().current.total)
        assertEquals(111L, changed.pendingReviews.single().possible)
    }

    @Test fun `确认后用快捷追问查排名 只需一轮模型调用且不发送逐笔金额`() = runBlocking {
        val ledger = LedgerQuery { _, _ -> rows }
        val local = LedgerAgent(ledger, null)
        val check = local.ask(question, null, today) {}
        val approved = local.ask("确认", check, today) {}
        var requests = 0
        val agent = LedgerAgent(ledger) { messages, tools, _ ->
            requests++
            assertEquals(setOf(LedgerTool.NAME), tools)
            assertFalse(messages.toString().contains("天府通"))
            plan(approved.query.copy(sort = Sort.LARGEST, limit = 3))
        }
        val result = agent.ask("最贵的三笔", approved, today) {}
        assertEquals(1, requests)
        assertEquals(900L, result.results.single().current.total)
        assertEquals(listOf(575L, 325L), result.results.single().current.entries.map { it.amountCents })
        assertTrue(result.notice.isBlank() && result.insight.isBlank())
    }

    @Test fun `排名查询先核对再取前几笔 不显示未确认解读`() = runBlocking {
        val ranked = Query(Period.month(today), listOf("地铁"), sort = Sort.LARGEST, limit = 1)
        val withKnown = rows + Tx(10, 500, merchant = "地铁", category = "交通")
        val agent = LedgerAgent(LedgerQuery { _, _ -> withKnown }) { _, tools, _ ->
            assertEquals(setOf(LedgerTool.NAME), tools)
            plan(ranked)
        }
        val first = agent.ask("地铁最贵的一次", null, today) {}
        assertTrue(first.canConfirm)
        assertEquals("", first.insight)
        assertEquals(575L, agent.ask("确认", first, today) {}.results.single().current.total)
        assertEquals(500L, agent.ask("不计入", first, today) {}.results.single().current.total)
    }

    @Test fun `明确地铁和待确认乘车码分开统计`() = runBlocking {
        val source = LedgerQuery { _, _ -> rows + Tx(8, 350, merchant = "地铁乘车码", category = "交通") }
        val item = LedgerAgent(source, null).ask(question, null, today) {}.results.single().current
        assertEquals(350L, item.total)
        assertEquals(900L, item.possible)
    }

    @Test fun `模型根据上次查询结果换条件补查 只有用户确认后才计入`() = runBlocking {
        val calls = mutableListOf<String>()
        val windows = mutableSetOf<Pair<Long,Long>>()
        val source = LedgerQuery { start, end ->
            windows.add(start to end)
            listOf(Tx(1, 325, merchant = "某市通勤平台", category = "交通", note = "个人备注"), rows[3])
        }
        val agent = LedgerAgent(source) { messages, tools, _ ->
            val input = messages.toString()
            if (LedgerTool.NAME in tools) return@LedgerAgent plan(Query(Period.month(today), listOf("地铁")))
            if (tools.isEmpty()) return@LedgerAgent ModelTurn("请核对候选。")
            calls.add(input)
            assertFalse(input.contains("个人备注"))
            assertFalse(input.contains("某市通勤平台"))
            assertTrue(RelatedSearch.NAME in tools)
            assertTrue(input.contains("地铁"))
            val raw = if (calls.size == 1) {
                """{"topic":"地铁","category":"","terms":["轨交票务"]}"""
            } else {
                val last = JSONObject(messages.lastContent()).getJSONArray("汇总").getJSONObject(0)
                assertEquals(0, last.getJSONObject("current").getInt("unconfirmed_count"))
                assertTrue(input.contains("轨交票务"))
                """{"topic":"地铁","category":"交通","terms":[]}"""
            }
            ModelTurn(calls = listOf(ToolCall("related-${calls.size}", RelatedSearch.NAME, raw)))
        }
        val result = agent.ask(question, null, today) {}
        assertEquals(2, calls.size)
        assertEquals(2, result.searches)
        assertEquals(1, windows.size)
        assertEquals(325L, result.results.single().current.possible)
        assertEquals(0L, result.results.single().current.total)
        assertEquals(325L, agent.ask(LedgerAgent.CONFIRM, result, today) {}.results.single().current.total)
    }

    @Test fun `相同查询不重复执行 不允许更换日期或跨主题补查`() = runBlocking {
        for ((raw, expected) in listOf(
            """{"topic":"地铁","terms":["轨交"],"category":""}""" to 1,
            """{"topic":"地铁","terms":["轨交"],"category":"","start":"2024-12-31"}""" to 0,
            """{"topic":"餐饮","terms":[],"category":"餐饮"}""" to 0,
            """{"topic":"","terms":[],"category":""}""" to 0
        )) {
            val agent = LedgerAgent(LedgerQuery { _, _ -> emptyList() }) { messages, tools, _ ->
                when {
                    LedgerTool.NAME in tools -> plan(Query(Period.month(today), listOf("地铁")))
                    tools.isEmpty() -> ModelTurn("请补充商户。")
                    else -> ModelTurn(calls = listOf(ToolCall("r${messages.length()}", RelatedSearch.NAME, raw)))
                }
            }
            val answer = agent.ask(question, null, today) {}
            assertEquals(expected, answer.searches)
            assertFalse(answer.canConfirm)
        }
    }

    @Test fun `查找相关记录只开放补查工具`() {
        val request = LedgerClient(VisionModel.default, "test", ChatEffort.HIGH).body(org.json.JSONArray(), setOf(RelatedSearch.NAME))
        val tool = request.getJSONArray("tools").getJSONObject(0).getJSONObject("function")
        assertEquals("find_related", tool.getString("name"))
        assertEquals("auto", request.getString("tool_choice"))
        assertFalse(tool.getJSONObject("parameters").getJSONObject("properties").has("start"))
    }
}
