package com.qingji.app.update

import android.content.Context
import com.qingji.app.BuildConfig

internal object WhatsNew {
    const val version = "1.3.0"
    val highlights = listOf(
        "底部新增「AI 助手」，可以打字或语音查账，接着问上个月、最贵的几笔，也可以排除指定支出再统计。",
        "遇到用途不明确的账单，可以在对话里逐笔核对、确认计入或不计入。只影响本次统计，不改原账单。",
        "支持 DeepSeek、百炼、OpenAI 和 a6api 中转。对话、语音和截图模型可分别选择，思考模式按模型配置。"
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
