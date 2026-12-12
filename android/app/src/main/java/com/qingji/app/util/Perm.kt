package com.qingji.app.util

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.qingji.app.service.PayAccessibilityService
import com.qingji.app.service.PayNotificationListener

object Perm {

    fun hasOverlay(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

    fun hasAccessibility(ctx: Context): Boolean {
        if (PayAccessibilityService.isConnected()) return true
        return anyEnabled(ctx, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, PayAccessibilityService::class.java)
    }

    fun hasNotificationListener(ctx: Context): Boolean =
        anyEnabled(ctx, "enabled_notification_listeners", PayNotificationListener::class.java)

    /**
     * 判断某个组件是不是真的被启用了。
     *
     * 不能用 `contains(packageName)`：正式版 `com.qingji.app` 会误判成 dev 版
     * `com.qingji.app.dev` 也启用了（前者是后者的前缀），结果设置页显示「已开启」，
     * 实际截图识别根本没服务可用，用户还找不到原因。这里按 `包名/类名` 精确比对。
     */
    private fun anyEnabled(ctx: Context, key: String, cls: Class<*>): Boolean {
        val enabled = Settings.Secure.getString(ctx.contentResolver, key) ?: return false
        val want = ComponentName(ctx, cls)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == want }
    }

    fun hasNotificationPermission(ctx: Context): Boolean =
        NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    fun openOverlaySettings(ctx: Context) {
        val i = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${ctx.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        safely(ctx, i, Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
    }

    fun openAccessibilitySettings(ctx: Context) {
        safely(
            ctx,
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Settings.ACTION_SETTINGS
        )
    }

    fun openNotificationListenerSettings(ctx: Context) {
        safely(
            ctx,
            Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Settings.ACTION_SETTINGS
        )
    }

    fun openAppDetails(ctx: Context) {
        safely(
            ctx,
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${ctx.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Settings.ACTION_SETTINGS
        )
    }

    private fun safely(ctx: Context, intent: Intent, fallback: String) {
        try {
            ctx.startActivity(intent)
        } catch (t: Throwable) {
            try {
                ctx.startActivity(Intent(fallback).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Throwable) {
            }
        }
    }
}
