package com.qingji.app.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

internal data class Answer(
    val question: String,
    val query: Query,
    val results: List<TopicResult>,
    val today: LocalDate,
    val insight: String = "",
    val notice: String = "",
    val priorQuery: Query? = null,
    val searching: Boolean = false,
    val searches: Int = 0,
    val groupings: List<String> = emptyList()
) {
    // 操作由查账工具实际返回的候选生成，不能靠匹配模型回复里的“确认”生成。
    val pendingReviews: List<Breakdown> =
        results.flatMap { listOfNotNull(it.current, it.previous) }.filter { it.uncertain.isNotEmpty() }

    val canConfirm: Boolean get() = pendingReviews.size == 1

    private fun normalized(response: String) = response.trim().trimEnd('。', '！', '!')

    fun declinesAll(response: String) = canConfirm &&
        normalized(response) in setOf("不计入", "都不计入", "全部不计入", "都不算", "不算", "不算了")

    fun confirmsAll(response: String): Boolean {
        if (!canConfirm) return false
        val item = pendingReviews.single()
        val text = normalized(response)
        if (text in setOf(LedgerAgent.CONFIRM, "确认", "确认计入", "确认全部计入", "都算", "都算上", "全部计入", "全算上", "都算进去")) return true
        val count = item.uncertain.size
        val chinese = listOf("", "一", "两", "三", "四", "五", "六", "七", "八", "九", "十").getOrNull(count)
        val prefixes = listOf("", "这${count}笔", "${count}笔") +
            if (chinese == null) emptyList() else listOf("这${chinese}笔", "${chinese}笔")
        return prefixes.any { text == "${it}都是${item.topic}" }
    }

    // 只接受本条回复中的候选。按快照里的 ID 取金额，不改数据库，也不把明细发给模型。
    fun review(item: Breakdown, selected: Set<Long>, reply: String? = null): Answer? {
        if (pendingReviews.none { it === item }) return null
        val accepted = item.uncertain.filter { it.id in selected }
        if (accepted.size != selected.size) return null
        val updated = item.copy(
            entries = query.ranked((item.entries + accepted).distinctBy { it.id }.sortedByDescending { it.ts }),
            uncertain = emptyList(),
            decisions = item.decisions + item.uncertain.associateWith { it.id in selected }
        )
        val label = if (query.compare == null) item.topic else
            (if (results.any { it.previous === item }) "对比期" else "本期") + "的" + item.topic
        val decision = when (accepted.size) {
            0 -> "这 ${item.uncertain.size} 笔不计入$label"
            item.uncertain.size -> "确认将这 ${accepted.size} 笔计入$label"
            else -> "只将选中的 ${accepted.size} 笔计入$label"
        }
        val revised = results.map { result ->
            when {
                result.current === item -> result.copy(current = updated)
                result.previous === item -> result.copy(previous = updated)
                else -> result
            }
        }
        return copy(question = reply ?: decision, results = revised, insight = "", groupings = emptyList(),
            notice = "已核对 ${item.uncertain.size} 笔，计入 ${accepted.size} 笔。仅本次统计有效，原账单未改动。")
    }

    // 空结果不覆盖上一轮可以继续分析的范围。只保留条件，不串联历史账单。
    val lastPopulated: Query?
        get() = if (results.any { it.current.entries.isNotEmpty() || it.current.excluded.isNotEmpty() || it.current.uncertain.isNotEmpty() }) {
            query
        } else priorQuery
}

internal class LedgerAgent(private val ledger: LedgerQuery, private val complete: Completion?) {
    suspend fun ask(
        question: String,
        last: Answer?,
        today: LocalDate,
        onResult: (Answer) -> Unit
    ): Answer {
        if (last != null && last.canConfirm) {
            val item = last.pendingReviews.single()
            val selected = when {
                last.confirmsAll(question) -> item.uncertain.map { it.id }.toSet()
                last.declinesAll(question) -> emptySet()
                else -> null
            }
            if (selected != null) return requireNotNull(last.review(item, selected, question))
        }
        val context = ExpenseFollowUp.context(question, last)
        val preset = ExpenseFollowUp.resolve(question, last, today) ?: local(question, today, last?.query)
        val session = LedgerSession(ledger, question, last, today, preset)
        val model = complete ?: return session.lookup(preset
            ?: throw AssistantError("本地查账只支持常用问题。配置模型后可自由提问。"))

        val input = JSONObject().put("问题", question)
        if (context != null) input.put("上轮条件", LedgerTool.encode(context))
        if (preset != null) input.put("已核对的查询条件", LedgerTool.encode(preset))
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", LedgerTool.instructions(today)))
            .put(JSONObject().put("role", "user").put("content", input.toString()))

        // 只有模型返回的 tool_calls 才能执行。每个调用按 id 配对回传结果，包括无效调用。
        val failure = try {
            val result = withTimeoutOrNull(120_000L) {
                runLoop(model, messages, session, onResult)
            }
            if (result != null) return result
            "等待模型超时。"
        } catch (e: CancellationException) {
            throw e
        } catch (e: ModelError) {
            e.message.orEmpty()
        }
        val saved = session.answer ?: preset?.let { session.lookup(it) } ?: throw AssistantError(failure)
        return saved.copy(notice = "已保留本地结果。$failure")
    }

    private suspend fun runLoop(
        model: Completion, messages: JSONArray, session: LedgerSession, onResult: (Answer) -> Unit
    ): Answer {
        var count = 0
        val seen = mutableSetOf<String>()
        repeat(MAX_ROUNDS) { round ->
            currentCoroutineContext().ensureActive()
            val before = session.answer
            // 明确只要排名时，明细已由本机排序。模型只收到汇总，无需猜测逐笔信息。
            if (before != null && before.query.sort == Sort.LARGEST &&
                (before.question == "最贵的三笔" || before.question == suggestions[3])
            ) return before
            val waitingForReview = before != null && before.pendingReviews.isNotEmpty()
            val tools = when {
                round == MAX_ROUNDS - 1 || count >= MAX_CALLS -> emptySet()
                waitingForReview -> session.tools().intersect(setOf(RelatedSearch.NAME))
                else -> session.tools()
            }
            // 数据尚未定稿时只允许补查其他未命中的项目，核对卡片直接交给用户。
            if (waitingForReview && tools.isEmpty()) return requireNotNull(before)
            val turn = try {
                model(messages, tools) { text ->
                    if (before != null && !waitingForReview) onResult(before.copy(insight = text))
                }
            } catch (e: AssistantError) {
                throw ModelError(e.message.orEmpty())
            }
            if (turn.calls.isEmpty()) {
                if (before == null) {
                    val question = turn.text.trim()
                    if (question.endsWith("？") && question.length <= 120 && !question.contains("元")) {
                        throw AssistantError(question)
                    }
                    throw ModelError("没有取得有效的查询条件，请补充时间或消费项目。")
                }
                return if (waitingForReview) before else before.copy(insight = turn.text)
            }
            if (tools.isEmpty() || count + turn.calls.size > MAX_CALLS) breakLoop()
            messages.put(turn.assistantMessage())
            for (call in turn.calls) {
                currentCoroutineContext().ensureActive()
                if (!seen.add(call.id)) breakLoop()
                count++
                if (call.name == RelatedSearch.NAME) session.answer?.let { onResult(it.copy(searching = true)) }
                val data = if (call.name !in tools) JSONObject().put("error", "请使用本轮开放的工具。")
                    else session.execute(call)
                messages.put(JSONObject().put("role", "tool").put("tool_call_id", call.id).put("content", data.toString()))
                session.answer?.let(onResult)
            }
        }
        breakLoop()
    }

    private fun breakLoop(): Nothing = throw ModelError("已停止重复或超出预算的工具调用。")

    companion object {
        const val MAX_CALLS = 5
        private const val MAX_ROUNDS = 4
        const val CONFIRM = "全部计入本次统计"

        val suggestions = listOf("这个月买菜和加油各花了多少钱？", "这个月的钱都花哪了？", "和上个月同期比，支出有什么变化？", "本月最大的三笔支出", "这个月坐地铁花了多少钱？")

        private val topic = Topics.names.joinToString("|")
        private val commonQuestion = Regex(
            "我?(这个月|本月|上个月|上月)?(?:坐|乘坐)?($topic)(?:花了多少钱)?(?:和|与)?($topic)?各?(?:花了多少[钱元]?|多少钱)?"
        )

        fun local(question: String, today: LocalDate, last: Query?): Query? {
            val month = Period.month(today)
            val previous = month.start.minusDays(1)
            val priorMonth = Period.month(previous)
            val text = question.replace(Regex("[，、,？?。\\s]"), "")
            return when {
                question == suggestions[1] -> Query(month)
                question == suggestions[2] -> Query(month, compare = month.previous())
                question == suggestions[3] -> Query(month, sort = Sort.LARGEST, limit = 3)
                text == "上个月呢" -> last?.copy(period = priorMonth, compare = null)
                text == "和上月同期比" -> last?.copy(period = month, compare = month.previous())
                text == "最贵的三笔" -> last?.copy(sort = Sort.LARGEST, limit = 3, compare = null)
                else -> {
                    val match = commonQuestion.matchEntire(text) ?: return null
                    val period = if (match.groupValues[1].startsWith("上")) priorMonth else month
                    Query(period, listOf(match.groupValues[2], match.groupValues[3]).filter { it.isNotEmpty() }.distinct())
                }
            }
        }
    }
}
