package com.qingji.app.recognize

import com.qingji.app.util.Trace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal object ModelHttp {
    // HttpURLConnection 是阻塞调用，取消协程时主动断开，迟到的响应也不再交给界面。
    internal suspend fun <T> exchange(conn: HttpURLConnection, block: () -> T): T =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation {
                // 取消通常来自主线程，关闭网络连接也交给 IO 线程。
                Dispatchers.IO.asExecutor().execute { conn.disconnect() }
            }
            if (!continuation.isActive) return@suspendCancellableCoroutine
            try {
                continuation.resumeWith(runCatching(block))
            } finally {
                if (!continuation.isCancelled) conn.disconnect()
            }
        }

    fun post(conn: HttpURLConnection, body: String) {
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        } catch (e: IOException) {
            Trace.d("vision post failed: $e")
            throw VisionException.Network
        }
    }

    fun request(model: VisionModel, key: String): HttpURLConnection {
        val conn = URL(model.endpoint).openConnection() as HttpURLConnection
        if (model is VisionModel.Custom || model == VisionModel.A6Api) conn.instanceFollowRedirects = false
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 15_000
        // 自定义供应商走中转网关，排队时间不受我们控制：实测同一张图 4–10 秒，
        // 偶尔能拖到 60 秒以上。给 30 秒会把这种抖动直接判成「连不上」，
        // 白等一场还拿不到结果，所以一律给足 90 秒。
        conn.readTimeout = when {
            model is VisionModel.Custom || model == VisionModel.A6Api -> 90_000
            model.thinking -> 60_000
            else -> 30_000
        }
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Authorization", "Bearer $key")
        conn.setRequestProperty("Accept", if (model.streaming) "text/event-stream" else "application/json")
        return conn
    }

    fun options(body: JSONObject, model: VisionModel) {
        with(body) {
            when (model.flavor) {
                VisionModel.Flavor.DeepSeek -> {
                    put("temperature", 0)
                    put("thinking", JSONObject().put("type", "disabled"))
                }
                VisionModel.Flavor.Bailian -> {
                    // 百炼只有在 stream=true 时才稳定吐出 tool_calls
                    put("enable_thinking", model.thinking)
                    put("stream", true)
                }
                // 自定义供应商只发公共字段。中转网关对多余字段直接 400，
                // 思考开关各家字段名不统一，交给服务端默认
                VisionModel.Flavor.OpenAI -> Unit
            }
        }
    }
}
