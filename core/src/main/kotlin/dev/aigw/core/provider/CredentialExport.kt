package dev.aigw.core.provider

import com.google.gson.JsonParser

/** Local-only credential export; never logs or refreshes credentials. */
object CredentialExport {
    fun json(account: ProviderAccount): String = account.secret

    /** Only known primary credentials, never guess a refresh token or a nested session. */
    fun token(account: ProviderAccount): String? {
        val fields = when {
            account.providerId.startsWith("custom:") -> listOf("apiKey")
            account.providerId == "copilot" -> listOf("githubToken")
            account.providerId == "today" || account.providerId == "catpaw" -> listOf("token")
            account.providerId == "trae" || account.providerId == "codebuddy" ||
                account.providerId == "chatgpt" || account.providerId == "raccoon" -> listOf("accessToken", "access_token")
            else -> emptyList()
        }
        val obj = runCatching { JsonParser.parseString(account.secret).asJsonObject }.getOrNull() ?: return null
        return fields.firstNotNullOfOrNull { field ->
            obj.get(field)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString?.takeIf { it.isNotBlank() }
        }
    }
}
