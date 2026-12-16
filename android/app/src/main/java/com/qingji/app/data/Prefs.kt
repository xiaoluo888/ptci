package com.qingji.app.data

import android.content.Context
import android.content.SharedPreferences
import com.qingji.app.ai.ChatEffort
import com.qingji.app.recognize.CustomProvider
import com.qingji.app.recognize.VisionModel
import com.qingji.app.recognize.VisionProvider
import org.json.JSONArray
import org.json.JSONObject

class Prefs internal constructor(private val sp: SharedPreferences) {

    constructor(context: Context) : this(context.getSharedPreferences("qingji", Context.MODE_PRIVATE))

    var lastShownVersionCode: Int
        get() = sp.getInt("last_shown_version_code", 0)
        set(value) = sp.edit().putInt("last_shown_version_code", value).apply()

    var lastUpdateCheckMs: Long
        get() = sp.getLong("last_update_check", 0L)
        set(value) = sp.edit().putLong("last_update_check", value).apply()

    var bubbleOn: Boolean
        get() = sp.getBoolean("bubble_on", true)
        set(v) = sp.edit().putBoolean("bubble_on", v).apply()

    /** 截图识别：开启后优先截屏喂视觉模型，关掉才退回无障碍读文字 */
    var visionOn: Boolean
        get() = sp.getBoolean("vision_on", true)
        set(v) = sp.edit().putBoolean("vision_on", v).apply()

    @get:Synchronized
    val visionModel: VisionModel?
        get() = VisionModel.of(sp.getString("vision_model", null), customProviders)

    val chatModel: VisionModel?
        get() = VisionModel.chatOf(sp.getString("chat_model", null), customProviders)

    fun chatEffort(model: VisionModel): ChatEffort? {
        val options = ChatEffort.options(model)
        if (options.isEmpty()) return null
        val saved = sp.getString("chat_effort_${model.supplierKey}", null)
        return options.firstOrNull { it.name == saved } ?: ChatEffort.HIGH
    }

    val realtimeVoice: Boolean get() = sp.getBoolean("voice_realtime", false)

    val voiceWorkspace: String get() = sp.getString("voice_workspace", null).orEmpty()

    fun voiceKey(): String = sp.getString("key_${VisionProvider.Bailian.key}", null).orEmpty()

    /**
     * 用户自己加的供应商，存成一段 JSON。
     * 供应商被删掉时，它那条 Key 一起清掉，别留一堆没人用的字符串。
     */
    val customProviders: List<CustomProvider>
        get() {
            val raw = sp.getString("custom_providers", null) ?: return emptyList()
            val arr = try {
                JSONArray(raw)
            } catch (_: Exception) {
                return emptyList()
            }
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id")
                val name = o.optString("name")
                val url = o.optString("base_url")
                val model = o.optString("model")
                if (id.isEmpty() || !CustomProvider.isValid(name, url, model)) return@mapNotNull null
                CustomProvider(
                    id = id,
                    name = name,
                    baseUrl = url,
                    model = model,
                    thinking = o.optBoolean("thinking", true)
                )
            }
        }

    @Synchronized
    fun saveVisionSettings(
        providers: List<CustomProvider>,
        selected: VisionModel?,
        keyEdits: Map<String, String>,
        chat: Boolean = false,
        workspace: String = "",
        realtime: Boolean = false,
        effort: ChatEffort? = null
    ) {
        val editor = sp.edit()
            .putString("custom_providers", encode(providers))
            .putString(if (chat) "chat_model" else "vision_model", selected?.key.orEmpty())
        if (chat) editor.putString("voice_workspace", workspace).putBoolean("voice_realtime", realtime)
        if (chat && selected != null && effort != null) {
            val options = ChatEffort.options(selected)
            // 强制思考模型不能覆盖同一服务商下其他模型的开关。
            if (options.size > 1 && effort in options) {
                editor.putString("chat_effort_${selected.supplierKey}", effort.name)
            }
        }
        val previous = customProviders.associateBy { it.id }
        val current = providers.associateBy { it.id }
        for (id in previous.keys + current.keys) {
            val old = previous[id]
            val next = current[id]
            if (old == null || next == null || !old.sameOrigin(next)) {
                editor.remove("key_${VisionModel.CUSTOM_PREFIX}$id")
            }
        }
        keyEdits.forEach { (supplier, key) ->
            if (supplier.startsWith(VisionModel.CUSTOM_PREFIX) &&
                supplier.removePrefix(VisionModel.CUSTOM_PREFIX) !in current
            ) return@forEach
            if (key.isBlank()) editor.remove("key_$supplier")
            else editor.putString("key_$supplier", key.trim())
        }
        editor.apply()
    }

    private fun encode(list: List<CustomProvider>): String {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("base_url", p.baseUrl)
                    .put("model", p.model)
                    .put("thinking", p.thinking)
            )
        }
        return arr.toString()
    }

    /**
     * API Key 存在应用私有目录里（allowBackup=false，别的应用读不到）。
     * 没上 EncryptedSharedPreferences：多引一个加密库就要多一份初始化失败的风险，
     * 而这里防的是「别的 App 偷看」，私有目录已经够用。
     *
     * 按供应商存（[VisionModel.supplierKey]），同一家的几个模型共用一个 Key。
     */
    @Synchronized
    fun apiKey(model: VisionModel): String {
        if (model is VisionModel.Custom) {
            val saved = customProviders.firstOrNull { it.id == model.provider.id } ?: return ""
            if (!saved.sameOrigin(model.provider)) return ""
        }
        return sp.getString("key_${model.supplierKey}", "").orEmpty()
    }

    fun hasKey(model: VisionModel?): Boolean = model != null && apiKey(model).isNotEmpty()

    var onlyPayApps: Boolean
        get() = sp.getBoolean("only_pay_apps", true)
        set(v) = sp.edit().putBoolean("only_pay_apps", v).apply()

    var notifyOn: Boolean
        get() = sp.getBoolean("notify_on", true)
        set(v) = sp.edit().putBoolean("notify_on", v).apply()

    var countdownMs: Long
        get() = sp.getLong("countdown_ms", 2500L)
        set(v) = sp.edit().putLong("countdown_ms", v).apply()

    var ballSizeDp: Int
        get() = sp.getInt("ball_size", 52)
        set(v) = sp.edit().putInt("ball_size", v).apply()

    var ballAlpha: Int
        get() = sp.getInt("ball_alpha", 88)
        set(v) = sp.edit().putInt("ball_alpha", v).apply()

    /** 球只在这些包里出现；返回可安全修改的副本 */
    var watchedPackages: Set<String>
        get() = LinkedHashSet(sp.getStringSet("watched", null) ?: DEFAULT_WATCHED.keys)
        set(v) = sp.edit().putStringSet("watched", LinkedHashSet(v)).apply()

    fun resetWatched() = sp.edit().remove("watched").apply()

    /** 应用名，用于流水里的「来源」；自带清单没有的包由用户添加时记下真实名字 */
    fun sourceName(pkg: String): String =
        DEFAULT_WATCHED[pkg] ?: customNames()[pkg] ?: "手动"

    fun rememberAppName(pkg: String, name: String) {
        val set = sp.getStringSet("app_names", emptySet())!!.toMutableSet()
        set.removeAll { it.substringBefore('\u0001') == pkg }
        set.add("$pkg\u0001$name")
        sp.edit().putStringSet("app_names", set).apply()
    }

    private fun customNames(): Map<String, String> {
        val set = sp.getStringSet("app_names", emptySet()) ?: return emptyMap()
        val map = HashMap<String, String>(set.size)
        set.forEach { entry ->
            val parts = entry.split('\u0001')
            if (parts.size == 2) map[parts[0]] = parts[1]
        }
        return map
    }

    fun isWatched(pkg: String): Boolean = watchedPackages.contains(pkg)

    fun learnCategory(merchant: String, category: String) {
        val key = merchant.trim()
        if (key.isEmpty() || key.length > 24) return
        val set = sp.getStringSet("learned", emptySet())!!.toMutableSet()
        set.removeAll { it.substringBefore('\u0001') == key }
        set.add("$key\u0001$category")
        sp.edit().putStringSet("learned", set).apply()
    }

    fun learnedCategory(merchant: String): String? {
        val key = merchant.trim()
        if (key.isEmpty()) return null
        val set = sp.getStringSet("learned", emptySet()) ?: return null
        set.forEach { entry ->
            val parts = entry.split('\u0001')
            if (parts.size == 2 && parts[0] == key) return parts[1]
        }
        return null
    }

    companion object {
        val DEFAULT_WATCHED = linkedMapOf(
            "com.tencent.mm" to "微信支付",
            "com.eg.android.AlipayGphone" to "支付宝",
            "com.unionpay" to "云闪付",
            "com.icbc" to "工商银行",
            "com.chinamworld.main" to "建设银行",
            "com.android.bankabc" to "农业银行",
            "cmb.pb" to "招商银行",
            "com.bankcomm.Bankcomm" to "交通银行",
            "com.taobao.taobao" to "淘宝",
            "com.jingdong.app.mall" to "京东",
            "com.sankuai.meituan" to "美团",
            "me.ele" to "饿了么",
            "com.xunmeng.pinduoduo" to "拼多多",
            "com.dianping.v1" to "大众点评"
        )
    }
}
