package com.qingji.app.ai

import com.qingji.app.data.Tx
import com.qingji.app.parse.CategoryRules
import org.json.JSONObject

/** 只在原查询范围内补查，模型推荐的近义词、商户或分类都只能产生待确认项。 */
internal object RelatedSearch {
    const val NAME = "find_related"
    val schema = """
        {"type":"object","additionalProperties":false,
         "properties":{
            "topic":{"type":"string"},
            "terms":{"type":"array","items":{"type":"string"}},
            "category":{"type":"string"}
         },"required":["topic","terms","category"]}
    """.trimIndent()
    data class Step(val topic: String, val terms: List<String>, val category: String)
    fun decode(raw: String, pending: Set<String>): Step? {
        val data = JSONObject(raw)
        require(data.keys().asSequence().toSet() == setOf("topic", "terms", "category"))
        val topic = data.get("topic") as String
        if (topic.isBlank()) return null
        require(topic in pending)
        val category = data.get("category") as String
        require(category.isEmpty() || category in CategoryRules.ALL && category != "其他")
        val terms = data.getJSONArray("terms")
        require(terms.length() <= 5)
        val words = (0 until terms.length()).map {
            (terms.get(it) as String).trim().also { word -> require(word.length in 2..40 && word.none(Char::isISOControl)) }
        }.distinct().sorted()
        require(words.isNotEmpty() || category.isNotEmpty())
        return Step(topic, words, category)
    }

    private fun missing(item: Breakdown) =
        !item.reviewed && item.entries.isEmpty() && item.uncertain.isEmpty() && item.excluded.isEmpty() && item.topic !in CategoryRules.ALL

    private fun Step.applyTo(item: Breakdown, rows: List<Tx>): Breakdown {
        if (item.topic != topic || !missing(item)) return item
        val candidates = rows.filter { tx ->
            !tx.income && (category.isEmpty() || tx.category == category) &&
                (terms.isEmpty() || terms.any { tx.merchant.contains(it, true) || tx.note.contains(it, true) }) &&
                (topic != "地铁" || Transit.possible(tx))
        }
        return item.copy(uncertain = candidates)
    }

    fun pending(answer: Answer) = answer.results
        .filter { missing(it.current) || it.previous?.let(::missing) == true }
        .map { it.current.topic }.toSet()

    fun apply(answer: Answer, step: Step, scope: LedgerSnapshot): Answer {
        val results = answer.results.map { result ->
            TopicResult(step.applyTo(result.current, scope.current), result.previous?.let {
                step.applyTo(it, scope.previous.orEmpty())
            })
        }
        return answer.copy(results = results, searches = answer.searches + 1)
    }
}

/** 公共交通支付平台也支持公交。缺少乘坐方式时只给出候选。 */
internal object Transit {
    private val platforms = listOf("天府通", "交通联合", "乘车码", "公交卡", "一卡通", "羊城通", "深圳通", "交通卡", "长安通", "金陵通")
    private val unrelated = listOf("充值", "押金", "停车", "打车", "出租车", "加油", "滴滴", "单车", "公交车", "公交乘车", "便利店", "餐厅", "地铁站店")
    private fun Tx.containsAny(terms: List<String>) = terms.any { merchant.contains(it) || note.contains(it) }
    fun possible(tx: Tx) = !tx.containsAny(unrelated) &&
        ((!tx.merchant.contains("公交") && !tx.note.contains("公交")) || tx.containsAny(listOf("公交卡")))
    fun candidate(tx: Tx) = possible(tx) && tx.containsAny(platforms)
}
