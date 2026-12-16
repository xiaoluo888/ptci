package com.qingji.app.update

import android.content.Context
import com.qingji.app.BuildConfig

internal object WhatsNew {
    const val version = "1.3.0"
    val highlights = listOf(
        "底部新增「AI 助手」，可以问买菜、加油花了多少，也能接着问上个月的情况。",
        "点统计结果查看明细。用途不确定的账单单独列出，勾选后可以试算。",
        "支持语音输入，转成文字后可编辑再发送。在设置中可分别选择对话和语音模型。"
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
