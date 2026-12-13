package dev.aigw.core.gateway

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import dev.aigw.core.provider.ErrorKind
import dev.aigw.core.provider.OpenAiSseAggregator
import dev.aigw.core.provider.Provider
import dev.aigw.core.provider.ProviderAccount

internal enum class AccountCheck(val enabled: Boolean?, val message: String) {
    READY(true, "可用，已开启"),
    EMPTY(false, "额度不足，已关闭"),
    INVALID(false, "账号不可用，已关闭"),
    LOGIN_REQUIRED(false, "需重新登录，已关闭"),
    UNKNOWN(null, "网络或服务异常，开关未变"),
    MODEL(null, "模型不可用或不支持，开关未变"),
    BUSY(null, "限流或正在使用，开关未变"),
}

/** 不把模型不支持、网络中断、共享上游限流当作账号失效。 */
internal fun GatewayEngine.checkModelHealth(provider: Provider, account: ProviderAccount, model: String): AccountCheck {
    val name = model.trim().ifBlank { providerSettings(provider.id).defaultModel }
        .ifBlank { provider.listModels(account).models.firstOrNull { !provider.isInternalModel(it.id) }?.id.orEmpty() }
    if (name.isBlank()) return AccountCheck.MODEL
    val request = JsonObject().apply {
        addProperty("model", provider.resolveModel(name))
        addProperty("stream", false)
        add("messages", JsonArray().apply {
            add(JsonObject().apply {
                addProperty("role", "user")
                addProperty("content", "Reply with OK only.")
            })
        })
    }
    val handle = concurrencyGate.tryAcquireNow("${provider.id}/${account.uid}") ?: return AccountCheck.BUSY
    try {
        provider.openChat(account, request.toString()).use { call ->
            if (call.status in 200..299 && call.failure == null) {
                val completion = call.aggregated ?: return AccountCheck.UNKNOWN
                return if (OpenAiSseAggregator.isEmptyCompletion(completion)) AccountCheck.UNKNOWN else AccountCheck.READY
            }
            val error = call.failure ?: provider.classify(call.status, call.errorBody)
            return when (error.kind) {
                ErrorKind.QUOTA -> AccountCheck.EMPTY
                ErrorKind.SESSION_DEAD -> if (call.status == 403) AccountCheck.MODEL else AccountCheck.INVALID
                ErrorKind.SOFT_RATE, ErrorKind.QUEUE_WAIT -> AccountCheck.BUSY
                ErrorKind.MODEL_LIMIT, ErrorKind.CLIENT, ErrorKind.NOT_FOUND -> AccountCheck.MODEL
                else -> AccountCheck.UNKNOWN
            }
        }
    } finally {
        handle.release()
    }
}
