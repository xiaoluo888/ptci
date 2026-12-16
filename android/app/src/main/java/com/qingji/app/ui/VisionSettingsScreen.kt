package com.qingji.app.ui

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingji.app.App
import com.qingji.app.ai.ChatEffort
import com.qingji.app.ai.VoiceInput
import com.qingji.app.ai.RealtimeVoice
import com.qingji.app.recognize.BuiltinModel
import com.qingji.app.recognize.CustomProvider
import com.qingji.app.recognize.VisionModel
import com.qingji.app.recognize.VisionProvider
import com.qingji.app.ui.theme.C
import java.util.UUID

/** 服务商下拉里的一项：内置服务商，或用户自己加的供应商 */
private data class SupplierOption(
    val key: String,
    val title: String,
    val models: List<VisionModel>,
    val custom: CustomProvider?,
    val presetUrl: String? = null
)

@Composable
internal fun VisionSettingsScreen(chat: Boolean = false, onClose: () -> Unit) {
    val prefs = App.prefs
    val initial = remember { if (chat) prefs.chatModel else prefs.visionModel }
    var realtime by remember { mutableStateOf(prefs.realtimeVoice) }
    var workspace by remember { mutableStateOf(prefs.voiceWorkspace) }
    var customs by remember { mutableStateOf(prefs.customProviders) }
    var selection by remember { mutableStateOf(initial) }
    val keyEdits = remember { mutableStateMapOf<String, String>() }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<CustomProvider?>(null) }
    var deleting by remember { mutableStateOf<CustomProvider?>(null) }

    val effortEdits = remember { mutableStateMapOf<String, ChatEffort>() }
    val relay = VisionModel.A6Api
    val savedRelay = remember { chat && (initial == relay || prefs.hasKey(relay)) }
    val existingRelay = remember(customs, chat) {
        if (chat && !savedRelay) relay.existing(customs) else null
    }
    val suppliers = remember(customs, chat, existingRelay) {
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
            if (chat) {
                val gpt = VisionModel.gptModels.first()
                add(SupplierOption(gpt.supplierKey, gpt.supplierTitle, VisionModel.gptModels, null))
                val target = existingRelay?.let { VisionModel.Custom(it) } ?: relay
                add(SupplierOption(target.supplierKey, relay.supplierTitle, listOf(target), existingRelay, relay.BASE_URL))
            }
            customs.forEach { c ->
                if (c == existingRelay) return@forEach
                val target = VisionModel.Custom(c)
                add(SupplierOption(target.supplierKey, c.name, listOf(target), c))
            }
        }
    }
    val model = selection
    val efforts = if (chat && model != null) ChatEffort.options(model) else emptyList()
    val effort = if (model == null || efforts.isEmpty()) null else {
        effortEdits[model.supplierKey]?.takeIf { it in efforts } ?: prefs.chatEffort(model)
    }
    val supplier = suppliers.firstOrNull { it.key == model?.supplierKey }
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
                if (chat) "助手模型" else "识别模型",
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                color = C.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 72.dp)
            )
            TextButton(
                onClick = {
                    prefs.saveVisionSettings(customs, model, keyEdits, chat, workspace.trim(), realtime, effort)
                    onClose()
                },
                enabled = !needsThinking || thinkingAllowed,
                modifier = Modifier.align(Alignment.CenterEnd)
            ) {
                Text("保存")
            }
        }

        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) content@{
            SectionTitle(if (chat) "文字对话" else "识别服务")
            SettingsCard {
                VisionChoiceRow("服务商", suppliers, supplier, { it.title }) {
                    if (it != supplier) selection = it.models.first()
                }
                if (supplier != null) {
                    SettingsDivider()
                    VisionChoiceRow("模型", supplier.models, model, { it.title }) {
                        selection = it
                    }
                    if (efforts.size > 1) {
                        SettingsDivider()
                        VisionChoiceRow("思考模式", efforts, effort, { it.title }) {
                            effortEdits[supplier.key] = it
                        }
                        Text("快速回答会关闭思考。开启后可能需要更多时间和费用。",
                            fontSize = 12.sp, color = C.ink2, modifier = Modifier.padding(bottom = 8.dp))
                    } else if (supplier.presetUrl != null) {
                        Text("第三方中转 · ${supplier.presetUrl}\n思考模式由中转站决定。请使用该站的 API Key。",
                            fontSize = 12.sp, color = C.ink2, lineHeight = 18.sp,
                            modifier = Modifier.padding(bottom = 8.dp))
                    } else if (chat && supplier.custom != null) {
                        Text("思考模式由自定义服务端决定。", fontSize = 12.sp, color = C.ink2)
                    }
                }
                SettingsDivider()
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

            if (chat && supplier != null && model != null) {
                SectionTitle("${supplier.title} API Key")
                SettingsCard {
                    val label = if (supplier.presetUrl == null) "对话 API Key" else "中转站 API Key"
                    ProviderKey(supplier.key, keyEdits, prefs.hasKey(model), label)
                }
            }

            if (chat) {
                SectionTitle("语音输入 · 阿里云百炼")
                SettingsCard {
                    val voices = listOf(VoiceInput.MODEL, RealtimeVoice.MODEL)
                    VisionChoiceRow("语音模型", voices, voices[if (realtime) 1 else 0], { it }) {
                        realtime = it == RealtimeVoice.MODEL
                    }
                    Text("录音只用于转文字，转写后可编辑再发送。百炼 Key 与其他百炼模型共用。",
                        fontSize = 12.sp, color = C.ink2, modifier = Modifier.padding(vertical = 8.dp))
                    OutlinedTextField(
                        value = workspace,
                        onValueChange = { if (it.length <= 64 && it.matches(Regex("[a-zA-Z0-9-]*"))) workspace = it },
                        label = { Text("北京业务空间 ID（可选）") },
                        placeholder = { Text("留空使用原有百炼接口") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    )
                    if (supplier?.key != VisionProvider.Bailian.key) {
                        ProviderKey(VisionProvider.Bailian.key, keyEdits, prefs.voiceKey().isNotEmpty(), "百炼 API Key")
                    }
                }
            }

            if (supplier == null || model == null) {
                Text(if (chat) "请选择文字对话服务商。" else "未选择服务商，截图不会发送。", Modifier.padding(20.dp), color = C.ink2, fontSize = 13.sp)
                return@content
            }
            if (supplier.custom != null) {
                SectionTitle("这个供应商")
                SettingsCard {
                    LinkRow(
                        "编辑「${supplier.custom.name}」",
                        "${supplier.custom.baseUrl} · ${supplier.custom.model}"
                    ) { editing = supplier.custom }
                    SettingsDivider()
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

            if (!chat) {
                SectionTitle("${supplier.title} API Key")
                SettingsCard {
                    ProviderKey(supplier.key, keyEdits, prefs.hasKey(model), "API Key")
                }
            }

            if (needsThinking) {
                SectionTitle("思考模式")
                SettingsCard {
                    SwitchRow("开启思考", "GLM-5.4 需要开启思考", thinkingAllowed) {
                        thinkingAllowed = it
                    }
                }
            }

            Text(
                if (chat) {
                    "文字对话默认使用 DeepSeek，可选择支持工具调用的模型。提问和统计汇总会发送给${supplier.presetUrl ?: supplier.custom?.baseUrl ?: supplier.title}。同一服务商共用 Key，切换对话模型不会改变截图模型。"
                } else if (supplier.custom != null) {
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
            onSave = { provider ->
                val target = VisionModel.Custom(provider)
                if (editing?.sameOrigin(provider) != true) keyEdits.remove(target.supplierKey)
                customs = if (adding) customs + provider else customs.map {
                    if (it.id == provider.id) provider else it
                }
                selection = target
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
                    customs = customs.filterNot { it.id == victim.id }
                    keyEdits.remove(VisionModel.Custom(victim).supplierKey)
                    selection = null
                    deleting = null
                }) { Text("删除", color = C.warn) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("算了", color = C.ink2) }
            },
            title = { Text("删除「${victim.name}」？", fontSize = 16.sp) },
            text = {
                Text(
                    "保存后会一起删除配置和 API Key。使用该服务商的功能将暂停。",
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
    onSave: (CustomProvider) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var url by remember { mutableStateOf(initial?.baseUrl.orEmpty()) }
    var model by remember { mutableStateOf(initial?.model.orEmpty()) }
    var thinking by remember { mutableStateOf(initial?.thinking ?: true) }
    val provider = CustomProvider(
        id = remember { initial?.id ?: UUID.randomUUID().toString() },
        name = name.trim(),
        baseUrl = url.trim(),
        model = model.trim(),
        thinking = thinking
    )
    val invalidUrl = url.isNotBlank() && provider.endpoint.isEmpty()
    val changedOrigin = initial != null && !initial.sameOrigin(provider)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "添加供应商" else "编辑供应商", fontSize = 16.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                DialogField("名称", name, "比如「第三方」") { name = it }
                DialogField("接口地址", url, "https://api.example.com/v1", KeyboardType.Uri) { url = it }
                if (invalidUrl) {
                    Text("请填写有效的 HTTPS 地址，不要带账号、查询参数或片段。", fontSize = 12.sp, color = C.warn)
                } else if (changedOrigin && url.isNotBlank()) {
                    Text("域名或端口已变更，原 API Key 会清除，请重新填写。", fontSize = 12.sp, color = C.warn)
                }
                DialogField("模型名", model, "gpt-6.2-sol") { model = it }
                SwitchRow("会思考的模型", "多给 token、多等一会儿", thinking) { thinking = it }
                Spacer(Modifier.height(6.dp))
                Text(
                    "只支持 HTTPS 的 OpenAI 兼容接口。地址填到 /v1 就行，轻记自己补 /chat/completions。",
                    fontSize = 11.sp,
                    color = C.ink3,
                    lineHeight = 16.sp
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(provider) },
                enabled = CustomProvider.isValid(name, url, model)
            ) { Text("确定") }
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
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        label = { Text(label, fontSize = 12.sp) },
        placeholder = { Text(placeholder, fontSize = 13.sp, color = C.ink3) },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    )
}

@Composable
private fun <T : Any> VisionChoiceRow(
    title: String,
    options: List<T>,
    selected: T?,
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
                selected?.let(label) ?: "请选择服务商",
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
private fun androidx.compose.foundation.layout.ColumnScope.ProviderKey(
    supplierKey: String, keyEdits: MutableMap<String, String>, hasKey: Boolean, label: String
) {
    val apiKey = keyEdits[supplierKey]
    val removeKey = apiKey == ""
    OutlinedTextField(
        value = apiKey.orEmpty(),
        label = { Text(label) },
        onValueChange = {
            if (it.isBlank()) keyEdits.remove(supplierKey) else keyEdits[supplierKey] = it
        },
        enabled = !removeKey,
        singleLine = true,
        placeholder = {
            Text(
                when {
                    removeKey -> "保存后清除"
                    hasKey -> "已保存，输入可替换"
                    else -> "输入 $label"
                },
                color = C.ink2
            )
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
    )
    if (hasKey && apiKey.isNullOrBlank()) {
        TextButton(
            onClick = {
                if (removeKey) keyEdits.remove(supplierKey) else keyEdits[supplierKey] = ""
            },
            modifier = Modifier.align(Alignment.End)
        ) {
            Text(
                if (removeKey) "撤销清除" else "清除已保存的 Key",
                color = if (removeKey) C.accent else C.warn
            )
        }
    }
}
