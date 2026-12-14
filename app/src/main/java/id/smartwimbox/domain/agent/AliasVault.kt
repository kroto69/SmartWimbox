package id.smartwimbox.domain.agent

/**
 * ADR-020 "Privasi ketat": nama pelanggan diganti alias ("pelanggan-1") sebelum ke LLM, dan dikembalikan saat
 * argumen tool dari model dipakai dan saat jawaban dirender. Tanpa mode ketat: semua lewat apa adanya
 * (nama hasil pencarian tetap dibatasi 20 oleh tool). Per percakapan, hanya di memori.
 */
class AliasVault(@Volatile var strict: Boolean = false) {
    private val toAlias = LinkedHashMap<String, String>()
    private val toReal = HashMap<String, String>()

    @Synchronized fun register(name: String): String {
        if (name.isBlank()) return name
        return toAlias.getOrPut(name) { "pelanggan-${toAlias.size + 1}".also { toReal[it] = name } }
    }

    @Synchronized fun alias(name: String): String = if (strict) register(name) else name

    /** Teks ke model: nama terdaftar → alias (nama terpanjang dulu supaya "budi-2" tidak jadi "pelanggan-1-2"). */
    @Synchronized fun outgoing(text: String): String {
        if (!strict || toAlias.isEmpty()) return text
        var out = text
        toAlias.keys.sortedByDescending { it.length }.forEach { n -> out = out.replace(Regex("(?<![\\p{L}\\p{N}_-])" + Regex.escape(n) + "(?![\\p{L}\\p{N}_-])"), toAlias.getValue(n)) }
        return out
    }

    /** Teks dari model (argumen tool, jawaban): alias → nama asli. */
    @Synchronized fun incoming(text: String): String {
        if (toReal.isEmpty()) return text
        var out = text
        toReal.keys.sortedByDescending { it.length }.forEach { a -> out = out.replace(Regex(Regex.escape(a) + "(?!\\d)"), toReal.getValue(a)) }
        return out
    }
}
