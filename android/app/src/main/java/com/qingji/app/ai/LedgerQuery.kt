package com.qingji.app.ai

import com.qingji.app.data.Tx
import com.qingji.app.parse.CategoryRules
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToLong

/** 界面显示首尾两天，查库时转成设备时区的左闭右开区间。 */
internal data class Period(val start: LocalDate, val end: LocalDate) {
    val days = ChronoUnit.DAYS.between(start, end) + 1
    init { require(days in 1..366) }

    fun previous(): Period = when {
        start.dayOfMonth == 1 -> {
            val first = start.minusMonths(1)
            val last = if (end.dayOfMonth == end.lengthOfMonth()) start.minusDays(1) else end.minusMonths(1)
            Period(first, last)
        }
        else -> Period(start.minusDays(days), start.minusDays(1))
    }

    companion object {
        fun month(today: LocalDate) = Period(today.withDayOfMonth(1), today)
    }
}

internal enum class Sort { ALL, LARGEST, LATEST }

internal data class Query(
    val period: Period,
    val topics: List<String> = emptyList(),
    val compare: Period? = null,
    val income: Boolean = false,
    val exclude: List<String> = emptyList(),
    val sort: Sort = Sort.ALL,
    val limit: Int = 5
)

internal data class Breakdown(
    val topic: String,
    val period: Period,
    val entries: List<Tx>,
    val uncertain: List<Tx>
) {
    val total = entries.sumOf { it.amountCents }
    val possible = uncertain.sumOf { it.amountCents }
    val daily = (total.toDouble() / period.days).roundToLong()
    val average = if (entries.isEmpty()) 0 else (total.toDouble() / entries.size).roundToLong()
    val categories = entries.groupingBy { it.category }
        .fold(0L) { sum, tx -> sum + tx.amountCents }.toList().sortedByDescending { it.second }
    val merchants = entries.filter { it.merchant.isNotBlank() }.groupingBy { it.merchant }
        .fold(0L) { sum, tx -> sum + tx.amountCents }.toList().sortedByDescending { it.second }

    fun projection(today: LocalDate): Long? =
        if (entries.isNotEmpty() && period == Period.month(today)) {
            (total.toDouble() * today.lengthOfMonth() / period.days).roundToLong()
        } else null
}

internal data class TopicResult(val current: Breakdown, val previous: Breakdown? = null)

internal object Topics {
    private val terms = mapOf(
        "买菜" to listOf("买菜", "菜市场", "菜场", "菜摊", "蔬菜", "生鲜", "鲜肉铺", "农贸市场", "小象超市"),
        "加油" to listOf("加油站", "加油费", "汽车加油", "车辆加油", "汽油", "柴油", "中国石化", "中国石油", "中石油", "中石化", "中海油"),
        "奶茶" to listOf("奶茶", "蜜雪冰城", "霸王茶姬", "喜茶", "茶百道", "古茗", "奈雪", "沪上阿姨"),
        "外卖" to listOf("外卖", "饿了么"),
        "咖啡" to listOf("咖啡", "瑞幸", "星巴克", "库迪", "coffee"),
        "打车" to listOf("打车", "网约车", "滴滴出行", "出租车", "曹操出行"),
        "停车" to listOf("停车", "泊车"),
        "充电" to listOf("充电站", "充电费", "充电桩", "特来电", "星星充电")
    )
    val names = terms.keys
    private val supermarket = listOf("超市", "盒马", "永辉", "山姆", "沃尔玛", "朴朴", "大润发", "多多买菜")
    private val nonFuel = listOf("便利店", "洗车", "加油卡", "充值", "易捷", "昆仑好客")
    private fun Tx.matches(text: String) = merchant.contains(text, true) || note.contains(text, true)

    fun select(rows: List<Tx>, query: Query, topic: String, period: Period): Breakdown {
        val matches = mutableListOf<Tx>()
        val uncertain = mutableListOf<Tx>()
        for (tx in rows) {
            if (tx.income != query.income || query.exclude.any { tx.matches(it) }) continue
            when {
                topic.isEmpty() -> matches.add(tx)
                topic in CategoryRules.categories(query.income) -> if (tx.category == topic) matches.add(tx)
                topic == "加油" && nonFuel.any { tx.matches(it) } -> {
                    if (tx.matches("加油") || terms.getValue(topic).any { tx.matches(it) }) uncertain.add(tx)
                }
                topic == "买菜" && supermarket.any { tx.matches(it) } &&
                    !tx.matches("蔬菜") && !tx.note.contains("买菜") &&
                    !tx.merchant.replace("多多买菜", "").contains("买菜") -> uncertain.add(tx)
                tx.merchant == topic || tx.note == topic || terms[topic]?.any { tx.matches(it) } == true -> matches.add(tx)
                topic == "加油" && tx.matches("加油") -> uncertain.add(tx)
                topic !in terms && tx.matches(topic) -> matches.add(tx)
            }
        }
        val selected = when (query.sort) {
            Sort.ALL -> matches
            Sort.LARGEST -> matches.sortedByDescending { it.amountCents }.take(query.limit)
            Sort.LATEST -> matches.sortedByDescending { it.ts }.take(query.limit)
        }
        return Breakdown(topic.ifEmpty { if (query.income) "全部收入" else "全部支出" }, period, selected, uncertain)
    }
}

/** 只依赖有时间边界的读取能力，查询工具拿不到增删改接口。 */
internal class LedgerQuery(private val read: suspend (Long, Long) -> List<Tx>) {
    suspend fun execute(query: Query, zone: ZoneId = ZoneId.systemDefault()): List<TopicResult> {
        suspend fun load(period: Period) = read(
            period.start.atStartOfDay(zone).toInstant().toEpochMilli(),
            period.end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        )
        val current = load(query.period)
        val previous = query.compare?.let { load(it) }
        return query.topics.ifEmpty { listOf("") }.map { topic ->
            TopicResult(
                Topics.select(current, query, topic, query.period),
                query.compare?.let { Topics.select(requireNotNull(previous), query, topic, it) }
            )
        }
    }
}
