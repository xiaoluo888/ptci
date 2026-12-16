package com.qingji.app.ai

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.Base64

/** 手动提交音频，只消费输入转写事件，不请求模型回答。 */
internal object RealtimeVoice {
    const val MODEL = "qwen-audio-3.1-realtime-flash"
    private val client by lazy { OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false).build() }
    private const val PREFIX = "conversation.item.input_audio_transcription."
    val setup = """{"type":"session.update","session":{"modalities":["text"],"input_audio_format":"pcm","turn_detection":null,"input_audio_transcription":{"language":"zh"}}}"""

    fun endpoint(workspace: String): String {
        val host = java.net.URI(VoiceInput.endpoint(workspace)).host
        return "wss://$host/api-ws/v1/realtime?model=$MODEL"
    }

    fun handle(event: JSONObject, ready: () -> Unit, preview: (String) -> Unit, result: (String) -> Unit) {
        when (event.getString("type")) {
            "session.updated" -> ready()
            PREFIX + "delta" -> preview(event.optString("text") + event.optString("stash"))
            PREFIX + "completed" -> {
                val text = event.getString("transcript").trim()
                if (text.isBlank()) throw AssistantError("没听清，请再说一次。")
                result(text)
            }
            "error", PREFIX + "failed" -> throw AssistantError("实时转写失败，请检查百炼权限或切换语音模型。")
        }
    }

    suspend fun transcribe(
        key: String, workspace: String, finished: () -> Boolean, elapsed: (Int) -> Unit,
        preview: (String) -> Unit, submitting: () -> Unit
    ): String {
        val ready = CompletableDeferred<Unit>()
        val result = CompletableDeferred<String>()
        fun fail(error: Exception) {
            ready.completeExceptionally(error)
            result.completeExceptionally(error)
        }
        val request = Request.Builder().url(endpoint(workspace)).header("Authorization", "Bearer $key").build()
        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(setup)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    handle(JSONObject(text), { ready.complete(Unit) }, preview, { result.complete(it) })
                } catch (e: Exception) {
                    fail(e)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                fail(AssistantError("无法连接实时语音，请检查网络、百炼 Key 和业务空间。"))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                fail(AssistantError("实时语音连接已关闭。"))
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }
        })
        try {
            withTimeoutOrNull(15000) { ready.await() } ?: throw AssistantError("连接语音服务超时。")
            elapsed(0)
            VoiceInput.record(finished, elapsed) { frame ->
                if (result.isCompleted) result.await()
                val data = Base64.getEncoder().encodeToString(frame)
                if (!socket.send("""{"type":"input_audio_buffer.append","audio":"$data"}""")) {
                    throw AssistantError("实时语音连接中断。")
                }
            }
            submitting()
            if (!socket.send("""{"type":"input_audio_buffer.commit"}""")) throw AssistantError("录音提交失败。")
            return withTimeoutOrNull(20000) { result.await() } ?: throw AssistantError("等待转写超时。")
        } finally {
            socket.cancel()
        }
    }
}
