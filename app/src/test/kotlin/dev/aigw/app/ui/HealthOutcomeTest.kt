package dev.aigw.app.ui

import dev.aigw.core.gateway.AccountCheck
import dev.aigw.core.gateway.HealthResult
import dev.aigw.core.pool.AccountStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthOutcomeTest {
    @Test
    fun reportsDecisionsAndActualSwitchesSeparately() {
        val rows = List(35) { i ->
            AccountStatus("p", "$i", "同名账号", 0, false, detail = "", reason = "", disabled = false, enabled = i < 2)
        }
        val results = rows.mapIndexed { i, row ->
            HealthResult(row.uid, row.nickname, when {
                i < 2 -> AccountCheck.READY
                i < 15 -> AccountCheck.BUSY
                else -> AccountCheck.EMPTY
            })
        }.reversed()
        val other = rows.first().copy(providerId = "other")
        val strict = healthOutcome("p", results, rows + other)
        assertEquals(35, strict.items.size)
        assertEquals("共 35 个：通过 2 · 明确失败 20 · 未判定 13\n当前开关：启用 2 · 停用 33", strict.healthSummary)
        assertEquals(2, strict.items.count { it.account.endsWith("已启用") })
        assertTrue(strict.items[2].message.startsWith("未判定"))
        assertTrue(strict.items[34].message.startsWith("失败"))
        val retained = healthOutcome("p", results, rows.mapIndexed { i, row -> row.copy(enabled = i < 15) })
        assertTrue(retained.healthSummary.orEmpty().endsWith("启用 15 · 停用 20"))
    }
}
