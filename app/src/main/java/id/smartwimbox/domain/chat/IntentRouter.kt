package id.smartwimbox.domain.chat

import id.smartwimbox.domain.LocalScreens

/**
 * Jalur cepat tanpa LLM (docs/PERF.md, "Jalur cepat"). Mencocokkan pertanyaan berbahasa Indonesia sehari-hari
 * dengan niat yang dikenal, lalu mengembalikan template OpenUI Lang buatan tangan (data tetap lewat Query ke
 * tool baca yang sama). Dirender langsung oleh OpenUIView, tanpa memanggil model.
 *
 * Prinsip: lebih baik TIDAK cocok daripada salah tebak. Pertanyaan "kenapa/jelaskan/bandingkan", perintah
 * tulis (batasi, putuskan, ubah...), kalimat panjang, atau yang cocok dengan dua niat berbeda dikirim ke model.
 */
object IntentRouter {
    data class Match(val intent: String, val source: String)

    /** Kata yang berarti pengguna butuh penalaran atau aksi, bukan sekadar melihat data. */
    private val toLlm = setOf(
        "kenapa", "mengapa", "jelaskan", "jelasin", "bandingkan", "banding", "sarankan", "saran", "rekomendasi",
        "batasi", "limit", "putuskan", "disconnect", "kick", "blokir", "block", "ubah", "ganti", "set", "atur",
        "matikan", "nyalakan", "hapus", "tambah", "tambahkan", "buat", "buatkan", "reboot", "restart", "naikkan", "turunkan",
        "prediksi", "rangkum", "ringkas",
    )

    private val routerWords = setOf("router", "mikrotik", "jaringan", "server", "sistem")
    private val clientStop = setOf("router", "mikrotik", "jaringan", "log", "client", "klien", "semua", "trafik", "ping", "latensi", "dong", "ya", "aja")
    private val hostAlias = mapOf(
        "google" to "google.com", "facebook" to "facebook.com", "fb" to "facebook.com", "tiktok" to "tiktok.com",
        "youtube" to "youtube.com", "yt" to "youtube.com", "whatsapp" to "whatsapp.com", "wa" to "whatsapp.com",
        "instagram" to "instagram.com", "ig" to "instagram.com", "cloudflare" to "1.1.1.1", "dns" to "8.8.8.8",
    )
    private val ifaceRe = Regex("""^(ether\d+\S*|sfp[\w+-]*\d\S*|vlan[\w.-]*|bridge[\w.-]*|wlan\d+\S*|pppoe-out\S*|combo\d+\S*|lte\d*\S*|wg\S*)$""")
    private val hostRe = Regex("""^((\d{1,3}\.){3}\d{1,3}|[a-z0-9-]+(\.[a-z0-9-]+)+)$""")
    private val nameRe = Regex("""^[\p{L}\p{N}][\p{L}\p{N}._-]{1,40}$""")
    /** Kata obrolan yang bukan nama client (satu kata saja tidak dicari sebagai client). */
    private val chatWords = setOf(
        "halo", "hai", "hi", "hello", "pagi", "siang", "sore", "malam", "makasih", "terimakasih", "thanks", "ok", "oke", "okay",
        "tes", "test", "help", "bantuan", "menu", "apa", "siapa", "gimana", "bagaimana", "ya", "tidak", "nggak", "gak", "lanjut",
        "status", "kondisi", "cek", "cari", "lihat", "detail", "diagnosa",
    )
    private val searchVerbs = setOf("cek", "status", "lihat", "cari", "carikan")
    private val whyTraffic = Regex("""^kenapa\s+trafik\s+(\S+)\s+tinggi\??$""", RegexOption.IGNORE_CASE)

    /** Pecah jadi kata: huruf kecil, buang tanda baca kecuali . - _ (nama interface/host/client). */
    fun tokens(text: String): List<String> =
        text.lowercase().replace(Regex("""[?!,;:"'()]"""), " ").split(Regex("""\s+""")).map { it.trim('.') }.filter { it.isNotBlank() }

    fun route(text: String): Match? {
        val raw = text.trim()
        if (raw.isEmpty() || raw.length > 80) return null
        val t = tokens(raw)
        if (t.isEmpty() || t.size > 8) return null
        // Tombol "Tanya AI soal ini" di kartu Trafik: data interface + client terboros tanpa LLM; analisis lanjut
        // lewat "Tanya AI lebih lanjut".
        whyTraffic.matchEntire(raw)?.let { m -> return Match("trafik_kenapa", LocalScreens.trafficWhy(m.groupValues[1])) }
        if (t.any { it in toLlm }) return null
        // Perintah aksi ("pantau trafik 1 jam") membuka formulir lewat FastActions, bukan layar baca.
        if (FastActions.parse(raw) != null) return null
        val w = t.toSet()
        fun has(vararg k: String) = k.any { it in w }
        fun phrase(p: String) = (" " + t.joinToString(" ") + " ").contains(" $p ")

        val hits = LinkedHashMap<String, String>()

        // Perintah eksplisit dengan nama client: "diagnosa sari", "detail budi", "log budi".
        val head = t.first()
        val rest = raw.trim().split(Regex("""\s+"""), limit = 2).getOrNull(1)?.trim()?.trim('?', '.', '!')
        if (head in setOf("diagnosa", "diagnosis") && rest != null && nameRe.matches(rest.replace(" ", "-"))) return Match("diagnosa_client", LocalScreens.diagnose(rest))
        if (head == "detail" && rest != null && nameRe.matches(rest.replace(" ", "-"))) return Match("detail_client", LocalScreens.clientDetail(rest))

        // kondisi_router
        if ((has("kondisi", "status", "sehat", "aman", "keadaan") && (has(*routerWords.toTypedArray()) || t.size <= 2)) ||
            (has("cek", "gimana", "bagaimana") && has(*routerWords.toTypedArray()) && t.size <= 4)
        ) hits["kondisi_router"] = LocalScreens.overview()

        // client_terboros / upload terbesar
        if (has("boros", "terboros", "rakus") || phrase("paling banyak") || phrase("top client") || phrase("pemakai terbesar") || phrase("makan bandwidth")) {
            hits["client_terboros"] = if (has("upload", "unggah")) LocalScreens.topClients("upload") else LocalScreens.topClients()
        } else if (has("upload", "unggah") && has("terbesar", "tertinggi", "paling")) hits["client_terboros"] = LocalScreens.topClients("upload")

        // trafik: per interface, atau tren waktu
        val trafficWord = has("trafik", "traffic", "bandwidth", "throughput", "grafik", "tren")
        val iface = t.firstOrNull { ifaceRe.matches(it) }
        val minutes = minutesOf(t)
        if (trafficWord || iface != null && has("interface", "port")) {
            when {
                minutes != null || has("tren", "grafik") -> hits["trafik_30_menit"] = LocalScreens.trafficTrend(minutes ?: 30)
                iface != null -> hits["trafik_interface"] = LocalScreens.interfaceTraffic(iface)
                has("interface", "port", "tersibuk", "sibuk") -> hits["trafik_interface"] = LocalScreens.interfaceTraffic()
                has("wan", "internet") -> hits["trafik_30_menit"] = LocalScreens.trafficTrend(30)
            }
        } else if (phrase("interface tersibuk")) hits["trafik_interface"] = LocalScreens.interfaceTraffic()

        // log
        if (has("log", "logs")) {
            when {
                has("aneh", "mencurigakan", "analisa", "analisis", "pola", "error", "masalah", "janggal") -> hits["cek_log"] = LocalScreens.logInsight()
                has("terbaru", "terakhir", "baru") || t.size == 1 || (t.size == 2 && has("lihat", "cek")) -> hits["log_terbaru"] = LocalScreens.logs()
                head == "log" && t.size == 2 && nameRe.matches(t[1]) && t[1] !in clientStop -> hits["log_client"] = LocalScreens.logs(t[1])
            }
        }

        // latensi_target: tanpa target eksplisit = target tersimpan pengguna (kartu Ping Pantau, siklus terbaru).
        if (has("ping", "latensi", "latency", "rtt")) {
            val targets = t.mapNotNull { hostAlias[it] ?: it.takeIf { h -> hostRe.matches(h) } }.distinct().take(6)
            hits["latensi_target"] = if (targets.isEmpty()) LocalScreens.latencySaved() else LocalScreens.latency(targets)
        }

        // putus-sambung
        if (phrase("putus sambung") || has("putus-sambung", "reconnect", "flapping") || (has("putus") && has("sering", "siapa", "yang"))) {
            hits["putus_sambung"] = LocalScreens.pppEvents()
        }

        if (has("netwatch")) hits["netwatch"] = LocalScreens.netwatch()
        if (has("pantauan", "monitor") && !has("buat", "mulai")) hits["status_pantauan"] = LocalScreens.monitorStatus()
        if (has("laporan") && t.size <= 4) hits["laporan"] = LocalScreens.report()

        // Pencarian client (Prompt D): "cek budi", "cari budi melati", "lihat budi", atau nama saja → SEMUA akun yang
        // MENGANDUNG kata itu (nama/komentar), lalu pengguna memilih. Kata diteruskan apa adanya, tidak ditebak.
        if (hits.isEmpty()) {
            val words = raw.trim().trim('?', '.', '!').split(Regex("""\s+"""))
            if (head in searchVerbs && t.size in 2..5) {
                val q = words.drop(1).joinToString(" ").trim()
                val qt = tokens(q)
                if (qt.isNotEmpty() && qt.none { it in routerWords || it in clientStop } && qt.all { nameRe.matches(it) || it.length <= 2 }) {
                    return Match("cari_client", LocalScreens.searchClients(q))
                }
            }
            if (t.size == 1 && head !in chatWords && head !in clientStop && head !in routerWords && nameRe.matches(head) && head.length >= 3) {
                return Match("cari_client", LocalScreens.searchClients(words[0]))
            }
        }

        // Dua niat berbeda dalam satu kalimat ("kondisi router dan siapa yang boros") → biar model yang menyusun.
        return if (hits.size == 1) hits.entries.first().let { Match(it.key, it.value) } else null
    }

    /** "30 menit", "1 jam", "sejam", "tadi" → menit. */
    fun minutesOf(t: List<String>): Int? {
        for ((i, w) in t.withIndex()) {
            val n = w.toIntOrNull()
            val next = t.getOrNull(i + 1)
            if (n != null && next != null) {
                if (next.startsWith("menit") || next == "mnt" || next == "m") return n.coerceIn(5, 1440)
                if (next.startsWith("jam") || next == "j" || next == "h") return (n * 60).coerceIn(5, 1440)
            }
            Regex("""^(\d+)(m|mnt|menit|j|jam|h)$""").matchEntire(w)?.let { m ->
                val v = m.groupValues[1].toInt()
                return if (m.groupValues[2] in setOf("j", "jam", "h")) (v * 60).coerceIn(5, 1440) else v.coerceIn(5, 1440)
            }
            if (w == "sejam") return 60
        }
        if ("tadi" in t) return 30
        return null
    }
}
