package ai.janu.core.memory

enum class MemoryKind { PREFERENCE, FACT, PLAN, PROJECT, LEARNING, REMINDER, INSTRUCTION, CONVERSATION }

data class MemoryItem(
    val id: String,
    val kind: MemoryKind,
    val text: String,
    val tags: Set<String> = emptySet(),
    val createdAt: Long,
    /** Where it came from: "user said", "task 42", "imported"... Shown in the memory screen. */
    val source: String,
)

data class ScoredMemory(val item: MemoryItem, val score: Double)

object MemoryRetriever {
    private val stopwords = setOf(
        "the", "for", "and", "with", "you", "are", "was", "were", "that", "this", "what", "how", "can", "from", "have", "has",
        "not", "but", "his", "her", "she", "him", "its", "our", "your", "about", "into", "will", "would", "there", "their",
        "they", "them", "then", "than", "when", "where", "which", "who", "why", "is", "of", "to", "in", "on", "it", "me", "my",
        "do", "be", "an", "as", "at", "by", "or", "so", "if", "we", "he", "up", "no", "any", "all", "some", "just", "please",
        "tell", "give", "show", "get", "help", "need", "want", "like",
    )

    /** Words, including Telugu words (vowel signs are combining marks, not letters). Stopwords are dropped. */
    fun tokens(text: String): List<String> =
        Regex("[\\p{L}\\p{M}\\p{N}]+").findAll(text.lowercase()).map { it.value }
            .filter { it.length > 1 && it !in stopwords }.toList()

    /** Only returns memories that genuinely overlap with the query. Nothing matches -> empty list. Never invents. */
    fun search(items: List<MemoryItem>, query: String, limit: Int = 5, nowMs: Long = System.currentTimeMillis()): List<ScoredMemory> {
        val q = tokens(query).toSet()
        if (q.isEmpty()) return emptyList()
        val docFreq = HashMap<String, Int>()
        val docs = items.map { m -> (tokens(m.text) + m.tags.flatMap { tokens(it) }).toSet().also { s -> s.forEach { docFreq.merge(it, 1, Int::plus) } } }
        return items.indices.mapNotNull { i ->
            val hits = q.filter { it in docs[i] }
            if (hits.isEmpty()) return@mapNotNull null
            val idf = hits.sumOf { 1.0 + Math.log((items.size + 1.0) / (docFreq[it]!! + 0.5)) }
            val ageDays = ((nowMs - items[i].createdAt) / 86_400_000.0).coerceAtLeast(0.0)
            ScoredMemory(items[i], idf + 0.3 / (1.0 + ageDays / 30.0)) // slight recency tie-break
        }.sortedByDescending { it.score }.take(limit)
    }

    /** Text block for the model prompt. Says plainly when nothing relevant is saved. */
    fun renderForPrompt(found: List<ScoredMemory>): String =
        if (found.isEmpty()) "Saved memory: nothing relevant. Do not pretend to remember anything."
        else "Saved memory (only these facts are known; do not add others):\n" + found.joinToString("\n") { "- [${it.item.kind}] ${it.item.text}" }
}
