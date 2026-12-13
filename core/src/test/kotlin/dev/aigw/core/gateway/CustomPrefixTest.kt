package dev.aigw.core.gateway

import com.google.gson.JsonParser
import dev.aigw.core.InMemoryKeyValueStore
import dev.aigw.core.usage.ModelPrice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CustomPrefixTest {
    private val site = CustomProviderConfig(
        key = "origin", name = "旧站", baseUrl = "https://example.invalid/v1",
        apiKeys = listOf("fixture-one", "fixture-two"), models = listOf("vendor/chat"),
    )
    private val store = InMemoryKeyValueStore()

    private fun engine() = GatewayEngine(store).also { engine ->
        engine.registry.all().filterNot { it.id.startsWith("custom:") }.forEach { engine.registry.unregister(it.id) }
    }

    @Test
    fun `legacy custom prefix follows edited names including Chinese`() {
        val raw = site.toJson().apply { remove("modelPrefix") }
        val old = requireNotNull(CustomProviderConfig.fromJson(raw))
        assertEquals("origin", old.prefixForName("旧站"))
        assertEquals("新站-a-2", old.prefixForName("  新站 / A 2  "))
        assertEquals("新站", old.prefixForName("新站"))
        assertEquals("origin", old.prefixForName("旧站"))
    }

    @Test
    fun `rename refreshes warm catalog without changing accounts or upstream id`() {
        val engine = engine()
        engine.saveCustomProvider(site, null)
        val uid = engine.accounts(site.providerId).first().uid
        engine.setAccountEnabled(site.providerId, uid, false)
        engine.pool.setPriority(site.providerId, uid, 9)
        val before = engine.accounts(site.providerId)
        val old = "custom:origin/vendor/chat"
        val next = "custom:新站-a/vendor/chat"
        assertEquals(old, engine.models().single().fullId)
        engine.updateModelExposure(ModelExposureSettings(true, setOf(old, "custom:origin2/other")))
        val client = engine.clientKeyStore.add(name = "test", allowedModels = listOf(old, "custom:origin/*", "custom:origin2/other"))
        val price = ModelPrice(1.0, 2.0, 3.0, 4.0)
        engine.updatePricingTable(engine.pricingTable().withPrice(old, price))
        val renamed = site.copy(name = "新站 A", modelPrefix = site.prefixForName("新站 A"))
        engine.saveCustomProvider(renamed, site.key)
        for (gateway in listOf(engine, engine())) {
            assertEquals(renamed, gateway.settingsRepository.loadCustomProviders().single())
            assertEquals(before, gateway.accounts(site.providerId))
            assertEquals(next, gateway.exposedModels().single().fullId)
            val data = JsonParser.parseString(OpenAiApi.modelList(gateway.exposedModels())).asJsonObject.getAsJsonArray("data")
            assertEquals(next, data.single().asJsonObject.get("id").asString)
            val route = requireNotNull(gateway.resolveRoute(next))
            assertEquals(site.providerId, route.providerId)
            assertEquals("vendor/chat", route.model)
            assertTrue(route.explicit)
            assertNull(gateway.resolveRoute(old))
            assertEquals(setOf(next, "custom:origin2/other"), gateway.modelExposureSettings().exposed)
            assertEquals(listOf(next, "custom:新站-a/*", "custom:origin2/other"), gateway.clientKeyStore.byId(client.id)?.allowedModels)
            assertEquals(price, gateway.pricingTable().priceOf(next))
        }
        engine.saveCustomProvider(renamed.copy(name = "Third", modelPrefix = renamed.prefixForName("Third")), site.key)
        assertEquals("custom:third/vendor/chat", engine.exposedModels().single().fullId)
        assertEquals(before, engine.accounts(site.providerId))
    }

    @Test
    fun `conflicting prefix cannot replace another provider`() {
        val engine = engine()
        engine.saveCustomProvider(site, null)
        val other = site.copy(key = "other", name = "Other", modelPrefix = "other")
        engine.saveCustomProvider(other, null)
        assertFailsWith<IllegalArgumentException> {
            engine.saveCustomProvider(site.copy(modelPrefix = "other"), site.key)
        }
        assertFailsWith<IllegalArgumentException> { engine.saveCustomProvider(site, null) }
        assertEquals(listOf(site, other), engine.settingsRepository.loadCustomProviders())
    }
}
