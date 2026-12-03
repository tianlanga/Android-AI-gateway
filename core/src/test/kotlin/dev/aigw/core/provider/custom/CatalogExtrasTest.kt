package dev.aigw.core.provider.custom

import com.google.gson.JsonParser
import dev.aigw.core.gateway.CustomProviderConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CatalogExtrasTest {
    @Test
    fun metadataSurvivesConfigReload() {
        val extra = catalogExtras(JsonParser.parseString("""{"rate":"0.25x","input_modalities":["text","image"],"supports_tools":true}""").asJsonObject)
        val config = CustomProviderConfig("test", "Test", "https://example.com", emptyList(), models = listOf("sample"), catalogExtra = mapOf("sample" to extra))
        val model = CustomProvider(checkNotNull(CustomProviderConfig.fromJson(config.toJson()))).listModels(null).models.single()
        assertEquals("0.25x", model.extra["rate"])
        assertEquals("true", model.extra["vision"])
        assertEquals("true", model.extra["tools"])
        assertTrue(catalogExtras(JsonParser.parseString("""{"id":"sample","pricing":{"prompt":2}}""").asJsonObject).isEmpty())
    }
}
