package com.qingji.app.update

import android.content.Context
import com.qingji.app.BuildConfig

internal object WhatsNew {
    const val version = "1.2.6"
    val highlights = listOf(
        "升级后首次打开轻记，就能看到这个版本有哪些变化。",
        "想再看一遍？打开「设置」，在「关于」里点「本次更新」。离线也能查看。"
    )

    fun shouldShow(context: Context, lastShown: Int): Boolean =
        shouldShow(BuildConfig.VERSION_CODE, lastShown) {
            // 1.2.5 及以前没有保存已读版本，需要区分首次安装和覆盖升级。
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.lastUpdateTime > info.firstInstallTime
        }

    internal fun shouldShow(current: Int, lastShown: Int, wasUpdated: () -> Boolean): Boolean =
        if (lastShown == 0) wasUpdated() else current > lastShown
}
