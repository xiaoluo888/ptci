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
    val internalTransfer: Boolean = false,
    /** time 来自截图上的交易时间（不是「现在」）。查重靠它区分同额不同笔 */
    val exactTime: Boolean = false
)

/** 已经记过的那一笔，用于「这笔记过了」的提示 */
data class DuplicateInfo(
    val cents: Long,
    val income: Boolean,
    val time: Long,
    val category: String
)

/** 悬浮卡片要显示什么。识别是异步的，所以「正在识别」和「识别失败」也得是独立状态。 */
sealed interface CardState {
    data object Loading : CardState
    data class Failed(val message: String, val needsCapture: Boolean = false) : CardState

    /** [previous] 非空表示这个身份账本里已经有了，进卡片先问一句要不要再记 */
    data class Ready(val draft: CardDraft, val previous: DuplicateInfo? = null) : CardState
}

private enum class Phase {
    Loading, Failed, Counting, Confirm, Saving, Done, Duplicate, Skipped, Transfer, Manual
}

@Composable
fun ConfirmCardHost(
    state: CardState,
    countdownMs: Int,
    onCommit: suspend (category: String, allowDuplicate: Boolean) -> Long,
    onUndo: suspend (id: Long) -> Unit,
    onEdit: () -> Unit,
    onManual: () -> Unit,
    onGrantCapture: () -> Unit,
    onClose: () -> Unit
) {
    val ready = state as? CardState.Ready
    val draft = ready?.draft
    val previous = ready?.previous
    var phase by remember {
        mutableStateOf(
            when (state) {
                CardState.Loading -> Phase.Loading
                is CardState.Failed -> Phase.Failed
                is CardState.Ready -> when {
                    state.previous != null -> Phase.Duplicate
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
    var forced by remember { mutableStateOf(false) }
    // 重复提示要读「上一笔…」再决定，用自动入账那个 2.5 秒根本来不及，单独放宽
    val totalMs = remember(previous) {
        if (previous != null) maxOf(countdownMs.toLong(), DUPLICATE_COUNTDOWN_MS)
        else countdownMs.toLong()
    }
    var secondsLeft by remember { mutableIntStateOf(ceil(totalMs / 1000.0).toInt().coerceAtLeast(1)) }
    val scope = rememberCoroutineScope()

    // 倒计时同时服务两件事：正常入账的「Xs 后自动记」，和重复提示的「Xs 后自动跳过」。
    // 重复提示超时一律不记——用户没表态就不替他做决定。
    LaunchedEffect(phase) {
        if (phase != Phase.Counting && phase != Phase.Duplicate) return@LaunchedEffect
        val total = totalMs.coerceAtLeast(600L)
        var elapsed = 0L
        while (elapsed < total) {
            delay(16L)
            elapsed += 16L
            progress = (1f - elapsed.toFloat() / total).coerceIn(0f, 1f)
            secondsLeft = ceil((total - elapsed) / 1000.0).toInt().coerceAtLeast(0)
        }
        phase = if (phase == Phase.Counting) Phase.Saving else Phase.Skipped
    }

    LaunchedEffect(phase) {
        when (phase) {
            Phase.Saving -> {
                val id = onCommit(category, forced)
                savedId = id
                phase = if (id > 0L) Phase.Done else Phase.Skipped
            }
            Phase.Done, Phase.Manual, Phase.Transfer -> {
                delay(3400L)
                onClose()
            }
            Phase.Skipped -> {
                delay(1400L)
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
                previous != null && phase != Phase.Done -> {
                    DuplicateBody(
                        draft = draft,
                        previous = previous,
                        secondsLeft = secondsLeft,
                        progress = progress,
                        onSkip = { scope.launch { onClose() } },
                        onForce = {
                            forced = true
                            phase = Phase.Saving
                        }
                    )
                }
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

/**
 * 重复提示。默认不记：倒计时走完就关掉。
 * 只有用户明确点「仍然记一笔」才真的再插一条——同额同店的两次消费是真实存在的，
 * 机器分不清，得让人来定。
 *
 * 悬浮球和相册识别共用这一段，两处提示长得一模一样。
 */
@Composable
internal fun DuplicateBody(
    draft: CardDraft,
    previous: DuplicateInfo,
    secondsLeft: Int,
    progress: Float,
    onSkip: () -> Unit,
    onForce: () -> Unit
) {
    val bar by animateFloatAsState(progress, tween(120), label = "dupBar")
    Column {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text("这笔已经记过了", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = C.warn)
                Spacer(Modifier.height(4.dp))
                Text(
                    "上一笔：" + (if (previous.income) "收入 " else "支出 ") +
                        Fmt.money(previous.cents) + " · " + previous.category +
                        " · " + TimeUtil.timeLabel(previous.time),
                    fontSize = 12.sp,
                    color = C.ink2
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "如果不是同一笔（比如同一天买了两次一样的东西），可以再记一条。",
                    fontSize = 11.5.sp,
                    color = C.ink3,
                    lineHeight = 17.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                (if (draft.income) "+" else "") + Fmt.money(draft.cents),
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                color = C.ink3,
                style = tabular
            )
        }
        Spacer(Modifier.height(12.dp))
        LinearProgressIndicator(
            progress = { bar },
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp),
            color = C.warn,
            trackColor = C.lineSoft,
            strokeCap = StrokeCap.Round
        )
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${secondsLeft}s 后跳过，不记录",
                fontSize = 11.sp,
                color = C.ink3,
                modifier = Modifier.weight(1f)
            )
            Text(
                "跳过",
                fontSize = 13.sp,
                color = C.ink2,
                modifier = Modifier
                    .clickable { onSkip() }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
            Spacer(Modifier.width(4.dp))
            Box(
                Modifier
                    .background(C.accent, RoundedCornerShape(9.dp))
                    .clickable { onForce() }
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Text(
                    "仍然记一笔",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = androidx.compose.ui.graphics.Color.White
                )
            }
        }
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

            Phase.Skipped -> Text("已跳过，这笔没有记录", fontSize = 12.sp, color = C.ink3)

            Phase.Loading, Phase.Failed, Phase.Duplicate, Phase.Transfer, Phase.Manual -> Unit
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

/**
 * 重复提示的最短停留时间。跟自动入账共用一个倒计时设置会让提示一闪而过，
 * 所以这里给一个下限，用户至少有时间读完「上一笔」再决定。
 */
internal const val DUPLICATE_COUNTDOWN_MS = 6000L
