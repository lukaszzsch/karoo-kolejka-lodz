package pl.kolejka.karoo.domain.text

/** Skróty nazw stacji na kafelek (SPEC 7.1). */
object NameShortener {
    // Granice słów jako (?<!\p{L}) / (?!\p{L}) zamiast \b: od JDK 19 \b nie liczy „Ś"/„Ł" jako
    // liter, a flaga (?U) nie działa na Androidzie. Lookaroundy z \p{L} działają w obu.
    private const val B = "(?<!\\p{L})"
    private const val E = "(?!\\p{L})"
    private val replacements = listOf(
        "^Warszawa$E" to "W-wa",
        "^Łódź$E" to "Ł.",
        "${B}Mazowiecki(ego)?$E" to "Maz.",
        "${B}Mazowiecka$E" to "Maz.",
        "${B}Główn(y|a)$E" to "Gł.",
        "${B}Zachodni(a)?$E" to "Zach.",
        "${B}Wschodni(a)?$E" to "Wsch.",
        "${B}Śródmieście$E" to "Śródm.",
    ).map { (re, rep) -> Regex(re) to rep }

    /** Skraca standardowe człony; gdy dalej za długo — obcina i dodaje „…". */
    fun short(name: String, maxLen: Int): String {
        var s = name
        for ((re, rep) in replacements) {
            if (s.length <= maxLen) break
            s = s.replace(re, rep)
        }
        return ellipsize(s, maxLen)
    }

    /**
     * Wariant „mały" (~5 znaków): pierwszy znaczący człon nazwy, bez „Warszawa" / „Łódź"
     * („Warszawa Gdańska" → „Gdań.", „Mińsk Mazowiecki" → „Mińsk").
     */
    fun tiny(name: String, maxLen: Int = 5): String {
        val words = name.split(' ').filter { it.isNotBlank() }
        val core = if (words.size > 1 && words[0] in CITY_PREFIXES) words[1] else words.firstOrNull() ?: name
        return if (core.length <= maxLen) core else core.take(maxLen - 1) + "."
    }

    private val CITY_PREFIXES = setOf("Warszawa", "Łódź")

    private val warsaw = mapOf(
        "Gdańska" to "Gd.",
        "Zachodnia" to "Zach.",
        "Śródmieście" to "Śr.",
        "Śródmieście WKD" to "Śr. WKD",
        "Centralna" to "Centr.",
        "Wileńska" to "Wil.",
        "Wschodnia" to "Wsch.",
        "Główna" to "Gł.",
    )

    /** Stacja warszawska w najkrótszej formie: „Warszawa Gdańska" → „W-wa Gd."; inne bez zmian. */
    fun warsawShort(name: String): String {
        if (!name.startsWith("Warszawa ")) return name
        val core = name.removePrefix("Warszawa ")
        return "W-wa " + (warsaw[core] ?: ellipsize(core, 8))
    }

    /**
     * „Skąd → dokąd" od najdłuższej formy do najkrótszej — renderer bierze pierwszą, która mieści się
     * bez zmniejszania czcionki (uzgodnione 5.11). Najpierw skracamy Warszawę („W-wa Gdańska" →
     * „W-wa Gd."), dopiero potem stację startową („Mińsk Mazowiecki" → „Mińsk Maz." → „Mińsk M…").
     */
    fun fromToVariants(from: String, to: String?): List<String> {
        if (to == null) return listOf(short(from, 99), short(from, 18), short(from, 12)).distinct()
        val toLong = short(to, 12)
        val toShort = short(warsawShort(to), 12)
        val froms = listOf(short(from, 99), short(from, 12), short(from, 9))
        return (listOf("${froms[0]} → $toLong") + froms.map { "$it → $toShort" }).distinct()
    }

    fun ellipsize(s: String, maxLen: Int): String =
        if (s.length <= maxLen) s else s.take((maxLen - 1).coerceAtLeast(1)).trimEnd() + "…"
}
