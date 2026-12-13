package ai.janu.core.schedule

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

sealed interface ScheduleRule {
    data class Once(val atEpochMs: Long) : ScheduleRule
    data class EveryMinutes(val minutes: Long, val startAtEpochMs: Long) : ScheduleRule
    data class Daily(val hour: Int, val minute: Int) : ScheduleRule
    data class Weekly(val days: Set<DayOfWeek>, val hour: Int, val minute: Int) : ScheduleRule
}

/** The next run strictly after [afterMs], or null if the rule never fires again. */
fun nextRun(rule: ScheduleRule, afterMs: Long, zone: ZoneId): Long? = when (rule) {
    is ScheduleRule.Once -> if (rule.atEpochMs > afterMs) rule.atEpochMs else null
    is ScheduleRule.EveryMinutes -> {
        require(rule.minutes > 0)
        val step = rule.minutes * 60_000
        if (rule.startAtEpochMs > afterMs) rule.startAtEpochMs
        else rule.startAtEpochMs + ((afterMs - rule.startAtEpochMs) / step + 1) * step
    }
    is ScheduleRule.Daily -> firstMatch(afterMs, zone, rule.hour, rule.minute) { true }
    is ScheduleRule.Weekly -> if (rule.days.isEmpty()) null
        else firstMatch(afterMs, zone, rule.hour, rule.minute) { it in rule.days }
}

private fun firstMatch(afterMs: Long, zone: ZoneId, hour: Int, minute: Int, dayOk: (DayOfWeek) -> Boolean): Long? {
    val start = ZonedDateTime.ofInstant(Instant.ofEpochMilli(afterMs), zone)
    for (offset in 0..8L) {
        val day = start.toLocalDate().plusDays(offset)
        if (!dayOk(day.dayOfWeek)) continue
        val candidate = ZonedDateTime.of(day, java.time.LocalTime.of(hour, minute), zone) // DST gaps resolve forward
        val ms = candidate.toInstant().toEpochMilli()
        if (ms > afterMs) return ms
    }
    return null
}

data class ScheduledJob(
    val id: String,
    val title: String,
    val goal: String,
    val rule: ScheduleRule,
    val enabled: Boolean = true,
    val nextRunAt: Long?,
    val lastRunAt: Long? = null,
)

interface JobStore {
    fun all(): List<ScheduledJob>
    fun save(job: ScheduledJob)
    fun delete(id: String)
}

class InMemoryJobStore : JobStore {
    private val jobs = LinkedHashMap<String, ScheduledJob>()
    @Synchronized override fun all() = jobs.values.toList()
    @Synchronized override fun save(job: ScheduledJob) { jobs[job.id] = job }
    @Synchronized override fun delete(id: String) { jobs.remove(id) }
}

fun interface TaskSubmitter {
    /** Returns true if a new task was created, false if an identical one already exists. */
    fun submit(title: String, goal: String, dedupeKey: String): Boolean
}

class ScheduleService(private val jobs: JobStore, private val zone: ZoneId = ZoneId.systemDefault()) {

    fun add(job: ScheduledJob): ScheduledJob {
        val withNext = job.copy(nextRunAt = job.nextRunAt ?: nextRun(job.rule, System.currentTimeMillis(), zone))
        jobs.save(withNext); return withNext
    }

    fun pause(id: String) = jobs.all().firstOrNull { it.id == id }?.let { jobs.save(it.copy(enabled = false)) }

    fun resume(id: String, nowMs: Long) = jobs.all().firstOrNull { it.id == id }?.let {
        jobs.save(it.copy(enabled = true, nextRunAt = nextRun(it.rule, nowMs, zone)))
    }

    fun edit(id: String, rule: ScheduleRule, nowMs: Long) = jobs.all().firstOrNull { it.id == id }?.let {
        jobs.save(it.copy(rule = rule, nextRunAt = nextRun(rule, nowMs, zone)))
    }

    fun cancel(id: String) = jobs.delete(id)

    /**
     * Fire every enabled job that is due. If the phone was off for days, a recurring job fires once
     * (not once per missed day) and then moves to its next future slot.
     */
    fun tick(nowMs: Long, submitter: TaskSubmitter): Int {
        var fired = 0
        for (job in jobs.all()) {
            val due = job.nextRunAt ?: continue
            if (!job.enabled || due > nowMs) continue
            if (submitter.submit(job.title, job.goal, "${job.id}@$due")) fired++
            val next = nextRun(job.rule, nowMs, zone)
            jobs.save(job.copy(lastRunAt = nowMs, nextRunAt = next, enabled = job.enabled && next != null))
        }
        return fired
    }
}
