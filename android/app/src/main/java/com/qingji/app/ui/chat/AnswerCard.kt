package com.qingji.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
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

private typealias Review = (Breakdown, Set<Long>, Boolean) -> Unit

@Composable
internal fun AnswerCard(answer: Answer, onReview: Review? = null) {
    var details by remember(answer) { mutableStateOf<Pair<Breakdown, Boolean>?>(null) }
    val query = answer.query
    val filtered = query.exclude.isNotEmpty() || query.excludeCents > 0
    val direction = if (query.income) "收入" else "支出"
    val filter = when (query.sort) {
        Sort.ALL -> ""
        Sort.LARGEST -> " · 最大 ${query.limit} 笔"
        Sort.LATEST -> " · 最近 ${query.limit} 笔"
    }
    Column(Modifier.fillMaxWidth().background(C.surface, RoundedCornerShape(20.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("$direction$filter · ${query.period.label()}", fontSize = 12.sp, color = C.ink2)
        if (filtered) {
            val names = query.exclude.joinToString("、")
            val scope = if (query.excludeCents > 0) "$names ${money(query.excludeCents)}".trim() else names
            Text("排除条件 · $scope", color = C.ink2, fontSize = 12.sp)
        }
        if (answer.searches > 0) Text("已补查 ${answer.searches} 次相关名称和分类", fontSize = 12.sp, color = C.ink2)
        if (answer.groupings.isNotEmpty()) {
            val labels = answer.groupings.joinToString("、") {
                when (it) { "week" -> "每周"; "weekday" -> "星期"; else -> "分类" }
            }
            Text("已按${labels}分析", fontSize = 12.sp, color = C.ink2)
        }
        answer.results.forEach { result ->
            HorizontalDivider(color = C.lineSoft)
            val item = result.current
            AmountRow(item, filtered, onReview != null) { details = item to it }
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
                AmountRow(old, filtered, onReview != null) { details = old to it }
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
        if (answer.pendingReviews.isEmpty() && answer.insight.isNotBlank()) {
            HorizontalDivider(color = C.lineSoft)
            Text("AI 解读", color = C.accent, fontWeight = FontWeight.Medium, fontSize = 13.sp)
            Text(answer.insight, fontSize = 14.sp, lineHeight = 22.sp)
        }
        if (answer.notice.isNotEmpty()) Text(answer.notice, color = C.warn, fontSize = 13.sp)
        if (onReview != null) answer.pendingReviews.forEach { item ->
            val period = when {
                query.compare == null -> ""
                answer.results.any { it.previous === item } -> "对比期 · "
                else -> "本期 · "
            }
            HorizontalDivider(color = C.lineSoft)
            Text("$period${item.uncertain.size} 笔共 ${money(item.possible)}，算作${item.topic}吗？",
                fontWeight = FontWeight.Medium, fontSize = 15.sp, color = C.ink)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("默认只记住所选账单", fontSize = 12.sp, color = C.ink2, modifier = Modifier.weight(1f))
                TextButton(onClick = { details = item to true }) { Text("逐笔核对 ›") }
            }
            val includeMerchant = merchantOption(item, item.uncertain)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { onReview(item, emptySet(), false) }, modifier = Modifier.weight(1f)) {
                    Text("不计入")
                }
                Button(onClick = { onReview(item, item.uncertain.map { it.id }.toSet(), includeMerchant) },
                    modifier = Modifier.weight(1.65f)) {
                    Text(if (includeMerchant) "确认并应用规则" else "确认计入 ${item.uncertain.size} 笔")
                }
            }
        }
    }
    details?.let { (item, uncertain) ->
        val submit = onReview?.takeIf { uncertain && answer.pendingReviews.any { candidate -> candidate === item } }
        EntrySheet(item, uncertain, query.sort, submit) { details = null }
    }
}

@Composable
private fun AmountRow(item: Breakdown, filtered: Boolean, actionable: Boolean, show: (Boolean) -> Unit) {
    if (filtered) {
        val text = when {
            item.excluded.isEmpty() -> "未匹配排除条件，未扣减"
            else -> "已排除 ${item.excluded.size} 笔，共 ${money(item.excluded.sumOf { it.amountCents })}"
        }
        Text(text, color = C.ink2, fontSize = 13.sp)
    }
    Row(Modifier.fillMaxWidth().clickable(enabled = item.entries.isNotEmpty()) { show(false) }
        .padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(item.topic, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (item.entries.isNotEmpty()) Text("查看 ${item.entries.size} 笔明细 ›", color = C.accent, fontSize = 12.sp)
        }
        Text(when {
            item.entries.isNotEmpty() || item.excluded.isNotEmpty() || item.reviewed -> money(item.total)
            item.uncertain.isNotEmpty() -> if (actionable) "待你确认" else "未计入"
            else -> "没找到匹配账单"
        },
            color = C.ink, fontSize = if (item.entries.isEmpty()) 14.sp else 19.sp, style = tabular)
    }
    if (item.uncertain.isNotEmpty()) {
        val examples = item.uncertain.map { it.merchant.ifBlank { it.category } }.distinct()
        val names = examples.take(2).joinToString("、") + if (examples.size > 2) "等" else ""
        val reason = if (item.topic == "地铁") "仅凭扣款方无法区分地铁和其他出行方式。" else ""
        Text("相关商户 · $names", fontSize = 13.sp, color = C.ink2)
        if (reason.isNotEmpty()) Text(reason, fontSize = 13.sp, color = C.ink2)
        if (!actionable) {
            Text("${item.uncertain.size} 笔相关记录，共 ${money(item.possible)}，未计入 ›",
                Modifier.clickable { show(true) }.padding(vertical = 6.dp), color = C.warn, fontSize = 13.sp)
        }
    }
}

/** 换一批账单或更换商户时重新征求同意，不能默认扩大到未勾选的同商户记录。 */
@Composable
private fun merchantOption(item: Breakdown, selected: List<Tx>): Boolean {
    if (selected.isEmpty()) return false
    val merchant = selected.map { it.ruleMerchant() }.distinct().singleOrNull()
    if (merchant == null) {
        if (selected.size > 1) Text("逐笔核对时，可为单个商户设置标签规则。", color = C.ink2, fontSize = 12.sp)
        return false
    }
    if (item.uncertain.count { it.ruleMerchant() == merchant } != selected.size) {
        Text("选中该商户的全部候选后，可同时设置商户规则。", color = C.ink2, fontSize = 12.sp)
        return false
    }
    var checked by remember(item, merchant) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().toggleable(value = checked, onValueChange = { checked = it }).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(end = 10.dp))
        Column(Modifier.weight(1f)) {
            Text("同商户历史和未来支出也打标签", fontSize = 13.sp, color = C.ink)
            Text("「$merchant」全部支出 → ${item.topic}", fontSize = 12.sp, color = C.ink2,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    return checked
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntrySheet(
    item: Breakdown, uncertain: Boolean, sort: Sort,
    onReview: Review?, dismiss: () -> Unit
) {
    val entries = if (uncertain) item.uncertain else item.entries
    val selected = remember(item, uncertain) { mutableStateMapOf<Long, Long>() }
    val preview = uncertain && (onReview != null || sort == Sort.ALL)
    ModalBottomSheet(onDismissRequest = dismiss, containerColor = C.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding()) {
            Text(item.topic + if (uncertain) " · 待确认" else " · 查询明细", fontSize = 18.sp, fontWeight = FontWeight.Medium)
            Text(item.period.label(), fontSize = 12.sp, color = C.ink2)
            if (preview) {
                Text(if (onReview == null) "勾选后试算，不会改动原账单或回答。"
                    else "默认只给勾选的账单添加「${item.topic}」标签，原分类不变。", color = C.ink2, fontSize = 13.sp)
                Text(if (sort == Sort.ALL) "含所选 ${selected.size} 笔，共 ${money(item.total + selected.values.sum())}"
                    else "已选 ${selected.size} 笔，确认后重新排名",
                    color = C.accent, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                TextButton(onClick = {
                    if (selected.size == entries.size) selected.clear()
                    else entries.forEach { selected[it.id] = it.amountCents }
                }) { Text(if (selected.size == entries.size) "取消全选" else "全选") }
            } else if (uncertain) Text("用途不明确，这些账单未计入。", color = C.warn, fontSize = 13.sp)
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).padding(vertical = 12.dp)) {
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
            if (onReview != null) {
                val includeMerchant = merchantOption(item, entries.filter { it.id in selected })
                Button(
                    onClick = {
                        dismiss()
                        onReview(item, selected.keys.toSet(), includeMerchant)
                    },
                    enabled = selected.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                ) {
                    Text(when {
                        selected.isEmpty() -> "请先勾选账单"
                        includeMerchant -> "确认并应用商户规则"
                        else -> "确认计入所选 ${selected.size} 笔"
                    })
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
            if (tx.assistantTags.isNotEmpty() || tx.merchantTags.isNotEmpty()) Text(tx.tags().joinToString(" · "), color = C.accent, fontSize = 12.sp)
            Text("${TimeUtil.dayKey(tx.ts)} · ${tx.category}", fontSize = 12.sp, color = C.ink3)
        }
        Text(money(tx.amountCents), fontSize = 15.sp, style = tabular)
    }
}
