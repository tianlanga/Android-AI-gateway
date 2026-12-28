package dev.aigw.core.gateway

import dev.aigw.core.InMemoryKeyValueStore
import dev.aigw.core.provider.AggregatedChatCall
import dev.aigw.core.provider.AuthKind
import dev.aigw.core.provider.ChatCall
import dev.aigw.core.provider.CreditInfo
import dev.aigw.core.provider.ErrorKind
import dev.aigw.core.provider.FailedChatCall
import dev.aigw.core.provider.Provider
import dev.aigw.core.provider.ProviderAccount
import dev.aigw.core.provider.ProviderModelCatalogView
import dev.aigw.core.provider.UpstreamError
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AccountHealthTest {
    private val used = ConcurrentLinkedQueue<String>()
    private val provider = object : Provider {
        override val id = "fixture"
        override val displayName = id
        override val authKind = AuthKind.NONE
        override fun resolveModel(requested: String) = requested
        override fun listModels(account: ProviderAccount?) = ProviderModelCatalogView(emptyList(), false, "")
        override fun creditInfo(account: ProviderAccount) = when (account.uid) {
            "rich" -> CreditInfo(800)
            "zero" -> CreditInfo(0)
            else -> CreditInfo(0, known = false)
        }
        override fun classify(status: Int, body: String) = UpstreamError(when (status) {
            401 -> ErrorKind.SESSION_DEAD
            402 -> ErrorKind.QUOTA
            429 -> ErrorKind.SOFT_RATE
            else -> ErrorKind.SERVER
        }, "fixture")
        override fun openChat(account: ProviderAccount, openAiBody: String): ChatCall {
            used.add(account.uid)
            return when (account.uid) {
                "bad" -> FailedChatCall(401, "")
                "empty" -> FailedChatCall(402, "")
                "limit" -> FailedChatCall(429, "")
                "offline" -> error("offline")
                else -> AggregatedChatCall(200, """{"choices":[{"message":{"content":"OK"}}]}""")
            }
        }
    }

    @Test
    fun `custom provider separates account quota from transient rate limit`() {
        val custom = dev.aigw.core.provider.custom.CustomProvider(
            CustomProviderConfig("fixture", "Fixture", "https://example.invalid", emptyList()),
        )
        assertEquals(ErrorKind.QUOTA, custom.classify(429, """{"error":{"code":"insufficient_quota"}}""").kind)
        assertEquals(ErrorKind.SOFT_RATE, custom.classify(429, "rate limit").kind)
        assertEquals(ErrorKind.QUOTA, custom.classify(403, "余额不足").kind)
        val rejection = custom.classify(403, """{"error":{"code":"not_allowed","message":"denied"}}""")
        assertEquals(ErrorKind.CLIENT, rejection.kind)
        assertEquals("上游 HTTP 403 not_allowed: denied", rejection.message)
        assertEquals(ErrorKind.SESSION_DEAD, custom.classify(401, "unauthorized").kind)
    }

    @Test
    fun `manual health updates only decisive results and restores disabled switches`() {
        val store = InMemoryKeyValueStore()
        val engine = GatewayEngine(store)
        engine.registry.register(provider)
        val ids = listOf("rich", "zero", "bad", "empty", "limit", "offline", "ok", "login")
        ids.forEach { engine.pool.upsert(ProviderAccount(provider.id, it, it, "{}")) }
        engine.pool.disable(provider.id, "login", "login required")
        listOf("ok", "rich", "offline").forEach { engine.setAccountEnabled(provider.id, it, false) }
        val results = engine.checkProviderHealth(provider.id, "model", onlyPassed = false)
        assertEquals(ids.size, results.size)
        assertEquals(listOf("bad", "empty", "limit", "offline", "ok"), used.sorted())
        val reopened = GatewayEngine(store)
        val states = reopened.accounts(provider.id).associateBy { it.uid }
        assertEquals(setOf("ok", "rich", "limit"), states.values.filter { it.enabled }.map { it.uid }.toSet())
        assertTrue(states.getValue("login").disabled)
        assertTrue(states.getValue("empty").quotaExhausted)
        assertFalse(states.getValue("ok").creditsKnown)
    }

    @Test
    fun `35 unknown balances preserve 15 switches in legacy mode but only 2 in strict mode`() {
        val store = InMemoryKeyValueStore()
        val engine = GatewayEngine(store)
        var recovered = false
        val fixture = object : Provider by provider {
            override fun openChat(account: ProviderAccount, openAiBody: String): ChatCall {
                val index = account.uid.toInt()
                return when {
                    index < 2 || recovered -> provider.openChat(account, openAiBody)
                    index < 15 -> FailedChatCall(429, "slow down")
                    else -> FailedChatCall(402, "quota")
                }
            }
        }
        engine.registry.register(fixture)
        repeat(35) { engine.pool.upsert(ProviderAccount(fixture.id, "$it", "账号", "{}")) }
        engine.pool.upsert(ProviderAccount("other", "2", "另一个供应商", "{}"))
        val legacy = engine.checkProviderHealth(fixture.id, "m", onlyPassed = false)
        assertEquals(2, legacy.count { it.check == AccountCheck.READY })
        assertEquals(15, engine.accounts(fixture.id).count { it.enabled })
        val strict = engine.checkProviderHealth(fixture.id, "m")
        assertEquals(35, strict.map { it.uid }.distinct().size)
        assertEquals(2, strict.count { it.check == AccountCheck.READY })
        assertEquals(20, strict.count { it.check.enabled == false })
        assertEquals(13, strict.count { it.check.enabled == null })
        val reopened = GatewayEngine(store)
        val states = reopened.accounts(fixture.id)
        assertEquals(33, states.count { !it.enabled })
        assertEquals(setOf("0", "1"), states.filter { it.enabled }.map { it.uid }.toSet())
        assertTrue(states.none { it.disabled })
        assertTrue(reopened.accounts("other").single().enabled)
        recovered = true
        reopened.registry.register(fixture)
        reopened.checkProviderHealth(fixture.id, "m")
        assertEquals(35, reopened.accounts(fixture.id).count { it.enabled })
    }

    @Test
    fun `higher balance beats affinity but unchanged insufficient credit stays last`() {
        val engine = GatewayEngine(InMemoryKeyValueStore())
        engine.registry.register(provider)
        listOf("a", "b").forEach { engine.pool.upsert(ProviderAccount(provider.id, it, it, "{}")) }
        engine.pool.updateCredits(provider.id, "a", 100)
        engine.pool.updateCredits(provider.id, "b", 300)
        engine.pool.setPriority(provider.id, "a", 20)
        engine.sessionAffinity.bind("chat", provider.id, "a")
        assertEquals("b", engine.pickAccount(provider.id, sessionKey = "chat")?.uid)
        engine.pool.markQuotaExhausted(provider.id, "b")
        engine.pool.updateCredits(provider.id, "b", 300)
        assertEquals("a", engine.pickAccount(provider.id)?.uid)
        engine.pool.updateCredits(provider.id, "b", 500)
        assertEquals("b", engine.pickAccount(provider.id)?.uid)
    }
}
