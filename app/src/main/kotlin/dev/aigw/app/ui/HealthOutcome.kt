package dev.aigw.app.ui

import dev.aigw.core.gateway.AccountCheck
import dev.aigw.core.gateway.HealthResult
import dev.aigw.core.pool.AccountStatus

/** 区分判定结果与开关状态。按测活后的页面顺序展示，同名账号也能按序号定位。 */
internal fun healthOutcome(
    providerId: String,
    results: List<HealthResult>,
    accounts: List<AccountStatus>,
): BatchOutcome {
    val rows = accounts.filter { it.providerId == providerId }
    val byUid = results.associateBy { it.uid }
    val passed = results.count { it.check == AccountCheck.READY }
    val failed = results.count { it.check.enabled == false }
    val uncertain = results.size - passed - failed
    val enabled = rows.count { it.enabled }
    val summary = "共 ${results.size} 个：通过 $passed · 明确失败 $failed · 未判定 $uncertain\n" +
        "当前开关：启用 $enabled · 停用 ${rows.size - enabled}"
    val items = rows.mapIndexed { index, account ->
        val check = byUid[account.uid]?.check
        val label = when {
            check == null -> "未参与本次测活"
            check == AccountCheck.READY -> "通过"
            check.enabled == false -> "失败：${check.message}"
            else -> "未判定：${check.message}"
        }
        val state = if (account.enabled) "已启用" else "已停用"
        BatchItem("${index + 1}. ${account.nickname.ifBlank { "账号" }} · $state", label)
    }
    return BatchOutcome("账号测活", passed, failed, items, providerId, summary)
}
