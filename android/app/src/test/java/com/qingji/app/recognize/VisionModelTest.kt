package com.qingji.app.recognize

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自定义供应商的边界：地址补齐、Key 归属、脏数据回落。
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
    fun `地址不是 http 的一律判无效`() {
        assertFalse(CustomProvider.isValid("第三方", "api.example.com/v1", "gpt-6.2-sol"))
        assertFalse(CustomProvider.isValid("第三方", "", "gpt-6.2-sol"))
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
        val model = VisionModel.Custom(third)
        assertEquals(VisionModel.Flavor.OpenAI, model.flavor)
        assertFalse(model.streaming)
        // 会思考的模型只影响 token 上限和超时，不往请求体里塞参数
        assertTrue(model.thinking)
    }

    @Test
    fun `存的是内置模型 id 时按内置解析，老数据不用迁移`() {
        val model = VisionModel.of("deepseek-flash", emptyList())
        assertEquals(BuiltinModel.DeepSeekFlash, (model as VisionModel.Builtin).model)
        assertEquals("deepseek", model.supplierKey)
    }

    @Test
    fun `供应商被删掉后回落到默认模型，不把识别锁死`() {
        assertEquals(VisionModel.default, VisionModel.of("custom:c1", emptyList()))
    }

    @Test
    fun `脏数据回落到默认模型`() {
        assertEquals(VisionModel.default, VisionModel.of("", emptyList()))
        assertEquals(VisionModel.default, VisionModel.of(null, emptyList()))
        assertEquals(VisionModel.default, VisionModel.of("custom:", emptyList()))
        assertEquals(VisionModel.default, VisionModel.of("gpt-6.2-sol", emptyList()))
    }
}
