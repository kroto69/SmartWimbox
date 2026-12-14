package id.smartwimbox.domain.agent

import id.smartwimbox.domain.FuzzyClients

/**
 * Belajar dari pemakaian, LOKAL (ADR-019 §8): 👍 → contoh tersanitasi (maks 200), 👎 + koreksi → pelajaran
 * (maks 50). Tiga contoh termirip + pelajaran relevan disisipkan ke konteks (bagian dinamis, setelah titik cache).
 * Tanpa angka, IP, MAC, dan nama pelanggan.
 */
object AgentLearning {
    const val MAX_EXAMPLES = 200
    const val MAX_LESSONS = 50
    const val FEW_SHOT = 3

    private val ip = Regex("""\b\d{1,3}(\.\d{1,3}){3}(/\d+)?\b""")
    private val mac = Regex("""(?i)\b[0-9a-f]{2}(:[0-9a-f]{2}){5}\b""")
    private val num = Regex("""\d+([.,]\d+)?""")

    /** Hapus angka/IP/MAC dan nama yang diketahui ([names]: client dari EntityMemory/AKSI). */
    fun sanitize(text: String, names: Collection<String> = emptyList()): String {
        var t = text.trim()
        names.filter { it.length >= 2 }.sortedByDescending { it.length }.forEach { n -> t = t.replace(Regex(Regex.escape(n), RegexOption.IGNORE_CASE), "{client}") }
        t = ip.replace(t, "{ip}")
        t = mac.replace(t, "{mac}")
        t = num.replace(t, "{n}")
        return t.lowercase().replace(Regex("""\s+"""), " ").take(160)
    }

    /** Ringkasan contoh: maksud + tool + komponen (tanpa data). */
    fun exampleContent(trace: AgentTrace, source: String): String {
        val comps = Regex("""(?m)^\s*\w+\s*=\s*([A-Z]\w*)\(""").findAll(source).map { it.groupValues[1] }.filter { it != "Answer" && it != "Query" }.distinct().toList()
        val tools = trace.steps.map { it.name }.filter { it != "declare_plan" }.distinct()
        return "maksud: ${sanitize(trace.intent)}; tool: ${tools.joinToString().ifBlank { "-" }}; komponen: ${comps.joinToString().ifBlank { "-" }}"
    }

    fun lessonContent(question: String, correction: String, names: Collection<String>): String =
        "Untuk \"${sanitize(question, names)}\", maksud pengguna: ${sanitize(correction, names).take(140)}"

    fun similarity(a: String, b: String): Double = FuzzyClients.trigramSim(a, b)

    data class Item(val question: String, val content: String)

    /** Blok konteks: 3 contoh termirip (≥ 0,25) + maks 5 pelajaran termirip. */
    fun contextBlock(question: String, examples: List<Item>, lessons: List<Item>, names: Collection<String> = emptyList()): String? {
        val q = sanitize(question, names)
        val ex = examples.map { it to similarity(q, it.question) }.filter { it.second >= 0.25 }.sortedByDescending { it.second }.take(FEW_SHOT)
        val le = lessons.map { it to similarity(q, it.question) }.sortedByDescending { it.second }.take(5).filter { it.second >= 0.15 || lessons.size <= 5 }
        if (ex.isEmpty() && le.isEmpty()) return null
        return buildString {
            if (ex.isNotEmpty()) {
                appendLine("Contoh yang disukai pengguna ini (ikuti pola, bukan datanya):")
                ex.forEach { (e, _) -> appendLine("- \"${e.question}\" → ${e.content}") }
            }
            if (le.isNotEmpty()) {
                appendLine("Pelajaran dari koreksi pengguna:")
                le.forEach { (l, _) -> appendLine("- ${l.content}") }
            }
        }.trim()
    }
}
