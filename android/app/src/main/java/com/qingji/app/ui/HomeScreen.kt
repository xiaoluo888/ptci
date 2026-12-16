package com.qingji.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ImageSearch
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingji.app.App
import com.qingji.app.data.Dedup
import com.qingji.app.data.Tx
import com.qingji.app.data.expenseTotalsBy
import com.qingji.app.ui.components.DonutChart
import com.qingji.app.ui.theme.C
import com.qingji.app.ui.theme.categoryColor
import com.qingji.app.ui.theme.tabular
import com.qingji.app.util.Fmt
import com.qingji.app.util.TimeUtil

private val PERIODS = listOf("今日", "本周", "本月")

@Composable
fun HomeScreen(
    perms: PermState,
    onOpenSettings: () -> Unit,
    onAdd: () -> Unit,
    onRecognize: () -> Unit,
    onEdit: (Tx) -> Unit
) {
    var period by rememberSaveable { mutableIntStateOf(2) }
    val now = rememberLedgerDay()

    val range = remember(period, now) {
        when (period) {
            0 -> TimeUtil.startOfDay(now) to TimeUtil.endOfDay(now)
            1 -> TimeUtil.startOfWeek(now) to TimeUtil.nextWeekStart(now)
            else -> TimeUtil.startOfMonth(now) to TimeUtil.nextMonthStart(now)
        }
    }

    val loaded by produceState<List<Tx>?>(initialValue = null, range) {
        App.repo.range(range.first, range.second).collect { value = it }
    }

    val txs = loaded ?: return
    val byCat = remember(txs) { txs.expenseTotalsBy { it.category } }
    val expense = remember(byCat) { byCat.sumOf { it.second } }
    val income = remember(txs) { txs.sumOf { if (it.income) it.amountCents else 0L } }
    val count = remember(txs) { txs.count { !it.income } }

    val days = remember(txs) {
        txs.groupBy { TimeUtil.dayKey(it.ts) }
            .toList()
            .sortedByDescending { it.first }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        item {
            Header(period, expense, count, income, onAdd, onRecognize)
        }
        item {
            PeriodRow(period) { period = it }
        }
        item {
            SummaryCard(byCat, expense)
        }
        if (App.prefs.bubbleOn && !perms.allGood) {
            item {
                PermissionHint(perms, onOpenSettings)
            }
        }
        if (txs.isEmpty()) {
            item { EmptyState() }
        } else {
            days.forEach { (key, list) ->
                item(key = "day-$key") {
                    DayHeader(list)
                }
                items(list, key = { it.id }) { tx ->
                    TxRow(tx) { onEdit(tx) }
                }
            }
        }
    }
}

@Composable
private fun Header(
    period: Int,
    expense: Long,
    count: Int,
    income: Long,
    onAdd: () -> Unit,
    onRecognize: () -> Unit
) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                TimeUtil.greeting(),
                fontSize = 12.sp,
                color = C.ink3,
                modifier = Modifier.weight(1f)
            )
            // 相册里的支付截图：跟悬浮球那条共用同一个识别引擎，只是图从相册来
            Box(
                Modifier
                    .size(42.dp)
                    .background(C.surface, CircleShape)
                    .clickable { onRecognize() },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.ImageSearch, "识别支付截图", tint = C.ink, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .size(42.dp)
                    .background(C.surface, CircleShape)
                    .clickable { onAdd() },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Add, "手动记一笔", tint = C.ink, modifier = Modifier.size(23.dp))
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            PERIODS[period] + "支出",
            fontSize = 12.sp,
            color = C.ink2
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text("¥", fontSize = 20.sp, color = C.ink, modifier = Modifier.padding(bottom = 5.dp))
            Spacer(Modifier.width(2.dp))
            Text(
                Fmt.money(expense),
                fontSize = 38.sp,
                fontWeight = FontWeight.Medium,
                color = C.ink,
                letterSpacing = (-1.2).sp,
                style = tabular
            )
        }
        Spacer(Modifier.height(8.dp))
        Row {
            Text("$count 笔", fontSize = 12.sp, color = C.ink3)
            if (income > 0) {
                Text("   ·   收入 ", fontSize = 12.sp, color = C.ink3)
                Text(Fmt.money(income), fontSize = 12.sp, color = C.income)
            }
        }
    }
}

@Composable
private fun PeriodRow(period: Int, onChange: (Int) -> Unit) {
    Row(
        Modifier
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp)
            .fillMaxWidth()
            .background(C.lineSoft, RoundedCornerShape(11.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        PERIODS.forEachIndexed { i, label ->
            val on = i == period
            Box(
                Modifier
                    .weight(1f)
                    .background(if (on) C.surface else C.lineSoft, RoundedCornerShape(9.dp))
                    .clickable { onChange(i) }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label,
                    fontSize = 12.5.sp,
                    color = if (on) C.ink else C.ink2,
                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal
                )
            }
        }
    }
}

@Composable
private fun SummaryCard(byCat: List<Pair<String, Long>>, total: Long) {
    if (byCat.isEmpty()) return
    val top = byCat.take(5)
    val slices = top.map { (name, v) ->
        categoryColor(name) to (v.toFloat() / total.coerceAtLeast(1L))
    }

    Column(
        Modifier
            .padding(horizontal = 20.dp)
            .padding(top = 14.dp)
            .fillMaxWidth()
            .background(C.surface, RoundedCornerShape(20.dp))
            .padding(18.dp)
    ) {
        Text("分类占比", fontSize = 12.sp, color = C.ink3)
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(112.dp)) {
                DonutChart(
                    slices = slices,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            Fmt.compact(total),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Medium,
                            color = C.ink,
                            style = tabular
                        )
                        Text("合计", fontSize = 10.sp, color = C.ink3)
                    }
                }
            }
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                top.forEach { (name, v) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .background(categoryColor(name), CircleShape)
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            name,
                            fontSize = 12.sp,
                            color = C.ink2,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "${(v * 100 / total.coerceAtLeast(1L))}%",
                            fontSize = 11.sp,
                            color = C.ink3,
                            style = tabular
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionHint(perms: PermState, onOpenSettings: () -> Unit) {
    Column(
        Modifier
            .padding(horizontal = 20.dp)
            .padding(top = 14.dp)
            .fillMaxWidth()
            .background(C.accentSoft, RoundedCornerShape(16.dp))
            .clickable { onOpenSettings() }
            .padding(16.dp)
    ) {
        Text(
            if (!perms.overlay) "悬浮球还没拿到悬浮窗权限" else "悬浮球识别需要无障碍服务",
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = C.accent
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "想直接用截图记账，也可以用手机截图，再从分享菜单发给轻记。",
            fontSize = 11.5.sp,
            color = C.accent.copy(alpha = 0.75f)
        )
    }
}

@Composable
private fun DayHeader(list: List<Tx>) {
    val expense = list.sumOf { if (it.income) 0L else it.amountCents }
    val income = list.sumOf { if (it.income) it.amountCents else 0L }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            TimeUtil.dayLabel(list.first().ts),
            fontSize = 12.sp,
            color = C.ink2,
            modifier = Modifier.weight(1f)
        )
        if (income > 0) {
            Text(
                "收入 " + Fmt.money(income),
                fontSize = 11.sp,
                color = C.income,
                style = tabular
            )
            Spacer(Modifier.width(10.dp))
        }
        // 一整天只有进账时不显示「支出 0.00」，免得看起来像记错了
        if (expense > 0 || income == 0L) {
            Text(
                "支出 " + Fmt.money(expense),
                fontSize = 11.sp,
                color = C.ink3,
                style = tabular
            )
        }
    }
}

@Composable
private fun TxRow(tx: Tx, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 20.dp)
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(34.dp)
                .background(categoryColor(tx.category).copy(alpha = 0.14f), RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier
                    .size(9.dp)
                    .background(categoryColor(tx.category), CircleShape)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                tx.merchant.ifBlank { tx.category },
                fontSize = 14.sp,
                color = C.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            if (tx.assistantTags.isNotEmpty() || tx.merchantTags.isNotEmpty()) {
                Text(tx.tags().joinToString("  ") { "#$it" }, fontSize = 12.sp, color = C.accent,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val detail = if (tx.merchant.isBlank()) tx.source else "${tx.category} · ${tx.source}"
            Text(
                if (tx.fingerprint.isNotEmpty() && Dedup.isDateOnly(tx.fingerprint)) detail
                else "$detail · ${TimeUtil.timeLabel(tx.ts)}",
                fontSize = 10.5.sp,
                color = C.ink3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            (if (tx.income) "+" else "") + Fmt.money(tx.amountCents),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = if (tx.income) C.income else C.ink,
            style = tabular
        )
    }
}

@Composable
private fun EmptyState() {
    Column(
        Modifier
            .padding(horizontal = 20.dp)
            .padding(top = 36.dp)
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("这段时间还没有账单", fontSize = 14.sp, color = C.ink2)
        Spacer(Modifier.height(6.dp))
        Text(
            "点右上角的加号记一笔，\n也可以从相册选择支付截图。",
            fontSize = 11.5.sp,
            color = C.ink3,
            lineHeight = 18.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}
