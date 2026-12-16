package com.qingji.app.ai

import com.qingji.app.recognize.BuiltinModel
import com.qingji.app.recognize.CustomProvider
import com.qingji.app.recognize.ModelHttp
import com.qingji.app.recognize.VisionModel
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ModelProtocolTest {
    @Test fun `内置中转使用当前站点地址和模型 只发非流式公共字段`() {
        val relay = VisionModel.A6Api
        assertEquals("https://a6api666.top/v1/chat/completions", relay.endpoint)
        assertFalse(relay.streaming)
        val client = LedgerClient(relay, "test", null)
        val request = client.body(JSONArray(), setOf(LedgerTool.NAME))
        assertEquals("gpt-6.2-sol", request.getString("model"))
        assertEquals(setOf("model", "messages", "max_tokens", "tools", "tool_choice"),
            request.keys().asSequence().toSet())
        assertEquals(setOf("model", "messages", "max_tokens"),
            client.body(JSONArray(), emptySet()).keys().asSequence().toSet())
        val conn = ModelHttp.request(relay, "test")
        assertFalse(conn.instanceFollowRedirects)
        assertEquals(90_000, conn.readTimeout)
        conn.disconnect()
    }

    @Test fun `模型把工具标记写进正文时 不流式展示也不当成调用`() {
        val stream = """
            data: {"choices":[{"delta":{"content":"<｜D"}}]}
            data: {"choices":[{"delta":{"content":"SML｜ calls>"}}]}
            data: {"choices":[{"delta":{"content":"<｜DSML｜ invoke name='find_related'>"},"finish_reason":"stop"}]}
            data: [DONE]
        """.trimIndent()
        assertThrows(AssistantError::class.java) {
            LedgerClient.read(stream.reader().buffered(), true) { fail("不得显示原始工具代码") }
        }
        val raw = """{"choices":[{"message":{"content":"<tool_call>{}</tool_call>"},"finish_reason":"stop"}]}"""
        assertThrows(AssistantError::class.java) {
            LedgerClient.read(raw.reader().buffered(), false) {}
        }
    }

    @Test fun `查账与解读都显式设置 DeepSeek 思考强度 截图仍关闭`() {
        val model = VisionModel.default
        val vision = JSONObject().also { ModelHttp.options(it, model) }
        assertEquals("disabled", vision.getJSONObject("thinking").getString("type"))
        for ((effort, value) in ChatEffort.entries.zip(listOf(null, "low", "high", "max"))) {
            val client = LedgerClient(model, "test", effort)
            for (tools in listOf(setOf(LedgerTool.NAME), emptySet())) {
                val body = client.body(JSONArray(), tools)
                val on = value != null
                assertEquals(if (on) "enabled" else "disabled", body.getJSONObject("thinking").getString("type"))
                assertEquals(value, body.opt("reasoning_effort"))
                assertEquals(!on, body.has("temperature"))
                assertEquals(on, body.getInt("max_tokens") > 4096)
                assertFalse(body.has("enable_thinking"))
            }
        }
    }

    @Test fun `GPT 对话使用独立地址和思考参数 支持流式工具调用`() {
        for (model in VisionModel.gptModels) {
            assertEquals("https://api.openai.com/v1/chat/completions", model.endpoint)
            assertNull(VisionModel.of(model.key))
            assertEquals(model, VisionModel.chatOf(model.key))
            for ((effort, value) in ChatEffort.entries.zip(listOf("none", "low", "high", "xhigh"))) {
                val body = LedgerClient(model, "test", effort).body(JSONArray(), setOf(LedgerTool.NAME))
                assertEquals(value, body.getString("reasoning_effort"))
                assertEquals(model.modelId, body.getString("model"))
                assertTrue(body.getBoolean("stream"))
                assertTrue(body.has("max_completion_tokens"))
                assertTrue(body.has("tools"))
                assertFalse(listOf("max_tokens", "thinking", "enable_thinking", "temperature").any(body::has))
            }
        }
    }

    @Test fun `百炼仅用自身开关 强制思考不可关闭 中转网关仅发公共字段`() {
        val qwen = VisionModel.Builtin(BuiltinModel.Qwen4Max)
        for (mode in ChatEffort.options(qwen)) {
            val body = LedgerClient(qwen, "test", mode).body(JSONArray(), emptySet())
            assertEquals(mode == ChatEffort.HIGH, body.getBoolean("enable_thinking"))
            assertTrue(body.getBoolean("stream"))
            assertFalse(body.has("reasoning_effort"))
        }
        assertEquals(listOf(ChatEffort.HIGH), ChatEffort.options(VisionModel.Builtin(BuiltinModel.Glm54)))
        val gateway = VisionModel.Custom(CustomProvider("id", "网关", "https://example.org/v1", "gpt-5.4"))
        assertTrue(ChatEffort.options(gateway).isEmpty())
        val body = LedgerClient(gateway, "test", null).body(JSONArray(), setOf(LedgerTool.NAME))
        assertEquals(setOf("model", "messages", "max_tokens", "tools", "tool_choice"), body.keys().asSequence().toSet())
    }

    @Test fun `思考片段只随本轮工具请求回传 不进入可见回答`() {
        val stream = """
            data: {"choices":[{"delta":{"reasoning_content":"片段"}}]}
            data: {"choices":[{"delta":{"reasoning_content":"二"}}]}
            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"query_ledger","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}
            data: [DONE]
        """.trimIndent()
        val turn = LedgerClient.read(stream.reader().buffered(), true) { fail("不应展示思考片段") }
        assertEquals("", turn.text)
        assertEquals("片段二", turn.assistantMessage().getString("reasoning_content"))
    }

    @Test
    fun `语音只用音频转写且输入是16k单声道WAV`() {
        val pcm = byteArrayOf(4, 5, 6, 7)
        val wav = VoiceInput.wav(pcm)
        val buffer = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(16000, buffer.getInt(24))
        assertEquals(1, buffer.getShort(22).toInt())
        assertEquals(16, buffer.getShort(34).toInt())
        assertEquals(4, buffer.getInt(40))
        assertArrayEquals(pcm, wav.copyOfRange(44, wav.size))
        val body = VoiceInput.body(wav)
        assertEquals("qwen3.8-omni-flash", body.getString("model"))
        assertFalse(body.has("tools"))
        val audio = body.getJSONArray("messages").getJSONObject(0).getJSONArray("content").getJSONObject(0)
        assertTrue(audio.getJSONObject("input_audio").getString("data").startsWith("data:audio/wav;base64,"))
        assertEquals("text", body.getJSONArray("modalities").getString(0))
    }

    @Test
    fun `实时语音只取输入转写 不采纳助手回答`() {
        assertEquals("wss://ws-test.cn-beijing.maas.aliyuncs.com/api-ws/v1/realtime?model=qwen-audio-3.1-realtime-flash",
            RealtimeVoice.endpoint("ws-test"))
        assertTrue(runCatching { VoiceInput.endpoint("example.com/") }.isFailure)
        assertTrue(JSONObject(RealtimeVoice.setup).getJSONObject("session").isNull("turn_detection"))
        var ready = false
        var preview = ""
        var text = ""
        fun receive(event: String) = RealtimeVoice.handle(JSONObject(event), { ready = true }, { preview = it }, { text = it })
        receive("""{"type":"session.updated"}""")
        assertTrue(ready)
        receive("""{"type":"conversation.item.input_audio_transcription.delta","text":"本月","stash":"加油"}""")
        assertEquals("本月加油", preview)
        receive("""{"type":"response.text.done","text":"模型回复"}""")
        assertEquals("", text)
        receive("""{"type":"conversation.item.input_audio_transcription.completed","transcript":"本月加油多少钱"}""")
        assertEquals("本月加油多少钱", text)
        assertThrows(AssistantError::class.java) { receive("""{"type":"error"}""") }
    }

    @Test
    fun `DeepSeek 查账仅开放一个工具 解读关闭工具`() {
        val client = LedgerClient(VisionModel.default, "abc", ChatEffort.HIGH)
        val plan = client.body(JSONArray(), setOf(LedgerTool.NAME))
        assertEquals("deepseek-flash", plan.getString("model"))
        assertEquals("auto", plan.getString("tool_choice"))
        assertEquals(LedgerTool.NAME, plan.getJSONArray("tools").getJSONObject(0).getJSONObject("function").getString("name"))
        assertFalse(client.body(JSONArray(), emptySet()).has("tools"))
        assertTrue(client.body(JSONArray(), emptySet()).getBoolean("stream"))
        val reply = """{"choices":[{"message":{"tool_calls":[{"id":"one","function":{"name":"query_ledger","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}"""
        assertEquals(ToolCall("one", LedgerTool.NAME, "{}"), LedgerClient.read(reply.reader().buffered(), false) {}.calls.single())
        assertThrows(AssistantError::class.java) {
            LedgerClient.read(reply.replace("one", "").reader().buffered(), false) {}
        }
    }

    @Test
    fun `流式参数按序拼接且拒绝截断的响应`() {
        val stream = """
            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"query_ledger","arguments":"{"}}]}}]}
            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"}"}}]},"finish_reason":"tool_calls"}]}
            data: [DONE]
        """.trimIndent()
        assertEquals("{}", LedgerClient.read(stream.reader().buffered(), true) {}.calls.single().arguments)
        assertThrows(AssistantError::class.java) { LedgerClient.read(stream.substringBefore("[DONE]").reader().buffered(), true) {} }
    }

    @Test
    fun `流式解读忽略思考只展示正文`() {
        val stream = """
            data: {"choices":[{"delta":{"reasoning_content":"隐藏"}}]}
            data: {"choices":[{"delta":{"content":"买菜"}}]}
            data: {"choices":[{"delta":{"content":"减少"},"finish_reason":"stop"}]}
            data: [DONE]
        """.trimIndent()
        val parts = mutableListOf<String>()
        assertEquals("买菜减少", LedgerClient.read(stream.reader().buffered(), true) { parts.add(it) }.text)
        assertEquals(listOf("买菜", "买菜减少"), parts)
    }
}
