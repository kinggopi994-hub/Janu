package ai.janu.core.agent

enum class TaskStatus {
    PENDING, RUNNING, AWAITING_CONFIRMATION, PAUSED, NEEDS_REVIEW, COMPLETED, FAILED, CANCELLED;

    val isTerminal: Boolean get() = this == COMPLETED || this == FAILED || this == CANCELLED

    companion object {
        val NON_TERMINAL: Set<TaskStatus> = values().filter { !it.isTerminal }.toSet()
    }
}

enum class StepStatus { PENDING, STARTED, COMPLETED, FAILED }

enum class Priority(val weight: Int) { LOW(0), NORMAL(1), HIGH(2) }

data class PlanStep(
    val index: Int,
    val tool: String,
    val args: Map<String, String>,
    val description: String,
)

data class StepRecord(
    val step: PlanStep,
    val status: StepStatus = StepStatus.PENDING,
    val attempts: Int = 0,
    val output: String? = null,
    val error: String? = null,
    /** True once the user has explicitly confirmed this step. */
    val approved: Boolean = false,
)

data class AgentTask(
    val id: String,
    val title: String,
    val goal: String,
    val priority: Priority = Priority.NORMAL,
    val status: TaskStatus = TaskStatus.PENDING,
    val steps: List<StepRecord> = emptyList(),
    /** If set, only one non-finished task with this key may exist. Stops duplicate execution. */
    val dedupeKey: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val statusReason: String? = null,
    val result: String? = null,
) {
    val progress: Float
        get() = if (steps.isEmpty()) 0f else steps.count { it.status == StepStatus.COMPLETED }.toFloat() / steps.size
}

data class LogEntry(val taskId: String, val at: Long, val message: String)
