package com.qingji.app.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.qingji.app.App
import com.qingji.app.BuildConfig
import com.qingji.app.service.BubbleService
import com.qingji.app.ui.theme.C
import com.qingji.app.util.Perm
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    perms: PermState,
    onManageApps: () -> Unit,
    onConfigureChat: () -> Unit,
    onClearChat: () -> Unit,
    onConfigureVision: () -> Unit,
    onCheckUpdate: (() -> Unit)? = null,
    onShowWhatsNew: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var bubbleOn by remember { mutableStateOf(App.prefs.bubbleOn) }
    var onlyPay by remember { mutableStateOf(App.prefs.onlyPayApps) }
    var notifyOn by remember { mutableStateOf(App.prefs.notifyOn) }
    var countdown by remember { mutableFloatStateOf(App.prefs.countdownMs.toFloat().coerceIn(1000f, 10000f)) }
    var confirmClear by remember { mutableStateOf(false) }

    var visionOn by remember { mutableStateOf(App.prefs.visionOn) }
    val model = App.prefs.visionModel

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp)
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp)) {
            Text("设置", fontSize = 22.sp, fontWeight = FontWeight.Medium, color = C.ink)
            Spacer(Modifier.height(4.dp))
            Text("账本保存在本机，截图识别由你选择的模型服务商提供。", fontSize = 12.sp, color = C.ink3)
        }

        SectionTitle("识别")
        SettingsCard {
            SwitchRow(
                "悬浮球截图识别",
                "点球时优先识别截图，关闭后改用读屏文字",
                visionOn
            ) { enabled ->
                visionOn = enabled
                App.prefs.visionOn = enabled
            }
            SettingsDivider()
            val keyStatus = if (App.prefs.hasKey(model)) "" else " · 未填写 API Key"
            LinkRow(
                title = "识别模型",
                desc = if (model == null) "未选择服务商 · 截图识别已暂停"
                    else "${model.supplierTitle} · ${model.title}$keyStatus",
                onClick = onConfigureVision
            )
        }

        SectionTitle("权限")
        SettingsCard {
            PermRow(
                title = "悬浮窗",
                desc = if (perms.overlay) "允许显示悬浮球，部分支付页面可能会临时隐藏它" else "点这里允许轻记显示悬浮球",
                ok = perms.overlay
            ) { Perm.openOverlaySettings(ctx) }
            SettingsDivider()
            PermRow(
                title = "无障碍服务",
                desc = if (perms.accessibility) {
                    "已开启，点悬浮球可以直接截一张图或读取文字"
                } else {
                    "点悬浮球识别需要开启。也可以用系统截图，再从分享菜单发给轻记"
                },
                ok = perms.accessibility,
                optional = true
            ) { Perm.openAccessibilitySettings(ctx) }
            SettingsDivider()
            PermRow(
                title = "通知使用权",
                desc = if (perms.notifyListener) "已授权，可在下方设置是否读取支付通知" else "可选，授权后才能识别支付通知",
                ok = perms.notifyListener,
                optional = true
            ) { Perm.openNotificationListenerSettings(ctx) }
        }

        SectionTitle("悬浮球")
        SettingsCard {
            SwitchRow(
                "显示悬浮球", "关闭后仍可分享截图或手动记账", bubbleOn,
                pending = bubbleOn && !perms.overlay,
                onAuthorize = { Perm.openOverlaySettings(ctx) }
            ) { enabled ->
                bubbleOn = enabled
                App.prefs.bubbleOn = enabled
                BubbleService.sync(ctx)
                if (enabled && !perms.overlay) Perm.openOverlaySettings(ctx)
            }
            SettingsDivider()
            SwitchRow("只在清单里的应用出现", "关闭后也会在清单外的应用中显示", onlyPay) { v ->
                onlyPay = v
                App.prefs.onlyPayApps = v
                BubbleService.refresh()
            }
            if (onlyPay) {
                SettingsDivider()
                LinkRow(
                    title = "管理应用列表",
                    desc = "已选 ${App.prefs.watchedPackages.size} 个应用，球只在它们里出现",
                    onClick = onManageApps
                )
            }
            SettingsDivider()
            BubbleSlider("大小", App.prefs.ballSizeDp, " dp", 42f..72f) {
                App.prefs.ballSizeDp = it
            }
            SettingsDivider()
            BubbleSlider("透明度", App.prefs.ballAlpha, "%", 30f..100f) {
                App.prefs.ballAlpha = it
            }
        }

        SectionTitle("自动记账")
        SettingsCard {
            SwitchRow(
                "读取支付通知", "识别应用清单里的支付通知", notifyOn,
                pending = notifyOn && !perms.notifyListener,
                onAuthorize = { Perm.openNotificationListenerSettings(ctx) }
            ) { v ->
                notifyOn = v
                App.prefs.notifyOn = v
                if (v && !perms.notifyListener) Perm.openNotificationListenerSettings(ctx)
            }
            SettingsDivider()
            Column(Modifier.padding(vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("确认倒计时", fontSize = 13.5.sp, color = C.ink, modifier = Modifier.weight(1f))
                    Text(
                        String.format(Locale.CHINA, "%.1f 秒", countdown / 1000f),
                        fontSize = 12.5.sp,
                        color = C.accent
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    when {
                        countdown <= 1200f -> "几乎立即入账，不给你反悔的时间"
                        countdown >= 6000f -> "留足时间，看完再决定要不要改"
                        else -> "识别后自动入账的等待时间"
                    },
                    fontSize = 11.sp,
                    color = C.ink3
                )
                Slider(
                    value = countdown,
                    onValueChange = { countdown = it },
                    onValueChangeFinished = { App.prefs.countdownMs = countdown.toLong() },
                    valueRange = 1000f..10000f,
                    steps = 17,
                    colors = SliderDefaults.colors(
                        thumbColor = C.accent,
                        activeTrackColor = C.accent,
                        inactiveTrackColor = C.lineSoft
                    )
                )
            }
        }

        SectionTitle("数据")
        SettingsCard {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { exportCsv(ctx, scope) }
                    .padding(vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("导出 CSV", fontSize = 13.5.sp, color = C.ink, modifier = Modifier.weight(1f))
                Icon(Icons.Rounded.ChevronRight, null, tint = C.ink3, modifier = Modifier.size(16.dp))
            }
            SettingsDivider()
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { confirmClear = true }
                    .padding(vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("清空全部记录", fontSize = 13.5.sp, color = C.warn, modifier = Modifier.weight(1f))
            }
        }

        SectionTitle("AI 助手")
        SettingsCard {
            LinkRow("对话与语音模型", App.prefs.chatModel?.title ?: "选择模型", onConfigureChat)
            MerchantRules()
        }

        SectionTitle("关于")
        SettingsCard {
            LinkRow("本次更新", "轻记 ${BuildConfig.VERSION_NAME}", onShowWhatsNew)
            if (onCheckUpdate != null) {
                SettingsDivider()
                LinkRow("检查更新", "查看 GitHub 上的安卓正式版", onCheckUpdate)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "账本存放在本机。截图识别会发送图片，语音输入会发送录音给百炼，AI 对话会发送问题、上轮查询条件和统计汇总给所选模型。",
                fontSize = 11.5.sp,
                color = C.ink3,
                lineHeight = 18.sp
            )
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClearChat()
                    scope.launch { App.repo.clear() }
                }) { Text("清空", color = C.warn) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("算了", color = C.ink2) }
            },
            title = { Text("清空全部记录？", fontSize = 16.sp) },
            text = { Text("这会删掉本机上所有账目，无法恢复。", fontSize = 13.sp, color = C.ink2) },
            containerColor = C.surface
        )
    }
}

@Composable
private fun MerchantRules() {
    val rules by remember { App.repo.merchantRules() }.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    SettingsDivider()
    LinkRow("商户标签规则", "${rules.size} 条") { open = true }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("商户标签规则") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (rules.isEmpty()) "还没有规则。查账时勾选同商户选项即可添加。"
                    else "取消后，历史和未来支出都不再自动使用该标签。单独确认过的账单仍保留标签。",
                    fontSize = 13.sp, color = C.ink2)
                rules.forEach { rule ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("${rule.merchant} → ${rule.topic}", Modifier.weight(1f), fontSize = 14.sp)
                        TextButton(onClick = { scope.launch { App.repo.removeRule(rule) } }) {
                            Text("取消规则", color = C.warn)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("完成") } }
    )
}

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text,
        fontSize = 11.5.sp,
        color = C.ink3,
        modifier = Modifier.padding(start = 24.dp, top = 20.dp, bottom = 8.dp)
    )
}

@Composable
internal fun SettingsCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier
            .padding(horizontal = 20.dp)
            .fillMaxWidth()
            .background(C.surface, RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 4.dp),
        content = content
    )
}

@Composable
internal fun SettingsDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(C.lineSoft)
    )
}

@Composable
private fun BubbleSlider(
    title: String,
    initial: Int,
    unit: String,
    range: ClosedFloatingPointRange<Float>,
    save: (Int) -> Unit
) {
    var value by remember { mutableFloatStateOf(initial.toFloat()) }
    Column(Modifier.padding(vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 13.5.sp, color = C.ink, modifier = Modifier.weight(1f))
            Text("${value.roundToInt()}$unit", fontSize = 12.sp, color = C.ink3)
        }
        Slider(
            value = value,
            onValueChange = { value = it },
            onValueChangeFinished = {
                save(value.roundToInt())
                BubbleService.refresh()
            },
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = C.accent,
                activeTrackColor = C.accent,
                inactiveTrackColor = C.lineSoft
            )
        )
    }
}

@Composable
private fun PermRow(
    title: String,
    desc: String,
    ok: Boolean,
    optional: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(7.dp)
                .background(if (ok) C.income else if (optional) C.ink3 else C.warn, CircleShape)
        )
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 13.5.sp, color = C.ink)
                Spacer(Modifier.width(6.dp))
                Text(
                    if (ok) "已开启" else "未开启",
                    fontSize = 10.5.sp,
                    color = if (ok) C.income else C.ink3
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(desc, fontSize = 11.sp, color = C.ink3, lineHeight = 15.sp)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = C.ink3, modifier = Modifier.size(16.dp))
    }
}

@Composable
internal fun LinkRow(title: String, desc: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.5.sp, color = C.ink)
            Spacer(Modifier.height(2.dp))
            Text(desc, fontSize = 11.sp, color = C.ink3)
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = C.ink3,
            modifier = Modifier.size(17.dp)
        )
    }
}

@Composable
internal fun SwitchRow(
    title: String,
    desc: String,
    checked: Boolean,
    pending: Boolean = false,
    onAuthorize: () -> Unit = {},
    onChange: (Boolean) -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (pending) Modifier.clickable(onClick = onAuthorize) else Modifier)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.5.sp, color = C.ink)
            Spacer(Modifier.height(2.dp))
            if (pending) {
                Text("待授权 · 点这里去开启", fontSize = 12.sp, color = C.warn)
            } else {
                Text(desc, fontSize = 11.sp, color = C.ink3)
            }
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = if (pending) C.ink3 else C.accent,
                checkedBorderColor = if (pending) C.ink3 else C.accent,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = C.line,
                uncheckedBorderColor = C.line
            )
        )
    }
}

private fun exportCsv(ctx: Context, scope: kotlinx.coroutines.CoroutineScope) {
    scope.launch {
        val rows = App.repo.allSync().sortedByDescending { it.ts }
        val sb = StringBuilder()
        sb.append("时间,金额,收支,商户,分类,来源,备注\n")
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
        rows.forEach { t ->
            sb.append(fmt.format(Date(t.ts))).append(',')
                .append(String.format(Locale.CHINA, "%.2f", t.amountCents / 100.0)).append(',')
                .append(if (t.income) "收入" else "支出").append(',')
                .append(q(t.merchant)).append(',')
                .append(q(t.category)).append(',')
                .append(q(t.source)).append(',')
                .append(q(t.note)).append('\n')
        }
        val file = File(ctx.cacheDir, "jiji-export.csv")
        withContext(Dispatchers.IO) { file.writeText("\uFEFF" + sb.toString()) }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        withContext(Dispatchers.Main) {
            ctx.startActivity(Intent.createChooser(send, "导出账目").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

private fun q(s: String): String = "\"" + s.replace("\"", "\"\"") + "\""
