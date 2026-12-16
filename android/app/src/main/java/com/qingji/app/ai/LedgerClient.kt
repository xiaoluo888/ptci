package com.qingji.app.ai

import com.qingji.app.recognize.ModelHttp
import com.qingji.app.recognize.VisionModel
import com.qingji.app.recognize.VisionProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedReader
import java.net.SocketTimeoutException

internal open class AssistantError(message: String) : Exception(message)
internal class ModelError(message: String) : AssistantError(message)

internal data class ToolCall(val id: String, val name: String, val arguments: String) {
    fun json(): JSONObject = JSONObject().put("id", id).put("type", "function")
        .put("function", JSONObject().put("name", name).put("arguments", arguments))
}

internal data class ModelTurn(
    val text: String = "",
    val calls: List<ToolCall> = emptyList(),
    private val reasoning: String = ""
) {
    // 同一轮工具交互中，部分思考模型要求原样回传 reasoning_content。禁止展示、持久化或跨轮复用。
    fun assistantMessage(): JSONObject = JSONObject().put("role", "assistant")
        .put("content", text.ifEmpty { JSONObject.NULL })
        .put("tool_calls", JSONArray(calls.map { it.json() })).apply {
            if (reasoning.isNotEmpty()) put("reasoning_content", reasoning)
        }
}

internal typealias Completion = suspend (JSONArray, Set<String>, (String) -> Unit) -> ModelTurn

internal class LedgerClient(
    private val model: VisionModel,
    private val key: String,
    private val effort: ChatEffort?
) {
    init {
        val options = ChatEffort.options(model)
        require(if (effort == null) options.isEmpty() else effort in options)
    }

    private val thinking = effort != null && effort != ChatEffort.OFF

    // 截图识别的参数与对话独立。工具调用、补查和最终解读都使用同一档思考。
    private fun JSONObject.chatOptions() {
        val limit = if (thinking) 16384 else 1024
        when (model) {
            is VisionModel.Custom, VisionModel.A6Api -> put("max_tokens", if (model.thinking) 4096 else 1024)
            is VisionModel.Gpt -> {
                put("stream", true)
                put("max_completion_tokens", limit)
                put("reasoning_effort", requireNotNull(effort).openAI)
            }
            is VisionModel.Builtin -> {
                put("stream", true)
                put("max_tokens", limit)
                when (model.model.provider) {
                    VisionProvider.DeepSeek -> {
                        put("thinking", JSONObject().put("type", if (thinking) "enabled" else "disabled"))
                        if (thinking) put("reasoning_effort", requireNotNull(effort).deepSeek)
                        else put("temperature", 0)
                    }
                    VisionProvider.Bailian -> put("enable_thinking", thinking)
                }
            }
        }
    }

    internal fun body(messages: JSONArray, tools: Set<String>): JSONObject {
        return JSONObject().put("model", model.modelId).put("messages", messages)
            .apply {
                chatOptions()
                if (tools.isNotEmpty()) {
                    put("tools", JSONArray(tools.map { LedgerTool.definition(it) }))
                    put("tool_choice", "auto")
                }
            }
    }

    suspend fun complete(messages: JSONArray, tools: Set<String>, progress: (String) -> Unit): ModelTurn =
        withContext(Dispatchers.IO) {
            try {
                val request = body(messages, tools)
                val streaming = request.optBoolean("stream", false)
                val payload = request.toString()
                val conn = ModelHttp.request(model, key)
                conn.instanceFollowRedirects = false
                if (thinking) conn.readTimeout = 90_000
                if (streaming) conn.setRequestProperty("Accept", "text/event-stream")
                ModelHttp.exchange(conn) {
                    ModelHttp.post(conn, payload)
                    when (conn.responseCode) {
                        200 -> conn.inputStream.bufferedReader().use { read(it, streaming, progress) }
                        401 -> throw AssistantError("${model.supplierTitle} 认证失败（401），请检查该服务商的 API Key。")
                        403 -> throw AssistantError("${model.supplierTitle} 拒绝访问（403），请检查 ${model.modelId} 的使用权限或服务商限制。")
                        402 -> throw AssistantError("模型账户余额不足。")
                        429 -> throw AssistantError("请求太频繁，过一会儿再试。")
                        400, 404, 422 -> throw AssistantError("模型不接受请求，请换用支持工具调用的模型。")
                        else -> throw AssistantError("模型服务暂时不可用，请稍后重试。")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AssistantError) {
                throw e
            } catch (_: SocketTimeoutException) {
                throw AssistantError("等待${model.supplierTitle}响应超时，请稍后重试。")
            } catch (_: JSONException) {
                throw AssistantError("模型返回内容不完整，请重试。")
            } catch (_: Exception) {
                throw AssistantError("连接模型失败，请检查网络后重试。")
            }
        }

    private class Part {
        val id = StringBuilder()
        val name = StringBuilder()
        val arguments = StringBuilder()
    }

    companion object {
        // 部分模型会把内部工具标记混到正文。只接受结构化 tool_calls，不展示或执行文本指令。
        private val toolMarkup = Regex("""<[/]?(?:[｜|]DSML[｜|]|tool_call[s]?\b|function_call\b)""", RegexOption.IGNORE_CASE)

        fun read(reader: BufferedReader, stream: Boolean, progress: (String) -> Unit): ModelTurn {
            val parts = sortedMapOf<Int, Part>()
            val output = StringBuilder()
            val reasoning = StringBuilder()
            var finish = ""
            var done = !stream
            fun invalid(): Nothing = throw AssistantError("模型没有按要求返回结果，请换个问法或模型。")
            fun accept(choice: JSONObject) {
                if (!choice.isNull("finish_reason")) finish = choice.getString("finish_reason")
                val message = choice.optJSONObject(if (stream) "delta" else "message") ?: return
                if (!message.isNull("reasoning_content")) reasoning.append(message.getString("reasoning_content"))
                if (!message.isNull("content")) {
                    output.append(message.getString("content"))
                    if (output.length > 4096) invalid()
                    if (output.indexOf("<") >= 0 && toolMarkup.containsMatchIn(output)) {
                        throw AssistantError("模型没有正确调用查账工具，请重试。")
                    }
                    if (stream && parts.isEmpty() && output.indexOf("<") < 0) progress(output.toString())
                }
                if (reasoning.length > 131072) invalid()
                val calls = message.optJSONArray("tool_calls") ?: return
                for (i in 0 until calls.length()) {
                    val call = calls.getJSONObject(i)
                    val index = if (stream) call.optInt("index", i) else i
                    if (index !in 0 until LedgerAgent.MAX_CALLS) invalid()
                    val part = parts.getOrPut(index) { Part() }
                    if (!call.isNull("id")) part.id.append(call.getString("id"))
                    val fn = call.optJSONObject("function") ?: continue
                    if (!fn.isNull("name")) part.name.append(fn.getString("name"))
                    if (!fn.isNull("arguments")) part.arguments.append(fn.getString("arguments"))
                    if (part.arguments.length > 4096 || part.name.length > 80 || part.id.length > 256) invalid()
                }
            }
            if (stream) {
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.drop(5).trim()
                    if (data == "[DONE]") {
                        done = true
                        break
                    }
                    if (data.isNotBlank()) JSONObject(data).optJSONArray("choices")?.optJSONObject(0)?.let(::accept)
                }
            } else {
                accept(JSONObject(reader.readText()).getJSONArray("choices").getJSONObject(0))
            }
            if (!done) invalid()
            if (finish == "length") throw AssistantError("模型输出达到上限，请简化问题或调低思考强度。")
            if (parts.isEmpty()) {
                if (finish != "stop" || output.isBlank()) invalid()
                return ModelTurn(output.toString().trim())
            }
            if (finish != "tool_calls") invalid()
            val calls = parts.values.map {
                if (it.id.isBlank() || it.name.isBlank() || it.arguments.isBlank()) invalid()
                ToolCall(it.id.toString(), it.name.toString(), it.arguments.toString())
            }
            if (calls.distinctBy { it.id }.size != calls.size) invalid()
            return ModelTurn(output.toString(), calls, reasoning.toString())
        }
    }
}
