package com.qingji.app.ui

import android.content.Intent
import android.content.ContentResolver
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.IntentCompat
import androidx.core.os.BundleCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.qingji.app.App
import com.qingji.app.data.Tx
import com.qingji.app.service.BubbleService
import com.qingji.app.ui.theme.C
import com.qingji.app.update.AppUpdateClient
import com.qingji.app.util.Perm
import kotlinx.coroutines.launch

data class DraftSeed(
    val cents: Long,
    val merchant: String,
    val category: String,
    val income: Boolean = false,
    val time: Long,
    /** 识别结果的交易身份，落库时写进 fingerprint，用来查重 */
    val fingerprint: String = "",
    /** 用户看过「已经记过了」仍然选择再记一条 */
    val allowDuplicate: Boolean = false
) {
    fun toTx() = Tx(
        amountCents = cents, merchant = merchant, category = category, income = income,
        ts = time, fingerprint = fingerprint, source = "截图", auto = false
    )
}

private data class DupHit(val tx: Tx, val previous: Tx, val submitted: Boolean = false)

data class PermState(
    val overlay: Boolean,
    val accessibility: Boolean,
    val notifyListener: Boolean,
    val notifPermission: Boolean
) {
    val allGood: Boolean get() = overlay && accessibility
}

class MainActivity : ComponentActivity() {

    private var sharedScreenshot by mutableStateOf<Uri?>(null)
    private var pendingDraft by mutableStateOf<DraftSeed?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        sharedScreenshot = if (savedInstanceState == null) {
            intent.sharedImage()
        } else {
            BundleCompat.getParcelable(savedInstanceState, SHARED_SCREENSHOT, Uri::class.java)
        }
        pendingDraft = readSeed(intent)
        setContent {
            com.qingji.app.ui.theme.JijiTheme {
                Root(
                    pendingDraft, sharedScreenshot,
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

    private fun readSeed(i: Intent): DraftSeed? {
        if (i.action == Intent.ACTION_SEND) return null
        val cents = i.getLongExtra(EXTRA_DRAFT_CENTS, -1L)
        if (cents <= 0L) return null
        val time = i.getLongExtra(EXTRA_DRAFT_TIME, 0L)
        return DraftSeed(
            cents = cents,
            merchant = i.getStringExtra(EXTRA_DRAFT_MERCHANT).orEmpty(),
            category = i.getStringExtra(EXTRA_DRAFT_CATEGORY) ?: "其他",
            income = i.getBooleanExtra(EXTRA_DRAFT_INCOME, false),
            time = time.takeIf { it > 0L } ?: System.currentTimeMillis(),
            fingerprint = i.getStringExtra(EXTRA_DRAFT_FINGERPRINT).orEmpty()
        )
    }

    override fun onResume() {
        super.onResume()
        if (App.prefs.bubbleOn && Perm.hasOverlay(this)) {
            BubbleService.start(this)
        }
        BubbleService.onSelfForeground(true)
    }

    override fun onPause() {
        BubbleService.onSelfForeground(false)
        super.onPause()
    }

    companion object {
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
            notifyListener = Perm.hasNotificationListener(ctx),
            notifPermission = Perm.hasNotificationPermission(ctx)
        )
    }
}

@Composable
private fun Root(seed: DraftSeed?, sharedScreenshot: Uri?, onDraftHandled: () -> Unit, onShareHandled: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    var manualUpdateChecks by rememberSaveable { mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf<DraftSeed?>(null) }
    var sheetOpen by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<com.qingji.app.data.Tx?>(null) }
    var showApps by remember { mutableStateOf(false) }
    var showVisionSettings by remember { mutableStateOf(false) }
    var recognizing by remember { mutableStateOf(false) }
    var duplicate by remember { mutableStateOf<DupHit?>(null) }
    val perms = rememberPermState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()

    val openSheet: (DraftSeed?) -> Unit = {
        editing = null
        sheet = it
        sheetOpen = true
    }

    LaunchedEffect(seed, sheetOpen, duplicate, recognizing) {
        if (seed != null && !sheetOpen && duplicate == null && !recognizing) {
            openSheet(seed)
            onDraftHandled()
        }
    }

    val recognizeScreenshot: (Uri) -> Unit = { uri ->
        recognizing = true
        scope.launch {
            try {
                when (val result = intakeScreenshot(ctx, uri)) {
                    is IntakeResult.Ok -> {
                        val draft = result.seed
                        val tx = draft.toTx()
                        val previous = App.repo.findDuplicate(tx)
                        if (previous == null) {
                            openSheet(draft)
                        } else {
                            // 记过了。先不落库，弹窗让用户表态；不管就是「不记录」
                            duplicate = DupHit(tx, previous)
                        }
                    }
                    is IntakeResult.Notice -> toast(ctx, result.message)
                }
            } finally {
                recognizing = false
            }
        }
    }

    val pickScreenshot = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null && !recognizing) recognizeScreenshot(uri)
    }

    if (sharedScreenshot != null && !showVisionSettings && !sheetOpen && duplicate == null && !recognizing) {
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
                        recognizeScreenshot(sharedScreenshot)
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

    if (AppUpdateClient.enabled) UpdatePrompt(manualUpdateChecks)

    Box(Modifier.fillMaxSize()) {
        if (showVisionSettings) {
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
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(inner)
            ) {
                when (tab) {
                    0 -> HomeScreen(
                        perms = perms,
                        onOpenSettings = { tab = 2 },
                        onAdd = { openSheet(null) },
                        onRecognize = {
                            pickScreenshot.launch(
                                androidx.activity.result.PickVisualMediaRequest(
                                    androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                                )
                            )
                        },
                        onEdit = { tx ->
                            editing = tx
                            sheet = null
                            sheetOpen = true
                        }
                    )
                    1 -> StatsScreen()
                    else -> SettingsScreen(
                        perms = perms,
                        onBack = { tab = 0 },
                        onManageApps = { showApps = true },
                        onConfigureVision = { showVisionSettings = true },
                        onCheckUpdate = if (AppUpdateClient.enabled) ({ manualUpdateChecks++ }) else null
                    )
                }
            }
        }

        if (recognizing) {
            RecognizingOverlay()
        }

        if (sheetOpen) {
            AddSheet(
                seed = sheet,
                edit = editing,
                onDuplicate = { tx, previous -> duplicate = DupHit(tx, previous, submitted = true) },
                onDismiss = {
                    sheetOpen = false
                    sheet = null
                    editing = null
                }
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
                            openSheet(DraftSeed(
                                tx.amountCents, tx.merchant, tx.category, tx.income,
                                tx.ts, tx.fingerprint, allowDuplicate = true
                            ))
                        }
                    }
                }
            )
        }
    }
}

/**
 * 重复提示卡片，位置和样式都对齐悬浮球那张：贴底、圆角 22、同样的字色和按钮。
 * 唯一区别是倒计时给得宽一点——这里是用户自己点进来的，得留出读字的时间。
 */
@Composable
private fun BoxScope.DuplicatePromptCard(hit: DupHit, onSkip: () -> Unit, onKeep: () -> Unit) {
    BackHandler(onBack = onSkip)
    val total = DUPLICATE_COUNTDOWN_MS
    var progress by remember { mutableStateOf(1f) }
    var secondsLeft by remember { mutableIntStateOf((total / 1000L).toInt()) }

    LaunchedEffect(Unit) {
        var elapsed = 0L
        while (elapsed < total) {
            kotlinx.coroutines.delay(16L)
            elapsed += 16L
            progress = (1f - elapsed.toFloat() / total).coerceIn(0f, 1f)
            secondsLeft = ((total - elapsed + 999L) / 1000L).toInt().coerceAtLeast(0)
        }
        onSkip()
    }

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
            draft = CardDraft(
                cents = hit.tx.amountCents,
                income = hit.tx.income,
                merchant = hit.tx.merchant,
                category = hit.tx.category,
                source = hit.tx.source,
                confidence = 92,
                time = hit.tx.ts,
                fingerprint = hit.tx.fingerprint
            ),
            previous = hit.previous,
            secondsLeft = secondsLeft,
            progress = progress,
            onSkip = onSkip,
            onForce = onKeep
        )
    }
}

@Composable
private fun RecognizingOverlay() {
    Box(
        Modifier
            .fillMaxSize()
            .background(androidx.compose.ui.graphics.Color(0x33000000)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .background(C.surface, androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                .padding(horizontal = 22.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("正在识别截图", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = C.ink)
            Spacer(Modifier.height(4.dp))
            Text("通常 2–5 秒", fontSize = 11.sp, color = C.ink3)
        }
    }
}

private fun toast(ctx: android.content.Context, message: String) {
    android.widget.Toast.makeText(ctx, message, android.widget.Toast.LENGTH_LONG).show()
}

@Composable
private fun JijiBottomBar(selected: Int, onSelect: (Int) -> Unit) {
    val items = listOf(
        Triple("账本", Icons.Rounded.ReceiptLong, 0),
        Triple("统计", Icons.Rounded.DonutLarge, 1),
        Triple("设置", Icons.Rounded.Tune, 2)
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
