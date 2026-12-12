package com.qingji.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingji.app.App
import com.qingji.app.data.Tx
import com.qingji.app.parse.CategoryRules
import com.qingji.app.ui.theme.C
import com.qingji.app.ui.theme.categoryColor
import com.qingji.app.ui.theme.tabular
import com.qingji.app.util.Fmt
import com.qingji.app.util.TimeUtil
import kotlinx.coroutines.launch

private val AMOUNT_RE = Regex("^\\d{0,7}(\\.\\d{0,2})?$")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSheet(seed: DraftSeed?, edit: Tx? = null, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current

    val seedCents = edit?.amountCents ?: seed?.cents
    var amount by remember {
        mutableStateOf(seedCents?.let { String.format(java.util.Locale.CHINA, "%.2f", it / 100.0) } ?: "")
    }
    var merchant by remember { mutableStateOf(edit?.merchant ?: seed?.merchant.orEmpty()) }
    var income by remember { mutableStateOf(edit?.income ?: seed?.income ?: false) }
    var category by remember {
        mutableStateOf(edit?.category ?: seed?.category ?: if (income) "其他" else "餐饮")
    }
    // 记账日期。默认今天；编辑时沿用原来那笔的日期。
    // 只改日期，钟点在保存时沿用原记录（新增时用当前时间）。
    var dateTs by remember { mutableStateOf(edit?.ts ?: seed?.time ?: System.currentTimeMillis()) }
    var showDatePicker by remember { mutableStateOf(false) }

    val cents = Fmt.parseYuan(amount) ?: 0L
    val canSave = cents > 0

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        containerColor = C.surface,
        dragHandle = null
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp)
                .padding(top = 22.dp)
                .navigationBarsPadding()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        edit != null -> "改这一笔"
                        seed != null -> "修改这一笔"
                        else -> "记一笔"
                    },
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = C.ink,
                    modifier = Modifier.weight(1f)
                )
                DirectionToggle(income) { v ->
                    income = v
                    // 收入/支出各有一套分类，切过去时原来的类别可能不存在了
                    if (category !in CategoryRules.categories(v)) category = "其他"
                }
            }
            Spacer(Modifier.height(20.dp))

            Row(verticalAlignment = Alignment.Bottom) {
                Text("¥", fontSize = 22.sp, color = C.ink, modifier = Modifier.padding(bottom = 6.dp))
                Spacer(Modifier.width(3.dp))
                BasicTextField(
                    value = amount,
                    onValueChange = { if (it.isEmpty() || AMOUNT_RE.matches(it)) amount = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Medium,
                        color = C.ink,
                        letterSpacing = (-0.8).sp,
                        fontFeatureSettings = "tnum"
                    ),
                    cursorBrush = SolidColor(C.accent),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        if (amount.isEmpty()) {
                            Text(
                                "0.00",
                                fontSize = 36.sp,
                                fontWeight = FontWeight.Medium,
                                color = C.ink3,
                                style = tabular
                            )
                        }
                        inner()
                    }
                )
            }

            Spacer(Modifier.height(16.dp))

            Row(
                Modifier
                    .fillMaxWidth()
                    .background(C.lineSoft, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicTextField(
                    value = merchant,
                    onValueChange = { merchant = it.take(24) },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 14.sp, color = C.ink),
                    cursorBrush = SolidColor(C.accent),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        if (merchant.isEmpty()) {
                            Text("商户或备注，可留空", fontSize = 14.sp, color = C.ink3)
                        }
                        inner()
                    }
                )
            }

            Spacer(Modifier.height(10.dp))

            Row(
                Modifier
                    .fillMaxWidth()
                    .background(C.lineSoft, RoundedCornerShape(12.dp))
                    .clickable { showDatePicker = true }
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Rounded.CalendarToday,
                    contentDescription = null,
                    tint = C.ink3,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text("日期", fontSize = 14.sp, color = C.ink2)
                Spacer(Modifier.weight(1f))
                Text(
                    TimeUtil.dateChip(dateTs),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = C.ink
                )
            }

            Spacer(Modifier.height(18.dp))

            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CategoryRules.categories(income).forEach { name ->
                    val on = name == category
                    Row(
                        Modifier
                            .background(
                                if (on) categoryColor(name).copy(alpha = 0.16f) else C.lineSoft,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable { category = name }
                            .padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .height(6.dp)
                                .width(6.dp)
                                .background(categoryColor(name), RoundedCornerShape(3.dp))
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            name,
                            fontSize = 12.5.sp,
                            color = if (on) C.ink else C.ink2,
                            fontWeight = if (on) FontWeight.Medium else FontWeight.Normal
                        )
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            Box(
                Modifier
                    .fillMaxWidth()
                    .background(
                        if (canSave) C.accent else C.line,
                        RoundedCornerShape(14.dp)
                    )
                    .clickable(enabled = canSave) {
                        if (merchant.isNotBlank()) App.prefs.learnCategory(merchant, category)
                        scope.launch {
                            if (edit != null) {
                                App.repo.update(
                                    edit.copy(
                                        amountCents = cents,
                                        income = income,
                                        merchant = merchant.trim(),
                                        category = category,
                                        // 日期可能被改过，钟点保留原记录的
                                        ts = TimeUtil.withDate(dateTs, edit.ts)
                                    )
                                )
                            } else {
                                // 识别出来的草稿带着交易身份（fingerprint），落库时一起写进去，
                                // 下次再识别到同一笔才查得出来。手动记的一律不带身份、不查重。
                                val id = App.repo.add(
                                    Tx(
                                        amountCents = cents,
                                        income = income,
                                        merchant = merchant.trim(),
                                        category = category,
                                        source = if (seed != null) "截图" else "手动",
                                        // 识别出来的时间连钟点都是真的，用户没改日期就原样保留
                                        ts = TimeUtil.withDate(
                                            dateTs,
                                            seed?.time ?: System.currentTimeMillis()
                                        ),
                                        fingerprint = seed?.fingerprint.orEmpty(),
                                        auto = false
                                    ),
                                    allowDuplicate = seed?.allowDuplicate == true
                                )
                                // 查重兜住了（比如弹窗期间又存进来一笔），别默默吞掉
                                if (id < 0L) {
                                    android.widget.Toast.makeText(
                                        ctx,
                                        "这笔已经记过了，没有保存",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                    onDismiss()
                                    return@launch
                                }
                            }
                            onDismiss()
                        }
                    }
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "保存",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (canSave) androidx.compose.ui.graphics.Color.White else C.ink3
                )
            }

            if (edit != null) {
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            scope.launch {
                                App.repo.remove(edit.id)
                                onDismiss()
                            }
                        }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("删除这一笔", fontSize = 13.sp, color = C.warn)
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showDatePicker) {
        TxDatePicker(
            initial = dateTs,
            onDismiss = { showDatePicker = false },
            onPick = {
                dateTs = it
                showDatePicker = false
            }
        )
    }
}

/**
 * 只选日期，不选钟点。未来日期不允许选——记账记的是已经发生的钱，
 * 混进未来日期会让「本月支出」这类统计出现不该有的数字。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TxDatePicker(initial: Long, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val todayUtc = TimeUtil.toPickerMillis(System.currentTimeMillis())
    val state = rememberDatePickerState(
        initialSelectedDateMillis = TimeUtil.toPickerMillis(initial),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= todayUtc
        }
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let { onPick(TimeUtil.fromPickerMillis(it)) }
                        ?: onDismiss()
                }
            ) { Text("确定", color = C.accent) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = C.ink2) }
        }
    ) {
        DatePicker(state = state, showModeToggle = false)
    }
}

/** 支出 / 收入 切换。手动记账默认支出，和过去的习惯保持一致 */
@Composable
private fun DirectionToggle(income: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .background(C.lineSoft, RoundedCornerShape(10.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        TogglePill("支出", on = !income) { onChange(false) }
        TogglePill("收入", on = income) { onChange(true) }
    }
}

@Composable
private fun TogglePill(text: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .background(
                if (on) C.surface else androidx.compose.ui.graphics.Color.Transparent,
                RoundedCornerShape(8.dp)
            )
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 5.dp)
    ) {
        Text(
            text,
            fontSize = 12.5.sp,
            color = if (on) C.ink else C.ink3,
            fontWeight = if (on) FontWeight.Medium else FontWeight.Normal
        )
    }
}
