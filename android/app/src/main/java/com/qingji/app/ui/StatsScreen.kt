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
import androidx.compose.foundation.layout.statusBarsPadding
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
import com.qingji.app.data.Tx
import com.qingji.app.ui.components.TrendBars
import com.qingji.app.ui.theme.C
import com.qingji.app.ui.theme.categoryColor
import com.qingji.app.ui.theme.tabular
import com.qingji.app.util.Fmt
import com.qingji.app.util.TimeUtil

private const val DAY_MS = 24 * 3600_000L

@Composable
fun StatsScreen() {
    val now = remember { System.currentTimeMillis() }
    val from = remember(now) { TimeUtil.startOfDay(now) - 29 * DAY_MS }
    val to = remember(now) { TimeUtil.endOfDay(now) }

    val txs by produceState(initialValue = emptyList<Tx>(), from, to) {
        App.repo.range(from, to).collect { value = it }
    }

    val daily = remember(txs) {
        val start = TimeUtil.startOfDay(now)
        (0 until 30).map { i ->
            val d = start - (29 - i) * DAY_MS
            txs.filter { it.ts in d until (d + DAY_MS) && !it.income }
                .sumOf { it.amountCents }.toFloat()
        }
    }

    val monthFrom = remember(now) { TimeUtil.startOfMonth(now) }
    val monthTxs = remember(txs, monthFrom) { txs.filter { it.ts >= monthFrom && !it.income } }
    val monthTotal = monthTxs.sumOf { it.amountCents }.coerceAtLeast(1L)

    val byCat = remember(monthTxs) {
        monthTxs.groupBy { it.category }
            .mapValues { e -> e.value.sumOf { it.amountCents } }
            .toList()
            .sortedByDescending { it.second }
    }

    val byMerchant = remember(monthTxs) {
        monthTxs.filter { it.merchant.isNotBlank() }
            .groupBy { it.merchant }
            .mapValues { e -> e.value.sumOf { it.amountCents } }
            .toList()
            .sortedByDescending { it.second }
            .take(5)
    }

    val avg = if (daily.isNotEmpty()) daily.average().toLong() else 0L

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp)
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp)) {
            Text("统计", fontSize = 22.sp, fontWeight = FontWeight.Medium, color = C.ink)
            Spacer(Modifier.height(4.dp))
            Text("近 30 天日均 " + Fmt.compact(avg) + " 元", fontSize = 12.sp, color = C.ink3)
        }

        Card(Modifier.padding(top = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("最近 30 天", fontSize = 12.sp, color = C.ink3, modifier = Modifier.weight(1f))
                Text(
                    "日均 " + Fmt.compact(avg),
                    fontSize = 12.sp,
                    color = C.accent
                )
            }
            Spacer(Modifier.height(14.dp))
            TrendBars(
                values = daily,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(96.dp)
            )
            Spacer(Modifier.height(8.dp))
            Row {
                Text("30 天前", fontSize = 10.sp, color = C.ink3, modifier = Modifier.weight(1f))
                Text("今天", fontSize = 10.sp, color = C.ink3)
            }
        }

        if (byCat.isEmpty()) {
            Card(Modifier.padding(top = 12.dp)) {
                Text("本月还没有支出记录", fontSize = 13.sp, color = C.ink3)
            }
        } else {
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
