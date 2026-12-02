package com.qingji.app.data

import android.content.Context

class Prefs(context: Context) {

    private val sp = context.getSharedPreferences("qingji", Context.MODE_PRIVATE)

    var bubbleOn: Boolean
        get() = sp.getBoolean("bubble_on", true)
        set(v) = sp.edit().putBoolean("bubble_on", v).apply()

    var onlyPayApps: Boolean
        get() = sp.getBoolean("only_pay_apps", false)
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

    var watchedPackages: Set<String>
        get() = sp.getStringSet("watched", null) ?: DEFAULT_WATCHED.keys
        set(v) = sp.edit().putStringSet("watched", v).apply()

    fun sourceName(pkg: String): String = DEFAULT_WATCHED[pkg] ?: "手动"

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
