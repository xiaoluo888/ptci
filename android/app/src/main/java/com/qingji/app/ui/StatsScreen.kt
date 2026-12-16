package com.qingji.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingji.app.App
import com.qingji.app.data.StatsPeriod
import com.qingji.app.data.Tx
import com.qingji.app.data.expenseTotalsBy
import com.qingji.app.ui.components.TrendBars
import com.qingji.app.ui.theme.C
import com.qingji.app.ui.theme.categoryColor
import com.qingji.app.ui.theme.tabular
import com.qingji.app.util.Fmt
import com.qingji.app.util.TimeUtil
import java.time.format.DateTimeFormatter

@Composable
fun StatsScreen(onAnalyze: () -> Unit) {
    val day = rememberLedgerDay()
    val period = remember(day) { StatsPeriod(TimeUtil.dateOf(day)) }
    val loaded by produceState<List<Tx>?>(initialValue = null, period) {
        App.repo.range(period.from, period.to).collect { value = it }
    }

    val txs = loaded ?: return
    val daily = remember(txs, period) { period.dailyExpenses(txs) }
    val hasTrend = daily.any { it > 0f }
    val monthTxs = remember(txs, period) { period.monthExpenses(txs) }
    val byCat = remember(monthTxs) { monthTxs.expenseTotalsBy { it.category } }
    val monthTotal = byCat.sumOf { it.second }.coerceAtLeast(1L)
    val byMerchant = remember(monthTxs) {
        monthTxs.expenseTotalsBy { it.merchant }.filter { it.first.isNotBlank() }.take(5)
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp)
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("统计", fontSize = 22.sp, fontWeight = FontWeight.Medium, color = C.ink, modifier = Modifier.weight(1f))
                androidx.compose.material3.TextButton(onClick = onAnalyze) { Text("AI 分析") }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                when {
                    byCat.isNotEmpty() -> "本月支出 ${Fmt.money(monthTotal)} 元"
                    hasTrend -> "本月还没有支出"
                    else -> "支出趋势与分类"
                },
                fontSize = 12.sp, color = C.ink3
            )
        }

        Card(Modifier.padding(top = 16.dp)) {
            if (!hasTrend) {
                Text("近 30 天暂无支出", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = C.ink)
                Spacer(Modifier.height(6.dp))
                Text("记下支出后，这里会显示每日趋势和日均金额。", fontSize = 12.sp, color = C.ink3)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("近 30 天支出", fontSize = 12.sp, color = C.ink3, modifier = Modifier.weight(1f))
                    Text("日均 " + Fmt.compact(daily.average().toLong()), fontSize = 12.sp, color = C.accent)
                }
                Spacer(Modifier.height(14.dp))
                TrendBars(values = daily, modifier = Modifier.fillMaxWidth().height(96.dp))
                Spacer(Modifier.height(8.dp))
                Row {
                    val start = period.trendStart.format(DateTimeFormatter.ofPattern("M月d日"))
                    Text(start, fontSize = 10.sp, color = C.ink3, modifier = Modifier.weight(1f))
                    Text("今天", fontSize = 10.sp, color = C.ink3)
                }
            }
        }

        if (byCat.isNotEmpty()) {
            Card(Modifier.padding(top = 12.dp)) {
                Text("本月分类", fontSize = 12.sp, color = C.ink3)
                Spacer(Modifier.height(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    byCat.forEach { (name, v) ->
                        val pct = v.toFloat() / monthTotal
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .size(7.dp)
                                        .background(categoryColor(name), CircleShape)
                                )
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    name,
                                    fontSize = 13.sp,
                                    color = C.ink,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    Fmt.money(v),
                                    fontSize = 12.sp,
                                    color = C.ink2,
                                    style = tabular
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "${(pct * 100).toInt()}%",
                                    fontSize = 11.sp,
                                    color = C.ink3,
                                    style = tabular
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .background(C.lineSoft, RoundedCornerShape(2.dp))
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(pct.coerceIn(0.02f, 1f))
                                        .height(4.dp)
                                        .background(categoryColor(name), RoundedCornerShape(2.dp))
                                )
                            }
                        }
                    }
                }
            }
        }

        if (byMerchant.isNotEmpty()) {
            Card(Modifier.padding(top = 12.dp)) {
                Text("常去的地方", fontSize = 12.sp, color = C.ink3)
                Spacer(Modifier.height(12.dp))
                byMerchant.forEachIndexed { i, (name, v) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${i + 1}",
                            fontSize = 11.sp,
                            color = C.ink3,
                            modifier = Modifier.width(18.dp),
                            style = tabular
                        )
                        Text(
                            name,
                            fontSize = 13.sp,
                            color = C.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            Fmt.money(v),
                            fontSize = 12.5.sp,
                            color = C.ink2,
                            style = tabular
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        modifier
            .padding(horizontal = 20.dp)
            .fillMaxWidth()
            .background(C.surface, RoundedCornerShape(20.dp))
            .padding(18.dp),
        content = content
    )
}
