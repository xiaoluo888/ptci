package com.qingji.app.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.qingji.app.BuildConfig
import com.qingji.app.App
import com.qingji.app.recognize.BuiltinModel
import com.qingji.app.recognize.CustomProvider
import com.qingji.app.recognize.VisionModel
import com.qingji.app.recognize.VisionProvider
import com.qingji.app.service.BubbleService
import com.qingji.app.ui.theme.C
import com.qingji.app.util.Perm
import kotlinx.coroutines.Dispatchers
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
    onConfigureVision: () -> Unit,
    onCheckUpdate: (() -> Unit)? = null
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
    val model = App.prefs.visionModel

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

        SectionTitle("识别")
        Card {
            SwitchRow(
                "悬浮球截图识别",
                "点球时优先识别截图，关闭后改用读屏文字",
                visionOn
            ) { enabled ->
                visionOn = enabled
                App.prefs.visionOn = enabled
            }
            Divider()
            val keyStatus = if (App.prefs.hasKey(model)) "" else " · 未填写 API Key"
            LinkRow(
                title = "识别模型",
                desc = "${model.supplierTitle} · ${model.title}$keyStatus",
                onClick = onConfigureVision
            )
        }

        SectionTitle("权限")
        Card {
            PermRow(
                title = "悬浮窗",
                desc = if (perms.overlay) "已开启，可以把球放到别的应用上面" else "必须开启，否则悬浮球显示不出来",
                ok = perms.overlay
            ) { Perm.openOverlaySettings(ctx) }
            Divider()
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
            Divider()
            PermRow(
                title = "通知使用权",
                desc = if (perms.notifyListener) "已开启，银行卡与外卖支付自动入账" else "可选，用来抓银行卡和外卖的支付通知",
                ok = perms.notifyListener,
                optional = true
            ) { Perm.openNotificationListenerSettings(ctx) }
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
            if (onCheckUpdate != null) {
                Divider()
                LinkRow("检查更新", "查看 GitHub 上的安卓正式版", onCheckUpdate)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "账目只存在这台手机上。用截图识别时，图片会发给你选择的模型服务商，轻记不会另存一份。",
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

/** 服务商下拉里的一项：内置服务商，或用户自己加的供应商 */
private data class SupplierOption(
    val key: String,
    val title: String,
    val models: List<VisionModel>,
    val custom: CustomProvider?
)

@Composable
internal fun VisionSettingsScreen(onClose: () -> Unit) {
    val prefs = App.prefs
    val initial = remember { prefs.visionModel }
    var customs by remember { mutableStateOf(prefs.customProviders) }
    var supplierKey by remember { mutableStateOf(initial.supplierKey) }
    var modelKey by remember { mutableStateOf(initial.key) }
    var apiKey by remember(supplierKey) { mutableStateOf("") }
    var removeKey by remember(supplierKey) { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<CustomProvider?>(null) }
    var deleting by remember { mutableStateOf<CustomProvider?>(null) }

    val suppliers = remember(customs) {
        buildList {
            VisionProvider.entries.forEach { p ->
                add(
                    SupplierOption(
                        key = p.key,
                        title = p.title,
                        models = BuiltinModel.byProvider(p).map { VisionModel.Builtin(it) },
                        custom = null
                    )
                )
            }
            customs.forEach { c ->
                val target = VisionModel.Custom(c)
                add(SupplierOption(target.supplierKey, c.name, listOf(target), c))
            }
        }
    }
    // 供应商被删掉时 supplierKey 会失效，回落到第一个，不让界面空掉
    val supplier = suppliers.firstOrNull { it.key == supplierKey } ?: suppliers.first()
    val models = supplier.models
    val model = models.firstOrNull { it.key == modelKey } ?: models.first()
    val hasKey = prefs.apiKey(supplier.key).isNotEmpty()
    // 内置的强制思考模型要用户确认一次才允许保存；自定义的思考由服务端决定，不用管
    val needsThinking = model is VisionModel.Builtin && model.thinking
    var thinkingAllowed by remember(model) { mutableStateOf(model == initial) }

    BackHandler(onBack = onClose)

    Column(
        Modifier
            .fillMaxSize()
            .background(C.paper)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            TextButton(onClick = onClose, modifier = Modifier.align(Alignment.CenterStart)) {
                Text("取消")
            }
            Text(
                "识别模型",
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                color = C.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 72.dp)
            )
            TextButton(
                onClick = {
                    when {
                        removeKey -> prefs.setApiKey(supplier.key, "")
                        apiKey.isNotBlank() -> prefs.setApiKey(supplier.key, apiKey)
                    }
                    prefs.visionModel = model
                    onClose()
                },
                enabled = !needsThinking || thinkingAllowed,
                modifier = Modifier.align(Alignment.CenterEnd)
            ) {
                Text("保存")
            }
        }

        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            SectionTitle("识别服务")
            Card {
                VisionChoiceRow("服务商", suppliers, supplier, { it.title }) {
                    supplierKey = it.key
                }
                Divider()
                VisionChoiceRow("模型", models, model, { it.title }) {
                    modelKey = it.key
                }
                Divider()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { adding = true }
                        .heightIn(min = 50.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("添加自定义供应商", fontSize = 14.sp, color = C.accent)
                }
            }

            if (supplier.custom != null) {
                SectionTitle("这个供应商")
                Card {
                    LinkRow(
                        "编辑「${supplier.custom.name}」",
                        "${supplier.custom.baseUrl} · ${supplier.custom.model}"
                    ) { editing = supplier.custom }
                    Divider()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { deleting = supplier.custom }
                            .padding(vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("删除这个供应商", fontSize = 13.5.sp, color = C.warn)
                    }
                }
            }

            SectionTitle("${supplier.title} API Key")
            Card {
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    enabled = !removeKey,
                    singleLine = true,
                    placeholder = {
                        Text(
                            when {
                                removeKey -> "保存后清除"
                                hasKey -> "已保存，输入可替换"
                                else -> "输入 API Key"
                            },
                            color = C.ink2
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                )
                if (hasKey && apiKey.isBlank()) {
                    TextButton(
                        onClick = { removeKey = !removeKey },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text(
                            if (removeKey) "撤销清除" else "清除已保存的 Key",
                            color = if (removeKey) C.accent else C.warn
                        )
                    }
                }
            }

            if (needsThinking) {
                SectionTitle("思考模式")
                Card {
                    SwitchRow("开启思考", "GLM-5.4 需要开启思考才能识别账单", thinkingAllowed) {
                        thinkingAllowed = it
                    }
                }
            }

            Text(
                if (supplier.custom != null) {
                    "Key 只保存在本机。识别时，付款截图会发到${supplier.custom.baseUrl}。\n" +
                        "自定义供应商只发 OpenAI 公共字段，不带任何厂商私有参数，思考由模型自己在服务端决定。"
                } else {
                    "Key 只保存在本机。识别时，付款截图会发给${supplier.title}。"
                },
                modifier = Modifier.padding(start = 24.dp, top = 12.dp, end = 24.dp),
                fontSize = 12.sp,
                color = C.ink2,
                lineHeight = 18.sp
            )
        }
    }

    if (adding || editing != null) {
        CustomProviderDialog(
            initial = editing,
            onDismiss = {
                adding = false
                editing = null
            },
            onSave = { provider, key ->
                prefs.saveCustomProvider(provider)
                if (key.isNotBlank()) prefs.setApiKey(VisionModel.Custom(provider).supplierKey, key)
                customs = prefs.customProviders
                supplierKey = VisionModel.Custom(provider).supplierKey
                modelKey = VisionModel.Custom(provider).key
                adding = false
                editing = null
            }
        )
    }

    deleting?.let { victim ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            confirmButton = {
                TextButton(onClick = {
                    prefs.removeCustomProvider(victim.id)
                    customs = prefs.customProviders
                    if (supplierKey == VisionModel.Custom(victim).supplierKey) {
                        supplierKey = VisionProvider.DeepSeek.key
                        modelKey = VisionModel.default.key
                    }
                    deleting = null
                }) { Text("删除", color = C.warn) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("算了", color = C.ink2) }
            },
            title = { Text("删除「${victim.name}」？", fontSize = 16.sp) },
            text = {
                Text(
                    "供应商配置和它的 API Key 会一起删掉，重新加回来要再填一次。",
                    fontSize = 13.sp,
                    color = C.ink2
                )
            },
            containerColor = C.surface
        )
    }
}

/** 添加/编辑自定义供应商。一个供应商只带一个模型，够用且不用做嵌套管理。 */
@Composable
private fun CustomProviderDialog(
    initial: CustomProvider?,
    onDismiss: () -> Unit,
    onSave: (CustomProvider, String) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var url by remember { mutableStateOf(initial?.baseUrl.orEmpty()) }
    var model by remember { mutableStateOf(initial?.model.orEmpty()) }
    var key by remember { mutableStateOf("") }
    var thinking by remember { mutableStateOf(initial?.thinking ?: true) }
    val ok = CustomProvider.isValid(name, url, model)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "添加供应商" else "编辑供应商", fontSize = 16.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                DialogField("名称", name, "比如「第三方」") { name = it }
                DialogField("接口地址", url, "https://api.example.com/v1", KeyboardType.Uri) { url = it }
                DialogField("模型名", model, "gpt-6.2-sol") { model = it }
                DialogField(
                    "API Key",
                    key,
                    if (initial == null) "sk-..." else "留空则不修改",
                    KeyboardType.Password,
                    password = true
                ) { key = it }
                SwitchRow("会思考的模型", "多给 token、多等一会儿", thinking) { thinking = it }
                Spacer(Modifier.height(6.dp))
                Text(
                    "只支持 OpenAI 兼容接口。地址填到 /v1 就行，轻记自己补 /chat/completions。",
                    fontSize = 11.sp,
                    color = C.ink3,
                    lineHeight = 16.sp
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        CustomProvider(
                            id = initial?.id ?: "c${System.currentTimeMillis()}",
                            name = name.trim(),
                            baseUrl = url.trim(),
                            model = model.trim(),
                            thinking = thinking
                        ),
                        key
                    )
                },
                enabled = ok
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = C.ink2) }
        },
        containerColor = C.surface
    )
}

@Composable
private fun DialogField(
    label: String,
    value: String,
    placeholder: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    password: Boolean = false,
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        label = { Text(label, fontSize = 12.sp) },
        placeholder = { Text(placeholder, fontSize = 13.sp, color = C.ink3) },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    )
}

@Composable
private fun <T> VisionChoiceRow(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selectable = options.size > 1
    Box(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (selectable) Modifier.clickable { expanded = true } else Modifier)
                .heightIn(min = 50.dp)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, fontSize = 14.sp, color = C.ink)
            Spacer(Modifier.width(12.dp))
            Text(
                label(selected),
                modifier = Modifier.weight(1f),
                fontSize = 14.sp,
                color = if (selectable) C.accent else C.ink2,
                textAlign = TextAlign.End
            )
            if (selectable) {
                Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, tint = C.accent)
            }
        }
        if (selectable) {
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.align(Alignment.TopEnd).background(C.surface)
            ) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(label(option)) },
                        trailingIcon = if (option == selected) {
                            { Icon(Icons.Rounded.Check, contentDescription = "已选", tint = C.accent) }
                        } else null,
                        onClick = {
                            onSelect(option)
                            expanded = false
                        }
                    )
                }
            }
        }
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
