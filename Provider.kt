package ai.janu.core.model

import ai.janu.core.agent.Tool
import ai.janu.core.memory.MemoryItem

data class ChatMessage(val role: String, val content: String) // role: system | user | assistant

/** Any AI backend. JANU depends on this interface only, so providers can be swapped in Settings. */
interface ModelProvider {
    val id: String
    val label: String
    fun complete(messages: List<ChatMessage>): Result<String>
}

class ProviderRegistry {
    private val providers = LinkedHashMap<String, ModelProvider>()
    fun register(p: ModelProvider) { providers[p.id] = p }
    fun get(id: String): ModelProvider? = providers[id]
    fun all(): List<ModelProvider> = providers.values.toList()
}

object PlannerPrompt {
    /** The planner must answer with JSON only, using only the tools listed. */
    fun build(goal: String, tools: List<Tool>, memoryBlock: String): List<ChatMessage> {
        val toolList = tools.joinToString("\n") { "- ${it.name}: ${it.description}" }
        val system = """
            You are the planning module of JANU, a personal assistant. Turn the user's goal into the smallest
            list of steps that achieves it, using ONLY these tools:
            $toolList

            Reply with a JSON array only, no prose. Each item: {"tool": "<name>", "args": {"<key>": "<string value>"}, "description": "<what this step does, plain words>"}.
            If the goal cannot be done with these tools, reply with [] instead of inventing a tool.
            Never include a step that sends, deletes, shares, publishes or buys unless the goal asks for it.

            $memoryBlock
        """.trimIndent()
        return listOf(ChatMessage("system", system), ChatMessage("user", goal))
    }
}
