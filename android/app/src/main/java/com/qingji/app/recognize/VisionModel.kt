package com.qingji.app.recognize

import java.net.URI
import java.net.URISyntaxException

/**
 * 内置服务商。只有内置服务商才有厂商私有的参数适配（见 [VisionModel.Flavor]），
 * 用户自己加的供应商一律走 OpenAI 公共字段。
 */
enum class VisionProvider(val key: String, val title: String, val endpoint: String) {
    DeepSeek("deepseek", "DeepSeek", "https://api.deepseek.com/beta/chat/completions"),
    Bailian("bailian", "阿里云百炼", "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions");

    companion object {
        fun of(key: String?): VisionProvider = entries.firstOrNull { it.key == key } ?: DeepSeek
    }
}

/**
 * 内置模型清单。id 就是请求体里的 model 字段，
 * 与 iOS 版保持同一份清单，换模型两端一起换。
 */
enum class BuiltinModel(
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

    companion object {
        val default: BuiltinModel = DeepSeekFlash
        fun of(id: String?): BuiltinModel? = entries.firstOrNull { it.id == id }
        fun byProvider(p: VisionProvider): List<BuiltinModel> = entries.filter { it.provider == p }
    }
}

/**
 * 用户自己添加的供应商：一个供应商对应一个模型，不做多模型嵌套。
 *
 * 只允许 OpenAI 兼容接口。请求体只发公共字段（model / max_tokens / messages /
 * tools / tool_choice），不塞任何厂商私有参数——中转网关对多余字段会直接 400，
 * 而各家网关的思考开关字段名根本不统一，猜错一次就是整笔识别失败。
 * 思考与否由模型自己在服务端决定，客户端只管把 max_tokens 和超时给够。
 */
data class CustomProvider(
    val id: String,
    val name: String,
    val baseUrl: String,
    val model: String,
    /** 会思考的模型：多给 token、多等一会儿。不影响请求体 */
    val thinking: Boolean = true
) {
    /** 用户可能填到 /v1，也可能填完整的 /v1/chat/completions，统一补齐 */
    val endpoint: String get() = endpointOf(baseUrl)

    fun sameOrigin(other: CustomProvider): Boolean {
        val current = parseUrl(baseUrl) ?: return false
        val target = parseUrl(other.baseUrl) ?: return false
        return current.host.equals(target.host, ignoreCase = true) &&
            current.effectivePort == target.effectivePort
    }

    companion object {
        private val URI.effectivePort: Int get() = if (port == -1) 443 else port

        private fun parseUrl(baseUrl: String): URI? {
            val uri = try {
                URI(baseUrl.trim())
            } catch (_: URISyntaxException) {
                return null
            }
            return uri.takeIf {
                it.scheme.equals("https", ignoreCase = true) && !it.host.isNullOrBlank() &&
                    it.rawUserInfo == null && it.rawQuery == null && it.rawFragment == null &&
                    !it.rawAuthority.endsWith(':') && it.effectivePort in 1..65535
            }
        }

        fun endpointOf(baseUrl: String): String {
            val uri = parseUrl(baseUrl) ?: return ""
            val path = uri.rawPath.trimEnd('/')
            val suffix = if (path.endsWith("/chat/completions")) "" else "/chat/completions"
            return "https://${uri.rawAuthority}$path$suffix"
        }

        fun isValid(name: String, baseUrl: String, model: String): Boolean =
            name.isNotBlank() && model.isNotBlank() && parseUrl(baseUrl) != null
    }
}

/**
 * 识别目标：内置模型，或者用户自己加的供应商。
 *
 * [key] 是存进 Prefs 的标识。内置沿用模型 id（老数据不用迁移），
 * 自定义是 `custom:<id>`，和内置不会撞。
 */
sealed class VisionModel {

    abstract val key: String
    abstract val title: String

    /** 同一个供应商共用一个 Key */
    abstract val supplierKey: String
    abstract val supplierTitle: String

    /** 请求体里的 model 字段 */
    abstract val modelId: String

    /** 完整的 chat/completions 地址 */
    abstract val endpoint: String

    open val thinking: Boolean get() = false
    open val streaming: Boolean get() = false
    open val flavor: Flavor get() = Flavor.OpenAI

    /** 请求体要带哪家的私有字段 */
    enum class Flavor { DeepSeek, Bailian, OpenAI }

    data class Builtin(val model: BuiltinModel) : VisionModel() {
        override val key: String get() = model.id
        override val title: String get() = model.title
        override val supplierKey: String get() = model.provider.key
        override val supplierTitle: String get() = model.provider.title
        override val modelId: String get() = model.id
        override val endpoint: String get() = model.provider.endpoint
        override val thinking: Boolean get() = model.thinking
        override val streaming: Boolean get() = model.provider == VisionProvider.Bailian
        override val flavor: Flavor
            get() = when (model.provider) {
                VisionProvider.DeepSeek -> Flavor.DeepSeek
                VisionProvider.Bailian -> Flavor.Bailian
            }
    }

    /** 仅对话可选，独立于与 iOS 同步的截图识别清单。 */
    data class Gpt(override val modelId: String, override val title: String) : VisionModel() {
        override val supplierKey = "openai"
        override val supplierTitle = "OpenAI"
        override val key = "$supplierKey:$modelId"
        override val endpoint = "https://api.openai.com/v1/chat/completions"
        override val streaming = true
    }

    /** 仅供对话的第三方中转，凭据与 OpenAI 官方服务独立。 */
    object A6Api : VisionModel() {
        const val BASE_URL = "https://a6api666.top/v1"
        override val supplierKey = "a6api"
        override val supplierTitle = "a6api（中转）"
        override val modelId = "gpt-6.2-sol"
        override val key = "$supplierKey:$modelId"
        override val title = modelId
        override val endpoint = CustomProvider.endpointOf(BASE_URL)
        override val thinking = true

        // 旧版用户可能已手动添加同一配置。只复用完全匹配的那一条，不复制或迁移 Key。
        fun existing(providers: List<CustomProvider>): CustomProvider? = providers.singleOrNull {
            it.name.equals(supplierKey, ignoreCase = true) && it.endpoint == endpoint && it.model == modelId
        }
    }

    data class Custom(val provider: CustomProvider) : VisionModel() {
        override val key: String get() = "$CUSTOM_PREFIX${provider.id}"
        override val title: String get() = provider.model
        override val supplierKey: String get() = key
        override val supplierTitle: String get() = provider.name
        override val modelId: String get() = provider.model
        override val endpoint: String get() = provider.endpoint
        override val thinking: Boolean get() = provider.thinking
        override val streaming: Boolean get() = false
        override val flavor: Flavor get() = Flavor.OpenAI
    }

    companion object {
        val default: VisionModel = Builtin(BuiltinModel.default)

        val gptModels = listOf(
            Gpt("gpt-5.4-mini", "GPT-5.4 mini"),
            Gpt("gpt-5.4", "GPT-5.4")
        )

        fun chatOf(key: String?, customs: List<CustomProvider> = emptyList()): VisionModel? =
            if (key == A6Api.key) A6Api else gptModels.firstOrNull { it.key == key } ?: of(key, customs)

        fun of(key: String?, customs: List<CustomProvider> = emptyList()): VisionModel? {
            val selected = key?.trim() ?: return default
            if (selected.startsWith(CUSTOM_PREFIX)) {
                val id = selected.removePrefix(CUSTOM_PREFIX)
                return customs.firstOrNull { it.id == id }?.let { Custom(it) }
            }
            return BuiltinModel.of(selected)?.let { Builtin(it) }
        }

        const val CUSTOM_PREFIX = "custom:"
    }
}
