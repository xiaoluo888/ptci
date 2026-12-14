package com.qingji.app.recognize

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自定义供应商的边界：地址补齐、Key 归属、无效配置暂停识别。
 * 这些断言保证「用户填错一点」不会把识别锁死，也不会串到别人家的 Key 上。
 */
class VisionModelTest {

    private val third = CustomProvider(
        id = "c1",
        name = "第三方",
        baseUrl = "https://api.example.com/v1",
        model = "gpt-6.2-sol"
    )

    @Test
    fun `地址只填到 v1 时自动补 chat completions`() {
        assertEquals(
            "https://api.example.com/v1/chat/completions",
            CustomProvider.endpointOf("https://api.example.com/v1")
        )
    }

    @Test
    fun `地址带结尾斜杠或空格也能补对`() {
        assertEquals(
            "https://api.example.com/v1/chat/completions",
            CustomProvider.endpointOf("  https://api.example.com/v1/  ")
        )
    }

    @Test
    fun `地址已经填到 chat completions 就不重复追加`() {
        assertEquals(
            "https://api.example.com/v1/chat/completions",
            CustomProvider.endpointOf("https://api.example.com/v1/chat/completions")
        )
    }

    @Test
    fun `拒绝明文无效地址以及带凭据参数或片段的地址`() {
        listOf(
            "", "api.example.com/v1", "http://api.example.com/v1", "https://", "https:///v1",
            "https://abc def", "https://user:pass@api.example.com/v1", "https://api.example.com:/v1",
            "https://api.example.com:0", "https://api.example.com:65536", "https://api.example.com:bad",
            "https://api.example.com/v1?version=2", "https://api.example.com/v1#path"
        ).forEach { url ->
            assertFalse(url, CustomProvider.isValid(third.name, url, third.model))
            assertEquals(url, "", CustomProvider.endpointOf(url))
        }
    }

    @Test
    fun `自定义端口和编码后的路径保持不变`() {
        assertEquals(
            "https://api.example.com:8443/a%20b/v1/chat/completions",
            CustomProvider.endpointOf("https://api.example.com:8443/a%20b/v1/")
        )
    }

    @Test
    fun `名称为空或模型为空判无效`() {
        assertFalse(CustomProvider.isValid("", "https://api.example.com/v1", "gpt-6.2-sol"))
        assertFalse(CustomProvider.isValid("第三方", "https://api.example.com/v1", " "))
        assertTrue(CustomProvider.isValid("第三方", "https://api.example.com/v1", "gpt-6.2-sol"))
    }

    @Test
    fun `自定义供应商的 key 带 custom 前缀，不会撞上内置模型 id`() {
        val model = VisionModel.Custom(third)
        assertEquals("custom:c1", model.key)
        assertEquals("custom:c1", model.supplierKey)
        assertEquals("gpt-6.2-sol", model.modelId)
        assertEquals("第三方", model.supplierTitle)
        assertTrue(BuiltinModel.entries.none { it.id == model.key })
    }

    @Test
    fun `自定义供应商只发公共字段，且不走流式`() {
        for (thinking in listOf(true, false)) {
            val model = VisionModel.Custom(third.copy(thinking = thinking))
            assertFalse(model.streaming)
            val body = JSONObject(VisionClient.buildBody(byteArrayOf(1, 2, 3), model))
            assertEquals(
                setOf("model", "max_tokens", "messages", "tools", "tool_choice"),
                body.keys().asSequence().toSet()
            )
            assertEquals(third.model, body.getString("model"))
            assertEquals(if (thinking) 2048 else 384, body.getInt("max_tokens"))
            val image = body.getJSONArray("messages").getJSONObject(1).getJSONArray("content")
                .getJSONObject(1).getJSONObject("image_url")
            assertEquals("data:image/jpeg;base64,AQID", image.getString("url"))
        }
    }

    @Test
    fun `存的是内置模型 id 时按内置解析，老数据不用迁移`() {
        val model = VisionModel.of("deepseek-flash", emptyList())
        assertEquals(BuiltinModel.DeepSeekFlash, (model as VisionModel.Builtin).model)
        assertEquals("deepseek", model.supplierKey)
    }

    @Test
    fun `供应商被删掉后不自动切到别家`() {
        assertEquals(VisionModel.Custom(third), VisionModel.of("custom:c1", listOf(third)))
        assertNull(VisionModel.of("custom:c1", emptyList()))
    }

    @Test
    fun `只有首次使用才默认选内置模型`() {
        assertNull(VisionModel.of("", emptyList()))
        assertEquals(VisionModel.default, VisionModel.of(null, emptyList()))
        assertNull(VisionModel.of("custom:", emptyList()))
        assertNull(VisionModel.of("gpt-6.2-sol", emptyList()))
    }
}
