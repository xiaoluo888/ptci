package com.qingji.app.ui

import android.content.Context
import android.content.Intent
import com.qingji.app.BuildConfig
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.qingji.app.recognize.VisionModel
import com.qingji.app.recognize.VisionProvider
import com.qingji.app.service.BubbleService
import com.qingji.app.service.ScreenCapture
import com.qingji.app.ui.theme.C
import com.qingji.app.util.Perm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    perms: PermState,
    onBack: () -> Unit,
    onManageApps: () -> Unit,
    onRequestCapture: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var bubbleOn by remember { mutableStateOf(App.prefs.bubbleOn) }
    var onlyPay by remember { mutableStateOf(App.prefs.onlyPayApps) }
    var notifyOn by remember { mutableStateOf(App.prefs.notifyOn) }
    var size by remember { mutableFloatStateOf(App.prefs.ballSizeDp.toFloat()) }
    var alpha by remember { mutableFloatStateOf(App.prefs.ballAlpha.toFloat()) }
    var countdown by remember { mutableFloatStateOf(App.prefs.countdownMs.toFloat().coerceIn(1000f, 10000f)) }
    var confirmClear by remember { mutableStateOf(false) }

    var visionOn by remember { mutableStateOf(App.prefs.visionOn) }
    var model by remember { mutableStateOf(App.prefs.visionModel) }
    var pickProvider by remember { mutableStateOf(false) }
    var pickModel by remember { mutableStateOf(false) }
    var keyProvider by remember { mutableStateOf<VisionProvider?>(null) }
    // 授权回来之后服务是异步建虚拟屏的，这里轮询一下让状态自己变绿
    var captureReady by remember { mutableStateOf(ScreenCapture.ready) }
    LaunchedEffect(Unit) {
        while (true) {
            captureReady = ScreenCapture.ready
            delay(1000)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp)
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp)) {
            Text("设置", fontSize = 22.sp, fontWeight = FontWeight.Medium, color = C.ink)
            Spacer(Modifier.height(4.dp))
            Text("全部数据只存在这台手机上", fontSize = 12.sp, color = C.ink3)
        }

        SectionTitle("权限")
        Card {
            PermRow(
                title = "悬浮窗",
                desc = if (perms.overlay) "已开启，可以把球放到别的应用上面" else "必须开启，否则悬浮球显示不出来",
                ok = perms.overlay
            ) { Perm.openOverlaySettings(ctx) }
            Divider()
            // 主路径：无障碍自带 takeScreenshot，静默、无录屏提示
            PermRow(
                title = "读屏与静默截屏",
                desc = if (perms.accessibility) {
                    "已开启，点球时静默截一张图，状态栏不会有录屏提示"
                } else {
                    "必须开启。截图走这里最干净：不弹授权、不建虚拟屏、状态栏不留痕迹"
                },
                ok = perms.accessibility
            ) { Perm.openAccessibilitySettings(ctx) }
            Divider()
            // 兜底：读屏被系统清掉时才会用到
            PermRow(
                title = "录屏截图",
                desc = if (captureReady) {
                    "已授权，读屏被系统清掉时用它兜底"
                } else {
                    "可选。只有读屏不可用时才需要，会在状态栏显示「屏幕共享中」，平时别开"
                },
                ok = captureReady,
                optional = true
            ) { onRequestCapture() }
            Divider()
            PermRow(
                title = "通知使用权",
                desc = if (perms.notifyListener) "已开启，银行卡与外卖支付自动入账" else "可选，用来抓银行卡和外卖的支付通知",
                ok = perms.notifyListener,
                optional = true
            ) { Perm.openNotificationListenerSettings(ctx) }
        }

        SectionTitle("识别")
        Card {
            SwitchRow(
                "截图识别",
                "点球后静默截一张图交给模型认；关掉就退回按读屏文字解析",
                visionOn
            ) { v ->
                visionOn = v
                App.prefs.visionOn = v
            }
            Divider()
            // 服务商 → 模型 → Key，三级跟 iOS 的「识别模型」页一一对应
            LinkRow(
                title = "服务商",
                desc = model.provider.title,
                onClick = { pickProvider = true }
            )
            Divider()
            LinkRow(
                title = "模型",
                desc = model.title,
                onClick = { pickModel = true }
            )
            // 两家的 Key 各留一行，都常驻可见：
            // 只显示当前服务商那一个，换 Key 就得先切服务商，很容易以为填不了
            VisionProvider.entries.forEach { provider ->
                Divider()
                val inUse = provider == model.provider
                val saved = App.prefs.hasKey(provider)
                LinkRow(
                    title = "${provider.title} API Key",
                    desc = buildString {
                        if (inUse) append("当前模型在用 · ")
                        append(if (saved) "已保存，点进去可以替换" else "未填写")
                    },
                    onClick = { keyProvider = provider }
                )
            }
            Divider()
            Column(Modifier.padding(vertical = 10.dp)) {
                Text(
                    "截图只在内存里走一趟：取帧、压缩、发给上面选的服务商、拿到结果，然后立刻丢掉。" +
                        "不存相册、不写文件，所以没有「识别完还要删截图」这一步。" +
                        "账目本身仍然只存在这台手机上。",
                    fontSize = 11.sp,
                    color = C.ink3,
                    lineHeight = 17.sp
                )
            }
        }

        SectionTitle("悬浮球")
        Card {
            SwitchRow("显示悬浮球", "关掉后只能靠通知或手动记账", bubbleOn) { v ->
                bubbleOn = v
                App.prefs.bubbleOn = v
                if (v) BubbleService.start(ctx) else BubbleService.stop(ctx)
            }
            Divider()
            SwitchRow("只在清单里的应用出现", "关掉就所有界面都显示球", onlyPay) { v ->
                onlyPay = v
                App.prefs.onlyPayApps = v
                BubbleService.start(ctx)
            }
            if (onlyPay) {
                Divider()
                LinkRow(
                    title = "管理应用列表",
                    desc = "已选 ${App.prefs.watchedPackages.size} 个应用，球只在它们里出现",
                    onClick = onManageApps
                )
            }
            Divider()
            Column(Modifier.padding(vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("大小", fontSize = 13.5.sp, color = C.ink, modifier = Modifier.weight(1f))
                    Text("${size.roundToInt()} dp", fontSize = 12.sp, color = C.ink3)
                }
                Slider(
                    value = size,
                    onValueChange = { size = it },
                    onValueChangeFinished = {
                        App.prefs.ballSizeDp = size.roundToInt()
                        BubbleService.stop(ctx)
                        BubbleService.start(ctx)
                    },
                    valueRange = 42f..72f,
                    colors = SliderDefaults.colors(
                        thumbColor = C.accent,
                        activeTrackColor = C.accent,
                        inactiveTrackColor = C.lineSoft
                    )
                )
            }
            Divider()
            Column(Modifier.padding(vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("透明度", fontSize = 13.5.sp, color = C.ink, modifier = Modifier.weight(1f))
                    Text("${alpha.roundToInt()}%", fontSize = 12.sp, color = C.ink3)
                }
                Slider(
                    value = alpha,
                    onValueChange = { alpha = it },
                    onValueChangeFinished = {
                        App.prefs.ballAlpha = alpha.roundToInt()
                        BubbleService.stop(ctx)
                        BubbleService.start(ctx)
                    },
                    valueRange = 30f..100f,
                    colors = SliderDefaults.colors(
                        thumbColor = C.accent,
                        activeTrackColor = C.accent,
                        inactiveTrackColor = C.lineSoft
                    )
                )
            }
        }

        SectionTitle("自动记账")
        Card {
            SwitchRow("读取支付通知", "不点悬浮球也能自动记一笔", notifyOn) { v ->
                notifyOn = v
                App.prefs.notifyOn = v
            }
            Divider()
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
        Card {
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
            Divider()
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

        SectionTitle("关于")
        Card {
            Row(Modifier.padding(vertical = 6.dp)) {
                Text("版本", fontSize = 13.sp, color = C.ink2, modifier = Modifier.weight(1f))
                Text(BuildConfig.VERSION_NAME, fontSize = 13.sp, color = C.ink3)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "账目只存在这台手机上，不联网同步。只有开了截图识别，付款截图会发给你自己选的模型服务商换识别结果，" +
                    "识别完即丢弃；识别用的模型和 Key 都由你填，轻记不代管。",
                fontSize = 11.5.sp,
                color = C.ink3,
                lineHeight = 18.sp
            )
        }
    }

    if (pickProvider) {
        AlertDialog(
            onDismissRequest = { pickProvider = false },
            confirmButton = {
                TextButton(onClick = { pickProvider = false }) { Text("完成", color = C.accent) }
            },
            title = { Text("识别服务", fontSize = 16.sp) },
            text = {
                Column {
                    VisionProvider.entries.forEach { provider ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    // 换服务商就等于换模型：两边模型不能混着用
                                    model = VisionModel.byProvider(provider).first()
                                    App.prefs.visionModel = model
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = provider == model.provider,
                                onClick = {
                                    model = VisionModel.byProvider(provider).first()
                                    App.prefs.visionModel = model
                                },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = C.accent,
                                    unselectedColor = C.line
                                )
                            )
                            Spacer(Modifier.width(2.dp))
                            Text(provider.title, fontSize = 13.sp, color = C.ink)
                        }
                    }
                }
            },
            containerColor = C.surface
        )
    }

    if (pickModel) {
        AlertDialog(
            onDismissRequest = { pickModel = false },
            confirmButton = {
                TextButton(onClick = { pickModel = false }) { Text("完成", color = C.accent) }
            },
            title = { Text("${model.provider.title} 模型", fontSize = 16.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    VisionModel.byProvider(model.provider).forEach { item ->
                        val on = item.id == model.id
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    model = item
                                    App.prefs.visionModel = item
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = on,
                                onClick = {
                                    model = item
                                    App.prefs.visionModel = item
                                },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = C.accent,
                                    unselectedColor = C.line
                                )
                            )
                            Spacer(Modifier.width(2.dp))
                            Text(item.title, fontSize = 13.sp, color = C.ink)
                        }
                    }
                }
            },
            containerColor = C.surface
        )
    }

    val editingProvider = keyProvider
    if (editingProvider != null) {
        var input by remember(editingProvider) { mutableStateOf(App.prefs.apiKey(editingProvider)) }
        AlertDialog(
            onDismissRequest = { keyProvider = null },
            confirmButton = {
                TextButton(onClick = {
                    App.prefs.setApiKey(editingProvider, input)
                    keyProvider = null
                }) { Text("保存", color = C.accent) }
            },
            dismissButton = {
                TextButton(onClick = { keyProvider = null }) { Text("取消", color = C.ink2) }
            },
            title = { Text("${editingProvider.title} API Key", fontSize = 16.sp) },
            text = {
                Column {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        singleLine = true,
                        placeholder = { Text("sk-...", fontSize = 13.sp) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "只存在本机应用私有目录里。这个 Key 是你自己的账号，按量计费。",
                        fontSize = 11.sp,
                        color = C.ink3
                    )
                }
            },
            containerColor = C.surface
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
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
private fun SectionTitle(text: String) {
    Text(
        text,
        fontSize = 11.5.sp,
        color = C.ink3,
        modifier = Modifier.padding(start = 24.dp, top = 20.dp, bottom = 8.dp)
    )
}

@Composable
private fun Card(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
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
private fun Divider() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(C.lineSoft)
    )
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
                    if (ok) "已开启" else if (optional) "未开启" else "未开启",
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
private fun LinkRow(title: String, desc: String, onClick: () -> Unit) {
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
private fun SwitchRow(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.5.sp, color = C.ink)
            Spacer(Modifier.height(2.dp))
            Text(desc, fontSize = 11.sp, color = C.ink3)
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = C.accent,
                checkedBorderColor = C.accent,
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
