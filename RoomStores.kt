package ai.janu.app.data

import ai.janu.core.agent.*
import ai.janu.core.schedule.JobStore
import ai.janu.core.schedule.ScheduledJob

/** Room-backed [TaskStore]. Every runner-visible state change is a single atomic DAO call. Call off the main thread. */
class RoomTaskStore(private val db: JanuDatabase) : TaskStore {
    private val dao get() = db.tasks()

    override fun insert(task: AgentTask): InsertResult {
        val dup = dao.insertDeduped(task.toEntity())
        return if (dup == null) InsertResult.Inserted(task) else InsertResult.Duplicate(dup.toCore())
    }

    override fun get(id: String) = dao.get(id)?.toCore()
    override fun all() = dao.all().map { it.toCore() }

    override fun transition(id: String, to: TaskStatus, reason: String?, allowedFrom: Set<TaskStatus>, at: Long) =
        dao.transition(id, to.name, reason, allowedFrom.map { it.name }, at) == 1

    override fun commit(task: AgentTask, expected: Set<TaskStatus>) = dao.commitIf(task.toEntity(), expected.map { it.name })

    override fun claimNext(limit: Int, at: Long) = dao.claim(limit, at).map { it.toCore() }

    override fun recoverInterrupted(at: Long) = dao.recover(at)

    override fun appendLog(taskId: String, at: Long, message: String) = db.logs().add(TaskLogEntity(taskId = taskId, at = at, message = message))
    override fun logs(taskId: String) = db.logs().forTask(taskId).map { LogEntry(it.taskId, it.at, it.message) }
}

class RoomJobStore(private val db: JanuDatabase) : JobStore {
    override fun all() = db.jobs().all().map { it.toCore() }
    override fun save(job: ScheduledJob) = db.jobs().upsert(job.toEntity())
    override fun delete(id: String) = db.jobs().delete(id)
}
