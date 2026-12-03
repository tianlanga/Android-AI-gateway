package dev.aigw.core.provider

import com.google.gson.JsonParser

object CredentialBatch {
    const val MAX_CHARS = 512 * 1024
    const val MAX_ROWS = 100
    data class Parsed(val entries: List<String>, val skipped: Int)

    fun parse(provider: String, raw: String, onePerLine: Boolean = false): Parsed {
        require(raw.length <= MAX_CHARS) { "文件或文本过大" }
        val text = raw.trim().removePrefix("\uFEFF").trim()
        val entries = when {
            onePerLine -> text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
            text.startsWith("[") -> JsonParser.parseString(text).asJsonArray.map {
                when {
                    it.isJsonObject -> it.toString()
                    it.isJsonPrimitive && it.asJsonPrimitive.isString -> it.asString.trim()
                    else -> ""
                }
            }
            text.startsWith("{") -> {
                val single = runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull()
                if (single != null) listOf(text) else text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
            }
            provider == "raccoon" && text.lineSequence().firstOrNull().orEmpty().contains("Access Token", true) -> {
                val rows = csv(text)
                val index = rows.first().indexOfFirst { it.trim().equals("Access Token", true) }
                require(index >= 0) { "找不到 Access Token 列" }
                rows.drop(1).map { row -> row.getOrNull(index).orEmpty().trim() }
            }
            else -> text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        }
        require(entries.size <= MAX_ROWS) { "单次最多导入 $MAX_ROWS 条" }
        val unique = entries.filter(String::isNotBlank).distinct()
        return Parsed(unique, entries.size - unique.size)
    }

    private fun csv(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var index = 0
        fun endCell() { row.add(cell.toString()); cell.setLength(0) }
        fun endRow() { endCell(); rows.add(row.toList()); row.clear() }
        while (index < text.length) {
            val ch = text[index++]
            when {
                quoted && ch == '"' -> {
                    if (text.getOrNull(index) == '"') { cell.append(ch); index++ } else quoted = false
                }
                quoted -> cell.append(ch)
                ch == '"' && cell.isEmpty() -> quoted = true
                ch == ',' -> endCell()
                ch == '\n' || ch == '\r' -> {
                    if (ch == '\r' && text.getOrNull(index) == '\n') index++
                    endRow()
                }
                else -> cell.append(ch)
            }
        }
        require(!quoted) { "CSV 引号不完整" }
        if (row.isNotEmpty() || cell.isNotEmpty()) endRow()
        return rows
    }
}
