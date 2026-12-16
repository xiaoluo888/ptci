package com.qingji.app.ai

import com.qingji.app.recognize.ModelHttp
import com.qingji.app.recognize.VisionModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedReader

internal class AssistantError(message: String) : Exception(message)

/** 查账阶段只接收一次指定的工具调用，解读阶段关闭工具。 */
internal class LedgerClient(private val model: VisionModel, private val key: String) {
    internal fun body(system: String, input: String, tool: Boolean): JSONObject {
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", input))
        return JSONObject().put("model", model.modelId).put("messages", messages)
            .put("max_tokens", if (model.thinking) 4096 else 1024).apply {
                ModelHttp.options(this, model)
                if (!tool && model.flavor == VisionModel.Flavor.DeepSeek) put("stream", true)
                if (tool) {
                    val fn = JSONObject().put("name", LedgerTool.NAME).put("strict", true)
                        .put("parameters", JSONObject(LedgerTool.schema))
                    put("tools", JSONArray().put(JSONObject().put("type", "function").put("function", fn)))
                    put("tool_choice", JSONObject().put("type", "function")
                        .put("function", JSONObject().put("name", LedgerTool.NAME)))
                }
            }
    }

    suspend fun complete(system: String, input: String, tool: Boolean, progress: (String) -> Unit): String =
        withContext(Dispatchers.IO) {
            try {
                val request = body(system, input, tool)
                val streaming = request.optBoolean("stream", false)
                val payload = request.toString()
                val conn = ModelHttp.request(model, key)
                if (streaming) conn.setRequestProperty("Accept", "text/event-stream")
                ModelHttp.exchange(conn) {
                    ModelHttp.post(conn, payload)
                    when (conn.responseCode) {
                        200 -> conn.inputStream.bufferedReader().use { read(it, streaming, tool, progress) }
                        401, 403 -> throw AssistantError("API Key 无效或没有模型权限，请检查模型设置。")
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
            } catch (_: JSONException) {
                throw AssistantError("模型返回内容不完整，请重试。")
            } catch (_: Exception) {
                throw AssistantError("连接模型失败，请检查网络后重试。")
            }
        }

    companion object {
        fun read(reader: BufferedReader, stream: Boolean, tool: Boolean, progress: (String) -> Unit): String {
            val name = StringBuilder()
            val output = StringBuilder()
            var finish = ""
            var done = !stream
            fun invalid(): Nothing = throw AssistantError("模型没有按要求返回结果，请换个问法或模型。")
            fun accept(choice: JSONObject) {
                if (!choice.isNull("finish_reason")) finish = choice.getString("finish_reason")
                val message = choice.optJSONObject(if (stream) "delta" else "message") ?: return
                if (tool) {
                    val calls = message.optJSONArray("tool_calls") ?: return
                    if (calls.length() == 0) return
                    if (calls.length() != 1 || calls.getJSONObject(0).optInt("index", 0) != 0) invalid()
                    val fn = calls.getJSONObject(0).getJSONObject("function")
                    if (!fn.isNull("name")) name.append(fn.getString("name"))
                    if (!fn.isNull("arguments")) output.append(fn.getString("arguments"))
                } else if (!message.isNull("content")) {
                    output.append(message.getString("content"))
                    if (stream && output.length <= 4096) progress(output.toString())
                }
                if (output.length > 4096) invalid()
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
            if (!done || output.isBlank()) invalid()
            if (tool && (finish != "tool_calls" || name.toString() != LedgerTool.NAME)) invalid()
            if (!tool && finish != "stop") invalid()
            return output.toString().trim()
        }
    }
}
