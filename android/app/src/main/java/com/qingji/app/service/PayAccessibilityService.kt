package com.qingji.app.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import com.qingji.app.App
import com.qingji.app.util.Trace
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 只读无障碍服务：把当前屏幕上的文字节点抓出来交给解析器。
 * 不点击、不输入、不修改任何界面。
 */
class PayAccessibilityService : AccessibilityService() {

    @Volatile
    private var lastSnapshot: List<String> = emptyList()

    @Volatile
    private var lastSnapshotAt = 0L
    private var lastSnapshotPkg = ""
    private var lastCaptureAt = 0L
    private var lastTopPkg = ""
    private var lastPollWarn = 0L

    private val main = Handler(Looper.getMainLooper())

    /**
     * 判定前台要读窗口栈（rootInActiveWindow / windows 都是跨进程调用），
     * 放在主线程上跑，一旦系统那边慢一拍，整个服务连界面都会僵住。
     * 所以判定统一走这条后台线程，结果再回主线程更新悬浮球。
     */
    private val topThread = HandlerThread("qingji-top").apply { start() }
    private val topHandler = Handler(topThread.looper)

    /** 事件包名只在前台解析失败时兜底，不能当成前台结论 */
    @Volatile
    private var lastEventPkg = ""
    @Volatile
    private var resolvePending = false
    private var pollTicks = 0

    @Volatile
    private var lastResolveAt = 0L

    /** 看住判定线程：它要是被系统调用拖住，至少能在日志里看出来 */
    private val watchdog = object : Runnable {
        override fun run() {
            val at = lastResolveAt
            if (at > 0 && System.currentTimeMillis() - at > 6000L) {
                Trace.d("worker stuck ${System.currentTimeMillis() - at}ms")
            }
            main.postDelayed(this, 5000)
        }
    }

    /**
     * 前台判定的唯一出口：事件和轮询都汇到这里，避免两套逻辑互相打架。
     */
    private val resolveNow = object : Runnable {
        override fun run() {
            resolvePending = false
            lastResolveAt = System.currentTimeMillis()
            try {
                val resolved = resolveTopPackage()
                if (resolved == null) {
                    val now = System.currentTimeMillis()
                    if (now - lastPollWarn > 8000L) {
                        lastPollWarn = now
                        val rootPkg = try {
                            rootInActiveWindow?.packageName?.toString()
                        } catch (_: Throwable) {
                            "!"
                        }
                        Trace.d("no-resolve ev=$lastEventPkg root=$rootPkg ${windowDump()}")
                    }
                }
                val pkg = resolved ?: lastEventPkg
                if (pkg.isEmpty()) return
                if (pkg == lastTopPkg) return
                lastTopPkg = pkg
                Trace.d("top -> $pkg (resolved=$resolved ev=$lastEventPkg)")
                val svc = this@PayAccessibilityService
                main.post { BubbleService.onForegroundApp(pkg, svc) }
            } catch (t: Throwable) {
                Trace.d("resolve err $t")
            }
        }
    }

    /** 窗口栈快照，排查「前台被判错」时用 */
    private fun windowDump(): String {
        val ws = windows ?: return "windows=null"
        val parts = ws.joinToString(",") { w ->
            val p = try {
                w.root?.packageName?.toString()?.substringBefore(':') ?: "?"
            } catch (_: Throwable) {
                "!"
            }
            "$p(t${w.type},a${if (w.isActive) 1 else 0},l${w.layer})"
        }
        return "n=${ws.size} [$parts]"
    }

    /** 界面刚变化时窗口栈还没稳定，隔一小会儿再看一眼 */
    private fun scheduleResolve(delay: Long = 200L) {
        if (resolvePending) return
        resolvePending = true
        topHandler.postDelayed(resolveNow, delay)
    }

    /**
     * 事件不一定每次都送到（部分厂商系统会吞掉转发），
     * 所以补一条轻量轮询：直接看最上层应用窗口属于哪个包。
     */
    private val pollTop = object : Runnable {
        override fun run() {
            try {
                pollTicks++
                if (pollTicks % 40 == 0) {
                    val rootPkg = try {
                        rootInActiveWindow?.packageName?.toString()
                    } catch (_: Throwable) {
                        "!"
                    }
                    Trace.d("poll tick=$pollTicks ev=$lastEventPkg cur=$lastTopPkg root=$rootPkg ${windowDump()}")
                }
                resolveNow.run()
            } catch (t: Throwable) {
                Trace.d("poll err $t")
            } finally {
                topHandler.postDelayed(this, 700)
            }
        }
    }

    /**
     * 当前前台包名。MIUI 上 windows 里的 root 经常全为 null，
     * 所以按「有焦点的窗口 → 活动窗口 → 层级最高的应用窗口」逐级回退。
     */
    private fun resolveTopPackage(): String? {
        fun clean(p: String?): String? {
            val name = p?.substringBefore(':')
            return if (!name.isNullOrEmpty() && !isTransient(name) && name != packageName) name else null
        }

        val ws = windows

        // 1) 系统给的活动窗口最权威。MIUI 桌面的图标窗口会一直报 isActive，
        //    所以不能拿 isActive 当第一判据，否则在别的 App 里也会认成桌面。
        val active = try {
            rootInActiveWindow?.packageName?.toString()
        } catch (_: Throwable) {
            null
        }
        clean(active)?.let { return it }

        // 2) 拿到输入焦点的应用窗口
        ws?.firstOrNull { it.isFocused && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }?.let { w ->
            val p = try {
                w.root?.packageName?.toString()
            } catch (_: Throwable) {
                null
            }
            clean(p)?.let { return it }
        }

        // 3) 层级最高的应用窗口
        ws?.asSequence()
            ?.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            ?.maxByOrNull { it.layer }
            ?.let { w ->
                val p = try {
                    w.root?.packageName?.toString()
                } catch (_: Throwable) {
                    null
                }
                clean(p)?.let { return it }
            }

        return null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        topHandler.removeCallbacks(pollTop)
        topHandler.postDelayed(pollTop, 300)
        topHandler.post { Trace.d("connected ${windowDump()}") }
        main.removeCallbacks(watchdog)
        main.postDelayed(watchdog, 5000)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val raw = e.packageName?.toString() ?: return
        val pkg = raw.substringBefore(':')
        if (pkg.isEmpty() || isTransient(pkg)) return

        // 事件里的包名 ≠ 前台应用。后台常驻的 App 一样会不停发 WINDOWS_CHANGED
        // （微信的悬浮窗、通知刷新，系统负一屏都会），直接采信会把前台判到错的
        // App 上，悬浮球跟着乱闪、最后停在不该停的状态。
        // 所以这里只留作兜底，真正的前台一律由窗口栈复核。
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg != packageName) {
            lastEventPkg = pkg
        }
        scheduleResolve(if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) 120L else 280L)

        // 读屏快照按事件包名走是对的：它表示这段文字来自哪个 App
        if (!App.prefs.isWatched(pkg)) return

        val now = System.currentTimeMillis()
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && now - lastCaptureAt > 1200) {
            lastCaptureAt = now
            // 遍历整棵无障碍树同样是重活，丢到后台线程，别占着主线程
            topHandler.post { trimSnapshot(pkg) }
        }
    }

    /** 输入法、系统界面这类包会抢走 event.packageName，不能当成前台 App */
    private fun isTransient(pkg: String): Boolean =
        pkg == "com.android.systemui" ||
            pkg.startsWith("com.miui.systemui") ||
            pkg == "com.miui.personalassistant" ||
            pkg.contains("inputmethod", true) ||
            pkg.endsWith(".ime") ||
            pkg == "android"

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        instance = null
        main.removeCallbacks(watchdog)
        topHandler.removeCallbacksAndMessages(null)
        topThread.quitSafely()
        super.onDestroy()
    }

    // ------------------------------------------------------------ 静默截图

    /** 系统限制：两次截图至少隔 333ms，这里留 400ms 余量 */
    @Volatile
    private var lastShotAt = 0L

    /**
     * 静默截一张屏（API 30+）。
     *
     * 失败（FLAG_SECURE 界面、系统限流、服务被回收）返回 null，由调用方降级。
     */
    suspend fun grabFrame(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return grabFrameOnR()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun grabFrameOnR(): Bitmap? {
        val wait = 400L - (System.currentTimeMillis() - lastShotAt)
        if (wait > 0) delay(wait)
        lastShotAt = System.currentTimeMillis()
        return suspendCancellableCoroutine { cont ->
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(result: ScreenshotResult) {
                            val bmp = try {
                                // 拿到的硬件位图不能直接压 JPEG，先拷一份软件位图
                                Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                                    ?.copy(Bitmap.Config.ARGB_8888, false)
                            } catch (t: Throwable) {
                                null
                            } finally {
                                try {
                                    result.hardwareBuffer.close()
                                } catch (_: Throwable) {
                                }
                            }
                            if (cont.isActive) cont.resume(bmp)
                        }

                        override fun onFailure(errorCode: Int) {
                            Trace.d("takeScreenshot failed $errorCode")
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                )
            } catch (t: Throwable) {
                Trace.d("takeScreenshot threw $t")
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    /** 抓当前窗口文本，拿不到就回看最近 25 秒的快照 */
    fun readScreenWithLookback(): List<String> {        val now = readScreen()
        if (now.size >= 3) return now
        val fresh = System.currentTimeMillis() - lastSnapshotAt < 25_000L
        if (fresh && lastSnapshot.size > now.size) return lastSnapshot
        return now
    }

    /** 当前屏幕文本，按视觉顺序（深度优先） */
    fun readScreen(): List<String> {
        val out = ArrayList<String>(64)
        try {
            val apps = windows
                ?.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                ?.sortedByDescending { it.layer }
                ?: emptyList()
            for (w in apps) {
                val root = w.root ?: continue
                collect(root, out, 0)
                if (out.size >= 3) break
            }
            if (out.size < 3) {
                rootInActiveWindow?.let { collect(it, out, 0) }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun trimSnapshot(pkg: String) {
        val texts = readScreen()
        if (texts.size >= 3) {
            lastSnapshot = texts
            lastSnapshotAt = System.currentTimeMillis()
            lastSnapshotPkg = pkg
        }
    }

    private fun collect(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 40 || out.size > 400) return
        val t = node.text?.toString()?.trim()
        if (!t.isNullOrEmpty() && t.length <= 120 && !out.contains(t)) out.add(t)
        val d = node.contentDescription?.toString()?.trim()
        if (!d.isNullOrEmpty() && d.length <= 60 && !out.contains(d)) out.add(d)
        val n = node.childCount
        for (i in 0 until n) {
            collect(node.getChild(i), out, depth + 1)
        }
    }

    companion object {
        private const val TAG = "QingJi"

        @Volatile
        var instance: PayAccessibilityService? = null
            private set

        fun isConnected(): Boolean = instance != null
    }
}
