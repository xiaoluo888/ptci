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
import androidx.compose.material3.AlertDialog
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
import com.qingji.app.data.Dedup
import com.qingji.app.data.Tx
import com.qingji.app.parse.CategoryRules
import com.qingji.app.ui.theme.C
import com.qingji.app.ui.theme.categoryColor
import com.qingji.app.ui.theme.tabular
import com.qingji.app.util.Fmt
import com.qingji.app.util.TimeUtil
import kotlinx.coroutines.launch

private val AMOUNT_RE = Regex("^\\d{0,7}(\\.\\d{0,2})?$")

internal sealed interface EntrySheet {
    val original: Tx?
    data object Manual : EntrySheet { override val original: Tx? = null }
    class Prefilled(override val original: Tx, val allowDuplicate: Boolean = false) : EntrySheet
    class Edit(override val original: Tx) : EntrySheet
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddSheet(entry: EntrySheet, onDuplicate: (Tx, Tx) -> Unit, onDismiss: () -> Unit) {
    val original = entry.original
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }

    var confirmDelete by remember { mutableStateOf(false) }
    val state = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !saving }
    )

    val seedCents = original?.amountCents
    var amount by remember {
        mutableStateOf(seedCents?.let { String.format(java.util.Locale.CHINA, "%.2f", it / 100.0) } ?: "")
    }
    var merchant by remember { mutableStateOf(original?.merchant.orEmpty()) }
    var tags by remember { mutableStateOf(original?.manualTags().orEmpty()) }
    var income by remember { mutableStateOf(original?.income ?: false) }
    var category by remember {
        mutableStateOf(original?.category ?: if (income) "其他" else "餐饮")
    }
    // 记账日期。默认今天；编辑时沿用原来那笔的日期。
    // 只改日期，钟点在保存时沿用原记录（新增时用当前时间）。
    var dateTs by remember { mutableStateOf(original?.ts ?: System.currentTimeMillis()) }
    var showDatePicker by remember { mutableStateOf(false) }

    val cents = Fmt.parseYuan(amount) ?: 0L
    val canSave = cents > 0 && !saving

    ModalBottomSheet(
        onDismissRequest = { if (!saving) onDismiss() },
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
                    when (entry) {
                        is EntrySheet.Edit -> "编辑账单"
                        is EntrySheet.Prefilled -> "确认账单"
                        EntrySheet.Manual -> "新增账单"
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

            if (entry is EntrySheet.Edit && !income && entry.original.merchantTags.isNotEmpty()) {
                Text("商户标签 · " + entry.original.merchantTags.replace("\n", "、") + "（在设置里管理）",
                    fontSize = 12.sp, color = C.ink2, modifier = Modifier.padding(top = 8.dp))
            }
            if (entry is EntrySheet.Edit && tags.isNotEmpty() && !income) {
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("查账标签", fontSize = 13.sp, color = C.ink2)
                    tags.forEach { tag ->
                        TextButton(onClick = { tags = tags - tag }, enabled = !saving) {
                            Text("$tag  ×", color = C.accent, fontSize = 13.sp)
                        }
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
                        if (saving) return@clickable
                        saving = true
                        scope.launch {
                            val values = (original ?: Tx(amountCents = cents, source = "手动", auto = false)).copy(
                                amountCents = cents,
                                income = income,
                                merchant = merchant.trim(),
                                assistantTags = if (income || entry !is EntrySheet.Edit) "" else tags.joinToString("\n"),
                                category = category,
                                ts = TimeUtil.withDate(dateTs, original?.ts ?: System.currentTimeMillis())
                            )
                            val tx = if (original == null) values else Dedup.afterEdit(original, values)
                            if (entry is EntrySheet.Edit) {
                                App.repo.update(tx)
                            } else {
                                val approved = entry is EntrySheet.Prefilled && entry.allowDuplicate &&
                                    entry.original.fingerprint == tx.fingerprint
                                App.repo.add(tx, allowDuplicate = approved) { previous ->
                                    onDuplicate(tx, previous)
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

            if (entry is EntrySheet.Edit) {
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !saving) { confirmDelete = true }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("删除这一笔", fontSize = 13.sp, color = C.warn)
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmDelete && entry is EntrySheet.Edit) {
        val tx = entry.original
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除这笔账单？") },
            text = {
                Text("${TimeUtil.dateChip(tx.ts)} · ${tx.merchant.ifBlank { tx.category }} · ${Fmt.money(tx.amountCents)} 元\n删除后无法恢复。")
            },
            confirmButton = {
                TextButton(onClick = {
                    if (saving) return@TextButton
                    saving = true
                    confirmDelete = false
                    scope.launch {
                        App.repo.remove(tx.id)
                        onDismiss()
                    }
                }) { Text("删除", color = C.warn) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
            containerColor = C.surface
        )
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
