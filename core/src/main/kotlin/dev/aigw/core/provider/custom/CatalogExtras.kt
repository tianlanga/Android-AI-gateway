package dev.aigw.core.provider.custom

import com.google.gson.JsonObject

/** Whitelist public catalogue metadata, never copy an arbitrary upstream object to clients. */
internal fun catalogExtras(item: JsonObject): Map<String, String> = buildMap {
    fun field(name: String) = item.get(name)?.takeIf { it.isJsonPrimitive }?.asString
    val caps = listOf("capabilities", "input_modalities", "supported_parameters").flatMap { name ->
        item.get(name)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it.takeIf { v -> v.isJsonPrimitive }?.asString?.lowercase() }.orEmpty()
    }.toSet()
    for ((key, aliases) in mapOf("vision" to listOf("image", "vision", "images"), "audio" to listOf("audio"), "tools" to listOf("tools", "tool_calls"), "reasoning" to listOf("reasoning", "reasoning_effort"), "search" to listOf("search"))) {
        if (aliases.any { it in caps || field("supports_$it")?.lowercase() in setOf("true", "yes", "1") }) put(key, "true")
    }
    (field("rate") ?: field("model_ratio"))?.takeIf { it.isNotBlank() }?.let { put("rate", it.take(128)) }
    (field("rateDiscount") ?: field("rate_discount"))?.takeIf { it.isNotBlank() }?.let { discount ->
        put("rateDiscount", discount.take(128))
        (field("rateDiscountTag") ?: field("rate_discount_tag"))?.takeIf { it.isNotBlank() }?.let { put("rateDiscountTag", it.take(256)) }
    }
    field("max_output_tokens")?.toLongOrNull()?.takeIf { it > 0 }?.let { put("maxOutput", it.toString()) }
}
