package com.qingji.app.service

import android.accessibilityservice.AccessibilityService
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

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            BubbleService.onForegroundApp(pkg)
        }
        if (pkg == packageName) return
        if (!App.prefs.isWatched(pkg)) return

        val now = System.currentTimeMillis()
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && now - lastCaptureAt > 1200) {
            lastCaptureAt = now
            trimSnapshot(pkg)
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        instance = null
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
        @Volatile
        var instance: PayAccessibilityService? = null
            private set

        fun isConnected(): Boolean = instance != null
    }
}
