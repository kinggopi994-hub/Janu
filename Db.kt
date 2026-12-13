package ai.janu.app.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "tasks", indices = [Index("status"), Index("dedupeKey")])
data class TaskEntity(
    @PrimaryKey val id: String,
    val title: String,
    val goal: String,
    val priority: Int,
    val status: String,
    val stepsJson: String,
    val dedupeKey: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val statusReason: String?,
    val result: String?,
)

@Entity(tableName = "task_logs", indices = [Index("taskId")])
data class TaskLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: String,
    val at: Long,
    val message: String,
)

@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val text: String,
    val tags: String,           // comma separated
    val createdAt: Long,
    val source: String,
)

@Entity(tableName = "messages")
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val role: String,           // user | assistant
    val text: String,
    val at: Long,
)

@Entity(tableName = "scheduled_jobs")
data class JobEntity(
    @PrimaryKey val id: String,
    val title: String,
    val goal: String,
    val ruleJson: String,
    val enabled: Boolean,
    val nextRunAt: Long?,
    val lastRunAt: Long?,
)

@Dao
abstract class TaskDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) abstract fun insertRow(t: TaskEntity)
    @Update abstract fun updateRow(t: TaskEntity)
    @Query("SELECT * FROM tasks WHERE id = :id") abstract fun get(id: String): TaskEntity?
    @Query("SELECT * FROM tasks ORDER BY updatedAt DESC") abstract fun all(): List<TaskEntity>
    @Query("SELECT * FROM tasks ORDER BY updatedAt DESC") abstract fun observeAll(): Flow<List<TaskEntity>>
    @Query("SELECT * FROM tasks WHERE dedupeKey = :key AND status NOT IN ('COMPLETED','FAILED','CANCELLED') LIMIT 1")
    abstract fun findActive(key: String): TaskEntity?
    @Query("SELECT * FROM tasks WHERE status = 'PENDING' ORDER BY priority DESC, createdAt ASC LIMIT :limit")
    abstract fun pending(limit: Int): List<TaskEntity>
    @Query("SELECT COUNT(*) FROM tasks WHERE status = 'PENDING'") abstract fun pendingCount(): Int
    @Query("UPDATE tasks SET status = :to, statusReason = :reason, updatedAt = :at WHERE id = :id AND status IN (:from)")
    abstract fun transition(id: String, to: String, reason: String?, from: List<String>, at: Long): Int
    @Query("UPDATE tasks SET status = 'PENDING', updatedAt = :at WHERE status = 'RUNNING'")
    abstract fun recover(at: Long): Int

    /** Returns the existing duplicate, or null if [t] was inserted. Atomic. */
    @Transaction open fun insertDeduped(t: TaskEntity): TaskEntity? {
        t.dedupeKey?.let { k -> findActive(k)?.let { return it } }
        insertRow(t)
        return null
    }

    @Transaction open fun commitIf(t: TaskEntity, expected: List<String>): Boolean {
        val cur = get(t.id) ?: return false
        if (cur.status !in expected) return false
        updateRow(t)
        return true
    }

    @Transaction open fun claim(limit: Int, at: Long): List<TaskEntity> {
        val out = ArrayList<TaskEntity>()
        for (p in pending(limit)) {
            if (transition(p.id, "RUNNING", null, listOf("PENDING"), at) == 1) out += p.copy(status = "RUNNING", updatedAt = at)
        }
        return out
    }
}

@Dao
interface LogDao {
    @Insert fun add(e: TaskLogEntity)
    @Query("SELECT * FROM task_logs WHERE taskId = :id ORDER BY at, id") fun forTask(id: String): List<TaskLogEntity>
    @Query("SELECT * FROM task_logs WHERE taskId = :id ORDER BY at, id") fun observe(id: String): Flow<List<TaskLogEntity>>
}

@Dao
interface MemoryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun upsert(m: MemoryEntity)
    @Query("SELECT * FROM memories ORDER BY createdAt DESC") fun all(): List<MemoryEntity>
    @Query("SELECT * FROM memories ORDER BY createdAt DESC") fun observeAll(): Flow<List<MemoryEntity>>
    @Query("DELETE FROM memories WHERE id = :id") fun delete(id: String)
    @Query("DELETE FROM memories") fun clear()
}

@Dao
interface MessageDao {
    @Insert fun add(m: MessageEntity)
    @Query("SELECT * FROM messages ORDER BY id DESC LIMIT :n") fun recent(n: Int): List<MessageEntity>
    @Query("SELECT * FROM messages ORDER BY id ASC") fun observeAll(): Flow<List<MessageEntity>>
    @Query("DELETE FROM messages") fun clear()
}

@Dao
interface JobDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun upsert(j: JobEntity)
    @Query("SELECT * FROM scheduled_jobs") fun all(): List<JobEntity>
    @Query("SELECT * FROM scheduled_jobs") fun observeAll(): Flow<List<JobEntity>>
    @Query("DELETE FROM scheduled_jobs WHERE id = :id") fun delete(id: String)
}

@Database(
    entities = [TaskEntity::class, TaskLogEntity::class, MemoryEntity::class, MessageEntity::class, JobEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class JanuDatabase : RoomDatabase() {
    abstract fun tasks(): TaskDao
    abstract fun logs(): LogDao
    abstract fun memories(): MemoryDao
    abstract fun messages(): MessageDao
    abstract fun jobs(): JobDao
}
