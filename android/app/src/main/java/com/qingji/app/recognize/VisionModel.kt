package com.qingji.app.recognize

/**
 * 识别用的模型与服务商。id 就是请求体里的 model 字段，
 * 与 iOS 版保持同一份清单，换模型两端一起换。
 */
enum class VisionProvider(val key: String, val title: String, val endpoint: String) {
    DeepSeek("deepseek", "DeepSeek", "https://api.deepseek.com/beta/chat/completions"),
    Bailian("bailian", "阿里云百炼", "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions");

    companion object {
        fun of(key: String?): VisionProvider = entries.firstOrNull { it.key == key } ?: DeepSeek
    }
}

enum class VisionModel(
    val id: String,
    val title: String,
    val provider: VisionProvider,
    /** 强制思考的模型只能走流式，请求体会自动带上 stream */
    val thinking: Boolean = false
) {
    DeepSeekFlash("deepseek-flash", "DeepSeek Flash", VisionProvider.DeepSeek),
    Qwen4Max("qwen4-max", "通义千问 4 Max", VisionProvider.Bailian),
    Glm54("glm-5.4", "GLM-5.4（强制思考）", VisionProvider.Bailian, thinking = true),
    KimiK31Pro("kimi-k3.1-pro", "Kimi K3.1 Pro", VisionProvider.Bailian),
    DeepSeekV41Flash1017("deepseek-v4.1-flash-1017", "DeepSeek V4.1 Flash 1017", VisionProvider.Bailian),
    DeepSeekV41Flash("deepseek-v4.1-flash", "DeepSeek V4.1 Flash", VisionProvider.Bailian),
    Qwen435BA3B("qwen4-35b-a3b", "通义千问 4 35B A3B", VisionProvider.Bailian),
    Qwen37Flash("qwen3.7-flash-2026-07-15", "通义千问 3.7 Flash", VisionProvider.Bailian);

    val streaming: Boolean get() = provider == VisionProvider.Bailian

    companion object {
        val default: VisionModel = DeepSeekFlash
        fun of(id: String?): VisionModel = entries.firstOrNull { it.id == id } ?: default
        fun byProvider(p: VisionProvider): List<VisionModel> = entries.filter { it.provider == p }
    }
}
