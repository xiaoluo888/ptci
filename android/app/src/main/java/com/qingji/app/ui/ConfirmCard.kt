package com.qingji.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingji.app.parse.CategoryRules
import com.qingji.app.ui.theme.C
import com.qingji.app.ui.theme.categoryColor
import com.qingji.app.ui.theme.tabular
import com.qingji.app.util.Fmt
import com.qingji.app.util.TimeUtil
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil

data class CardDraft(
    val cents: Long,
    val income: Boolean,
    val merchant: String,
    val category: String,
    val source: String,
    val confidence: Int,
    val time: Long,
    val raw: String = "",
    /** 本人账户之间的划转：只提示，不入账 */
    val internalTransfer: Boolean = false
)

/** 悬浮卡片要显示什么。识别是异步的，所以「正在识别」和「识别失败」也得是独立状态。 */
sealed interface CardState {
    data object Loading : CardState
    data class Failed(val message: String, val needsCapture: Boolean = false) : CardState
    data class Ready(val draft: CardDraft) : CardState
}

private enum class Phase { Loading, Failed, Counting, Confirm, Saving, Done, Duplicate, Transfer, Manual }

@Composable
fun ConfirmCardHost(
    state: CardState,
    countdownMs: Int,
    onCommit: suspend (category: String) -> Long,
    onUndo: suspend (id: Long) -> Unit,
    onEdit: () -> Unit,
    onManual: () -> Unit,
    onGrantCapture: () -> Unit,
    onClose: () -> Unit
) {
    val draft = (state as? CardState.Ready)?.draft
    var phase by remember {
        mutableStateOf(
            when (state) {
                CardState.Loading -> Phase.Loading
                is CardState.Failed -> Phase.Failed
                is CardState.Ready -> when {
                    state.draft.internalTransfer -> Phase.Transfer
                    state.draft.confidence < 55 -> Phase.Confirm
                    else -> Phase.Counting
                }
            }
        )
    }
    var category by remember { mutableStateOf(draft?.category ?: "其他") }
    var progress by remember { mutableFloatStateOf(1f) }
    var savedId by remember { mutableLongStateOf(-1L) }
    var secondsLeft by remember { mutableIntStateOf(ceil(countdownMs / 1000.0).toInt().coerceAtLeast(1)) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(phase) {
        if (phase != Phase.Counting) return@LaunchedEffect
        val total = countdownMs.toLong().coerceAtLeast(600L)
        var elapsed = 0L
        while (elapsed < total) {
            delay(16L)
            elapsed += 16L
            progress = (1f - elapsed.toFloat() / total).coerceIn(0f, 1f)
            secondsLeft = ceil((total - elapsed) / 1000.0).toInt().coerceAtLeast(0)
        }
        phase = Phase.Saving
    }

    LaunchedEffect(phase) {
        when (phase) {
            Phase.Saving -> {
                val id = onCommit(category)
                savedId = id
                phase = if (id <= 0L) Phase.Duplicate else Phase.Done
            }
            Phase.Done, Phase.Duplicate, Phase.Manual, Phase.Transfer -> {
                delay(3400L)
                onClose()
            }
            // 失败卡片不自动关：用户多半要照着提示去授权或手动记
            else -> Unit
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = 22.dp, top = 8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(C.surface, RoundedCornerShape(22.dp))
                .border(0.5.dp, C.line, RoundedCornerShape(22.dp))
                .padding(16.dp)
        ) {
            when {
                state is CardState.Loading -> LoadingBody()
                state is CardState.Failed -> FailedBody(state, onManual, onGrantCapture) {
                    scope.launch { onClose() }
                }
                draft == null -> ManualBody(onManual)
                draft.internalTransfer -> TransferBody(draft) { scope.launch { onClose() } }
                else -> {
                    Header(draft, category, modifier = Modifier.fillMaxWidth()) {
                        scope.launch { onClose() }
                    }
                    Spacer(Modifier.height(10.dp))
                    Chips(
                        selected = category,
                        income = draft.income,
                        enabled = phase == Phase.Counting || phase == Phase.Confirm,
                        onSelect = { category = it }
                    )
                    Spacer(Modifier.height(14.dp))
                    BottomBar(
                        phase = phase,
                        progress = progress,
                        secondsLeft = secondsLeft,
                        onConfirm = { phase = Phase.Saving },
                        onUndo = {
                            val id = savedId
                            scope.launch {
                                if (id > 0L) onUndo(id)
                                onClose()
                            }
                        },
                        onEdit = onEdit,
                        onCancel = { scope.launch { onClose() } }
                    )
                }
            }
        }
    }
}

@Composable
private fun LoadingBody() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("正在识别截图", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = C.ink)
        Spacer(Modifier.weight(1f))
        Text("通常 2–5 秒", fontSize = 11.sp, color = C.ink3)
    }
    Spacer(Modifier.height(10.dp))
    LinearProgressIndicator(
        modifier = Modifier
            .fillMaxWidth()
            .height(3.dp),
        color = C.accent,
        trackColor = C.lineSoft,
        strokeCap = StrokeCap.Round
    )
}

@Composable
private fun FailedBody(
    state: CardState.Failed,
    onManual: () -> Unit,
    onGrantCapture: () -> Unit,
    onClose: () -> Unit
) {
    Row(verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text("这笔没认出来", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = C.ink)
            Spacer(Modifier.height(4.dp))
            Text(state.message, fontSize = 12.sp, color = C.ink3, lineHeight = 18.sp)
        }
        Icon(
            Icons.Rounded.Close,
            null,
            tint = C.ink3,
            modifier = Modifier
                .size(18.dp)
                .clickable { onClose() }
        )
    }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.needsCapture) {
            Box(
                Modifier
                    .background(C.accent, RoundedCornerShape(11.dp))
                    .clickable { onGrantCapture() }
                    .padding(horizontal = 14.dp, vertical = 9.dp)
            ) {
                Text("去授权截屏", fontSize = 13.sp, color = androidx.compose.ui.graphics.Color.White)
            }
        }
        Box(
            Modifier
                .background(C.lineSoft, RoundedCornerShape(11.dp))
                .clickable { onManual() }
                .padding(horizontal = 14.dp, vertical = 9.dp)
        ) {
            Text("手动记一笔", fontSize = 13.sp, color = C.ink)
        }
    }
}

@Composable
private fun TransferBody(draft: CardDraft, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text("本人账户划转", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = C.ink)
            Spacer(Modifier.height(4.dp))
            Text(
                if (draft.cents > 0) {
                    "识别为本人账户之间划转 ${Fmt.money(draft.cents)}，没有计入收支。"
                } else {
                    "识别为本人账户之间划转，没有计入收支。"
                },
                fontSize = 12.sp,
                color = C.ink3,
                lineHeight = 18.sp
            )
        }
        Text(
            "知道了",
            fontSize = 13.sp,
            color = C.accent,
            modifier = Modifier
                .clickable { onClose() }
                .padding(horizontal = 4.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun Header(draft: CardDraft, category: String, modifier: Modifier = Modifier, onClose: () -> Unit) {
    Row(modifier, verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .padding(top = 6.dp)
                .size(9.dp)
                .background(categoryColor(category), CircleShape)
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = draft.merchant.ifBlank { draft.source },
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = C.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = (if (draft.income) "收入" else "支出") +
                    " · ${category} · ${draft.source} · ${TimeUtil.timeLabel(draft.time)}",
                fontSize = 11.sp,
                color = C.ink3
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = (if (draft.income) "+" else "") + Fmt.money(draft.cents),
            fontSize = 21.sp,
            fontWeight = FontWeight.Medium,
            color = if (draft.income) C.income else C.ink,
            style = tabular,
            letterSpacing = (-0.5).sp
        )
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier
                .size(22.dp)
                .clickable { onClose() },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Close, null, tint = C.ink3, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun Chips(selected: String, income: Boolean, enabled: Boolean, onSelect: (String) -> Unit) {
    Row(
        Modifier
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        CategoryRules.categories(income).forEach { name ->
            val on = name == selected
            Box(
                Modifier
                    .background(
                        if (on) C.accentSoft else C.lineSoft,
                        RoundedCornerShape(9.dp)
                    )
                    .clickable(enabled = enabled) { onSelect(name) }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    name,
                    fontSize = 12.sp,
                    color = if (on) C.accent else C.ink2,
                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal
                )
            }
        }
    }
}

@Composable
private fun BottomBar(
    phase: Phase,
    progress: Float,
    secondsLeft: Int,
    onConfirm: () -> Unit,
    onUndo: () -> Unit,
    onEdit: () -> Unit,
    onCancel: () -> Unit
) {
    val bar by animateFloatAsState(progress, tween(120), label = "bar")

    Column {
        when (phase) {
            Phase.Counting, Phase.Saving -> {
                LinearProgressIndicator(
                    progress = { bar },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = C.accent,
                    trackColor = C.lineSoft,
                    strokeCap = StrokeCap.Round
                )
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (phase == Phase.Saving) "入账中" else "${secondsLeft}s 后自动入账",
                        fontSize = 11.sp,
                        color = C.ink3,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "修改",
                        fontSize = 13.sp,
                        color = C.ink2,
                        modifier = Modifier
                            .clickable { onEdit() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    Text(
                        "取消",
                        fontSize = 13.sp,
                        color = C.ink2,
                        modifier = Modifier
                            .clickable { onCancel() }
                            .padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp)
                    )
                }
            }

            Phase.Confirm -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "金额不太确定，确认一下",
                        fontSize = 11.sp,
                        color = C.warn,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "取消",
                        fontSize = 13.sp,
                        color = C.ink2,
                        modifier = Modifier
                            .clickable { onCancel() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    Box(
                        Modifier
                            .background(C.accent, RoundedCornerShape(9.dp))
                            .clickable { onConfirm() }
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text(
                            "保存",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = androidx.compose.ui.graphics.Color.White
                        )
                    }
                }
            }

            Phase.Done -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.Check, null,
                        tint = C.income,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("已记入账本", fontSize = 12.sp, color = C.income, modifier = Modifier.weight(1f))
                    Text(
                        "撤销",
                        fontSize = 13.sp,
                        color = C.accent,
                        modifier = Modifier
                            .clickable { onUndo() }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }

            Phase.Duplicate -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "这笔 5 分钟内已经记过了",
                        fontSize = 12.sp,
                        color = C.ink2,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "知道了",
                        fontSize = 13.sp,
                        color = C.ink2,
                        modifier = Modifier
                            .clickable { onCancel() }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }

            Phase.Loading, Phase.Failed, Phase.Transfer, Phase.Manual -> Unit
        }
    }
}

@Composable
private fun ManualBody(onManual: () -> Unit) {
    Column {
        Text("没认出金额", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = C.ink)
        Spacer(Modifier.height(4.dp))
        Text(
            "这页上找不到可用的金额，可能被 App 挡住了。可以手动记一笔。",
            fontSize = 12.sp,
            color = C.ink3,
            lineHeight = 18.sp
        )
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier
                .background(C.accent, RoundedCornerShape(11.dp))
                .clickable { onManual() }
                .padding(horizontal = 16.dp, vertical = 9.dp)
        ) {
            Text("手动记一笔", fontSize = 13.sp, color = androidx.compose.ui.graphics.Color.White)
        }
    }
}
