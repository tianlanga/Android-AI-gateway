package dev.aigw.core.protocol

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.aigw.core.util.arrayOrNull
import dev.aigw.core.util.objOrNull
import dev.aigw.core.util.stringOrNull

/** 无状态 Responses 入站。沿用网关的 Chat 消息、工具和隐私处理。 */
internal object ResponsesInput {
    fun convert(raw: String): String {
        val src = JsonParser.parseString(raw).asJsonObject
        require(src.stringOrNull("previous_response_id").isNullOrBlank() && !src.hasValue("conversation")) {
            "不支持服务端会话续接，请在 input 中传入完整对话"
        }
        require(src.get("background")?.takeIf { it.isJsonPrimitive }?.asBoolean != true) { "不支持后台任务" }
        val out = JsonObject()
        for (field in listOf("model", "stream", "temperature", "top_p", "parallel_tool_calls", "metadata", "max_output_tokens")) {
            if (src.hasValue(field)) out.add(if (field == "max_output_tokens") "max_completion_tokens" else field, src.get(field))
        }
        val messages = JsonArray()
        src.stringOrNull("instructions")?.takeIf { it.isNotBlank() }?.let { messages.add(message("system", it)) }
        val input = src.get("input") ?: error("缺少 input")
        when {
            input.isJsonPrimitive && input.asJsonPrimitive.isString -> messages.add(message("user", input.asString))
            input.isJsonArray -> input.asJsonArray.forEach { append(messages, it.asJsonObject) }
            else -> error("input 应为文本或消息数组")
        }
        require(messages.size() > 0) { "input 不能为空" }
        out.add("messages", messages)
        src.arrayOrNull("tools")?.let { tools ->
            out.add("tools", JsonArray().apply { tools.forEach { add(function(it.asJsonObject)) } })
        }
        if (src.hasValue("tool_choice")) {
            val choice = src.get("tool_choice")
            out.add("tool_choice", if (choice.isJsonObject) function(choice.asJsonObject) else choice)
        }
        src.objOrNull("reasoning")?.stringOrNull("effort")?.let { out.addProperty("reasoning_effort", it) }
        src.objOrNull("text")?.objOrNull("format")?.let { format ->
            out.add("response_format", if (format.stringOrNull("type") == "json_schema") JsonObject().apply {
                addProperty("type", "json_schema")
                add("json_schema", format.deepCopy().apply { remove("type") })
            } else format)
        }
        return out.toString()
    }

    private fun JsonObject.hasValue(key: String) = get(key)?.isJsonNull == false

    private fun message(role: String, text: String) = JsonObject().apply {
        addProperty("role", role)
        addProperty("content", text)
    }

    private fun function(item: JsonObject) = JsonObject().apply {
        require(item.stringOrNull("type") == "function") { "目前只支持 function 工具" }
        addProperty("type", "function")
        add("function", item.deepCopy().apply { remove("type") })
    }

    private fun append(messages: JsonArray, item: JsonObject) {
        when (item.stringOrNull("type") ?: "message") {
            "message" -> {
                val role = item.stringOrNull("role") ?: error("消息缺少 role")
                require(role in setOf("user", "system", "assistant", "developer")) { "不支持的消息角色" }
                messages.add(JsonObject().apply {
                    addProperty("role", role)
                    add("content", content(item.get("content") ?: error("消息缺少 content")))
                })
            }
            "function_call" -> {
                val call = JsonObject().apply {
                    addProperty("type", "function")
                    addProperty("id", item.stringOrNull("call_id") ?: error("缺少 call_id"))
                    add("function", JsonObject().apply {
                        add("name", item.get("name"))
                        add("arguments", item.get("arguments"))
                    })
                }
                val last = messages.lastOrNull()?.asJsonObject
                val assistant = last?.takeIf { it.stringOrNull("role") == "assistant" }
                    ?: message("assistant", "").also { messages.add(it) }
                val calls = assistant.arrayOrNull("tool_calls") ?: JsonArray().also { assistant.add("tool_calls", it) }
                calls.add(call)
            }
            "function_call_output" -> {
                val output = item.get("output") ?: error("缺少工具结果")
                val text = if (output.isJsonPrimitive) output.asString else output.toString()
                messages.add(message("tool", text).apply {
                    addProperty("tool_call_id", item.stringOrNull("call_id") ?: error("缺少 call_id"))
                })
            }
            "reasoning" -> Unit // 不把客户端回传的推理元数据冒充用户消息。
            else -> error("不支持该 input 类型")
        }
    }

    private fun content(value: JsonElement): JsonElement {
        if (value.isJsonPrimitive && value.asJsonPrimitive.isString) return value
        val parts = JsonArray()
        value.asJsonArray.forEach { raw ->
            val part = raw.asJsonObject
            parts.add(JsonObject().apply {
                when (part.stringOrNull("type")) {
                    "input_text", "output_text", "text" -> {
                        addProperty("type", "text")
                        add("text", part.get("text") ?: error("缺少 text"))
                    }
                    "input_image" -> {
                        addProperty("type", "image_url")
                        add("image_url", JsonObject().apply {
                            addProperty("url", part.stringOrNull("image_url") ?: error("需要 image_url"))
                            part.stringOrNull("detail")?.let { addProperty("detail", it) }
                        })
                    }
                    else -> error("不支持此内容类型")
                }
            })
        }
        if (parts.all { it.asJsonObject.stringOrNull("type") == "text" }) {
            return com.google.gson.JsonPrimitive(parts.joinToString("") { it.asJsonObject.get("text").asString })
        }
        return parts
    }
}
