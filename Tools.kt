package ai.janu.core.agent

enum class Risk {
    /** Safe to run without asking, e.g. reading memory, summarising text. */
    LOW,
    /** Must be confirmed by the user every time: sending, sharing, deleting, publishing, buying. */
    CONFIRM,
    /** Disabled (integration not connected, or turned off by the user). Never runs. */
    BLOCKED,
}

sealed interface ToolResult {
    data class Success(val output: String) : ToolResult

    /**
     * [recoverable] means "nothing irreversible happened, trying again is safe" (e.g. no network).
     * A tool with an external effect must only return recoverable = true if the effect did not occur.
     */
    data class Failure(val message: String, val recoverable: Boolean) : ToolResult
}

class ToolContext(
    val taskId: String,
    /** Stable per task+step. Pass it to remote APIs that support idempotency keys. */
    val idempotencyKey: String,
    val shouldStop: () -> Boolean,
    /** Outputs of the steps that already finished, in order, so a step can build on earlier work. */
    val previousOutputs: List<String> = emptyList(),
)

interface Tool {
    val name: String
    val description: String
    val risk: Risk get() = Risk.LOW

    /** True if running it changes something outside JANU (sends, deletes, publishes...). */
    val externalEffect: Boolean get() = false

    fun execute(args: Map<String, String>, ctx: ToolContext): ToolResult

    /** Confirm the work really happened. Default trusts a Success. */
    fun verify(args: Map<String, String>, output: String, ctx: ToolContext): Boolean = true
}

class ToolRegistry {
    private val tools = LinkedHashMap<String, Tool>()
    fun register(tool: Tool) { tools[tool.name] = tool }
    fun get(name: String): Tool? = tools[name]
    fun all(): List<Tool> = tools.values.toList()
}

data class AutonomyPolicy(val confirmEveryStep: Boolean = false)

enum class Decision { ALLOW, NEEDS_CONFIRMATION, DENY }

class SafetyGate(private val policy: () -> AutonomyPolicy = { AutonomyPolicy() }) {
    fun decide(tool: Tool, approved: Boolean): Decision = when {
        tool.risk == Risk.BLOCKED -> Decision.DENY
        approved -> Decision.ALLOW
        tool.risk == Risk.CONFIRM -> Decision.NEEDS_CONFIRMATION
        policy().confirmEveryStep -> Decision.NEEDS_CONFIRMATION
        else -> Decision.ALLOW
    }
}
