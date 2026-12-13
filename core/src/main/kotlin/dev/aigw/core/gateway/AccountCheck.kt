package dev.aigw.core.gateway

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import dev.aigw.core.provider.ErrorKind
import dev.aigw.core.provider.OpenAiSseAggregator
import dev.aigw.core.provider.Provider
import dev.aigw.core.provider.ProviderAccount

/** 测活结论与是否调整开关分开记录。未判定不等于凭证失效。 */
enum class AccountCheck(val enabled: Boolean?, val message: String) {
    READY(true, "可用"),
    EMPTY(false, "额度不足"),
    INVALID(false, "账号不可用"),
    LOGIN_REQUIRED(false, "需重新登录"),
    UNKNOWN(null, "网络、服务异常或空响应"),
    MODEL(null, "模型不可用或不支持"),
    BUSY(null, "限流或正在使用"),
    REMOVED(null, "账号已移除"),
    ;

    fun switchTarget(onlyPassed: Boolean): Boolean? = when {
        this == REMOVED -> null
        enabled != null -> enabled
        onlyPassed -> false
        else -> null
    }
}

data class HealthResult(val uid: String, val nickname: String, val check: AccountCheck)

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
