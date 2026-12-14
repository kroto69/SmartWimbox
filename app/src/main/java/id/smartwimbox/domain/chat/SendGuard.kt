package id.smartwimbox.domain.chat

import id.smartwimbox.domain.FuzzyClients

/**
 * Cegah kirim ganda (ADR-022): ketukan/Enter dalam [debounceMs] setelah kiriman terakhir diabaikan, dan teks yang
 * sama tidak dikirim lagi selama permintaannya masih berjalan.
 */
class SendGuard(private val debounceMs: Long = 500, private val clock: () -> Long = System::currentTimeMillis) {
    private var lastText: String? = null
    private var lastAt = Long.MIN_VALUE / 2

    @Synchronized fun allow(text: String, running: Boolean): Boolean {
        val now = clock()
        val t = norm(text)
        if (now - lastAt < debounceMs) return false
        if (running && t == lastText) return false
        lastText = t; lastAt = now
        return true
    }

    companion object { fun norm(s: String) = s.trim().lowercase().replace(Regex("""\s+"""), " ") }
}

/**
 * Chip tindak lanjut (ADR-022): maks 4, tanpa duplikat, dan TIDAK PERNAH berisi pertanyaan pengguna sendiri
 * (sama atau sangat mirip). Diterapkan pada source OpenUI sebelum disimpan.
 */
object ChipGuard {
    private val chips = Regex("""ChoiceChips\(\s*\[(.*?)]""", RegexOption.DOT_MATCHES_ALL)
    private val str = Regex(""""((?:[^"\\]|\\.)*)"""")

    fun clean(source: String, userTexts: List<String>, max: Int = 4): String = chips.replace(source) { m ->
        val asked = userTexts.map { SendGuard.norm(it) }.filter { it.isNotBlank() }
        val kept = str.findAll(m.groupValues[1]).map { it.groupValues[1] }
            .filter { c -> val n = SendGuard.norm(c); asked.none { a -> n == a || FuzzyClients.trigramSim(n, a) >= 0.8 } }
            .distinctBy { SendGuard.norm(it) }.take(max).toList()
        "ChoiceChips([" + kept.joinToString(", ") { "\"$it\"" } + "]"
    }
}
