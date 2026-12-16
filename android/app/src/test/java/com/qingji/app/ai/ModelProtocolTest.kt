package com.qingji.app.ai

import com.qingji.app.recognize.VisionModel
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ModelProtocolTest {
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
        val client = LedgerClient(VisionModel.default, "abc")
        val plan = client.body("规则", "问题", true)
        assertEquals("deepseek-flash", plan.getString("model"))
        assertEquals(1, plan.getJSONArray("tools").length())
        assertEquals(LedgerTool.NAME, plan.getJSONObject("tool_choice").getJSONObject("function").getString("name"))
        assertFalse(client.body("解读", "汇总", false).has("tools"))
        assertTrue(client.body("解读", "汇总", false).getBoolean("stream"))
        val reply = """{"choices":[{"message":{"tool_calls":[{"function":{"name":"query_ledger","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}"""
        assertEquals("{}", LedgerClient.read(reply.reader().buffered(), false, true) {})
        assertThrows(AssistantError::class.java) {
            LedgerClient.read(reply.replace("query_ledger", "clear").reader().buffered(), false, true) {}
        }
    }

    @Test
    fun `流式参数按序拼接且拒绝截断的响应`() {
        val stream = """
            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"name":"query_ledger","arguments":"{"}}]}}]}
            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"}"}}]},"finish_reason":"tool_calls"}]}
            data: [DONE]
        """.trimIndent()
        assertEquals("{}", LedgerClient.read(stream.reader().buffered(), true, true) {})
        assertThrows(AssistantError::class.java) { LedgerClient.read(stream.substringBefore("[DONE]").reader().buffered(), true, true) {} }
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
        assertEquals("买菜减少", LedgerClient.read(stream.reader().buffered(), true, false) { parts.add(it) })
        assertEquals(listOf("买菜", "买菜减少"), parts)
    }
}
