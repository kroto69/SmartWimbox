package id.smartwimbox.i18n

/**
 * T6: tebak bahasa pesan (Indonesia/Inggris) dari kata-kata umum, tanpa model. Dipakai untuk baris konteks
 * `Answer language:` bila pengaturan "Bahasa jawaban AI" = Ikuti pesan. Seri/tak dikenal → bahasa app.
 */
object LangDetect {
    private val ID = setOf(
        "apa", "apakah", "ada", "yang", "dan", "di", "ke", "dari", "ini", "itu", "kok", "dong", "nya", "cek", "tolong", "berapa",
        "kenapa", "gimana", "bagaimana", "siapa", "mana", "lagi", "sudah", "belum", "tidak", "gak", "nggak", "ga", "lemot", "lambat",
        "boros", "putus", "buat", "buatkan", "batasi", "pantau", "tampilkan", "lihat", "jam", "menit", "kondisi", "katanya", "dia",
        "tadi", "saya", "aku", "bisa", "untuk", "dengan", "trafik", "traffik", "eror", "mati", "hapus", "ubah", "jadi", "semua",
    )
    private val EN = setOf(
        "what", "is", "are", "the", "and", "of", "to", "from", "this", "that", "why", "how", "who", "which", "check", "please",
        "show", "me", "my", "any", "anything", "down", "slow", "using", "most", "limit", "monitor", "create", "make", "delete",
        "can", "you", "do", "does", "it", "for", "with", "traffic", "error", "again", "still", "not", "status", "router", "list",
        "much", "many", "last", "hour", "hours", "minutes", "give", "report", "him", "her", "them", "doing", "working", "be",
    )

    /** "id" | "en" | "" (tidak yakin). Kata yang ada di kedua daftar (mis. "router", "down") tidak dihitung. */
    fun detect(text: String): String {
        val words = Regex("[a-zA-Z]+").findAll(text.lowercase()).map { it.value }.toList()
        var id = 0; var en = 0
        for (w in words) {
            val inId = w in ID || (w.endsWith("nya") && w.length > 4)
            val inEn = w in EN
            if (inId && !inEn) id++ else if (inEn && !inId) en++
        }
        return when { id > en -> "id"; en > id -> "en"; else -> "" }
    }

    /** Baris konteks untuk model; [pref] = pengaturan "Bahasa jawaban AI" ("" = ikuti pesan). */
    fun contextLine(pref: String, message: String, appLang: String): String {
        val lang = when (pref) { "id", "en" -> pref; else -> detect(message).ifBlank { appLang } }
        return "Answer language: " + if (lang == "en") "English." else "Indonesian (Bahasa Indonesia, casual)."
    }
}
