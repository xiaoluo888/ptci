package com.qingji.app.data

import android.content.Context
import com.qingji.app.recognize.VisionModel
import com.qingji.app.recognize.VisionProvider

class Prefs(context: Context) {

    private val sp = context.getSharedPreferences("qingji", Context.MODE_PRIVATE)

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

    var visionModel: VisionModel
        get() = VisionModel.of(sp.getString("vision_model", null))
        set(v) = sp.edit().putString("vision_model", v.id).apply()

    /**
     * API Key 存在应用私有目录里（allowBackup=false，别的应用读不到）。
     * 没上 EncryptedSharedPreferences：多引一个加密库就要多一份初始化失败的风险，
     * 而这里防的是「别的 App 偷看」，私有目录已经够用。
     */
    fun apiKey(provider: VisionProvider): String =
        sp.getString("key_${provider.key}", "").orEmpty()

    fun setApiKey(provider: VisionProvider, key: String) {
        sp.edit().putString("key_${provider.key}", key.trim()).apply()
    }

    fun hasKey(provider: VisionProvider): Boolean = apiKey(provider).isNotEmpty()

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
