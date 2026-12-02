package com.qingji.app.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.qingji.app.App

/**
 * 监听支付类通知，作为悬浮球之外的补充。
 * 微信/支付宝的付款成功本身不推系统通知，所以这里主要覆盖银行卡、云闪付、外卖与电商。
 */
class PayNotificationListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val item = sbn ?: return
        val pkg = item.packageName ?: return
        if (pkg == packageName) return
        if (!App.prefs.isWatched(pkg)) return

        val extras = item.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val sub = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()

        val lines = listOf(title, sub, text, big).filter { it.isNotBlank() }
        if (lines.isEmpty()) return

        // 微信聊天消息噪声太大，只认支付/收款助手的通知
        if (pkg == "com.tencent.mm" && !title.contains("支付") && !title.contains("收款")) return

        BubbleService.fromNotification(pkg, lines)
    }
}
