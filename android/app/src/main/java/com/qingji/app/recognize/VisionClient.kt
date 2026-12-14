package com.qingji.app.recognize

import com.qingji.app.util.Trace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * 把一张截图发给视觉模型，换回一笔结构化交易。
 *
 * 只做「一次请求 → 一次解析」，不重试、不缓存、不落盘：
 * 图片字节在调用方手里，调用结束就可以丢。
 */
object VisionClient {

    private const val MAX_TOKENS = 384
    private const val MAX_TOKENS_THINKING = 2048

    suspend fun recognize(jpeg: ByteArray, model: VisionModel, key: String): Recognized =
        withContext(Dispatchers.IO) {
            ensureActive()
            val body = buildBody(jpeg, model)
            ensureActive()
            val conn = request(model, key)
            val raw = exchange(conn) {
                post(conn, body)
                if (model.streaming) readStream(conn, model) else readOnce(conn, model)
            }
            ensureActive()
            val payment = try {
                decodeArguments(raw)
            } catch (e: VisionException) {
                // 只有判失败时才打原文：正常识别不把商户名写进日志
                Trace.d("vision raw rejected: $raw")
                throw e
            }
            VisionMapping.toRecognized(payment) ?: run {
                Trace.d("vision mapping rejected: $payment")
                throw VisionException.InvalidResponse
            }
        }

    // ------------------------------------------------------------ 请求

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

    private fun post(conn: HttpURLConnection, body: String) {
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        } catch (e: IOException) {
            Trace.d("vision post failed: $e")
            throw VisionException.Network
        }
    }

    private fun request(model: VisionModel, key: String): HttpURLConnection {
        val conn = URL(model.endpoint).openConnection() as HttpURLConnection
        if (model is VisionModel.Custom) conn.instanceFollowRedirects = false
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 15_000
        // 自定义供应商走中转网关，排队时间不受我们控制：实测同一张图 4–10 秒，
        // 偶尔能拖到 60 秒以上。给 30 秒会把这种抖动直接判成「连不上」，
        // 白等一场还拿不到结果，所以一律给足 90 秒。
        conn.readTimeout = when {
            model is VisionModel.Custom -> 90_000
            model.thinking -> 60_000
            else -> 30_000
        }
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Authorization", "Bearer $key")
        conn.setRequestProperty("Accept", if (model.streaming) "text/event-stream" else "application/json")
        return conn
    }

    internal fun buildBody(jpeg: ByteArray, model: VisionModel): String {
        val image = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg)
        val content = JSONArray().apply {
            put(JSONObject().put("type", "text").put("text", "识别这张图片。"))
            put(
                JSONObject()
                    .put("type", "image_url")
                    .put("image_url", JSONObject().put("url", image))
            )
        }
        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", VisionPrompt.instructions()))
            put(JSONObject().put("role", "user").put("content", content))
        }
        val function = JSONObject()
            .put("name", VisionPrompt.TOOL)
            .put("strict", true)
            .put("parameters", JSONObject(VisionPrompt.schema()))
        val tools = JSONArray().put(JSONObject().put("type", "function").put("function", function))
        val choice = JSONObject()
            .put("type", "function")
            .put("function", JSONObject().put("name", VisionPrompt.TOOL))

        return JSONObject()
            .put("model", model.modelId)
            .put("max_tokens", if (model.thinking) MAX_TOKENS_THINKING else MAX_TOKENS)
            .put("messages", messages)
            .put("tools", tools)
            .put("tool_choice", choice)
            .apply {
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
            .toString()
    }

    // ------------------------------------------------------------ 响应

    private fun readOnce(conn: HttpURLConnection, model: VisionModel): String {
        val code = status(conn)
        if (code != 200) throw errorFor(code, model)
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        return try {
            val choice = JSONObject(text).getJSONArray("choices").getJSONObject(0)
            if (choice.optString("finish_reason") != "tool_calls") throw VisionException.InvalidResponse
            val calls = choice.getJSONObject("message").optJSONArray("tool_calls")
                ?: throw VisionException.InvalidResponse
            if (calls.length() != 1) throw VisionException.InvalidResponse
            val fn = calls.getJSONObject(0).optJSONObject("function") ?: throw VisionException.InvalidResponse
            if (fn.optString("name") != VisionPrompt.TOOL) throw VisionException.InvalidResponse
            fn.optString("arguments").takeIf { it.isNotEmpty() } ?: throw VisionException.InvalidResponse
        } catch (e: VisionException) {
            throw e
        } catch (_: Exception) {
            throw VisionException.InvalidResponse
        }
    }

    /**
     * 百炼走 SSE：tool_calls 的 arguments 是一段一段拼出来的，
     * 必须按 index=0 累加，最后再整体当 JSON 解析。
     */
    private fun readStream(conn: HttpURLConnection, model: VisionModel): String {
        val code = status(conn)
        if (code != 200) throw errorFor(code, model)

        val name = StringBuilder()
        val args = StringBuilder()
        var finish: String? = null
        var done = false
        try {
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val payload = line.substring(5).trim()
                    if (payload.isEmpty()) continue
                    if (payload == "[DONE]") {
                        done = true
                        break
                    }
                    val chunk = try {
                        JSONObject(payload)
                    } catch (_: Exception) {
                        throw VisionException.InvalidResponse
                    }
                    val choice = chunk.optJSONArray("choices")?.optJSONObject(0) ?: continue
                    val delta = choice.optJSONObject("delta")
                    val calls = delta?.optJSONArray("tool_calls")
                    if (calls != null) {
                        for (i in 0 until calls.length()) {
                            val call = calls.getJSONObject(i)
                            if (call.optInt("index", 0) != 0) continue
                            val fn = call.optJSONObject("function") ?: continue
                            if (fn.has("name")) name.append(fn.optString("name"))
                            if (fn.has("arguments")) args.append(fn.optString("arguments"))
                        }
                    }
                    if (!choice.isNull("finish_reason")) {
                        finish = choice.optString("finish_reason")
                    }
                }
            }
        } catch (e: VisionException) {
            throw e
        } catch (_: IOException) {
            throw VisionException.Network
        }
        if (!done || finish != "tool_calls" || name.toString() != VisionPrompt.TOOL) {
            throw VisionException.InvalidResponse
        }
        return args.toString().takeIf { it.isNotEmpty() } ?: throw VisionException.InvalidResponse
    }

    /**
     * arguments 是一段 JSON 字符串，字段必须与 schema 一致，多一个都不收。
     * 例外：[VisionPrompt.OPTIONAL] 里的字段可以缺省，缺省按 0 处理——部分服务商在
     * strict 模式下仍会省掉值为 0 的键，为此把整笔判失败不值当。
     */
    private fun decodeArguments(raw: String): ExtractedPayment {
        val obj = try {
            JSONObject(raw)
        } catch (_: Exception) {
            throw VisionException.InvalidResponse
        }
        val keys = obj.keys().asSequence().toSet()
        if (!VisionPrompt.acceptsFields(keys)) throw VisionException.InvalidResponse

        val kind = PaymentKind.of(obj.optString("kind")) ?: throw VisionException.InvalidResponse

        fun centsOf(key: String, missing: Long?): Long {
            if (obj.isNull(key)) {
                return missing ?: throw VisionException.InvalidResponse
            }
            return when (val n = obj.opt(key)) {
                is Int -> n.toLong()
                is Long -> n
                is Number -> n.toLong()
                else -> throw VisionException.InvalidResponse
            }
        }

        fun str(key: String): String? = if (obj.isNull(key)) null else obj.optString(key).ifEmpty { null }
        return ExtractedPayment(
            kind = kind,
            amountCents = centsOf("amount_cents", missing = null),
            merchant = str("merchant"),
            paidAt = str("paid_at"),
            category = str("category"),
            deductCents = centsOf("deduct_cents", missing = 0L)
        )
    }

    private fun status(conn: HttpURLConnection): Int = try {
        conn.responseCode
    } catch (e: IOException) {
        Trace.d("vision status failed: $e")
        throw VisionException.Network
    }

    private fun errorFor(code: Int, model: VisionModel): VisionException = when (code) {
        400, 404 -> VisionException.ModelUnavailable(model.modelId)
        401, 403 -> VisionException.Credentials(model.supplierTitle)
        402 -> VisionException.Balance
        429 -> VisionException.RateLimited
        else -> VisionException.Service
    }
}

/** 识别失败的原因，文案直接给用户看 */
sealed class VisionException(message: String) : Exception(message) {
    object MissingModel : VisionException("请先在「设置 → 识别模型」选择服务商。")
    object MissingKey : VisionException("还没有填 API Key。去「设置 → 截图识别」里填一个再试。")
    object Network : VisionException("连不上识别服务，检查一下网络。")
    object Balance : VisionException("识别服务的账户余额不足。")
    object RateLimited : VisionException("请求太频繁了，等一会儿再试。")
    object Service : VisionException("识别服务暂时处理不了这张图。")
    object InvalidResponse : VisionException("模型返回的字段不完整或不合规，轻记没有保存。重试或换个模型。")
    class ModelUnavailable(id: String) : VisionException("服务商不接受 $id 的请求，换个模型试试。")
    class Credentials(supplier: String) :
        VisionException("$supplier 的 API Key 无效，或者这个 Key 没有模型权限。")
}
