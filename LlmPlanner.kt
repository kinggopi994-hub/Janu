package ai.janu.app.engine

import ai.janu.app.JanuServices
import ai.janu.app.data.toCore
import ai.janu.core.agent.PlanStep
import ai.janu.core.memory.MemoryRetriever
import ai.janu.core.model.PlannerPrompt
import org.json.JSONArray

class LlmPlanner(private val s: JanuServices) {
    /** Blocking (network). Never returns a plan that uses a tool JANU does not have. */
    fun plan(goal: String): Result<List<PlanStep>> {
        val provider = s.activeProvider()
            ?: return Result.failure(IllegalStateException("No AI provider is set up. Add one in Settings."))
        val memory = MemoryRetriever.renderForPrompt(MemoryRetriever.search(s.db.memories().all().map { it.toCore() }, goal))
        val raw = provider.complete(PlannerPrompt.build(goal, s.tools.all(), memory)).getOrElse { return Result.failure(it) }
        return parse(raw)
    }

    internal fun parse(raw: String): Result<List<PlanStep>> = runCatching {
        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        require(start >= 0 && end > start) { "The planner did not return a plan." }
        val arr = JSONArray(raw.substring(start, end + 1))
        require(arr.length() > 0) { "JANU cannot do that yet with the tools it has." }
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val tool = o.getString("tool")
            requireNotNull(s.tools.get(tool)) { "The planner chose a tool JANU does not have: $tool" }
            val a = o.optJSONObject("args")
            val args = a?.keys()?.asSequence()?.associateWith { k -> a.optString(k) } ?: emptyMap()
            PlanStep(i, tool, args, o.optString("description").ifBlank { tool })
        }
    }
}
