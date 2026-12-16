package com.qingji.app.ui

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.IntentCompat
import androidx.core.os.BundleCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.qingji.app.App
import com.qingji.app.BuildConfig
import com.qingji.app.data.SCREENSHOT_SOURCE
import com.qingji.app.data.Tx
import com.qingji.app.service.BubbleService
import com.qingji.app.ui.chat.ChatScreen
import com.qingji.app.ui.chat.ChatViewModel
import com.qingji.app.ui.theme.C
import com.qingji.app.update.AppUpdateClient
import com.qingji.app.update.WhatsNew
import com.qingji.app.util.Perm
import kotlinx.coroutines.launch

private data class DupHit(val tx: Tx, val previous: Tx, val submitted: Boolean = false)

data class PermState(
    val overlay: Boolean,
    val accessibility: Boolean,
    val notifyListener: Boolean
) {
    val allGood: Boolean get() = overlay && accessibility
}

class MainActivity : ComponentActivity() {

    private val chat by viewModels<ChatViewModel>()
    private var sharedScreenshot by mutableStateOf<Uri?>(null)
    private var pendingDraft by mutableStateOf<EntrySheet?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        sharedScreenshot = if (savedInstanceState == null) {
            intent.sharedImage()
        } else {
            BundleCompat.getParcelable(savedInstanceState, SHARED_SCREENSHOT, Uri::class.java)
        }
        if (savedInstanceState == null) pendingDraft = readSeed(intent)
        setContent {
            com.qingji.app.ui.theme.JijiTheme {
                Root(
                    chat, pendingDraft, sharedScreenshot,
                    onDraftHandled = { pendingDraft = null },
                    onShareHandled = { sharedScreenshot = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.sharedImage()?.let { sharedScreenshot = it }
        readSeed(intent)?.let { pendingDraft = it }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable(SHARED_SCREENSHOT, sharedScreenshot)
    }

    private fun readSeed(i: Intent): EntrySheet? {
        if (i.action == Intent.ACTION_SEND) return null
        if (i.getBooleanExtra(EXTRA_MANUAL, false)) return EntrySheet.Manual
        val cents = i.getLongExtra(EXTRA_DRAFT_CENTS, -1L)
        if (cents <= 0L) return null
        val time = i.getLongExtra(EXTRA_DRAFT_TIME, 0L)
        val tx = Tx(
            amountCents = cents,
            source = i.getStringExtra(EXTRA_DRAFT_SOURCE) ?: SCREENSHOT_SOURCE,
            auto = false,
            merchant = i.getStringExtra(EXTRA_DRAFT_MERCHANT).orEmpty(),
            category = i.getStringExtra(EXTRA_DRAFT_CATEGORY) ?: "其他",
            income = i.getBooleanExtra(EXTRA_DRAFT_INCOME, false),
            ts = time.takeIf { it > 0L } ?: System.currentTimeMillis(),
            fingerprint = i.getStringExtra(EXTRA_DRAFT_FINGERPRINT).orEmpty()
        )
        return EntrySheet.Prefilled(tx)
    }

    override fun onResume() {
        super.onResume()
        BubbleService.sync(this)
        BubbleService.onSelfForeground(true)
    }

    override fun onPause() {
        BubbleService.onSelfForeground(false)
        super.onPause()
    }

    companion object {
        const val EXTRA_MANUAL = "manual_entry"
        const val EXTRA_DRAFT_SOURCE = "draft_source"
        const val EXTRA_DRAFT_CENTS = "draft_cents"
        const val EXTRA_DRAFT_MERCHANT = "draft_merchant"
        const val EXTRA_DRAFT_CATEGORY = "draft_category"
        const val EXTRA_DRAFT_INCOME = "draft_income"
        const val EXTRA_DRAFT_TIME = "draft_time"
        const val EXTRA_DRAFT_FINGERPRINT = "draft_fingerprint"

        private const val SHARED_SCREENSHOT = "shared_screenshot"
    }
}

private fun Intent.sharedImage(): Uri? {
    if (action != Intent.ACTION_SEND || type?.startsWith("image/") != true) return null
    val uri = try {
        IntentCompat.getParcelableExtra(this, Intent.EXTRA_STREAM, Uri::class.java)
            ?: clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.uri
    } catch (_: RuntimeException) {
        null
    }
    return uri?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }
}

@Composable
fun rememberPermState(): PermState {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) tick++
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    return remember(tick) {
        PermState(
            overlay = Perm.hasOverlay(ctx),
            accessibility = Perm.hasAccessibility(ctx),
            notifyListener = Perm.hasNotificationListener(ctx)
        )
    }
}

@Composable
private fun Root(chat: ChatViewModel, seed: EntrySheet?, sharedScreenshot: Uri?, onDraftHandled: () -> Unit, onShareHandled: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabStates = rememberSaveableStateHolder()
    var manualUpdateChecks by rememberSaveable { mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf<EntrySheet?>(null) }
    var showApps by remember { mutableStateOf(false) }
    var showChatSettings by remember { mutableStateOf(false) }
    var showVisionSettings by remember { mutableStateOf(false) }
    var recognition by remember { mutableStateOf<Uri?>(null) }
    val recognizing = recognition != null
    var duplicate by remember { mutableStateOf<DupHit?>(null) }
    val perms = rememberPermState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(seed, sheet, duplicate, recognizing) {
        if (seed != null && sheet == null && duplicate == null && !recognizing) {
            sheet = seed
            onDraftHandled()
        }
    }

    recognition?.let { uri ->
        LaunchedEffect(uri) {
            try {
                val result = intakeScreenshot(ctx, uri)
                if (recognition != uri) return@LaunchedEffect
                when (result) {
                    is IntakeResult.Ok -> {
                        val tx = result.tx
                        val previous = App.repo.findDuplicate(tx)
                        if (recognition != uri) return@LaunchedEffect
                        if (previous == null) {
                            sheet = EntrySheet.Prefilled(tx)
                        } else {
                            // 记过了。先不落库，弹窗让用户表态；不管就是「不记录」
                            duplicate = DupHit(tx, previous)
                        }
                    }
                    is IntakeResult.Notice -> toast(ctx, result.message)
                }
            } finally {
                if (recognition == uri) recognition = null
            }
        }
    }

    val pickScreenshot = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null && !recognizing) recognition = uri
    }

    if (sharedScreenshot != null && !showChatSettings && !showVisionSettings && sheet == null && duplicate == null && !recognizing) {
        val visionModel = App.prefs.visionModel
        val hasKey = App.prefs.hasKey(visionModel)
        AlertDialog(
            onDismissRequest = onShareHandled,
            title = { Text("识别这张截图？") },
            text = {
                Text(
                    when {
                        visionModel == null -> "请先选择识别服务商，再识别这张截图。"
                        hasKey -> "这张图会发送给${visionModel.supplierTitle}识别。"
                        else -> "先填写${visionModel.supplierTitle}的 API Key，再识别这张截图。"
                    }
                )
            },
            dismissButton = { TextButton(onClick = onShareHandled) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = {
                    if (hasKey) {
                        onShareHandled()
                        recognition = sharedScreenshot
                    } else {
                        showVisionSettings = true
                    }
                }) {
                    Text(if (hasKey) "识别" else "去设置")
                }
            },
            containerColor = C.surface
        )
    }

    var showWhatsNew by rememberSaveable(key = "whatsNew-${BuildConfig.VERSION_CODE}") {
        mutableStateOf(AppUpdateClient.enabled && WhatsNew.shouldShow(ctx, App.prefs.lastShownVersionCode))
    }
    // 从分享或悬浮球进来时先处理账单，避免挡住识别或查重。
    val canShowWhatsNew = seed == null && sharedScreenshot == null && sheet == null &&
        duplicate == null && !recognizing && !showVisionSettings && !showChatSettings && !showApps
    if (showWhatsNew && canShowWhatsNew) {
        WhatsNewDialog { showWhatsNew = false }
    } else if (!showWhatsNew && AppUpdateClient.enabled) {
        UpdatePrompt(manualUpdateChecks)
    }
    if (AppUpdateClient.enabled && (!showWhatsNew || canShowWhatsNew)) {
        // 新装只记录基线，升级则等弹窗实际显示后再记录，推迟展示期间退出不会漏掉。
        LaunchedEffect(Unit) {
            if (App.prefs.lastShownVersionCode < BuildConfig.VERSION_CODE) {
                App.prefs.lastShownVersionCode = BuildConfig.VERSION_CODE
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (showChatSettings) {
            VisionSettingsScreen(chat = true, onClose = { showChatSettings = false })
        } else if (showVisionSettings) {
            VisionSettingsScreen(onClose = { showVisionSettings = false })
        } else if (showApps) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(C.paper)
            ) {
                AppsScreen(onBack = { showApps = false })
            }
        } else Scaffold(
            containerColor = C.paper,
            bottomBar = {
                JijiBottomBar(tab) { tab = it }
            }
        ) { inner ->
            // 底栏已占用的高度从键盘避让距离中扣除，避免输入框下方重复留白。
            Box(Modifier.fillMaxSize().padding(inner).consumeWindowInsets(inner)) {
                tabStates.SaveableStateProvider(tab) {
                    when (tab) {
                        0 -> HomeScreen(
                            perms = perms,
                            onOpenSettings = { tab = 3 },
                            onAdd = { sheet = EntrySheet.Manual },
                            onRecognize = {
                                pickScreenshot.launch(
                                    androidx.activity.result.PickVisualMediaRequest(
                                        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                                    )
                                )
                            },
                            onEdit = { tx -> sheet = EntrySheet.Edit(tx) }
                        )
                        1 -> StatsScreen(onAnalyze = {
                            if (chat.pending.isEmpty() && chat.draft.isBlank()) chat.draft = "和上个月同期比，支出有什么变化？"
                            tab = 2
                        })
                        2 -> ChatScreen(chat, onSettings = { showChatSettings = true })
                        else -> SettingsScreen(
                            perms = perms,
                            onManageApps = { showApps = true },
                            onConfigureChat = { showChatSettings = true },
                            onClearChat = chat::clear,
                            onConfigureVision = { showVisionSettings = true },
                            onCheckUpdate = if (AppUpdateClient.enabled) ({ manualUpdateChecks++ }) else null,
                            onShowWhatsNew = { showWhatsNew = true }
                        )
                    }
                }
            }
        }

        if (recognizing) RecognizingOverlay { recognition = null }

        sheet?.let { entry ->
            AddSheet(
                entry = entry,
                onDuplicate = { tx, previous -> duplicate = DupHit(tx, previous, submitted = true) },
                onDismiss = { sheet = null }
            )
        }

        duplicate?.let { hit ->
            DuplicatePromptCard(
                hit = hit,
                onSkip = { duplicate = null },
                onKeep = {
                    if (duplicate == hit) {
                        duplicate = null
                        val tx = hit.tx
                        if (hit.submitted) {
                            scope.launch { App.repo.add(tx, allowDuplicate = true) }
                        } else {
                            sheet = EntrySheet.Prefilled(tx, allowDuplicate = true)
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun BoxScope.DuplicatePromptCard(hit: DupHit, onSkip: () -> Unit, onKeep: () -> Unit) {
    BackHandler(onBack = onSkip)
    Box(Modifier.fillMaxSize().pointerInput(hit) { detectTapGestures { onSkip() } })
    Column(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp)
            .padding(top = 8.dp, bottom = 14.dp)
            .pointerInput(hit) { detectTapGestures {} }
            .background(C.surface, RoundedCornerShape(22.dp))
            .border(0.5.dp, C.line, RoundedCornerShape(22.dp))
            .padding(16.dp)
    ) {
        DuplicateBody(
            draft = hit.tx,
            previous = hit.previous,
            onSkip = onSkip,
            onForce = onKeep
        )
    }
}

@Composable
private fun RecognizingOverlay(onCancel: () -> Unit) {
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(dismissOnClickOutside = false)
    ) {
        Column(
            Modifier
                .background(C.surface, RoundedCornerShape(20.dp))
                .padding(horizontal = 32.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CircularProgressIndicator(Modifier.size(28.dp), color = C.accent, strokeWidth = 3.dp)
            Spacer(Modifier.height(14.dp))
            Text("正在识别截图", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = C.ink)
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = onCancel) { Text("取消识别") }
        }
    }
}

private fun toast(ctx: android.content.Context, message: String) {
    android.widget.Toast.makeText(ctx, message, android.widget.Toast.LENGTH_LONG).show()
}

@Composable
private fun JijiBottomBar(selected: Int, onSelect: (Int) -> Unit) {
    val items = listOf(
        Triple("账本", Icons.AutoMirrored.Rounded.ReceiptLong, 0),
        Triple("统计", Icons.Rounded.DonutLarge, 1),
        Triple("AI 助手", Icons.Rounded.AutoAwesome, 2),
        Triple("设置", Icons.Rounded.Tune, 3)
    )
    Column(Modifier.background(C.paper)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(C.line)
        )
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(top = 8.dp, bottom = 6.dp)
        ) {
            items.forEach { (label, icon, idx) ->
                TabItem(
                    label = label,
                    icon = icon,
                    active = selected == idx,
                    modifier = Modifier.weight(1f)
                ) { onSelect(idx) }
            }
        }
    }
}

@Composable
private fun TabItem(
    label: String,
    icon: ImageVector,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val color = if (active) C.accent else C.ink3
    Column(
        modifier
            .clickable { onClick() }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(21.dp))
        Spacer(Modifier.height(3.dp))
        Text(
            label,
            fontSize = 10.5.sp,
            color = color,
            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal
        )
    }
}
