package com.qingji.app.service

import android.animation.ValueAnimator
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.qingji.app.App
import com.qingji.app.R
import com.qingji.app.data.Dedup
import com.qingji.app.data.Tx
import com.qingji.app.parse.PayParser
import com.qingji.app.recognize.Recognized
import com.qingji.app.recognize.VisionClient
import com.qingji.app.recognize.VisionException
import com.qingji.app.recognize.VisionMapping
import com.qingji.app.recognize.VisionModel
import com.qingji.app.ui.CardDraft
import com.qingji.app.ui.CardState
import com.qingji.app.ui.ConfirmCardHost
import com.qingji.app.ui.DuplicateInfo
import com.qingji.app.ui.MainActivity
import com.qingji.app.ui.theme.JijiTheme
import com.qingji.app.util.Trace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

class BubbleService : Service() {

    private lateinit var wm: WindowManager
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var ball: BallView? = null
    private var ballParams: WindowManager.LayoutParams? = null
    private var cardView: ComposeView? = null
    private var cardOwner: OverlayLifecycleOwner? = null

    private var selfForeground = false
    private var currentPkg = ""
    private var ballShown = false

    /** 一次识别没走完之前不接受新的点击 */
    @Volatile
    private var busy = false

    override fun onCreate() {
        super.onCreate()
        instance = this
        selfForeground = consumePendingSelf()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        startAsForeground()
        if (Settings.canDrawOverlays(this)) addBall()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        instance = null
        removeBall()
        dismissCard()
        super.onDestroy()
    }

    // ------------------------------------------------------------ 前台通知

    private fun startAsForeground() {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n: Notification = Notification.Builder(this, App.CHANNEL_QUIET)
            .setContentTitle("轻记正在守候")
            .setContentText("付款完成时点一下悬浮球")
            .setSmallIcon(R.drawable.ic_stat)
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTI_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTI_ID, n)
            }
        } catch (t: Throwable) {
            stopSelf()
        }
    }

    // ------------------------------------------------------------ 悬浮球

    private fun addBall() {
        if (ball != null) return
        val size = dp(App.prefs.ballSizeDp)
        val v = BallView(this)
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenWidth() - size - dp(6)
            y = (screenHeight() - size) / 2
        }
        val showNow = visibleNow()
        ballShown = showNow
        // 窗口 alpha 必须恒为 1。Android 12+ 会把 alpha < 0.8 的 overlay 窗口
        // 判定成不可信窗口，触摸事件被 InputDispatcher 直接丢弃——球看得见却点不动。
        // 视觉透明度改由 BallView 自己绘制时控制，不参与窗口合成。
        lp.alpha = 1f
        v.visualAlpha = if (showNow) App.prefs.ballAlpha / 100f else 0f
        if (!showNow) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        v.setOnClickListener { onBallTap() }
        try {
            wm.addView(v, lp)
            ball = v
            ballParams = lp
        } catch (t: Throwable) {
        }
    }

    private fun removeBall() {
        val v = ball ?: return
        try {
            wm.removeView(v)
        } catch (t: Throwable) {
        }
        ball = null
        ballParams = null
    }

    /** 显示规则只有一个入口，避免各处判断不一致 */
    private fun shouldShowBall(pkg: String): Boolean {
        // 关掉「只在支付类应用里出现」= 一直显示，桌面和轻记界面上也留着
        if (!App.prefs.onlyPayApps) return true
        if (pkg == packageName) return false
        // 读屏没连上时无法判断前台是谁，这时宁可显示球（点一下会提示去开权限），
        // 也不要让球凭空消失——那等于整个 App 失效，却看不出原因。
        if (!PayAccessibilityService.isConnected()) return true
        if (pkg.isEmpty()) return true
        return App.prefs.isWatched(pkg)
    }

    private fun visibleNow(): Boolean =
        shouldShowBall(currentPkg) && !(selfForeground && App.prefs.onlyPayApps)

    private fun setBallVisible(show: Boolean) {
        val v = ball ?: return
        val lp = ballParams ?: return
        if (show == ballShown) return
        ballShown = show
        // 同 addBall：窗口 alpha 不动，只改自绘透明度，避免触发不可信窗口拦截
        v.visualAlpha = if (show) App.prefs.ballAlpha / 100f else 0f
        lp.flags = if (show) {
            lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        try {
            wm.updateViewLayout(v, lp)
        } catch (_: Throwable) {
        }
    }

    fun handleForegroundApp(pkg: String) {
        currentPkg = pkg
        if (ball == null && Settings.canDrawOverlays(this)) addBall()
        val show = visibleNow()
        Trace.d("ball pkg=$pkg show=$show self=$selfForeground only=${App.prefs.onlyPayApps}")
        setBallVisible(show)
    }

    /** 清单改了以后立刻按当前前台重算一次显隐 */
    fun refresh() {
        handleForegroundApp(currentPkg)
    }

    fun handleSelfForeground(front: Boolean) {
        selfForeground = front
        setBallVisible(visibleNow())
    }

    // ------------------------------------------------------------ 点击识别

    /** 优先用单张截图识别，无法截屏时才用无障碍读取文字。 */
    private fun onBallTap() {
        ball?.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        if (busy) return
        val pkg = currentPkg
        val service = PayAccessibilityService.instance
        val visionOn = App.prefs.visionOn
        val model = if (visionOn) App.prefs.visionModel else null
        val keyMissing = visionOn && !App.prefs.hasKey(model)
        if (service != null) {
            if (model != null && !keyMissing && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                recognizeByScreenshot(service, pkg, model)
            } else {
                readByText(service, pkg)
            }
            return
        }
        val message = if (visionOn && model == null) {
            VisionException.MissingModel.message!!
        } else if (keyMissing) {
            "先在「设置 → 识别模型」填好 API Key，再把系统截图分享到轻记。"
        } else {
            "可以用手机自带的截图，再点「分享」发给轻记识别。点球直接截图需要开启无障碍。"
        }
        showCard(CardState.Failed(message))
    }

    private fun recognizeByScreenshot(service: PayAccessibilityService, pkg: String, model: VisionModel) {
        dismissCard()
        busy = true
        App.scope.launch {
            try {
                // 先取图再弹「正在识别」：卡片本身也是 overlay，先弹就会被截进去
                val jpeg = when (val shot = captureWithBallHidden(service)) {
                    is ScreenCapture.Shot.Ok -> shot.jpeg
                    ScreenCapture.Shot.Empty -> {
                        fail("这次没截到画面，可以再点一次球，或用系统截图后分享到轻记。")
                        return@launch
                    }
                    ScreenCapture.Shot.Blank -> {
                        fail("截到的是一片空白。可以换到支付结果页再试，或者手动记账。")
                        return@launch
                    }
                }

                mainHandler.post { showCard(CardState.Loading) }

                if (model != App.prefs.visionModel) {
                    fail("识别设置已更改，请重新点一次悬浮球。")
                    return@launch
                }
                val key = App.prefs.apiKey(model)
                if (key.isEmpty()) {
                    fail(VisionException.MissingKey.message ?: "还没填 API Key。")
                    return@launch
                }
                try {
                    val recognized = VisionClient.recognize(jpeg, model, key)
                    present(recognized, pkg)
                } catch (e: VisionException) {
                    fail(e.message ?: "识别失败。")
                } catch (t: Throwable) {
                    fail("识别出错了：${t.message ?: t.javaClass.simpleName}")
                }
            } finally {
                busy = false
            }
        }
    }

    private fun readByText(svc: PayAccessibilityService, pkg: String) {
        showCard(CardState.Loading)
        App.scope.launch {
            val lines = svc.readScreenWithLookback()
            val res = if (lines.isEmpty()) null else PayParser.parse(lines, pkg, App.prefs)
            if (res == null) {
                mainHandler.post { showCard(CardState.Failed("这页上没找到能确认的金额，可能被 App 挡住了。")) }
            } else {
                showRecognizedCard(textDraft(res))
            }
        }
    }

    /** 藏球 → 等一帧 → 截屏 → 还原球。球是 overlay 窗口，不藏就会出现在图里。 */
    private suspend fun captureWithBallHidden(service: PayAccessibilityService): ScreenCapture.Shot {
        withContext(Dispatchers.Main) { setBallVisible(false) }
        return try {
            delay(160)
            ScreenCapture.grab(service)
        } finally {
            withContext(Dispatchers.Main) { setBallVisible(visibleNow()) }
        }
    }

    private suspend fun present(recognized: Recognized, pkg: String) {
        showRecognizedCard(visionDraft(recognized, pkg))
    }

    /**
     * 弹卡片之前先查一次重。查到就把上一笔一起带进卡片，
     * 由用户决定「跳过」还是「仍然记一笔」——机器只负责提醒，不替他决定。
     */
    private suspend fun showRecognizedCard(draft: CardDraft) {
        val previous = App.repo.findDuplicate(
            fp = identityOf(draft),
            cents = draft.cents,
            income = draft.income,
            // 没有确切交易时间时不做「同金额同秒」的兜底，否则容易误判
            ts = if (draft.exactTime) draft.time else null
        )?.let {
            DuplicateInfo(it.amountCents, it.income, it.ts, it.category)
        }
        mainHandler.post { showCard(CardState.Ready(draft, previous)) }
    }

    private fun identityOf(draft: CardDraft): String = Dedup.identity(
        cents = draft.cents,
        merchant = draft.merchant,
        income = draft.income,
        // 只有截图里明确写了交易时间才拿它当身份，否则退化成时间窗口
        paidAt = if (draft.exactTime) draft.time else null,
        now = System.currentTimeMillis()
    )

    private fun fail(message: String) {
        mainHandler.post { showCard(CardState.Failed(message)) }
    }

    private fun visionDraft(r: Recognized, pkg: String): CardDraft {
        val source = if (pkg.isNotEmpty()) App.prefs.sourceName(pkg) else SOURCE_SCREENSHOT
        return CardDraft(
            cents = r.amountCents,
            income = r.income,
            merchant = r.merchant.ifEmpty { source },
            category = r.category,
            source = source,
            // 结构化输出，字段齐全才走到这里，直接给自动入账的倒计时
            confidence = 92,
            time = VisionMapping.ledgerTime(r.paidAt),
            internalTransfer = r.isInternalTransfer,
            exactTime = r.paidAt != null
        )
    }

    private fun textDraft(res: PayParser.Result): CardDraft = CardDraft(
        cents = res.amountCents,
        income = res.income,
        merchant = res.merchant,
        category = res.category,
        source = res.source,
        confidence = res.confidence,
        time = System.currentTimeMillis(),
        raw = res.raw
    )

    // ------------------------------------------------------------ 识别卡片

    private fun showCard(state: CardState) {
        dismissCard()
        val owner = OverlayLifecycleOwner()

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM
            y = dp(8)
        }

        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                JijiTheme {
                    ConfirmCardHost(
                        state = state,
                        countdownMs = App.prefs.countdownMs.toInt(),
                        onCommit = { category, allowDuplicate -> commit(state, category, allowDuplicate) },
                        onUndo = { id -> undoSave(id) },
                        onEdit = {
                            dismissCard()
                            openApp(state)
                        },
                        onManual = {
                            dismissCard()
                            openApp(null)
                        },
                        onClose = { dismissCard() }
                    )
                }
            }
        }

        try {
            wm.addView(view, lp)
            cardView = view
            cardOwner = owner
        } catch (t: Throwable) {
            owner.destroy()
        }
    }

    private fun dismissCard() {
        val v = cardView ?: return
        cardView = null
        try {
            wm.removeView(v)
        } catch (t: Throwable) {
        }
        cardOwner?.destroy()
        cardOwner = null
    }

    private suspend fun commit(state: CardState, category: String, allowDuplicate: Boolean): Long {
        val draft = (state as? CardState.Ready)?.draft ?: return -1L
        if (draft.internalTransfer) return -1L
        // 商户名和来源同名时说明没认出真正的对方，学了也是污染规则
        if (category != draft.category && draft.merchant != draft.source) {
            App.prefs.learnCategory(draft.merchant, category)
        }
        val tx = Tx(
            amountCents = draft.cents,
            income = draft.income,
            merchant = draft.merchant,
            category = category,
            source = draft.source,
            ts = draft.time,
            fingerprint = identityOf(draft),
            auto = true
        )
        val id = App.repo.add(tx, allowDuplicate)
        if (id > 0L) buzz()
        return id
    }

    private suspend fun undoSave(id: Long) {
        App.repo.remove(id)
    }

    private fun buzz() {
        try {
            val v = getSystemService(Vibrator::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(18, 60))
            }
        } catch (t: Throwable) {
        }
    }

    private fun openApp(state: CardState?) {
        val draft = (state as? CardState.Ready)?.draft
        val i = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (draft != null) {
                putExtra(MainActivity.EXTRA_DRAFT_CENTS, draft.cents)
                putExtra(MainActivity.EXTRA_DRAFT_MERCHANT, draft.merchant)
                putExtra(MainActivity.EXTRA_DRAFT_CATEGORY, draft.category)
                putExtra(MainActivity.EXTRA_DRAFT_INCOME, draft.income)
                putExtra(MainActivity.EXTRA_DRAFT_TIME, draft.time)
            }
        }
        try {
            startActivity(i)
        } catch (t: Throwable) {
        }
    }

    // ------------------------------------------------------------ 尺寸工具

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun screenWidth(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.bounds.width()
        } else {
            @Suppress("DEPRECATION")
            resources.displayMetrics.widthPixels
        }

    private fun screenHeight(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.bounds.height()
        } else {
            @Suppress("DEPRECATION")
            resources.displayMetrics.heightPixels
        }

    // ------------------------------------------------------------ 悬浮球自绘

    private inner class BallView(ctx: Context) : View(ctx) {

        private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1A1917.toInt() }
        private val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFAF9F6.toInt() }
        private val rect = RectF()

        /** 视觉透明度：画的时候才应用，不碰窗口 alpha，否则 Android 12+ 会吞掉触摸 */
        var visualAlpha = 1f
            set(v) {
                field = v.coerceIn(0f, 1f)
                invalidate()
            }

        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var dragging = false
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

        override fun onDraw(canvas: Canvas) {
            val a = (visualAlpha * 255).toInt().coerceIn(0, 255)
            bg.alpha = a
            fg.alpha = a
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(width, height) / 2f * 0.96f
            canvas.drawCircle(cx, cy, r, bg)
            val bw = r * 0.15f
            val gap = r * 0.135f
            val total = bw * 3 + gap * 2
            val left = cx - total / 2f
            val bottom = cy + r * 0.33f
            val hs = floatArrayOf(0.38f, 0.60f, 0.82f)
            for (i in 0..2) {
                val h = r * hs[i]
                val x = left + i * (bw + gap)
                rect.set(x, bottom - h, x + bw, bottom)
                canvas.drawRoundRect(rect, bw / 2f, bw / 2f, fg)
            }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val lp = ballParams ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    animate().scaleX(0.9f).scaleY(0.9f).setDuration(90).start()
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - downX).toInt()
                    val dy = (e.rawY - downY).toInt()
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        // 不允许拖出屏幕：窗口一旦越界，部分 ROM 会把触摸热区裁掉，
                        // 球还在但点不动。贴边由 snapToEdge 负责。
                        lp.x = (startX + dx).coerceIn(0, (screenWidth() - width).coerceAtLeast(0))
                        lp.y = (startY + dy).coerceIn(0, (screenHeight() - height).coerceAtLeast(0))
                        try {
                            wm.updateViewLayout(this, lp)
                        } catch (t: Throwable) {
                        }
                    }
                    return true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    animate().scaleX(1f).scaleY(1f).setDuration(90).start()
                    if (!dragging) {
                        performClick()
                    } else {
                        snapToEdge()
                    }
                    return true
                }
            }
            return super.onTouchEvent(e)
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }

    private fun snapToEdge() {
        val v = ball ?: return
        val lp = ballParams ?: return
        val target = if (lp.x + v.width / 2 < screenWidth() / 2) 0 else screenWidth() - v.width
        ValueAnimator.ofInt(lp.x, target).apply {
            duration = 170
            addUpdateListener {
                lp.x = it.animatedValue as Int
                try {
                    wm.updateViewLayout(v, lp)
                } catch (t: Throwable) {
                }
            }
            start()
        }
    }

    companion object {
        private const val NOTI_ID = 1001

        /** 识别时没有拿到前台应用名，来源就写「截图」。 */
        private const val SOURCE_SCREENSHOT = "截图"

        @Volatile
        var instance: BubbleService? = null
            private set

        fun start(ctx: Context) {
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, BubbleService::class.java))
            } catch (t: Throwable) {
            }
        }

        fun stop(ctx: Context) {
            try {
                ctx.stopService(Intent(ctx, BubbleService::class.java))
            } catch (t: Throwable) {
            }
        }

        fun onForegroundApp(pkg: String, ctx: Context? = null) {
            val inst = instance
            if (inst != null) {
                inst.handleForegroundApp(pkg)
                return
            }
            // 悬浮球服务被系统清掉过：读屏还在，就顺手把它拉起来，别让球消失得没道理
            if (ctx != null) start(ctx)
        }

        fun refresh() {
            instance?.refresh()
        }

        fun onSelfForeground(front: Boolean) {
            // 服务可能还在异步启动，先把状态存下来，等 onCreate 再补上
            pendingSelf = front
            instance?.handleSelfForeground(front)
        }

        @Volatile
        private var pendingSelf = false

        internal fun consumePendingSelf(): Boolean = pendingSelf

        /** 通知里识别出来的账，直接入账（无悬浮球权限时也算兜底） */
        fun fromNotification(pkg: String, lines: List<String>) {
            if (!App.prefs.notifyOn) return
            val res = PayParser.parse(lines, pkg, App.prefs) ?: return
            if (res.confidence < 55) return
            // 服务活着就让用户看一眼再入账；服务被系统清掉才静默补记，避免丢账
            instance?.let {
                App.scope.launch { it.showRecognizedCard(it.textDraft(res)) }
                return
            }
            val now = System.currentTimeMillis()
            val tx = Tx(
                amountCents = res.amountCents,
                income = res.income,
                merchant = res.merchant,
                category = res.category,
                source = res.source,
                ts = now,
                fingerprint = Dedup.identity(res.amountCents, res.merchant, res.income, null, now),
                auto = true
            )
            App.scope.launch { App.repo.add(tx) }
        }
    }
}
