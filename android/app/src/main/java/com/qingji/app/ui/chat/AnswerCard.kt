package com.qingji.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingji.app.ai.Answer
import com.qingji.app.ai.Breakdown
import com.qingji.app.ai.Period
import com.qingji.app.ai.Sort
import com.qingji.app.data.Tx
import com.qingji.app.ui.theme.C
import com.qingji.app.ui.theme.tabular
import com.qingji.app.util.Fmt
import com.qingji.app.util.TimeUtil

private fun Period.label() = if (start == end) "$start" else "$start 至 $end"
private fun money(cents: Long) = "${Fmt.money(cents)} 元"

@Composable
internal fun AnswerCard(answer: Answer) {
    val query = answer.query
    val direction = if (query.income) "收入" else "支出"
    val filter = when (query.sort) {
        Sort.ALL -> ""
        Sort.LARGEST -> " · 最大 ${query.limit} 笔"
        Sort.LATEST -> " · 最近 ${query.limit} 笔"
    }
    Column(Modifier.fillMaxWidth().background(C.surface, RoundedCornerShape(20.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("$direction$filter · ${query.period.label()}", fontSize = 12.sp, color = C.ink2)
        if (query.exclude.isNotEmpty()) Text("已排除 ${query.exclude.joinToString("、")}", color = C.ink2, fontSize = 12.sp)
        answer.results.forEach { result ->
            HorizontalDivider(color = C.lineSoft)
            val item = result.current
            AmountRow(item, query.sort == Sort.ALL)
            if (item.entries.isNotEmpty() && query.sort == Sort.ALL) {
                Text("笔均 ${money(item.average)}   ·   日均 ${money(item.daily)}", color = C.ink2, fontSize = 12.sp)
                if (listOf("预计", "预测", "照这个", "月底", "估算").any { it in answer.question }) {
                    item.projection(answer.today)?.let { Text("按日均估算，月底约 ${money(it)}", fontSize = 13.sp) }
                }
                val groups = if (query.topics.isEmpty()) item.categories else item.merchants
                groups.take(3).forEach { (name, cents) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                        Text(money(cents), style = tabular, fontSize = 13.sp)
                    }
                    LinearProgressIndicator(
                        progress = { cents.toFloat() / item.total.coerceAtLeast(1) },
                        modifier = Modifier.fillMaxWidth().height(4.dp), trackColor = C.lineSoft
                    )
                }
            } else if (query.sort != Sort.ALL) {
                item.entries.take(5).forEach { Entry(it) }
            }
            result.previous?.let { old ->
                Text("对比期 · ${old.period.label()}", fontSize = 12.sp, color = C.ink2)
                AmountRow(old, query.sort == Sort.ALL)
                if (item.entries.isNotEmpty() && old.entries.isNotEmpty()) {
                    val diff = item.total - old.total
                    Text(when {
                        diff == 0L -> "两期持平"
                        diff > 0 -> "本期多了 ${money(diff)}"
                        else -> "本期少了 ${money(-diff)}"
                    }, color = C.accent, fontSize = 14.sp)
                }
            }
        }
        if (answer.results.size > 1) Text("各项独立匹配，可能包含同一笔账。", fontSize = 12.sp, color = C.ink3)
        if (answer.insight.isNotBlank()) {
            HorizontalDivider(color = C.lineSoft)
            Text("AI 解读", color = C.accent, fontWeight = FontWeight.Medium, fontSize = 13.sp)
            Text(answer.insight, fontSize = 14.sp, lineHeight = 22.sp)
        }
        if (answer.notice.isNotEmpty()) Text(answer.notice, color = C.warn, fontSize = 13.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AmountRow(item: Breakdown, allowPreview: Boolean) {
    var show by remember(item) { mutableStateOf<Boolean?>(null) }
    Row(Modifier.fillMaxWidth().clickable(enabled = item.entries.isNotEmpty()) { show = false }
        .padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(item.topic, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (item.entries.isNotEmpty()) Text("查看 ${item.entries.size} 笔明细 ›", color = C.accent, fontSize = 12.sp)
        }
        Text(if (item.entries.isEmpty()) "没找到匹配账单" else money(item.total),
            color = C.ink, fontSize = if (item.entries.isEmpty()) 14.sp else 19.sp, style = tabular)
    }
    if (item.uncertain.isNotEmpty()) {
        Text("另有 ${item.uncertain.size} 笔待确认，共 ${money(item.possible)}，未计入 ›",
            Modifier.clickable { show = true }.padding(vertical = 6.dp), color = C.warn, fontSize = 13.sp)
    }
    show?.let { uncertain ->
        val entries = if (uncertain) item.uncertain else item.entries
        val selected = remember(item, uncertain) { mutableStateMapOf<Long, Long>() }
        val preview = uncertain && allowPreview
        ModalBottomSheet(onDismissRequest = { show = null }, containerColor = C.surface) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding()) {
                Text(item.topic + if (uncertain) " · 待确认" else " · 查询明细", fontSize = 18.sp, fontWeight = FontWeight.Medium)
                Text(item.period.label(), fontSize = 12.sp, color = C.ink2)
                if (preview) {
                    Text("勾选后试算，不会改动原账单或回答。", color = C.ink2, fontSize = 13.sp)
                    Text("含所选 ${selected.size} 笔，共 ${money(item.total + selected.values.sum())}",
                        color = C.accent, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    TextButton(onClick = {
                        if (selected.size == entries.size) selected.clear()
                        else entries.forEach { selected[it.id] = it.amountCents }
                    }) { Text(if (selected.size == entries.size) "取消全选" else "全选") }
                } else if (uncertain) Text("用途不明确，这些账单未计入。", color = C.warn, fontSize = 13.sp)
                LazyColumn(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                    items(entries) { tx ->
                        if (preview) {
                            val checked = tx.id in selected
                            Row(Modifier.fillMaxWidth().clickable {
                                if (checked) selected.remove(tx.id) else selected[tx.id] = tx.amountCents
                            }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp))
                                Entry(tx)
                            }
                        } else Entry(tx)
                        HorizontalDivider(color = C.lineSoft)
                    }
                }
            }
        }
    }
}

@Composable
private fun Entry(tx: Tx) {
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(tx.merchant.ifBlank { tx.category }, fontSize = 14.sp)
            if (tx.note.isNotBlank()) Text(tx.note, fontSize = 12.sp, color = C.ink2)
            Text("${TimeUtil.dayKey(tx.ts)} · ${tx.category}", fontSize = 12.sp, color = C.ink3)
        }
        Text(money(tx.amountCents), fontSize = 15.sp, style = tabular)
    }
}
