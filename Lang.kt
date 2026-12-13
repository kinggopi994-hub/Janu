package ai.janu.core.lang

enum class Lang { ENGLISH, TELUGU, TELUGU_ROMAN, MIXED, UNKNOWN }

object LanguageDetector {
    private val romanTelugu = setOf(
        "nenu", "nuvvu", "meeru", "miru", "enti", "ela", "ekkada", "emiti", "cheppu", "cheppandi", "chey", "cheyyi",
        "cheyyandi", "kavali", "ledu", "undi", "unnaru", "ayindi", "avunu", "kaadu", "kadu", "andi", "chala", "bagundi",
        "bagunnara", "telusu", "teliyadu", "ippudu", "repu", "ninna", "konchem", "pampu", "chudu", "chupinchu", "ravali",
        "vellali", "pettu", "cheyali", "emaindi", "enduku", "evaru", "ikkada", "akkada", "naaku", "neeku", "mee", "maa",
        "chadivi", "ardham", "vinipinchu", "matladu", "cheppava", "annadi", "baaga", "sare", "ayyindi", "tarvata",
    )

    fun detect(text: String): Lang {
        val script = text.count { it.code in 0x0C00..0x0C7F }
        val words = Regex("[A-Za-z]+").findAll(text).map { it.value.lowercase() }.toList()
        val romanHits = words.count { it in romanTelugu }
        return when {
            script > 0 && words.size >= 2 -> Lang.MIXED
            script > 0 -> Lang.TELUGU
            words.isEmpty() -> Lang.UNKNOWN
            romanHits >= 1 && romanHits.toDouble() / words.size >= 0.2 -> Lang.TELUGU_ROMAN
            else -> Lang.ENGLISH
        }
    }

    /** BCP-47 locale for speech output. Roman Telugu is read badly by an English voice, so callers should ask the model for Telugu script when speaking. */
    fun speechLocale(lang: Lang): String = when (lang) {
        Lang.TELUGU, Lang.MIXED -> "te-IN"
        else -> "en-IN"
    }
}
