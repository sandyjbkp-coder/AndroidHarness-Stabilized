package com.androidharness.app.automation

import androidx.work.*
import com.androidharness.app.AppContainer
import com.androidharness.app.RunResultNotification
import com.androidharness.app.RunResultNotifications
import com.androidharness.app.agent.AgentMode
import com.androidharness.app.core.Role
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** Scheduled automations are best effort: Android may defer work while idle. */
class AutomationManager(private val c: AppContainer) {
    val repository = AutomationRepository(c.appContext)
    private val work get() = WorkManager.getInstance(c.appContext)
    private val mutex = Mutex()

    fun save(incoming: AutomationTask) {
        require(incoming.title.isNotBlank() && incoming.prompt.isNotBlank())
        require(incoming.hour in 0..23 && incoming.minute in 0..59)
        require(!incoming.providerId.isNullOrBlank() && !incoming.model.isNullOrBlank()) {
            "Choose a model for this automation."
        }
        // Phase 7 job binding: capture the currently selected Meta account
        // ONCE at create/edit time. The scheduled job carries this snapshot
        // in its WorkManager input data and must never silently retarget
        // if the user later changes the selected account.
        val boundNow = com.androidharness.app.marketing.integrations.AdAccountContext
            .normalize(c.marketingConnectors.meta.storedAccountId())
        val task = if (incoming.boundAdAccountId == null && boundNow != null) {
            incoming.copy(boundAdAccountId = boundNow)
        } else incoming
        repository.save(task)
        val name = "automation-schedule-${task.id}"
        when {
            task.enabled && task.schedule == AutomationSchedule.HOURLY -> {
                val next = nextHourly()
                repository.save(task.copy(nextRunAt = next, scheduledAt = null))
                work.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.UPDATE,
                    PeriodicWorkRequestBuilder<AutomationWorker>(1, TimeUnit.HOURS)
                        .setNextScheduleTimeOverride(next)
                        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                        .setInputData(workDataOf(AutomationWorker.KEY_TASK_ID to task.id, "scheduled" to true, AutomationWorker.KEY_BOUND_ACCOUNT to (task.boundAdAccountId ?: "")))
                        .build())
            }
            task.enabled && task.schedule == AutomationSchedule.DAILY -> {
                val next = nextDaily(task.hour, task.minute)
                repository.save(task.copy(nextRunAt = next, scheduledAt = null))
                work.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.UPDATE,
                    PeriodicWorkRequestBuilder<AutomationWorker>(24, TimeUnit.HOURS)
                        .setNextScheduleTimeOverride(next)
                        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                        .setInputData(workDataOf(AutomationWorker.KEY_TASK_ID to task.id, "scheduled" to true, AutomationWorker.KEY_BOUND_ACCOUNT to (task.boundAdAccountId ?: "")))
                        .build())
            }
            task.enabled && task.schedule == AutomationSchedule.ONCE -> {
                val runAt = requireNotNull(task.scheduledAt) { "Choose a date and time." }
                require(runAt > System.currentTimeMillis()) { "Scheduled time must be in the future." }
                repository.save(task.copy(nextRunAt = runAt))
                work.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<AutomationWorker>()
                        .setInitialDelay((runAt - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
                        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                        .setInputData(workDataOf(AutomationWorker.KEY_TASK_ID to task.id, "scheduled" to true, AutomationWorker.KEY_BOUND_ACCOUNT to (task.boundAdAccountId ?: "")))
                        .build())
            }
            else -> {
                work.cancelUniqueWork(name)
                repository.save(task.copy(nextRunAt = null, scheduledAt = if (task.schedule == AutomationSchedule.ONCE) task.scheduledAt else null))
            }
        }
    }

    fun runNow(id: String) {
        val task = repository.task(id) ?: return
        if (task.lastSessionId?.let { c.runManager.live(it).value.running } == true) return
        repository.save(task.copy(lastStatus = AutomationStatus.QUEUED, lastMessage = "Waiting for network and a worker"))
        work.enqueueUniqueWork("automation-run-$id", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<AutomationWorker>()
                .setInputData(workDataOf(AutomationWorker.KEY_TASK_ID to id, AutomationWorker.KEY_BOUND_ACCOUNT to (task.boundAdAccountId ?: "")))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build())
    }

    fun cancel(id: String) {
        work.cancelUniqueWork("automation-run-$id")
        work.cancelUniqueWork("automation-schedule-$id")
        repository.task(id)?.let { task ->
            task.lastSessionId?.let(c.runManager::stop)
            repository.save(task.copy(enabled = false, nextRunAt = null, lastStatus = AutomationStatus.CANCELLED))
        }
    }

    fun delete(id: String) { cancel(id); repository.delete(id) }

    suspend fun execute(id: String, scheduled: Boolean = false, boundAccountFromJob: String? = null) = mutex.withLock {
        val task = repository.task(id) ?: return@withLock
        if (scheduled && !task.enabled) return@withLock
        // Phase 7 job isolation: the account captured in WorkManager input
        // data must match the task snapshot. Mismatch (stale job after
        // rebind) fails closed instead of running against another account.
        val jobBound = com.androidharness.app.marketing.integrations.AdAccountContext.normalize(boundAccountFromJob)
        val taskBound = com.androidharness.app.marketing.integrations.AdAccountContext.normalize(task.boundAdAccountId)
        if (jobBound != null && taskBound != null && jobBound != taskBound) {
            repository.save(task.copy(
                lastStatus = AutomationStatus.FAILED,
                lastMessage = "Job account mismatch: job bound to $jobBound but task bound to $taskBound. Refusing to execute.",
                lastRunAt = System.currentTimeMillis(),
            ))
            return@withLock
        }
        val entry = AutomationHistoryEntry(taskId = id, title = task.title,
            providerId = task.providerId, model = task.model,
            startedAt = System.currentTimeMillis(), status = AutomationStatus.RUNNING)
        repository.addHistory(entry)
        var sid: String? = null
        var resultPreview: String? = null
        fun status(value: AutomationStatus, message: String?, finished: Boolean = false) {
            repository.task(id)?.let { current ->
                repository.save(current.copy(lastStatus = value, lastMessage = message,
                    lastRunAt = entry.startedAt, lastSessionId = sid))
            }
            repository.updateHistory(entry.id) { it.copy(sessionId = sid, status = value,
                message = message, finishedAt = if (finished) System.currentTimeMillis() else null) }
            if (finished) sid?.let { sessionId ->
                val preview = resultPreview?.takeIf { it.isNotBlank() }
                    ?: message?.takeIf { it.isNotBlank() }
                    ?: "Automation finished."
                runCatching {
                    RunResultNotifications.post(
                        c.appContext,
                        RunResultNotification(
                            sessionId = sessionId,
                            title = task.title,
                            ok = value == AutomationStatus.COMPLETED || value == AutomationStatus.PASSED,
                            summary = preview.take(4000),
                            notificationTitle = when (value) {
                                AutomationStatus.COMPLETED, AutomationStatus.PASSED -> "Automation done"
                                AutomationStatus.CANCELLED -> "Automation stopped"
                                else -> "Automation needs attention"
                            },
                        ),
                    )
                }
            }
        }
        try {
            status(AutomationStatus.RUNNING, "Preparing workspace")
            val project = c.workspace.projects.first().firstOrNull { it.id == task.projectId }
                ?: error("Workspace was removed. Edit this automation.")
            val fs = c.workspace.fsFor(project)
            check(c.mcp.unapprovedWorkspaceServers(fs).isEmpty()) {
                "Workspace MCP configuration needs approval in chat."
            }
            val settings = c.settings.settings.first()
            val providerId = task.providerId?.takeIf { it.isNotBlank() }
                ?: error("Choose a model in Edit automation before running it.")
            val provider = c.providers.providers.first().firstOrNull { it.id == providerId }
                ?: error("This automation's saved provider is unavailable. Choose another model in Edit automation.")
            val model = task.model?.takeIf { it.isNotBlank() }
                ?: error("Choose a model in Edit automation before running it.")
            val key = if (provider.id == com.androidharness.app.llm.HarnessProvider.ID) {
                c.providers.harnessApiKey()
            } else {
                c.providers.apiKey(provider.id) ?: error("Provider credentials are missing.")
            }
            if (provider.id == com.androidharness.app.llm.HarnessProvider.ID) {
                if (c.providers.wire(model) == null &&
                    !com.androidharness.app.llm.HarnessProvider.isPooled(model)
                ) {
                    com.androidharness.app.llm.HarnessProvider.probeWire(model, key)?.let {
                        c.providers.pinWire(model, it.name)
                    }
                }
                com.androidharness.app.llm.HarnessProvider.pins = c.providers.harnessWires.first()
            }
            // Phase 7: pin the bound account into the agent prompt so every
            // Meta tool call in this background run resolves to the SAME
            // account captured at scheduling time — never today's selection.
            val boundLine = (taskBound ?: jobBound)?.let { "\n\nBOUND AD ACCOUNT: $it. Use ad_account_id=$it for every Meta tool call in this run. Do not switch accounts." } ?: ""
            sid = c.sessions.createSession(task.title, task.projectId)
            val session = requireNotNull(sid)
            var feedback = ""
            val attempts = if (task.checkCommand.isBlank()) 1 else task.maxAttempts.coerceIn(1, 20)
            for (attempt in 1..attempts) {
                currentCoroutineContext().ensureActive()
                c.runManager.startRun(session, task.prompt + boundLine + feedback +
                    "\n\nWork autonomously toward this task. Run the actual checks and fix failures. " +
                    "Do not weaken tests to make them pass. Report evidence and any unresolved blockers.",
                    emptyList(), provider.copy(model = model), key, settings.permissionMode,
                    AgentMode.ACT, settings.maxOutputTokens, settings.maxContextTokens,
                    settings.thinkingLevel, settings.maxIterations, workspaceOverride = fs,
                    notifyOnFinish = false)
                var previous: String? = null
                while (true) {
                    val live = c.runManager.live(session).value
                    if (!live.running) break
                    val message = c.runManager.actionText(live)
                    if (message != previous) {
                        status(if (live.pendingApproval != null || live.pendingQuestion != null ||
                            live.pendingEnvironment != null) AutomationStatus.BLOCKED else AutomationStatus.RUNNING, message)
                        previous = message
                    }
                    delay(1000)
                }
                val result = c.sessions.messages(session).lastOrNull { it.role == Role.ASSISTANT }?.text
                resultPreview = result?.trim()?.take(4000)
                if (c.runManager.live(session).value.cancelled) {
                    status(AutomationStatus.CANCELLED, "Stopped by user.", true)
                    break
                }
                val error = c.runManager.live(session).value.error
                if (error != null) {
                    status(AutomationStatus.FAILED, error, true)
                    break
                }
                if (task.checkCommand.isBlank()) {
                    status(AutomationStatus.COMPLETED, result?.take(4000) ?: "Run finished without a summary.", true)
                    break
                }
                status(AutomationStatus.RUNNING, "Verifying result · attempt $attempt of $attempts")
                val check = com.androidharness.app.tools.ShellTool(c.linuxEnv, c.shellRouter).execute(
                    kotlinx.serialization.json.buildJsonObject {
                        put("command", kotlinx.serialization.json.JsonPrimitive(task.checkCommand))
                        put("timeout_seconds", kotlinx.serialization.json.JsonPrimitive(600))
                    }, com.androidharness.app.tools.ToolContext(fs, sessionId = session))
                c.sessions.addMessage(session, com.androidharness.app.core.ChatMessage(role = Role.USER,
                    text = "Automation success check: " + task.checkCommand + "\n" + check.output))
                if (check.ok) {
                    status(AutomationStatus.PASSED, "Success check passed.\n" + check.output.takeLast(3500), true)
                    break
                }
                if (attempt == attempts) {
                    status(AutomationStatus.FAILED, "Success check still fails after $attempts attempts.\n" +
                        check.output.takeLast(3500), true)
                } else {
                    feedback = "\nThe success check still fails. Fix it and verify again:\n" + check.output.takeLast(12000)
                }
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                sid?.let { c.runManager.stopAndJoin(it) }
                status(AutomationStatus.CANCELLED, "Run interrupted. Retry from history.", true)
            }
            throw e
        } catch (e: Exception) {
            sid?.let { c.runManager.stopAndJoin(it) }
            status(AutomationStatus.BLOCKED, e.message ?: "Could not start task.", true)
        } finally {
            if (scheduled) repository.task(id)?.takeIf { it.enabled }?.let { current ->
                when (current.schedule) {
                    AutomationSchedule.HOURLY -> save(current)
                    AutomationSchedule.DAILY -> save(current)
                    AutomationSchedule.ONCE -> repository.save(current.copy(enabled = false, nextRunAt = null))
                    AutomationSchedule.MANUAL -> Unit
                }
            }
        }
    }

    companion object {
        fun nextHourly(now: ZonedDateTime = ZonedDateTime.now()): Long =
            now.plusHours(1).toInstant().toEpochMilli()

        fun nextDaily(hour: Int, minute: Int, now: ZonedDateTime = ZonedDateTime.now()): Long {
            require(hour in 0..23 && minute in 0..59)
            var next = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
            if (!next.isAfter(now)) next = next.plusDays(1)
            return next.toInstant().toEpochMilli()
        }
    }

    /** Phase 8.8 template: bound-account daily intelligence prompt. */
    fun dailyIntelligencePrompt(boundAccount: String): String =
        "Run the daily intelligence cycle for ad account $boundAccount ONLY: " +
        "1) marketing_meta_sync with ad_account_id=$boundAccount (LAST_30_DAYS, historical daily rows). " +
        "2) marketing_intelligence op=analyze for $boundAccount. " +
        "3) marketing_intelligence op=recommendations for $boundAccount. " +
        "4) Save a daily report summarizing health, anomalies and recommendations. " +
        "Never modify production campaigns; propose approval-bound actions only."
}
