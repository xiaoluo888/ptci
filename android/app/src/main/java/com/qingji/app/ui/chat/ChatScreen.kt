package com.qingji.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingji.app.App
import com.qingji.app.ai.LedgerAgent
import com.qingji.app.ui.theme.C

@Composable
internal fun ChatScreen(chat: ChatViewModel, onSettings: () -> Unit) {
    val model = remember { App.prefs.chatModel?.takeIf(App.prefs::hasKey) }
    val effort = remember(model) { model?.let(App.prefs::chatEffort) }
    val busy = chat.pending.isNotEmpty() || chat.savingTags
    val list = rememberLazyListState()
    val focus = LocalFocusManager.current
    var consent by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(false) }
    var needVoiceKey by remember { mutableStateOf(false) }

    fun submit(text: String = chat.draft) {
        if (text.isBlank() || busy) return
        focus.clearFocus()
        chat.draft = text.trim()
        when {
            chat.turns.lastOrNull()?.let { it.confirmsAll(text) || it.declinesAll(text) } == true -> chat.send(null)
            model != null && chat.authorized != model -> consent = true
            else -> chat.send(model)
        }
    }

    // 查询结果可能比解读早几十秒返回。卡片首次出现时滚动一次，后续流式文字不打断阅读。
    LaunchedEffect(chat.turns, chat.pending, chat.error, chat.partial != null) {
        if (busy || chat.turns.isNotEmpty() || chat.error.isNotEmpty()) {
            val showActions = chat.turns.lastOrNull()?.pendingReviews?.isNotEmpty() == true
            list.scrollToItem(if (busy || showActions || chat.error.isNotEmpty()) chat.turns.size else chat.turns.lastIndex)
        }
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(enabled = !busy, onClick = onSettings)) {
                Text("AI 助手", fontSize = 22.sp, fontWeight = FontWeight.Medium)
                val label = when {
                    model == null -> "本地查账 · 配置模型"
                    effort == null -> "${model.supplierTitle} · ${model.title}"
                    model.thinking -> model.title
                    else -> "${model.title} · ${effort.title}"
                }
                Text("$label ▾", color = C.accent, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { history = true }, enabled = !busy) {
                Icon(Icons.Rounded.History, "最近对话")
            }
            IconButton(onClick = { chat.switchTo() }, enabled = !busy) {
                Icon(Icons.Rounded.Add, "新对话")
            }
            IconButton(onClick = onSettings, enabled = !busy) {
                Icon(Icons.Rounded.Tune, "对话与语音模型")
            }
        }

        LazyColumn(
            state = list, modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (chat.turns.isEmpty() && !busy && chat.error.isBlank()) item {
                Welcome(model != null) { submit(it) }
            }
            items(chat.turns) { answer ->
                Question(answer.question)
                if (!busy && answer === chat.turns.lastOrNull() && answer.pendingReviews.isNotEmpty()) {
                    AnswerCard(answer) { item, selected, byMerchant ->
                        focus.clearFocus()
                        chat.review(answer, item, selected, includeMerchant = byMerchant)
                    }
                } else AnswerCard(answer)
            }
            item {
                when {
                    chat.savingTags -> Text("正在保存标签…", color = C.ink2)
                    busy -> {
                        Question(chat.pending)
                        chat.partial?.let { AnswerCard(it) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(when {
                                chat.partial == null && model != null -> "正在分析问题…"
                                chat.partial == null -> "正在查询账本…"
                                chat.partial?.searching == true -> "正在补查相关商户和分类…"
                                chat.partial?.pendingReviews?.isNotEmpty() == true -> "正在整理待核对的账单…"
                                else -> "正在解读统计…"
                            }, color = C.ink2)
                        }
                    }
                    chat.error.isNotBlank() -> {
                        Text(chat.error, color = C.warn, fontSize = 14.sp)
                        if (model == null) TextButton(onClick = onSettings) { Text("配置模型") }
                    }
                    chat.turns.isNotEmpty() -> Row(
                        Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("上个月呢？", "和上月同期比", "最贵的三笔").forEach {
                            SuggestionChip(onClick = { submit(it) }, label = { Text(it, color = C.accent) })
                        }
                    }
                }
            }
        }

        OutlinedTextField(
            value = chat.draft, onValueChange = { chat.draft = it.take(1000) },
            enabled = !busy, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            shape = RoundedCornerShape(24.dp), maxLines = 4,
            placeholder = { Text(if (busy) "正在分析…" else "问问你的账本…") },
            leadingIcon = {
                if (!busy) VoiceControl(
                    onText = { chat.draft = (chat.draft + it).take(1000) },
                    onSettings = { needVoiceKey = true }
                )
            },
            trailingIcon = {
                IconButton(onClick = { if (busy) chat.stop() else submit() }, enabled = !chat.savingTags && (busy || chat.draft.isNotBlank())) {
                    Icon(if (busy) Icons.Rounded.StopCircle else Icons.Rounded.ArrowCircleUp,
                        if (busy) "停止" else "发送", Modifier.size(32.dp),
                        tint = if (busy || chat.draft.isNotBlank()) C.accent else C.ink3)
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { submit() })
        )
    }
    if (needVoiceKey) AlertDialog(
        onDismissRequest = { needVoiceKey = false },
        title = { Text("配置语音输入") },
        text = { Text("语音转文字需要阿里云百炼 API Key。文字对话可单独选择 DeepSeek 或其他模型。") },
        confirmButton = { TextButton(onClick = onSettings) { Text("去配置") } },
        dismissButton = { TextButton(onClick = { needVoiceKey = false }) { Text("取消") } }
    )
    if (consent && model != null) AlertDialog(
        onDismissRequest = { consent = false },
        title = { Text("使用${model.supplierTitle}分析？") },
        text = { Text("本次使用期间，提问、上轮查询条件和统计汇总会发给${model.supplierTitle}，查不到时可继续补查，每次提问最多请求四次，可能产生费用。原始流水留在手机。\n\n也可以只在本机查询常见问题。") },
        confirmButton = {
            TextButton(onClick = { consent = false; chat.authorized = model; chat.send(model) }) { Text("同意并发送") }
        },
        dismissButton = { TextButton(onClick = { consent = false; chat.send(null) }) { Text("仅本地查询") } }
    )
    if (history) AlertDialog(
        onDismissRequest = { history = false }, title = { Text("最近对话") },
        text = {
            Column {
                Text("只在本次使用期间保留。明细为查询时的快照，账单变动后请重新提问。", fontSize = 13.sp, color = C.ink2)
                chat.history.forEachIndexed { i, session ->
                    TextButton(onClick = { chat.switchTo(i); history = false }) {
                        Text(session.first().question, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { history = false }) { Text("关闭") } },
        dismissButton = { TextButton(onClick = { chat.clear(); history = false }) { Text("清空全部对话", color = C.warn) } }
    )
}

@Composable
private fun Welcome(online: Boolean, onSelect: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(58.dp).background(C.accentSoft, CircleShape).padding(14.dp), tint = C.accent)
        Spacer(Modifier.height(14.dp))
        Text("今天想了解什么？", fontWeight = FontWeight.Medium, fontSize = 22.sp)
        Text(if (online) "问金额、看明细，也可以接着追问" else "试试本地查账，配置模型后可以自由提问", fontSize = 13.sp, color = C.ink2)
        Spacer(Modifier.height(24.dp))
        val icons = listOf(Icons.Rounded.ShoppingBasket, Icons.Rounded.DonutLarge, Icons.AutoMirrored.Rounded.TrendingUp, Icons.Rounded.Leaderboard, Icons.Rounded.Subway)
        LedgerAgent.suggestions.forEachIndexed { i, text ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp).background(C.surface, RoundedCornerShape(16.dp))
                .clickable { onSelect(text) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icons[i], null, Modifier.size(20.dp), tint = C.accent)
                Text(text, Modifier.weight(1f).padding(horizontal = 12.dp), fontSize = 14.sp)
                Icon(Icons.Rounded.NorthWest, null, Modifier.size(15.dp), tint = C.ink3)
            }
        }
    }
}

@Composable
private fun Question(text: String) {
    Row(Modifier.fillMaxWidth().padding(start = 28.dp, bottom = 12.dp), horizontalArrangement = Arrangement.End) {
        Text(text, Modifier.background(C.accentSoft, RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp)).padding(14.dp, 10.dp),
            color = C.accent)
    }
}
