package com.qingji.app.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.qingji.app.service.PayAccessibilityService

object Perm {

    fun hasOverlay(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

    fun hasAccessibility(ctx: Context): Boolean {
        if (PayAccessibilityService.isConnected()) return true
        val enabled = Settings.Secure.getString(
            ctx.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any {
            it.contains(ctx.packageName) && it.contains("PayAccessibilityService")
        }
    }

    fun hasNotificationListener(ctx: Context): Boolean {
        val enabled = Settings.Secure.getString(
            ctx.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        return enabled.split(':').any { it.contains(ctx.packageName) }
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
