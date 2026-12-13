package dev.aigw.core.protocol

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.aigw.core.util.arrayOrNull
import dev.aigw.core.util.intOrNull
import dev.aigw.core.util.longOrNull
import dev.aigw.core.util.objOrNull
import dev.aigw.core.util.stringOrNull
import java.util.UUID

/** 一次请求一个实例；普通与 SSE 响应共用同一套输出项和用量格式。 */
internal class ResponsesOutput(private val model: String) {
    private val id = "resp_${UUID.randomUUID()}"
    private val created = System.currentTimeMillis() / 1000
    private var sequence = 0
    private var ended = false
    private var limited = false
    private var usage: JsonObject? = null
    private val items = mutableListOf<Item>()
    private val calls = mutableMapOf<Int, Item>()
    private var message: Item? = null

    private class Item(val index: Int, val tool: Boolean, val callId: String = "", val name: String = "") {
        val id = (if (tool) "fc_" else "msg_") + UUID.randomUUID()
        val buffer = StringBuilder()
        fun part(text: String) = JsonObject().apply {
            addProperty("type", "output_text")
            addProperty("text", text)
            add("annotations", JsonArray())
        }
        fun json(status: String) = JsonObject().apply {
            addProperty("id", this@Item.id)
            addProperty("status", status)
            if (tool) {
                addProperty("type", "function_call")
                addProperty("call_id", callId)
                addProperty("name", name)
                addProperty("arguments", buffer.toString())
            } else {
                addProperty("type", "message")
                addProperty("role", "assistant")
                add("content", JsonArray().apply { if (buffer.isNotEmpty()) add(part(buffer.toString())) })
            }
        }
    }

    private fun response(status: String) = JsonObject().apply {
        addProperty("object", "response")
        addProperty("id", id)
        addProperty("model", model)
        addProperty("created_at", created)
        addProperty("status", status)
        addProperty("store", false)
        addProperty("parallel_tool_calls", true)
        add("tools", JsonArray())
        add("error", JsonNull.INSTANCE)
        add("incomplete_details", if (limited) JsonObject().apply { addProperty("reason", "max_output_tokens") } else JsonNull.INSTANCE)
        add("output", JsonArray().apply { items.forEach { add(it.json(status)) } })
        usage?.let { counts ->
            val input = counts.longOrNull("prompt_tokens") ?: 0L
            val output = counts.longOrNull("completion_tokens") ?: 0L
            add("usage", JsonObject().apply {
                addProperty("input_tokens", input)
                addProperty("output_tokens", output)
                addProperty("total_tokens", counts.longOrNull("total_tokens") ?: input + output)
                add("input_tokens_details", JsonObject().apply {
                    addProperty("cached_tokens", counts.objOrNull("prompt_tokens_details")?.longOrNull("cached_tokens") ?: 0L)
                })
                add("output_tokens_details", JsonObject().apply {
                    addProperty("reasoning_tokens", counts.objOrNull("completion_tokens_details")?.longOrNull("reasoning_tokens") ?: 0L)
                })
            })
        }
    }

    private fun StringBuilder.event(type: String, item: Item? = null, fields: JsonObject.() -> Unit) {
        val data = JsonObject().apply {
            addProperty("type", type)
            addProperty("sequence_number", sequence++)
            if (item != null) {
                addProperty("output_index", item.index)
                if (!type.startsWith("response.output_item.")) {
                    addProperty("item_id", item.id)
                    if (!item.tool) addProperty("content_index", 0)
                }
            }
            fields()
        }
        append("event: $type\ndata: $data\n\n")
    }

    private fun StringBuilder.startItem(item: Item) {
        items.add(item)
        event("response.output_item.added", item) { add("item", item.json("in_progress")) }
        if (!item.tool) event("response.content_part.added", item) { add("part", item.part("")) }
    }

    private fun StringBuilder.appendDelta(delta: JsonObject) {
        delta.stringOrNull("content")?.takeIf { it.isNotEmpty() }?.let { text ->
            val current = message ?: Item(items.size, false).also { message = it; startItem(it) }
            current.buffer.append(text)
            event("response.output_text.delta", current) { addProperty("delta", text) }
        }
        delta.arrayOrNull("tool_calls")?.forEachIndexed { i, raw ->
            val call = raw.asJsonObject
            val fn = call.objOrNull("function") ?: return@forEachIndexed
            val current = calls.getOrPut(call.intOrNull("index") ?: i) {
                Item(items.size, true, call.stringOrNull("id") ?: "call_${UUID.randomUUID()}", fn.stringOrNull("name").orEmpty())
                    .also { startItem(it) }
            }
            fn.stringOrNull("arguments")?.takeIf { it.isNotEmpty() }?.let { text ->
                current.buffer.append(text)
                event("response.function_call_arguments.delta", current) { addProperty("delta", text) }
            }
        }
    }

    private fun StringBuilder.accept(chunk: JsonObject) {
        chunk.objOrNull("usage")?.let { usage = it }
        val choice = chunk.arrayOrNull("choices")?.firstOrNull()?.asJsonObject ?: return
        if (choice.stringOrNull("finish_reason") == "length") limited = true
        (choice.objOrNull("delta") ?: choice.objOrNull("message"))?.let { appendDelta(it) }
    }

    fun completion(raw: String): String {
        StringBuilder().accept(JsonParser.parseString(raw).asJsonObject)
        return response(if (limited) "incomplete" else "completed").toString()
    }

    fun translate(line: String): String {
        if (ended || !line.startsWith("data:")) return ""
        val data = line.substringAfter(':').trim()
        if (data.isEmpty() || data == "[DONE]") return ""
        val chunk = JsonParser.parseString(data).asJsonObject
        if (chunk.objOrNull("error") != null) return finish("上游流返回错误")
        return buildString {
            if (sequence == 0) {
                event("response.created") { add("response", response("in_progress")) }
                event("response.in_progress") { add("response", response("in_progress")) }
            }
            accept(chunk)
        }
    }

    fun finish(error: String? = null): String {
        if (ended) return ""
        ended = true
        if (error != null || items.isEmpty()) return buildString {
            event("response.failed") {
                add("response", response("failed").apply {
                    add("error", JsonObject().apply {
                        addProperty("code", "server_error")
                        addProperty("message", error ?: "上游没有返回内容")
                    })
                })
            }
        }
        val status = if (limited) "incomplete" else "completed"
        return buildString {
            for (item in items) {
                val text = item.buffer.toString()
                if (item.tool) {
                    event("response.function_call_arguments.done", item) {
                        addProperty("arguments", text)
                        addProperty("name", item.name)
                    }
                } else {
                    event("response.output_text.done", item) { addProperty("text", text) }
                    event("response.content_part.done", item) { add("part", item.part(text)) }
                }
                event("response.output_item.done", item) { add("item", item.json(status)) }
            }
            event("response.$status") { add("response", response(status)) }
        }
    }
}
