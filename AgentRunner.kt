package ai.janu.core.agent

import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors

enum class ReviewResolution {
    /** The user checked and the action did NOT happen: run the step again. */
    RERUN,
    /** The user checked and the action DID happen: record it as done. */
    MARK_DONE,
}

/**
 * Executes a task's plan one step at a time: gate -> execute -> verify -> persist.
 * A task is only COMPLETED when every step is COMPLETED and verified.
 */
class AgentRunner(
    private val tools: ToolRegistry,
    private val store: TaskStore,
    private val gate: SafetyGate,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    private val maxAttempts: Int = 3,
    private val backoffBaseMs: Long = 1_000,
) {
    private val running = setOf(TaskStatus.RUNNING)

    /** [shouldStop] = the system wants us to stop (worker cancelled, battery saver...). Not a user cancel. */
    fun run(taskId: String, shouldStop: () -> Boolean = { false }): AgentTask {
        var task = store.get(taskId) ?: throw IllegalArgumentException("Unknown task $taskId")
        if (task.status == TaskStatus.PENDING) {
            if (!store.transition(taskId, TaskStatus.RUNNING, null, setOf(TaskStatus.PENDING), clock())) return store.get(taskId)!!
            task = store.get(taskId)!!
        }
        if (task.status != TaskStatus.RUNNING) return task
        if (task.steps.isEmpty()) return end(task, TaskStatus.FAILED, "No plan was produced, so nothing was executed.")

        log(task, "Started with ${task.steps.size} step(s).")
        var i = 0
        while (i < task.steps.size) {
            val live = store.get(taskId) ?: return task
            if (live.status != TaskStatus.RUNNING) return live            // user paused or cancelled
            if (shouldStop()) return end(live, TaskStatus.PENDING, "Interrupted by the system. Will resume.")
            task = live

            val rec = task.steps[i]
            if (rec.status == StepStatus.COMPLETED) { i++; continue }

            val tool = tools.get(rec.step.tool)
                ?: return end(failStep(task, i, "Tool '${rec.step.tool}' is not available."), TaskStatus.FAILED,
                    "Step ${i + 1}: tool '${rec.step.tool}' is not available.")

            // A step that was mid-flight when we died, and that changes the outside world, may have
            // already happened. Never repeat it automatically.
            if (rec.status == StepStatus.STARTED && tool.externalEffect) {
                return end(task, TaskStatus.NEEDS_REVIEW,
                    "Step ${i + 1} (${rec.step.description}) was running when JANU was interrupted. " +
                        "It may already have happened, so JANU did not repeat it. Check, then choose what to do.")
            }

            when (gate.decide(tool, rec.approved)) {
                Decision.DENY -> return end(task, TaskStatus.FAILED, "Step ${i + 1}: '${tool.name}' is blocked.")
                Decision.NEEDS_CONFIRMATION -> return end(task, TaskStatus.AWAITING_CONFIRMATION,
                    "Needs your confirmation: ${rec.step.description}")
                Decision.ALLOW -> Unit
            }

            var attempts = rec.attempts
            while (true) {
                attempts += 1
                task = commitStep(task, i, rec.copy(status = StepStatus.STARTED, attempts = attempts, error = null))
                    ?: return store.get(taskId)!!

                val ctx = ToolContext(task.id, "${task.id}#${rec.step.index}#${rec.step.tool}", shouldStop,
                    task.steps.take(i).mapNotNull { it.output })
                var result: ToolResult = try {
                    tool.execute(rec.step.args, ctx)
                } catch (e: Exception) {
                    ToolResult.Failure(e.message ?: e.javaClass.simpleName, recoverable = false)
                }
                if (result is ToolResult.Success) {
                    val verified = try { tool.verify(rec.step.args, result.output, ctx) } catch (e: Exception) { false }
                    if (!verified) {
                        result = ToolResult.Failure("Finished, but the result could not be verified.", recoverable = !tool.externalEffect)
                    }
                }

                when (result) {
                    is ToolResult.Success -> {
                        task = commitStep(task, i, rec.copy(status = StepStatus.COMPLETED, attempts = attempts, output = result.output))
                            ?: return store.get(taskId)!!
                        log(task, "Step ${i + 1} done: ${rec.step.description}")
                        break
                    }
                    is ToolResult.Failure -> {
                        if (result.recoverable && attempts < maxAttempts && !shouldStop()) {
                            task = commitStep(task, i, rec.copy(status = StepStatus.PENDING, attempts = attempts, error = result.message))
                                ?: return store.get(taskId)!!
                            log(task, "Step ${i + 1} failed (${result.message}). Retrying, attempt ${attempts + 1} of $maxAttempts.")
                            sleeper(backoffBaseMs shl (attempts - 1))
                            if (store.get(taskId)?.status != TaskStatus.RUNNING) return store.get(taskId)!!
                            continue
                        }
                        val failed = commitStep(task, i, rec.copy(status = StepStatus.FAILED, attempts = attempts, error = result.message))
                            ?: return store.get(taskId)!!
                        return end(failed, TaskStatus.FAILED, "Step ${i + 1} failed: ${result.message}")
                    }
                }
            }
            i++
        }

        val done = store.get(taskId) ?: return task
        if (done.status != TaskStatus.RUNNING) return done
        check(done.steps.all { it.status == StepStatus.COMPLETED }) { "Refusing to mark an unfinished task as completed" }
        return end(done, TaskStatus.COMPLETED, null, result = done.steps.mapNotNull { it.output }.lastOrNull())
    }

    /** User confirmed the step that was waiting. */
    fun approve(taskId: String): AgentTask? {
        val t = store.get(taskId) ?: return null
        if (t.status != TaskStatus.AWAITING_CONFIRMATION) return t
        val idx = t.steps.indexOfFirst { it.status != StepStatus.COMPLETED }
        if (idx < 0) return t
        val steps = t.steps.toMutableList().also { it[idx] = it[idx].copy(approved = true) }
        store.commit(t.copy(steps = steps, status = TaskStatus.PENDING, statusReason = null, updatedAt = clock()),
            setOf(TaskStatus.AWAITING_CONFIRMATION))
        return store.get(taskId)
    }

    /** Retry a FAILED task from the failed step. Completed steps are never repeated. */
    fun retry(taskId: String): AgentTask? {
        val t = store.get(taskId) ?: return null
        if (t.status != TaskStatus.FAILED) return t
        val steps = t.steps.map {
            if (it.status == StepStatus.FAILED || it.status == StepStatus.STARTED) it.copy(status = StepStatus.PENDING, attempts = 0, error = null) else it
        }
        store.commit(t.copy(steps = steps, status = TaskStatus.PENDING, statusReason = null, updatedAt = clock()), setOf(TaskStatus.FAILED))
        return store.get(taskId)
    }

    /** The user checked an ambiguous step by hand and tells JANU what really happened. */
    fun resolveReview(taskId: String, resolution: ReviewResolution): AgentTask? {
        val t = store.get(taskId) ?: return null
        if (t.status != TaskStatus.NEEDS_REVIEW) return t
        val idx = t.steps.indexOfFirst { it.status == StepStatus.STARTED }
        if (idx < 0) return t
        val steps = t.steps.toMutableList()
        steps[idx] = when (resolution) {
            ReviewResolution.RERUN -> steps[idx].copy(status = StepStatus.PENDING, attempts = 0, approved = true)
            ReviewResolution.MARK_DONE -> steps[idx].copy(status = StepStatus.COMPLETED, output = "Confirmed done by user.")
        }
        store.commit(t.copy(steps = steps, status = TaskStatus.PENDING, statusReason = null, updatedAt = clock()), setOf(TaskStatus.NEEDS_REVIEW))
        return store.get(taskId)
    }

    fun failUnexpected(taskId: String, error: Throwable) {
        val t = store.get(taskId) ?: return
        end(t, TaskStatus.FAILED, "Unexpected error: ${error.message ?: error.javaClass.simpleName}")
    }

    // ---- helpers -------------------------------------------------------------------------

    private fun commitStep(task: AgentTask, index: Int, rec: StepRecord): AgentTask? {
        val steps = task.steps.toMutableList().also { it[index] = rec }
        val next = task.copy(steps = steps, updatedAt = clock())
        return if (store.commit(next, running)) next else null
    }

    private fun failStep(task: AgentTask, index: Int, message: String): AgentTask {
        val steps = task.steps.toMutableList().also { it[index] = it[index].copy(status = StepStatus.FAILED, error = message) }
        return task.copy(steps = steps)
    }

    private fun end(task: AgentTask, status: TaskStatus, reason: String?, result: String? = null): AgentTask {
        val next = task.copy(status = status, statusReason = reason, result = result ?: task.result, updatedAt = clock())
        if (store.commit(next, running)) log(next, "Task ${status.name.lowercase()}${reason?.let { ": $it" } ?: ""}")
        return store.get(task.id) ?: next
    }

    private fun log(task: AgentTask, message: String) = store.appendLog(task.id, clock(), message)
}

/** Claims tasks by priority and runs up to [maxConcurrent] at once. Each task is claimed exactly once. */
class TaskDispatcher(private val store: TaskStore, private val runner: AgentRunner, private val clock: () -> Long = { System.currentTimeMillis() }) {
    fun runPending(maxConcurrent: Int, shouldStop: () -> Boolean = { false }): List<AgentTask> {
        require(maxConcurrent >= 1)
        val pool = Executors.newFixedThreadPool(maxConcurrent)
        val cs = ExecutorCompletionService<AgentTask>(pool)
        val finished = ArrayList<AgentTask>()
        var inFlight = 0
        try {
            while (true) {
                while (!shouldStop() && inFlight < maxConcurrent) {
                    val next = store.claimNext(1, clock()).firstOrNull() ?: break
                    cs.submit {
                        try { runner.run(next.id, shouldStop) }
                        catch (e: Throwable) { runner.failUnexpected(next.id, e); store.get(next.id)!! }
                    }
                    inFlight++
                }
                if (inFlight == 0) break
                finished += cs.take().get()
                inFlight--
            }
        } finally {
            pool.shutdown()
        }
        return finished
    }
}
