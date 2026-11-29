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
    fun `primary token mapping never exports refresh or temporary copilot token`() {
        assertEquals("example-key", CredentialExport.token(account("custom:test", "{\"apiKey\":\"example-key\"}")))
        assertEquals("github-example", CredentialExport.token(account("copilot", "{\"githubToken\":\"github-example\",\"copilotToken\":\"temporary\"}")))
        assertEquals("session-example", CredentialExport.token(account("today", "{\"token\":\"session-example\"}")))
        assertNull(CredentialExport.token(account("trae", "{\"refreshToken\":\"example-refresh\"}")))
        assertNull(CredentialExport.token(account("unknown", "{\"token\":\"unknown\"}")))
        assertNull(CredentialExport.token(account("today", "bad-json")))
    }
}
