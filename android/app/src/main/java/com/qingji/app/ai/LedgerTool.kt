package com.qingji.app.ai

import com.qingji.app.parse.CategoryRules
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

internal object LedgerTool {
    const val NAME = "query_ledger"
    val schema = """
        {
          "type":"object","additionalProperties":false,
          "properties":{
            "start":{"type":"string"},"end":{"type":"string"},
            "compare_start":{"type":"string"},"compare_end":{"type":"string"},
            "topics":{"type":"array","items":{"type":"string"}},
            "exclude":{"type":"array","items":{"type":"string"}},
            "direction":{"type":"string","enum":["expense","income"]},
            "sort":{"type":"string","enum":["all","largest","latest"]},
            "limit":{"type":"integer"}
          },
          "required":["start","end","compare_start","compare_end","topics","exclude","direction","sort","limit"]
        }
    """.trimIndent()

    fun instructions(today: LocalDate) = """
        你是轻记的只读查账助手。今天是 $today，星期${today.dayOfWeek.value}。调用一次 $NAME，不能修改账单。
        日期用 yyyy-MM-dd，首尾都含，每段最多366天。本月从 ${today.withDayOfMonth(1)} 到今天，本周从周一到今天。
        无日期默认本月，上个月指完整自然月，和上月比默认上月同期。无需对比时两个 compare 日期填空字符串。
        每个 topics 元素单独统计，全部收支中的某一方向用空数组。消费分析、钱花哪了用全部支出，会自动按分类汇总。
        支出场景优先使用 ${Topics.names.joinToString()}，如买菜和加油用 ["买菜","加油"]，不要替换为购物或交通。
        支出分类 ${CategoryRules.ALL}，收入分类 ${CategoryRules.INCOME}。其他主题只填用户说过的商户或备注原词，不猜品牌。
        exclude 仅填用户要求排除的商户或备注关键词。默认 expense，收入和退款用 income。
        默认 sort=all、limit=5，最贵几笔用 largest，最近一笔用 latest 和 1。limit 取 1 到 20。
        追问结合上轮参数，沿用没改的主题、排除项和日期，新的独立问题不要套用上轮条件。
        无法用这些参数表达、要求修改数据或与查账无关时，start 和 end 都填空字符串，不能用全部支出代替。
    """.trimIndent()

    fun decode(raw: String, today: LocalDate): Query {
        val obj = JSONObject(raw)
        val required = JSONObject(schema).getJSONArray("required")
        require(obj.keys().asSequence().toSet() == (0 until required.length()).map { required.getString(it) }.toSet())
        fun string(key: String) = obj.get(key) as String
        fun date(key: String) = LocalDate.parse(string(key)).also { require(it.year >= 1900 && it <= today) }
        fun filters(key: String): List<String> {
            val items = obj.getJSONArray(key)
            require(items.length() <= 6)
            return (0 until items.length()).map {
                (items.get(it) as String).trim().also { s -> require(s.length in 1..60 && s.none(Char::isISOControl)) }
            }.distinct()
        }
        val compare = if (string("compare_start").isEmpty() && string("compare_end").isEmpty()) null
            else Period(date("compare_start"), date("compare_end"))
        return Query(
            period = Period(date("start"), date("end")),
            compare = compare,
            topics = filters("topics"),
            exclude = filters("exclude"),
            income = when (string("direction")) {
                "expense" -> false
                "income" -> true
                else -> error("direction")
            },
            sort = Sort.valueOf(string("sort").uppercase()),
            limit = (obj.get("limit") as Int).also { require(it in 1..20) }
        )
    }

    fun encode(query: Query) = JSONObject()
        .put("start", query.period.start.toString()).put("end", query.period.end.toString())
        .put("compare_start", query.compare?.start?.toString().orEmpty())
        .put("compare_end", query.compare?.end?.toString().orEmpty())
        .put("direction", if (query.income) "income" else "expense")
        .put("sort", query.sort.name.lowercase()).put("limit", query.limit)
        .put("topics", JSONArray(query.topics)).put("exclude", JSONArray(query.exclude))

    // 只发送固定分类和统计量。商户、备注、流水号和逐笔时间均留在手机。
    fun aggregate(results: List<TopicResult>, today: LocalDate, query: Query): JSONArray {
        fun summary(item: Breakdown): JSONObject {
            val categories = JSONObject()
            for ((name, cents) in item.categories) {
                if (name in CategoryRules.categories(query.income)) categories.put(name, cents)
            }
            return JSONObject().put("count", item.entries.size).put("total", item.total)
                .put("average", item.average).put("categories", categories)
                .put("unconfirmed_count", item.uncertain.size).apply {
                    if (query.sort == Sort.ALL) {
                        put("daily", item.daily)
                        item.projection(today)?.let { put("month_estimate", it) }
                    }
                }
        }
        return JSONArray().apply {
            results.forEach { result ->
                put(JSONObject().put("topic", result.current.topic).put("current", summary(result.current)).apply {
                    result.previous?.let { put("previous", summary(it)) }
                })
            }
        }
    }
}
