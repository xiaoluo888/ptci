package com.qingji.app.ai

import com.qingji.app.data.Tx
import com.qingji.app.parse.CategoryRules
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** 单次提问的只读工具环境。首轮确定范围，后续只能在同一批数据中下钻。 */
internal class LedgerSession(
    private val ledger: LedgerQuery,
    private val question: String,
    private val last: Answer?,
    private val today: LocalDate,
    private val preset: Query?
) {
    private val steps = mutableSetOf<RelatedSearch.Step>()
    private val groups = mutableSetOf<String>()
    private var scope: LedgerSnapshot? = null
    var answer: Answer? = null
        private set

    fun tools(): Set<String> {
        val result = answer ?: return setOf(LedgerTool.NAME)
        val query = result.query
        return buildSet {
            if (groups.size < 3 && result.results.any { it.current.entries.isNotEmpty() || !it.previous?.entries.isNullOrEmpty() }) {
                add(LedgerTool.GROUP)
            }
            if (!query.income && query.topics.isNotEmpty() && query.sort == Sort.ALL &&
                query.excludeCents == 0L && query.exclude.isEmpty() && steps.size < 2 &&
                RelatedSearch.pending(result).isNotEmpty()) add(RelatedSearch.NAME)
        }
    }

    suspend fun lookup(query: Query): Answer {
        val snapshot = ledger.snapshot(query)
        val continuing = query.sort != Sort.ALL || query.compare != null
        val reviewed = if (continuing && last != null &&
            last.query.copy(sort = query.sort, limit = query.limit, compare = query.compare) == query
        ) last.results.flatMap { listOfNotNull(it.current, it.previous) } else emptyList()
        val results = snapshot.select(query, reviewed)
        scope = if (query.topics.isNotEmpty() && !query.income && query.exclude.isEmpty() && query.excludeCents == 0L) {
            snapshot
        } else null
        val context = ExpenseFollowUp.context(question, last)
        val resumed = last != null && context?.period == query.period && query.period != last.query.period
        val anyRemoved = results.any { it.current.excluded.isNotEmpty() || it.previous?.excluded?.isNotEmpty() == true }
        if (query.excludeCents > 0 && !anyRemoved) {
            throw AssistantError("这段时间没有匹配要排除的账单。请核对日期、金额和商户。")
        }
        val notice = if (resumed) "上一轮没有账单，已回到最近有记录的时段。" else ""
        return Answer(question, query, results, today, notice = notice, priorQuery = last?.lastPopulated)
            .also { answer = it }
    }

    suspend fun execute(call: ToolCall): JSONObject {
        if (call.name !in tools()) return errorResult("当前无法调用该工具。请根据已有结果回答。")
        when (call.name) {
            LedgerTool.NAME -> {
                val requested = runCatching { LedgerTool.decode(call.arguments, today) }.getOrNull()
                    ?: return errorResult("日期范围或查询参数无效，请修正或追问。")
                lookup(preset ?: ExpenseFollowUp.check(question, requested))
            }
            RelatedSearch.NAME -> {
                val current = requireNotNull(answer)
                val step = runCatching { RelatedSearch.decode(call.arguments, RelatedSearch.pending(current)) }.getOrNull()
                    ?: return errorResult("请检查主题和关键词，或请用户提供线索。")
                if (!steps.add(step)) return errorResult("该条件已查过，请换条件或结束。")
                answer = RelatedSearch.apply(current, step, requireNotNull(scope))
            }
            LedgerTool.GROUP -> {
                val by = runCatching { JSONObject(call.arguments).let { obj ->
                    require(obj.length() == 1)
                    obj.getString("by")
                } }.getOrNull()
                if (by == null || by !in listOf("category", "week", "weekday") || !groups.add(by)) {
                    return errorResult("请使用未查询过的分组。")
                }
                val current = requireNotNull(answer)
                answer = current.copy(groupings = groups.toList())
                return JSONObject().put("by", by).put("groups", JSONArray(current.results.map { result ->
                    JSONObject().put("topic", result.current.topic).put("current", group(result.current, by))
                        .apply { result.previous?.let { put("previous", group(it, by)) } }
                }))
            }
        }
        val current = requireNotNull(answer)
        return JSONObject().put("查询条件", LedgerTool.encode(current.query))
            .put("汇总", LedgerTool.aggregate(current.results, today, current.query))
            .put("can_review", current.pendingReviews.isNotEmpty())
            .put("未命中", JSONArray(RelatedSearch.pending(current).toList()))
    }

    private fun errorResult(message: String) = JSONObject().put("error", message)

    private fun group(item: Breakdown, by: String): JSONArray {
        val zone = ZoneId.systemDefault()
        val categories = CategoryRules.ALL + CategoryRules.INCOME
        fun label(tx: Tx): String {
            val date = Instant.ofEpochMilli(tx.ts).atZone(zone).toLocalDate()
            return when (by) {
                "weekday" -> "周" + "一二三四五六日"[date.dayOfWeek.value - 1]
                "week" -> item.period.start.plusWeeks(ChronoUnit.WEEKS.between(item.period.start, date)).toString()
                else -> tx.category.takeIf { it in categories } ?: "其他"
            }
        }
        return JSONArray(item.entries.groupBy(::label).map { (name, rows) ->
            JSONObject().put("group", name).put("count", rows.size).put("total", rows.sumOf { it.amountCents })
        })
    }
}
