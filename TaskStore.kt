package ai.janu.core.agent

sealed interface InsertResult {
    data class Inserted(val task: AgentTask) : InsertResult
    data class Duplicate(val existing: AgentTask) : InsertResult
}

/**
 * Persistence contract. The Android app implements it with Room; tests use [InMemoryTaskStore].
 * All state changes that race with the runner are conditional ("only if currently X") so a user's
 * Cancel can never be silently overwritten by a runner that read the task a moment earlier.
 */
interface TaskStore {
    fun insert(task: AgentTask): InsertResult
    fun get(id: String): AgentTask?
    fun all(): List<AgentTask>

    /** Atomically move a task to [to] only if it is currently in [allowedFrom]. */
    fun transition(id: String, to: TaskStatus, reason: String?, allowedFrom: Set<TaskStatus>, at: Long): Boolean

    /** Write the whole task only if the stored status is in [expected]. */
    fun commit(task: AgentTask, expected: Set<TaskStatus>): Boolean

    /** Atomically take the highest-priority PENDING tasks (PENDING -> RUNNING). */
    fun claimNext(limit: Int, at: Long): List<AgentTask>

    /** After a crash or reboot nothing is really running: RUNNING -> PENDING. */
    fun recoverInterrupted(at: Long): Int

    fun appendLog(taskId: String, at: Long, message: String)
    fun logs(taskId: String): List<LogEntry>
}

class InMemoryTaskStore : TaskStore {
    private val tasks = LinkedHashMap<String, AgentTask>()
    private val logs = ArrayList<LogEntry>()

    @Synchronized override fun insert(task: AgentTask): InsertResult {
        val key = task.dedupeKey
        if (key != null) {
            val dup = tasks.values.firstOrNull { it.dedupeKey == key && !it.status.isTerminal }
            if (dup != null) return InsertResult.Duplicate(dup)
        }
        tasks[task.id] = task
        return InsertResult.Inserted(task)
    }

    @Synchronized override fun get(id: String) = tasks[id]
    @Synchronized override fun all() = tasks.values.toList()

    @Synchronized override fun transition(
        id: String, to: TaskStatus, reason: String?, allowedFrom: Set<TaskStatus>, at: Long,
    ): Boolean {
        val t = tasks[id] ?: return false
        if (t.status !in allowedFrom) return false
        tasks[id] = t.copy(status = to, statusReason = reason, updatedAt = at)
        return true
    }

    @Synchronized override fun commit(task: AgentTask, expected: Set<TaskStatus>): Boolean {
        val cur = tasks[task.id] ?: return false
        if (cur.status !in expected) return false
        tasks[task.id] = task
        return true
    }

    @Synchronized override fun claimNext(limit: Int, at: Long): List<AgentTask> {
        val picked = tasks.values.filter { it.status == TaskStatus.PENDING }
            .sortedWith(compareByDescending<AgentTask> { it.priority.weight }.thenBy { it.createdAt })
            .take(limit)
        return picked.map { p ->
            val running = p.copy(status = TaskStatus.RUNNING, updatedAt = at)
            tasks[p.id] = running
            running
        }
    }

    @Synchronized override fun recoverInterrupted(at: Long): Int {
        val ids = tasks.values.filter { it.status == TaskStatus.RUNNING }.map { it.id }
        ids.forEach { tasks[it] = tasks[it]!!.copy(status = TaskStatus.PENDING, updatedAt = at) }
        return ids.size
    }

    @Synchronized override fun appendLog(taskId: String, at: Long, message: String) {
        logs += LogEntry(taskId, at, message)
    }

    @Synchronized override fun logs(taskId: String) = logs.filter { it.taskId == taskId }
}
