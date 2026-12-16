package com.qingji.app.update

import android.content.Context
import com.qingji.app.BuildConfig

internal object WhatsNew {
    const val version = "1.3.0"
    val highlights = listOf(
        "底部新增「AI 助手」，可以打字或语音查账，接着问上个月、最贵的几笔，也可以排除指定支出再统计。",
        "确认后会给所选账单加标签，下次不再追问。也可勾选同商户的历史和未来支出，在设置中管理规则。",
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
