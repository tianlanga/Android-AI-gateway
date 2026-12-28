package dev.aigw.core.provider.custom

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** Stateless Responses bridge. Caller resolves the upstream stream policy. */
internal object ResponsesAdapter {
    fun request(raw: String, stream: Boolean = false): String {
        val src = JsonParser.parseString(raw).asJsonObject
        src.entrySet().removeAll { it.value.isJsonNull }
        val dst = JsonObject()
        for (key in listOf("model", "temperature", "top_p", "parallel_tool_calls", "metadata")) {
            src.get(key)?.let { dst.add(key, it.deepCopy()) }
        }
        dst.addProperty("stream", stream)
        dst.addProperty("store", false)
        (src.get("max_completion_tokens") ?: src.get("max_tokens") ?: src.get("max_output_tokens"))?.let { dst.add("max_output_tokens", it) }
        val input = JsonArray()
        val instructions = mutableListOf<String>()
        src.getAsJsonArray("messages")?.forEach { element ->
            val msg = element.asJsonObject
            val role = msg.get("role").asString
            val system = msg.get("content")
            if (input.size() == 0 && role == "system" && system != null) {
                val instruction = when {
                    system.isJsonPrimitive -> system.asString
                    system.isJsonArray && system.asJsonArray.all { it.asJsonObject.get("type")?.asString == "text" } ->
                        system.asJsonArray.joinToString("\n") { it.asJsonObject.get("text").asString }
                    else -> null
                }
                if (instruction != null) {
                    instructions.add(instruction)
                    return@forEach
                }
            }
            if (role == "tool") {
                input.add(JsonObject().apply {
                    addProperty("type", "function_call_output")
                    add("call_id", msg.get("tool_call_id"))
                    val output = msg.get("content")
                    addProperty("output", when {
                        output == null || output.isJsonNull -> ""
                        output.isJsonPrimitive -> output.asString
                        output.isJsonArray && output.asJsonArray.all { it.asJsonObject.get("type")?.asString == "text" } ->
                            output.asJsonArray.joinToString("\n") { it.asJsonObject.get("text").asString }
                        else -> output.toString()
                    })
                })
            } else {
                val content = msg.get("content")
                if (content != null && !content.isJsonNull) {
                    val parts = JsonArray()
                    if (content.isJsonPrimitive) {
                        parts.add(textPart(role, content.asString))
                    } else if (content.isJsonArray) {
                        content.asJsonArray.forEach { item ->
                            val part = item.asJsonObject
                            when (part.get("type")?.asString) {
                                "text" -> parts.add(textPart(role, part.get("text").asString))
                                "image_url" -> parts.add(JsonObject().apply {
                                    addProperty("type", "input_image")
                                    val image = part.getAsJsonObject("image_url")
                                    add("image_url", image.get("url"))
                                    image.get("detail")?.let { add("detail", it) }
                                })
                                else -> error("Responses bridge does not support this content type")
                            }
                        }
                    }
                    input.add(JsonObject().apply {
                        addProperty("role", role)
                        add("content", parts)
                    })
                }
                msg.get("tool_calls")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { call ->
                    val obj = call.asJsonObject
                    val fn = obj.getAsJsonObject("function")
                    input.add(JsonObject().apply {
                        addProperty("type", "function_call")
                        add("call_id", obj.get("id"))
                        add("name", fn.get("name"))
                        add("arguments", fn.get("arguments"))
                    })
                }
            }
        }
        if (instructions.isNotEmpty()) dst.addProperty("instructions", instructions.joinToString("\n\n"))
        dst.add("input", input)
        src.getAsJsonArray("tools")?.let { tools ->
            dst.add("tools", JsonArray().apply {
                tools.forEach { tool ->
                    val obj = tool.asJsonObject
                    require(obj.get("type")?.asString == "function") { "Only function tools are supported" }
                    add(obj.getAsJsonObject("function").deepCopy().apply { addProperty("type", "function") })
                }
            })
        }
        src.get("tool_choice")?.let { choice ->
            dst.add("tool_choice", if (choice.isJsonObject) JsonObject().apply {
                addProperty("type", "function")
                add("name", choice.asJsonObject.getAsJsonObject("function").get("name"))
            } else choice)
        }
        src.getAsJsonObject("response_format")?.let { format ->
            val type = format.get("type")?.asString
            val converted = if (type == "json_schema") {
                format.getAsJsonObject("json_schema").deepCopy().apply { addProperty("type", type) }
            } else format.deepCopy()
            dst.add("text", JsonObject().apply { add("format", converted) })
        }
        src.get("reasoning_effort")?.let {
            dst.add("reasoning", JsonObject().apply { add("effort", it) })
        }
        return dst.toString()
    }

    private fun textPart(role: String, text: String) = JsonObject().apply {
        addProperty("type", if (role == "assistant") "output_text" else "input_text")
        addProperty("text", text)
    }

    fun completion(raw: String): String {
        val src = JsonParser.parseString(raw).asJsonObject
        src.get("error")?.takeUnless { it.isJsonNull }?.let { error("Responses request failed: $it") }
        val status = src.get("status")?.asString
        require(status == "completed" || status == "incomplete") { "Responses request failed: ${src.get("error") ?: status}" }
        val text = StringBuilder()
        val refusal = StringBuilder()
        val calls = JsonArray()
        src.getAsJsonArray("output")?.forEach { element ->
            val item = element.asJsonObject
            when (item.get("type")?.asString) {
                "message" -> item.getAsJsonArray("content")?.forEach { content ->
                    val part = content.asJsonObject
                    when (part.get("type")?.asString) {
                        "output_text" -> text.append(part.get("text").asString)
                        "refusal" -> refusal.append(part.get("refusal").asString)
                    }
                }
                "function_call" -> calls.add(JsonObject().apply {
                    add("id", item.get("call_id"))
                    addProperty("type", "function")
                    add("function", JsonObject().apply {
                        add("name", item.get("name"))
                        add("arguments", item.get("arguments"))
                    })
                })
            }
        }
        require(text.isNotEmpty() || refusal.isNotEmpty() || calls.size() > 0) { "Responses returned no supported output" }
        return JsonObject().apply {
            add("id", src.get("id"))
            addProperty("object", "chat.completion")
            add("created", src.get("created_at"))
            add("model", src.get("model"))
            add("choices", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("index", 0)
                    addProperty("finish_reason", if (status == "incomplete") "length" else if (calls.size() > 0) "tool_calls" else "stop")
                    add("message", JsonObject().apply {
                        addProperty("role", "assistant")
                        addProperty("content", text.toString())
                        if (refusal.isNotEmpty()) addProperty("refusal", refusal.toString())
                        if (calls.size() > 0) add("tool_calls", calls)
                    })
                })
            })
            src.get("usage")?.takeIf { it.isJsonObject }?.asJsonObject?.let { usage ->
                add("usage", JsonObject().apply {
                    add("prompt_tokens", usage.get("input_tokens"))
                    add("completion_tokens", usage.get("output_tokens"))
                    add("total_tokens", usage.get("total_tokens"))
                })
            }
        }.toString()
    }
}
