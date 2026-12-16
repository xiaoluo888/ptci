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
    val limit: Int = 5,
    val excludeCents: Long = 0
) {
    fun ranked(rows: List<Tx>): List<Tx> = when (sort) {
        Sort.ALL -> rows
        Sort.LARGEST -> rows.sortedByDescending { it.amountCents }.take(limit)
        Sort.LATEST -> rows.sortedByDescending { it.ts }.take(limit)
    }
}

internal data class Breakdown(
    val topic: String,
    val period: Period,
    val entries: List<Tx>,
    val uncertain: List<Tx>,
    val excluded: List<Tx> = emptyList(),
    // 只在同一次统计的追问中使用，账单任何字段变化都会使该笔决定失效。
    val decisions: Map<Tx, Boolean> = emptyMap()
) {
    val reviewed get() = decisions.isNotEmpty()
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
        "车险" to listOf("车险", "车辆保险", "汽车保险", "机动车保险", "交强险"),
        "地铁" to listOf("地铁", "轨道交通", "轨交", "轻轨"),
        "停车" to listOf("停车", "泊车"),
        "充电" to listOf("充电站", "充电费", "充电桩", "特来电", "星星充电")
    )
    val names = terms.keys
    private val supermarket = listOf("超市", "盒马", "永辉", "山姆", "沃尔玛", "朴朴", "大润发", "多多买菜")
    private val nonFuel = listOf("便利店", "洗车", "加油卡", "充值", "易捷", "昆仑好客")
    private fun Tx.matches(text: String) = merchant.contains(text, true) || note.contains(text, true)

    private fun Tx.matchesFilter(text: String): Boolean {
        val key = if (text in terms.getValue("车险")) "车险" else text
        return hasTag(key) || matches(key) || category == key || terms[key]?.any { matches(it) } == true
    }

    fun select(
        rows: List<Tx>, query: Query, topic: String, period: Period,
        decisions: Map<Tx, Boolean> = emptyMap()
    ): Breakdown {
        val applied = mutableMapOf<Tx, Boolean>()
        val matches = mutableListOf<Tx>()
        val uncertain = mutableListOf<Tx>()
        for (tx in rows) {
            if (tx.income != query.income) continue
            val accepted = decisions[tx]
            if (accepted != null) {
                applied[tx] = accepted
                if (accepted) matches.add(tx)
                continue
            }
            when {
                topic.isEmpty() || tx.hasTag(topic) -> matches.add(tx)
                topic in CategoryRules.categories(query.income) -> if (tx.category == topic) matches.add(tx)
                topic == "地铁" && !Transit.possible(tx) -> continue
                topic == "加油" && nonFuel.any { tx.matches(it) } -> {
                    if (tx.matches("加油") || terms.getValue(topic).any { tx.matches(it) }) uncertain.add(tx)
                }
                topic == "买菜" && supermarket.any { tx.matches(it) } &&
                    !tx.matches("蔬菜") && !tx.note.contains("买菜") &&
                    !tx.merchant.replace("多多买菜", "").contains("买菜") -> uncertain.add(tx)
                tx.merchant == topic || tx.note == topic || terms[topic]?.any { tx.matches(it) } == true -> matches.add(tx)
                topic == "地铁" && Transit.candidate(tx) -> uncertain.add(tx)
                topic == "加油" && tx.matches("加油") -> uncertain.add(tx)
                topic !in terms && tx.matchesFilter(topic) -> matches.add(tx)
            }
        }
        // 先确定问题的范围，再排除。金额和名称同时出现时必须同时命中同一笔。
        fun excluded(tx: Tx): Boolean {
            if (query.excludeCents > 0 && query.excludeCents != tx.amountCents) return false
            return if (query.exclude.isEmpty()) query.excludeCents > 0
                else query.exclude.any { tx.matchesFilter(it) }
        }
        val removed = matches.filter(::excluded)
        if (query.excludeCents > 0 && removed.size > 1) {
            throw AssistantError("找到多笔同金额的账单，请补充商户或备注，说明要排除哪一笔。")
        }
        matches.removeAll(removed.toSet())
        uncertain.removeAll(::excluded)
        return Breakdown(topic.ifEmpty { if (query.income) "全部收入" else "全部支出" },
            period, query.ranked(matches), uncertain, removed, applied)
    }
}

/** 只依赖有时间边界的读取能力，查询工具拿不到增删改接口。 */
internal class LedgerQuery(private val read: suspend (Long, Long) -> List<Tx>) {
    suspend fun execute(query: Query, zone: ZoneId = ZoneId.systemDefault()) = snapshot(query, zone).select(query)

    suspend fun snapshot(query: Query, zone: ZoneId = ZoneId.systemDefault()): LedgerSnapshot {
        suspend fun load(period: Period) = read(
            period.start.atStartOfDay(zone).toInstant().toEpochMilli(),
            period.end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        )
        return LedgerSnapshot(load(query.period), query.compare?.let { load(it) })
    }
}

internal class LedgerSnapshot(val current: List<Tx>, val previous: List<Tx>?) {
    fun select(query: Query, reviewed: List<Breakdown> = emptyList()): List<TopicResult> {
        return query.topics.ifEmpty { listOf("") }.map { topic ->
            fun decisions(period: Period) = reviewed.firstOrNull { it.topic == topic && it.period == period }
                ?.decisions.orEmpty()
            TopicResult(
                Topics.select(current, query, topic, query.period, decisions(query.period)),
                query.compare?.let { Topics.select(requireNotNull(previous), query, topic, it, decisions(it)) }
            )
        }
    }
}
