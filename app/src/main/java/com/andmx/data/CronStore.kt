package com.andmx.data

import com.andmx.agent.CronSchedule
import androidx.room.withTransaction
import java.util.UUID

/** cron 定时任务的持久化与调度推进。 */
class CronStore(context: android.content.Context) {
    private val database = AndmxDatabase.get(context)
    private val dao = database.dao()

    suspend fun create(
        conversationId: Long,
        title: String,
        prompt: String,
        cron: String?,
        delayMinutes: Int?,
        recurring: Boolean,
        maxRuns: Int?,
        intervalUnit: String?,
        interval: Int?,
        model: String,
        now: Long = System.currentTimeMillis(),
    ): Pair<CronAutomationEntity?, String?> {
        val (spec, err) = CronSchedule.buildSpec(
            title, prompt, cron, delayMinutes, recurring, maxRuns,
            intervalUnit, interval, now,
        )
        if (err != null || spec == null) return null to (err ?: "invalid schedule")
        val entity = CronAutomationEntity(
            id = "auto_${UUID.randomUUID().toString().take(12)}",
            conversationId = conversationId,
            title = spec.title,
            prompt = spec.prompt,
            cronExpr = spec.cronExpr,
            intervalUnit = spec.intervalUnit,
            interval = spec.interval,
            anchorAt = spec.anchorAt,
            enabled = true,
            recurring = spec.recurring,
            maxRuns = spec.maxRuns,
            runCount = 0,
            nextRunAt = spec.nextRunAt,
            lastRunAt = 0L,
            lifecycleStatus = "active",
            model = model,
        )
        dao.upsertAutomation(entity)
        return entity to null
    }

    /** 闲时延迟任务（上游 off-peak port 等价）：固定 nextRunAt 触发一次。 */
    suspend fun createDeferred(
        conversationId: Long,
        title: String,
        prompt: String,
        model: String,
        runAtMs: Long,
        kind: String = com.andmx.agent.runtime.OffPeakSchedule.KIND,
    ): CronAutomationEntity {
        val entity = CronAutomationEntity(
            id = "auto_${UUID.randomUUID().toString().take(12)}",
            conversationId = conversationId,
            title = title,
            prompt = prompt,
            cronExpr = "",
            recurring = false,
            maxRuns = 1,
            nextRunAt = runAtMs,
            model = model,
            kind = kind,
        )
        dao.upsertAutomation(entity)
        return entity
    }

    suspend fun list(): List<CronAutomationEntity> = dao.allAutomations()

    suspend fun get(id: String): CronAutomationEntity? = dao.automation(id)

    suspend fun update(
        id: String,
        title: String?,
        prompt: String?,
        cron: String?,
        recurring: Boolean?,
        maxRuns: Int?,
        intervalUnit: String?,
        interval: Int?,
        enabled: Boolean?,
        now: Long = System.currentTimeMillis(),
    ): Pair<CronAutomationEntity?, String?> = database.withTransaction {
        val cur = dao.automation(id) ?: return@withTransaction null to "Automation $id was not found in the current workspace."
        if (cur.lifecycleStatus == "running") return@withTransaction null to "定时任务正在执行"
        val effRecurring = recurring ?: cur.recurring
        val effMaxRuns = when {
            effRecurring -> 0
            maxRuns != null -> maxRuns
            cur.maxRuns > 0 -> cur.maxRuns
            else -> 0
        }
        val scheduleChanged = cron != null || intervalUnit != null || interval != null
        var cronExpr = cur.cronExpr
        var ruleUnit = cur.intervalUnit
        var ruleInterval = cur.interval
        var anchor = cur.anchorAt
        if (scheduleChanged) {
            val (spec, err) = CronSchedule.buildSpec(
                title = title ?: cur.title,
                prompt = prompt ?: cur.prompt,
                cron = cron ?: cur.cronExpr,
                delayMinutes = null,
                recurring = effRecurring,
                maxRuns = effMaxRuns.takeIf { it > 0 },
                intervalUnit = intervalUnit ?: cur.intervalUnit.ifBlank { null },
                interval = interval ?: cur.interval.takeIf { it > 0 },
                now = now,
            )
            if (err != null || spec == null) return@withTransaction null to (err ?: "invalid schedule")
            cronExpr = spec.cronExpr
            ruleUnit = spec.intervalUnit
            ruleInterval = spec.interval
            anchor = spec.anchorAt
        }
        val next = if (enabled == true && !scheduleChanged && cronExpr.isBlank() && ruleUnit.isBlank()) {
            maxOf(now, cur.nextRunAt)
        } else if (scheduleChanged || enabled == true) {
            if (ruleUnit.isNotBlank() && ruleInterval > 0) {
                runCatching { CronSchedule.IntervalUnit.valueOf(ruleUnit) }.getOrNull()?.let { u ->
                    val f = cronExpr.trim().split(Regex("\\s+"))
                    CronSchedule.ruleNextAfter(
                        CronSchedule.ScheduleRule(
                            u, ruleInterval,
                            hour = f.getOrNull(1)?.toIntOrNull() ?: 0,
                            minute = f.getOrNull(0)?.toIntOrNull() ?: 0,
                            anchorAt = anchor,
                        ),
                        now,
                    )
                }
            } else {
                CronSchedule.nextAfter(cronExpr, now)
            }
        } else {
            cur.nextRunAt
        }
        val updated = cur.copy(
            title = (title ?: cur.title).trim().ifBlank { cur.title },
            prompt = prompt ?: cur.prompt,
            cronExpr = cronExpr,
            intervalUnit = ruleUnit,
            interval = ruleInterval,
            anchorAt = anchor,
            enabled = enabled ?: cur.enabled,
            recurring = effRecurring,
            maxRuns = effMaxRuns,
            nextRunAt = next ?: 0L,
            lifecycleStatus = if (next == null && cur.lifecycleStatus == "active") {
                cur.lifecycleStatus
            } else if (next == null) "completed" else "active",
        )
        dao.upsertAutomation(updated)
        updated to null
    }

    suspend fun delete(id: String): Boolean = database.withTransaction {
        if (dao.automation(id)?.lifecycleStatus == "running") return@withTransaction false
        dao.deleteRuns(id)
        dao.deleteAutomation(id) > 0
    }

    suspend fun pause(id: String): Boolean = database.withTransaction {
        val cur = dao.automation(id) ?: return@withTransaction false
        if (!cur.enabled) return@withTransaction false
        dao.upsertAutomation(cur.copy(enabled = false))
        true
    }

    suspend fun due(now: Long): List<CronAutomationEntity> = dao.dueAutomations(now)

    suspend fun claim(auto: CronAutomationEntity, now: Long = System.currentTimeMillis()): AutomationRunEntity? =
        database.withTransaction {
            if (auto.nextRunAt > now || dao.automation(auto.id) != auto) return@withTransaction null
            val task = dao.getConversation(auto.conversationId)
            if (task == null || task.archived || task.taskStatus == "interrupted") {
                dao.upsertAutomation(auto.copy(enabled = false, lifecycleStatus = "interrupted"))
                return@withTransaction null
            }
            if (task.taskStatus == "running" || dao.claimAutomation(auto.id, auto.nextRunAt) != 1) return@withTransaction null
            val run = AutomationRunEntity(UUID.randomUUID().toString(), auto.id, auto.conversationId, auto.nextRunAt, "claimed")
            dao.insertRun(run)
            run
        }

    suspend fun started(run: AutomationRunEntity) = database.withTransaction {
        check(dao.runById(run.id)?.state == "claimed")
        check(dao.changeRun(run.id, "running") == 1)
    }

    suspend fun finish(run: AutomationRunEntity, outcome: com.andmx.agent.turn.TurnOutcome) =
        finish(run, outcome.automationStatus)

    internal suspend fun finish(run: AutomationRunEntity, outcome: String, now: Long = System.currentTimeMillis()) = database.withTransaction {
        require(outcome in setOf("succeeded", "failed", "cancelled", "interrupted"))
        val current = dao.runById(run.id) ?: return@withTransaction
        if (current.state !in setOf("claimed", "running")) return@withTransaction
        val cur = dao.automation(current.automationId) ?: return@withTransaction
        check(cur.lifecycleStatus == "running")
        val task = dao.getConversation(current.conversationId)
        val result = when {
            task?.taskStatus == "interrupted" -> "interrupted"
            outcome != "succeeded" -> outcome
            current.state != "running" || task?.taskStatus != "completed" -> "failed"
            else -> "succeeded"
        }
        check(dao.changeRun(current.id, result, now) == 1)
        if (result != "succeeded") {
            dao.upsertAutomation(cur.copy(enabled = false, lifecycleStatus = result))
            return@withTransaction
        }
        val (count, next, status) = CronSchedule.advanceAfterRun(
            cronExpr = cur.cronExpr,
            intervalUnit = cur.intervalUnit,
            interval = cur.interval,
            anchorAt = cur.anchorAt,
            recurring = cur.recurring,
            maxRuns = cur.maxRuns,
            runCount = cur.runCount,
            now = now,
        )
        dao.upsertAutomation(
            cur.copy(runCount = count, lastRunAt = now, nextRunAt = next, lifecycleStatus = status),
        )
    }

    suspend fun defer(auto: CronAutomationEntity, delayMs: Long) {
        dao.deferAutomation(auto.id, auto.nextRunAt, System.currentTimeMillis() + delayMs)
    }
}
