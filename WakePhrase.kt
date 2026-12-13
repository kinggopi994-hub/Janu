package ai.janu.core.lang

/**
 * Matches "Hey Janu" in speech-recognizer output. Recognizers mishear a short unusual name, so this
 * tolerates spelling variants (Jaanu, Januu, Jhanu, Zanu, "ja nu"...) but rejects other names (John, June).
 */
object WakePhrase {
    data class Match(val command: String)

    private val greetings = setOf("hey", "hay", "hei", "hi", "hello", "okay", "ok", "yo", "హే", "హాయ్", "ఏయ్", "ఓకే", "హలో")
    private val teluguNames = setOf("జాను", "జను", "జానూ", "జాను")
    private val firstLetters = setOf('j', 'z', 'y', 'c', 'g')

    fun match(transcript: String): Match? {
        val tokens = Regex("[\\p{L}\\p{M}]+").findAll(transcript.lowercase()).map { it.value }.toList()
        if (tokens.isEmpty()) return null
        val g = if (tokens[0] in greetings) 1 else 0
        if (g >= tokens.size) return null

        // Without a greeting ("Janu, ...") the name must match exactly, so "Janus" or "Tanu" in ordinary
        // speech does not wake JANU. After "hey" a one-letter misspelling is tolerated.
        val tolerance = if (g == 1) 1 else 0
        if (isName(tokens[g], tolerance)) return Match(tokens.drop(g + 1).joinToString(" "))
        // "ja nu" heard as two words
        if (g + 1 < tokens.size && tokens[g].length <= 2 && isName(tokens[g] + tokens[g + 1], tolerance)) {
            return Match(tokens.drop(g + 2).joinToString(" "))
        }
        return null
    }

    private fun isName(raw: String, tolerance: Int): Boolean {
        if (raw in teluguNames) return true
        if (raw.any { it.code > 0x7F }) return false
        val s = raw.replace("jh", "j").replace(Regex("(.)\\1+"), "$1").trimEnd('h')
        if (s.isEmpty() || s[0] !in firstLetters) return false
        return editDistance(s, "janu") <= tolerance
    }

    internal fun editDistance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1).also { it[0] = i }
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return prev[b.length]
    }
}
