package ai.janu.app.engine

import ai.janu.app.JanuServices
import ai.janu.core.agent.*
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.TimeUnit

sealed interface SubmitOutcome {
    data class Submitted(val task: AgentTask) : SubmitOutcome
    data class AlreadyExists(val task: AgentTask) : SubmitOutcome
    data class Rejected(val reason: String) : SubmitOutcome
}

/** The only thing the UI and voice layer talk to for tasks. */
class TaskEngine(private val s: JanuServices) {
    private val wm get() = WorkManager.getInstance(s.app)
    private fun now() = System.currentTimeMillis()

    suspend fun submit(
        goal: String,
        title: String? = null,
        priority: Priority = Priority.NORMAL,
        dedupeKey: String? = null,
        /** Scheduled runs set this so a planning failure shows up in the Workspace instead of vanishing. */
        recordFailure: Boolean = false,
    ): SubmitOutcome = withContext(Dispatchers.IO) {
        val plan = s.planner.plan(goal)
        val t = now()
        val name = title ?: goal.take(60)
        if (plan.isFailure) {
            val why = plan.exceptionOrNull()?.message ?: "Planning failed."
            if (recordFailure) s.store.insert(AgentTask(UUID.randomUUID().toString(), name, goal, priority, TaskStatus.FAILED,
                emptyList(), null, t, t, "Could not plan: $why"))
            return@withContext SubmitOutcome.Rejected(why)
        }
        val task = AgentTask(
            UUID.randomUUID().toString(), name, goal, priority, TaskStatus.PENDING,
            plan.getOrThrow().mapIndexed { i, st -> StepRecord(st.copy(index = i)) }, dedupeKey, t, t,
        )
        when (val r = s.store.insert(task)) {
            is InsertResult.Inserted -> { s.store.appendLog(task.id, t, "Planned ${task.steps.size} step(s)."); kick(priority == Priority.HIGH); SubmitOutcome.Submitted(task) }
            is InsertResult.Duplicate -> SubmitOutcome.AlreadyExists(r.existing)
        }
    }

    /** Make sure a worker is going to look at the queue. Unique + APPEND so a task added mid-run is never missed. */
    fun kick(expedite: Boolean = false) {
        val req = OneTimeWorkRequestBuilder<AgentWorker>().apply {
            if (expedite) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        }.build()
        wm.enqueueUniqueWork(WORK_DISPATCH, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }

    fun ensureScheduleTick() {
        val req = PeriodicWorkRequestBuilder<ScheduleTickWorker>(15, TimeUnit.MINUTES).build()
        wm.enqueueUniquePeriodicWork(WORK_TICK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    // ---- user controls (all safe to call from any thread except main: they touch the database) ----
    fun cancel(id: String) = s.store.transition(id, TaskStatus.CANCELLED, "Cancelled by you", TaskStatus.NON_TERMINAL, now())
    fun pause(id: String) = s.store.transition(id, TaskStatus.PAUSED, "Paused by you",
        setOf(TaskStatus.PENDING, TaskStatus.RUNNING, TaskStatus.AWAITING_CONFIRMATION), now())
    fun resume(id: String) { if (s.store.transition(id, TaskStatus.PENDING, null, setOf(TaskStatus.PAUSED), now())) kick() }
    fun approve(id: String) { s.runner.approve(id); kick() }
    fun retry(id: String) { s.runner.retry(id); kick() }
    fun resolveReview(id: String, r: ReviewResolution) { s.runner.resolveReview(id, r); kick() }
    fun runNow() = kick()

    /** Visible "stop everything": cancels the worker; in-flight tasks go back to waiting. */
    fun stopBackgroundWork() { wm.cancelUniqueWork(WORK_DISPATCH) }

    companion object {
        const val WORK_DISPATCH = "janu-dispatch"
        const val WORK_TICK = "janu-schedule-tick"
    }
}
