package com.qingji.app.service

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.qingji.app.App

/**
 * 只读无障碍服务：把当前屏幕上的文字节点抓出来交给解析器。
 * 不点击、不输入、不修改任何界面。
 */
class PayAccessibilityService : AccessibilityService() {

    private var lastSnapshot: List<String> = emptyList()
    private var lastSnapshotAt = 0L
    private var lastSnapshotPkg = ""
    private var lastCaptureAt = 0L
    private var lastTopPkg = ""
    private var lastPollWarn = 0L

    private val main = Handler(Looper.getMainLooper())

    /**
     * 事件不一定每次都送到（部分厂商系统会吞掉转发），
     * 所以补一条轻量轮询：直接看最上层应用窗口属于哪个包。
     */
    private val pollTop = object : Runnable {
        override fun run() {
            try {
                val pkg = resolveTopPackage()
                if (!pkg.isNullOrEmpty()) {
                    if (pkg != lastTopPkg) {
                        lastTopPkg = pkg
                        if (pkg != packageName) {
                            Log.d(TAG, "poll -> $pkg")
                            BubbleService.onForegroundApp(pkg, this@PayAccessibilityService)
                        }
                    }
                } else {
                    // 两种方式都拿不到时不能当成「没有前台应用」，否则球会被误藏
                    val now = System.currentTimeMillis()
                    if (now - lastPollWarn > 15_000L) {
                        lastPollWarn = now
                        Log.d(TAG, "poll no-top windows=${windows?.size ?: -1}")
                    }
                }
            } catch (_: Throwable) {
            }
            main.postDelayed(this, 700)
        }
    }

    /**
     * 当前前台包名。MIUI 上 windows 里的 root 经常全为 null，
     * 所以先看活动窗口（rootInActiveWindow），再退回按层级最高的应用窗口。
     */
    private fun resolveTopPackage(): String? {
        val active = rootInActiveWindow?.packageName?.toString()?.substringBefore(':')
        if (!active.isNullOrEmpty() && !isTransient(active) && active != packageName) return active

        val ws = windows ?: return active
        val best = ws.asSequence()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .maxByOrNull { it.layer }
        val fromWindow = best?.root?.packageName?.toString()?.substringBefore(':')
        if (!fromWindow.isNullOrEmpty() && !isTransient(fromWindow) && fromWindow != packageName) return fromWindow
        return if (active.isNullOrEmpty() || isTransient(active)) fromWindow else active
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        main.removeCallbacks(pollTop)
        main.postDelayed(pollTop, 300)
        Log.d(TAG, "connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val raw = event?.packageName?.toString() ?: return
        val pkg = raw.substringBefore(':')
        if (pkg.isEmpty() || pkg == packageName) return

        // 不只看 WINDOW_STATE_CHANGED：小程序的支付页是同一个 Activity 内翻页，
        // 只会发 CONTENT_CHANGED，只靠状态切换会一直认为前台还是上一个 App。
        if (!isTransient(pkg) && pkg != lastTopPkg) {
            lastTopPkg = pkg
            Log.d(TAG, "event -> $pkg type=${event.eventType}")
            BubbleService.onForegroundApp(pkg, this)
        }
        if (!App.prefs.isWatched(pkg)) return

        val now = System.currentTimeMillis()
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && now - lastCaptureAt > 1200) {
            lastCaptureAt = now
            trimSnapshot(pkg)
        }
    }

    /** 输入法、系统界面这类包会抢走 event.packageName，不能当成前台 App */
    private fun isTransient(pkg: String): Boolean =
        pkg == "com.android.systemui" ||
            pkg.contains("inputmethod", true) ||
            pkg.endsWith(".ime") ||
            pkg == "android"

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        instance = null
        main.removeCallbacks(pollTop)
        super.onDestroy()
    }

    /** 抓当前窗口文本，拿不到就回看最近 25 秒的快照 */
    fun readScreenWithLookback(): List<String> {
        val now = readScreen()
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
