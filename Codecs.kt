package ai.janu.app.data

import ai.janu.core.agent.*
import ai.janu.core.memory.MemoryItem
import ai.janu.core.memory.MemoryKind
import ai.janu.core.schedule.ScheduleRule
import ai.janu.core.schedule.ScheduledJob
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek

object StepCodec {
    fun encode(steps: List<StepRecord>): String {
        val arr = JSONArray()
        steps.forEach { r ->
            arr.put(
                JSONObject()
                    .put("i", r.step.index).put("tool", r.step.tool)
                    .put("args", JSONObject(r.step.args)).put("desc", r.step.description)
                    .put("status", r.status.name).put("attempts", r.attempts)
                    .put("output", r.output ?: JSONObject.NULL).put("error", r.error ?: JSONObject.NULL)
                    .put("approved", r.approved)
            )
        }
        return arr.toString()
    }

    fun decode(json: String): List<StepRecord> {
        val arr = JSONArray(json)
        return (0 until arr.length()).map { n ->
            val o = arr.getJSONObject(n)
            val args = o.getJSONObject("args")
            StepRecord(
                step = PlanStep(o.getInt("i"), o.getString("tool"), args.keys().asSequence().associateWith { args.getString(it) }, o.getString("desc")),
                status = StepStatus.valueOf(o.getString("status")),
                attempts = o.getInt("attempts"),
                output = if (o.isNull("output")) null else o.getString("output"),
                error = if (o.isNull("error")) null else o.getString("error"),
                approved = o.getBoolean("approved"),
            )
        }
    }
}

object RuleCodec {
    fun encode(r: ScheduleRule): String = when (r) {
        is ScheduleRule.Once -> JSONObject().put("t", "once").put("at", r.atEpochMs)
        is ScheduleRule.EveryMinutes -> JSONObject().put("t", "every").put("min", r.minutes).put("start", r.startAtEpochMs)
        is ScheduleRule.Daily -> JSONObject().put("t", "daily").put("h", r.hour).put("m", r.minute)
        is ScheduleRule.Weekly -> JSONObject().put("t", "weekly").put("h", r.hour).put("m", r.minute)
            .put("days", JSONArray(r.days.map { it.name }))
    }.toString()

    fun decode(json: String): ScheduleRule {
        val o = JSONObject(json)
        return when (o.getString("t")) {
            "once" -> ScheduleRule.Once(o.getLong("at"))
            "every" -> ScheduleRule.EveryMinutes(o.getLong("min"), o.getLong("start"))
            "daily" -> ScheduleRule.Daily(o.getInt("h"), o.getInt("m"))
            else -> {
                val a = o.getJSONArray("days")
                ScheduleRule.Weekly((0 until a.length()).map { DayOfWeek.valueOf(a.getString(it)) }.toSet(), o.getInt("h"), o.getInt("m"))
            }
        }
    }
}

fun TaskEntity.toCore() = AgentTask(
    id, title, goal, Priority.values().first { it.weight == priority }, TaskStatus.valueOf(status),
    StepCodec.decode(stepsJson), dedupeKey, createdAt, updatedAt, statusReason, result,
)

fun AgentTask.toEntity() = TaskEntity(
    id, title, goal, priority.weight, status.name, StepCodec.encode(steps), dedupeKey, createdAt, updatedAt, statusReason, result,
)

fun MemoryEntity.toCore() = MemoryItem(
    id, runCatching { MemoryKind.valueOf(kind) }.getOrDefault(MemoryKind.FACT), text,
    tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet(), createdAt, source,
)

fun MemoryItem.toEntity() = MemoryEntity(id, kind.name, text, tags.joinToString(","), createdAt, source)

fun JobEntity.toCore() = ScheduledJob(id, title, goal, RuleCodec.decode(ruleJson), enabled, nextRunAt, lastRunAt)
fun ScheduledJob.toEntity() = JobEntity(id, title, goal, RuleCodec.encode(rule), enabled, nextRunAt, lastRunAt)
