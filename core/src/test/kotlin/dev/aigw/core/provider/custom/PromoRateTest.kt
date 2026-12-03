package dev.aigw.core.provider.custom

import com.google.gson.JsonParser
import dev.aigw.core.gateway.OpenAiApi
import dev.aigw.core.provider.ProviderModel
import dev.aigw.core.provider.RoutedModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class PromoRateTest {
    private fun wire(raw: String) = JsonParser.parseString(OpenAiApi.modelList(listOf(
        RoutedModel("test", "Test", ProviderModel("sample", "Sample", extra = catalogExtras(JsonParser.parseString(raw).asJsonObject))),
    ))).asJsonObject.getAsJsonArray("data")[0].asJsonObject

    @Test
    fun baseAndPromotionStaySeparate() {
        val row = wire("""{"rate":"1×","rateDiscount":"0.5×","rateDiscountTag":"限时"}""")
        assertEquals("1×", row.get("rate").asString)
        assertEquals("0.5×", row.get("rateDiscount").asString)
        assertEquals("限时", row.get("rateDiscountTag").asString)
        assertEquals("0", wire("""{"rate_discount":0}""").get("rateDiscount").asString)
        val plain = wire("""{"rate":"1×"}""")
        assertFalse(plain.has("rateDiscount"))
        assertFalse(plain.has("rateDiscountTag"))
    }
}
