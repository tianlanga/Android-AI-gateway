package dev.aigw.core.provider

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CredentialExportTest {
    private fun account(id: String, secret: String) = ProviderAccount(id, "uid", "Test", secret)

    @Test
    fun `JSON preserves refresh fields without transformation`() {
        val raw = "{\"accessToken\":\"example-access\",\"refreshToken\":\"example-refresh\",\"region\":\"test\"}"
        assertEquals(raw, CredentialExport.json(account("trae", raw)))
        assertEquals("example-access", CredentialExport.token(account("trae", raw)))
    }

    @Test
    fun `Trae nested auth exports access token and reimportable full JSON`() {
        val raw = """{"auth":{"accessToken":"trae-access","refreshToken":"trae-refresh","domain":"cn","machineId":"machine","deviceId":"device"},"account":{"uid":"trae-user","nickname":"Trae"}}"""
        val entry = account("trae", raw)
        assertEquals("trae-access", CredentialExport.token(entry))
        val restored = dev.aigw.core.provider.trae.TraeAccount.parse(CredentialExport.json(entry))
        assertEquals("trae-refresh", restored.refreshToken)
        assertEquals("trae-user", restored.uid)
        assertEquals("device", restored.deviceId)
    }

    @Test
    fun `WorkBuddy exports access not refresh and preserves regional credential JSON`() {
        val raw = """{"accessToken":"workbuddy-access","refreshToken":"workbuddy-refresh","domain":"workbuddy.ai","uid":"user","enterpriseId":"tenant"}"""
        val entry = account("codebuddy", raw)
        assertEquals("workbuddy-access", CredentialExport.token(entry))
        assertEquals(raw, CredentialExport.json(entry))
    }

    @Test
    fun `primary token mapping never exports refresh or temporary copilot token`() {
        assertEquals("example-key", CredentialExport.token(account("custom:test", "{\"apiKey\":\"example-key\"}")))
        assertEquals("github-example", CredentialExport.token(account("copilot", "{\"githubToken\":\"github-example\",\"copilotToken\":\"temporary\"}")))
        assertEquals("session-example", CredentialExport.token(account("today", "{\"token\":\"session-example\"}")))
        assertNull(CredentialExport.token(account("trae", "{\"refreshToken\":\"example-refresh\"}")))
        assertNull(CredentialExport.token(account("unknown", "{\"token\":\"unknown\"}")))
        assertNull(CredentialExport.token(account("today", "bad-json")))
    }
}
