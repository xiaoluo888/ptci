package com.qingji.app.data

import android.content.SharedPreferences
import com.qingji.app.recognize.CustomProvider
import com.qingji.app.recognize.VisionModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.lang.reflect.Proxy

class VisionPrefsTest {
    private val stored = mutableMapOf<String, String>()
    private val first = CustomProvider("first", "甲", "https://one.example.com/v1", "model", false)
    private val second = CustomProvider("second", "乙", "https://two.example.com/v1", "model")
    private val original = VisionModel.Custom(first)

    private fun openPrefs(): Prefs {
        val preferences = proxy<SharedPreferences> { _, method, args ->
            when (method) {
                "getBoolean" -> stored[args[0]]?.toBoolean() ?: args[1]
                "getString" -> stored[args[0]] ?: args[1]
                "edit" -> editor()
                else -> error(method)
            }
        }
        return Prefs(preferences)
    }

    private fun editor(): SharedPreferences.Editor {
        val pending = stored.toMutableMap()
        return proxy { editor, method, args ->
            when (method) {
                "putBoolean" -> pending[args[0] as String] = args[1].toString()
                "putString" -> pending[args[0] as String] = args[1] as String
                "remove" -> pending.remove(args[0])
                "apply" -> {
                    stored.clear()
                    stored.putAll(pending)
                }
                else -> error(method)
            }
            editor
        }
    }

    private inline fun <reified Target> proxy(
        crossinline invoke: (Any, String, Array<out Any?>) -> Any?
    ): Target = Proxy.newProxyInstance(Target::class.java.classLoader, arrayOf(Target::class.java)) {
        instance, method, args -> invoke(instance, method.name, args.orEmpty())
    } as Target

    private fun configured(): Prefs {
        openPrefs().saveVisionSettings(
            listOf(first, second), original,
            mapOf("custom:first" to " first-key ", "custom:second" to "second-key", "deepseek" to "built-in")
        )
        return openPrefs()
    }

    @Test
    fun `重读后配置完整且同名模型不共用 Key`() {
        val prefs = configured()
        assertEquals(listOf(first, second), prefs.customProviders)
        assertEquals(original, prefs.visionModel)
        assertEquals("first-key", prefs.apiKey(original))
        assertEquals("second-key", prefs.apiKey(VisionModel.Custom(second)))
        assertEquals("built-in", prefs.apiKey(VisionModel.default))
    }

    @Test
    fun `改路径和显式默认端口保留 Key 改主机或端口清除 Key`() {
        val prefs = configured()
        val same = first.copy(baseUrl = "https://ONE.example.com:443/v2")
        prefs.saveVisionSettings(listOf(same, second), VisionModel.Custom(same), emptyMap())
        assertEquals("first-key", prefs.apiKey(VisionModel.Custom(same)))
        val moved = first.copy(baseUrl = "https://new.example.com/v1")
        val portChanged = second.copy(baseUrl = "https://two.example.com:8443/v1")
        prefs.saveVisionSettings(listOf(moved, portChanged), VisionModel.Custom(moved), emptyMap())
        assertFalse(stored.containsKey("key_custom:first"))
        assertFalse(stored.containsKey("key_custom:second"))
        assertFalse(openPrefs().hasKey(VisionModel.Custom(moved)))
    }

    @Test
    fun `换域名重填后旧地址取不到新 Key 清除不影响其他家`() {
        val prefs = configured()
        val target = VisionModel.Custom(first.copy(baseUrl = "https://new.example.com/v1"))
        assertFalse(prefs.hasKey(target))
        prefs.saveVisionSettings(listOf(target.provider, second), target, mapOf(target.key to "new-key"))
        assertFalse(prefs.hasKey(original))
        assertEquals("new-key", openPrefs().apiKey(target))
        prefs.saveVisionSettings(prefs.customProviders, target, mapOf(target.key to ""))
        assertFalse(prefs.hasKey(target))
        assertEquals("second-key", prefs.apiKey(VisionModel.Custom(second)))
    }

    @Test
    fun `删除当前供应商后即使内置有 Key 重启也不恢复识别`() {
        configured().saveVisionSettings(listOf(second), null, mapOf(original.key to "stale"))
        val prefs = openPrefs()
        assertNull(prefs.visionModel)
        assertFalse(prefs.hasKey(prefs.visionModel))
        assertFalse(stored.containsKey("key_custom:first"))
        assertEquals("built-in", prefs.apiKey(VisionModel.default))
        prefs.saveVisionSettings(listOf(second), VisionModel.default, emptyMap())
        assertEquals(VisionModel.default, openPrefs().visionModel)
    }

    @Test
    fun `对话默认使用 DeepSeek 且语音和截图选择彼此独立`() {
        val prefs = configured()
        assertEquals(VisionModel.default, prefs.chatModel)
        assertFalse(prefs.realtimeVoice)
        val chat = VisionModel.Custom(second)
        prefs.saveVisionSettings(prefs.customProviders, chat, mapOf("bailian" to "voice-test"),
            chat = true, workspace = "ws-test", realtime = true)
        assertEquals(original, prefs.visionModel)
        prefs.saveVisionSettings(prefs.customProviders, VisionModel.default, emptyMap())
        assertEquals(chat, openPrefs().chatModel)
        assertEquals(true, openPrefs().realtimeVoice)
        assertEquals("ws-test", openPrefs().voiceWorkspace)
        assertEquals("voice-test", openPrefs().voiceKey())
        assertEquals("built-in", openPrefs().apiKey(VisionModel.default))
    }
}
