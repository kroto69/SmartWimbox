package id.smartwimbox.data.router

/**
 * Parser keluaran terminal `/ping address=<ip> count=<n>` RouterOS v6 dan v7 (PRD §22.4).
 * Handler Wimb0x [77] adalah Ping Speed (bps), bukan latency ICMP, jadi latency diambil dari terminal.
 * [VERIFIKASI] format diuji dengan contoh dari dokumentasi RouterOS; belum dengan keluaran router asli.
 */
object PingParser {
    data class Result(
        val sent: Int,
        val received: Int,
        val lossPct: Int,
        val minMs: Double?,
        val avgMs: Double?,
        val maxMs: Double?,
        val samplesMs: List<Double?>,
        /** Alamat yang benar-benar di-ping (kolom HOST), mis. IP hasil resolve facebook.com. */
        val address: String? = null,
    )

    private val summary = Regex("""sent=(\d+)\s+received=(\d+)\s+packet-loss=(\d+)%""")
    // RouterOS memecah ringkasan ke baris berikutnya bila lebar terminal habis ("max-rtt=" di baris sendiri,
    // terukur di RB5009 v7.25.2), jadi tiap rtt dicari terpisah di seluruh keluaran.
    private val minRtt = Regex("""min-rtt=(\S+)""")
    private val avgRtt = Regex("""avg-rtt=(\S+)""")
    private val maxRtt = Regex("""max-rtt=(\S+)""")
    private val seqLine = Regex("""^\s*(\d+)\s+(\S+)\s+(.*)$""")
    private val timeTok = Regex("""\b(\d+(?:s|ms|us))+\b""")

    /** "13ms354us" → 13.354; "1s2ms" → 1002.0; "21ms" → 21.0. */
    fun parseTime(s: String): Double? {
        val parts = Regex("""(\d+)(s|ms|us)""").findAll(s).toList()
        if (parts.isEmpty()) return null
        return parts.sumOf { m ->
            val n = m.groupValues[1].toDouble()
            when (m.groupValues[2]) { "s" -> n * 1000; "ms" -> n; else -> n / 1000 }
        }
    }

    fun parse(output: String): Result? {
        val lines = output.lines()
        val samples = mutableListOf<Double?>()
        var address: String? = null
        for (l in lines) {
            if (l.contains("SEQ") || l.contains("sent=")) continue
            val m = seqLine.find(l) ?: continue
            if (address == null) address = m.groupValues[2].takeIf { a -> a.any { it == '.' || it == ':' } }
            val rest = m.groupValues[3]
            if (rest.contains("timeout", true) || rest.contains("unreachable", true)) { samples += null; continue }
            val t = timeTok.find(rest)?.value?.let { parseTime(it) }
            if (t != null) samples += t
        }
        val sm = summary.findAll(output).lastOrNull()
        if (sm != null) {
            val (sent, recv, loss) = Triple(sm.groupValues[1].toInt(), sm.groupValues[2].toInt(), sm.groupValues[3].toInt())
            val tail = output.substring(sm.range.first)
            return Result(
                sent, recv, loss,
                minRtt.find(tail)?.groupValues?.get(1)?.let(::parseTime),
                avgRtt.find(tail)?.groupValues?.get(1)?.let(::parseTime),
                maxRtt.find(tail)?.groupValues?.get(1)?.let(::parseTime),
                samples,
                address,
            )
        }
        if (samples.isEmpty()) return null
        val ok = samples.filterNotNull()
        return Result(
            samples.size, ok.size, ((samples.size - ok.size) * 100 / samples.size),
            ok.minOrNull(), ok.takeIf { it.isNotEmpty() }?.average(), ok.maxOrNull(), samples, address,
        )
    }

    /** "failure: resolve failed" (terukur di v7.25.2) atau varian lain → nama host tidak bisa di-resolve router. */
    fun isResolveFailure(output: String): Boolean {
        val o = output.lowercase()
        return o.contains("resolve failed") || o.contains("could not resolve") || o.contains("failed to resolve") ||
            (o.contains("failure") && o.contains("dns"))
    }

    /**
     * Target aman untuk perintah terminal (Prompt C): IPv4, IPv6, atau nama host; hanya karakter
     * [A-Za-z0-9.-:]. Spasi, tanda kutip, titik koma, dan karakter lain ditolak sehingga tidak bisa
     * menyisipkan perintah RouterOS. Target hanya berasal dari input pengguna, bukan dari model.
     */
    fun safeTarget(t: String): String? {
        val s = t.trim()
        if (s.isEmpty() || s.length > 253 || !s.all { it.isLetterOrDigit() && it.code < 128 || it == '.' || it == '-' || it == ':' }) return null
        val ipv4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
        val ipv6 = Regex("""^[0-9A-Fa-f:]{2,39}$""")
        val host = Regex("""^[A-Za-z0-9]([A-Za-z0-9\-]{0,62}\.)*[A-Za-z0-9\-]{1,63}$""")
        return when {
            ipv4.matches(s) -> s.takeIf { s.split('.').all { it.toInt() in 0..255 } }
            ':' in s -> s.takeIf { ipv6.matches(it) && it.count { c -> c == ':' } >= 2 }
            host.matches(s) && s.any { it.isLetter() } -> s.lowercase()
            else -> null
        }
    }
}
