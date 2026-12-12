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
import androidx.core.content.IntentCompat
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

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_ATTACH_CAPTURE) {
            val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
            val data = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java)
            if (data != null) attachCapture(code, data)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        instance = null
        // 投影不释放的话，系统状态栏会一直挂着一个「正在录屏」的提示
        ScreenCapture.release()
        removeBall()
        dismissCard()
        super.onDestroy()
    }

    // ------------------------------------------------------------ 截屏授权

    /**
     * 系统授权回来之后才能建虚拟屏。
     *
     * Android 14 的硬性顺序：先以 mediaProjection 类型进前台，再 getMediaProjection。
     * 所以这里必须先重新 startForeground 一次，否则 getMediaProjection 直接抛 SecurityException。
     */
    private fun attachCapture(resultCode: Int, data: Intent) {
        startAsForeground(withCapture = true)
        val ok = ScreenCapture.attach(this, resultCode, data)
        Trace.d("capture attach ok=$ok")
        mainHandler.post {
            toast(if (ok) "截屏识别已就绪" else "截屏授权没成功，请再试一次")
        }
    }

    private fun toast(text: String) {
        try {
            android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
        }
    }

    // ------------------------------------------------------------ 前台通知

    private fun startAsForeground(withCapture: Boolean = false) {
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
                // 截屏能力挂在同一个前台服务上：类型必须一起声明，
                // 否则 startForeground 之后再 getMediaProjection 会被系统拒绝。
                var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                if (withCapture) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                startForeground(NOTI_ID, n, types)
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
        com.qingji.app.util.Trace.d("ball pkg=$pkg show=$show self=$selfForeground only=${App.prefs.onlyPayApps}")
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

    /**
     * 点球的优先级：**截屏识别 > 读屏文字 > 报错引导**。
     * 截屏是主路径——无障碍在国产 ROM 上经常被清掉，而且每次系统升级都可能要重新勾选；
     * 截屏只要授权一次，剩下的交给视觉模型，不再依赖任何界面结构。
     */
    private fun onBallTap() {
        ball?.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        // 连点两下会抢同一个 ImageReader，第二次必然空手，直接忽略
        if (busy) return
        val pkg = currentPkg
        // 没配 Key 就别走视觉模型：老用户升级上来还是原来的读屏流程，不会点一下就报错
        val keyMissing = App.prefs.visionOn && !App.prefs.hasKey(App.prefs.visionModel.provider)
        if (App.prefs.visionOn && !keyMissing && ScreenCapture.canCapture()) {
            recognizeByScreenshot(pkg)
            return
        }
        val svc = PayAccessibilityService.instance
        if (svc != null) {
            readByText(svc, pkg)
            return
        }
        val message = when {
            keyMissing -> "截图识别还没配好：去「设置 → 识别」填一个 API Key，或者开一下读屏。"
            App.prefs.visionOn -> "截屏识别还没授权。授权一次之后，点球就能直接认账。"
            else -> "读屏没开，截屏识别也关着，暂时没法自动认账。"
        }
        showCard(CardState.Failed(message, needsCapture = App.prefs.visionOn && !keyMissing))
    }

    private fun recognizeByScreenshot(pkg: String) {
        dismissCard()
        busy = true
        App.scope.launch {
            try {
                // 先取图再弹「正在识别」：卡片本身也是 overlay，先弹就会被截进去
                val shot = captureWithBallHidden()
                val jpeg = when (shot) {
                    is ScreenCapture.Shot.Ok -> shot.jpeg
                    ScreenCapture.Shot.NotReady -> {
                        fail("现在截不了屏：读屏没开，录屏也没授权。去「设置 → 权限」开一个。", needsCapture = true)
                        return@launch
                    }
                    ScreenCapture.Shot.SizeChanged -> {
                        fail("屏幕方向跟授权时不一样，转回原来的方向再点一次球。", needsCapture = false)
                        return@launch
                    }
                    ScreenCapture.Shot.Empty -> {
                        fail("这一帧没抓到画面，再点一次球试试。", needsCapture = false)
                        return@launch
                    }
                    ScreenCapture.Shot.Blank -> {
                        fail(
                            "截到的是一片空白。系统授权时如果选了「共享一个应用」，切到别的应用就截不到了；" +
                                "重新授权并选「共享整个屏幕」。",
                            needsCapture = true
                        )
                        return@launch
                    }
                }

                mainHandler.post { showCard(CardState.Loading) }

                val model = App.prefs.visionModel
                val key = App.prefs.apiKey(model.provider)
                if (key.isEmpty()) {
                    fail(VisionException.MissingKey.message ?: "还没填 API Key。", needsCapture = false)
                    return@launch
                }
                try {
                    val recognized = VisionClient.recognize(jpeg, model, key)
                    present(recognized, pkg)
                } catch (e: VisionException) {
                    fail(e.message ?: "识别失败。", needsCapture = false)
                } catch (t: Throwable) {
                    fail("识别出错了：${t.message ?: t.javaClass.simpleName}", needsCapture = false)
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
    private suspend fun captureWithBallHidden(): ScreenCapture.Shot {
        // 球的显隐动的是 WindowManager 里的视图，只能在主线程改
        withContext(Dispatchers.Main) { setBallVisible(false) }
        delay(160)
        val shot = ScreenCapture.grabAny(this)
        withContext(Dispatchers.Main) { setBallVisible(visibleNow()) }
        return shot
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

    private fun fail(message: String, needsCapture: Boolean) {
        mainHandler.post { showCard(CardState.Failed(message, needsCapture)) }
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
                        onGrantCapture = {
                            dismissCard()
                            requestCapture()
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

    /** 没授权时从卡片直接跳到授权页：先把轻记拉到前台，再由 Activity 弹系统对话框 */
    private fun requestCapture() {
        MainActivity.pendingCaptureRequest = true
        try {
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
            )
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

        private const val ACTION_ATTACH_CAPTURE = "com.qingji.app.ATTACH_CAPTURE"
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_RESULT_DATA = "result_data"

        /** 没拿到前台包名（没开读屏）时，来源就写「截图」 */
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

        /**
         * 把系统截屏授权结果交给服务。投影必须由前台服务持有，
         * 所以这里不是简单存个字段，而是把结果通过 Intent 送到服务里再建虚拟屏。
         */
        fun startForCapture(ctx: Context, resultCode: Int, data: Intent) {
            val i = Intent(ctx, BubbleService::class.java).apply {
                action = ACTION_ATTACH_CAPTURE
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            try {
                ContextCompat.startForegroundService(ctx, i)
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
