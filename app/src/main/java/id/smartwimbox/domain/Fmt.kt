package id.smartwimbox.domain

import id.smartwimbox.ui.theme.Status
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Format angka Indonesia (1.482; 1,23 Gbps), satuan selalu ditulis (PRD §15.2, §24.5). */
object Fmt {
    val ID: Locale = Locale.forLanguageTag("id-ID")
    private val sym = DecimalFormatSymbols(ID)
    private val int = DecimalFormat("#,##0", sym)
    private val one = DecimalFormat("#,##0.0", sym)
    private val two = DecimalFormat("#,##0.00", sym)

    fun int(v: Long): String = int.format(v)
    fun int(v: Int): String = int.format(v.toLong())

    /** Pasangan nilai + satuan bps, mis. ("1,23", "Gbps"). */
    fun bpsParts(bps: Long): Pair<String, String> = when {
        bps >= 1_000_000_000 -> two.format(bps / 1e9) to "Gbps"
        bps >= 100_000_000 -> int.format(bps / 1_000_000) to "Mbps"
        bps >= 1_000_000 -> one.format(bps / 1e6) to "Mbps"
        bps >= 1_000 -> int.format(bps / 1_000) to "kbps"
        else -> int.format(bps) to "bps"
    }

    fun bps(bps: Long): String = bpsParts(bps).let { "${it.first} ${it.second}" }

    fun mbps(bps: Long): String = if (bps % 1_000_000 == 0L) "${bps / 1_000_000}M" else "${bps / 1000}k"

    fun kb(kb: Long): String = when {
        kb >= 1024 * 1024 -> one.format(kb / 1048576.0) + " GB"
        kb >= 1024 -> int.format(kb / 1024) + " MB"
        else -> int.format(kb) + " KB"
    }

    /** Uptime ringkas: "14h 3j", "3j 12m", "45 dtk". */
    fun uptime(sec: Long): String {
        val d = sec / 86400; val h = (sec % 86400) / 3600; val m = (sec % 3600) / 60
        return when {
            d > 0 -> "${d}h ${h}j"
            h > 0 -> "${h}j ${m}m"
            m > 0 -> "${m}m"
            else -> "$sec dtk"
        }
    }

    private val hm = DateTimeFormatter.ofPattern("HH:mm", ID)
    private val dHm = DateTimeFormatter.ofPattern("d MMM HH:mm", ID)
    fun hm(ms: Long): String = hm.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    fun dayHm(ms: Long): String = dHm.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    fun iso(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toOffsetDateTime().toString()

    /** "3 dtk lalu", "5 mnt lalu", "2 jam lalu". */
    fun ago(ms: Long, now: Long = System.currentTimeMillis()): String {
        val s = ((now - ms) / 1000).coerceAtLeast(0)
        return when {
            s < 60 -> "$s dtk lalu"
            s < 3600 -> "${s / 60} mnt lalu"
            s < 86400 -> "${s / 3600} jam lalu"
            else -> "${s / 86400} hari lalu"
        }
    }

    /** Durasi menit ringkas: "1 jam", "30 menit", "1 jam 30 menit". */
    fun minutes(min: Int): String {
        val h = min / 60; val m = min % 60
        return listOfNotNull(if (h > 0) "$h jam" else null, if (m > 0) "$m menit" else null).joinToString(" ").ifBlank { "0 menit" }
    }

    /** Ambang PRD §15.2: ≥ 90 crit, 70–89 warn, lainnya normal. */
    fun pctStatus(pct: Int?): Status = when {
        pct == null -> Status.normal
        pct >= 90 -> Status.crit
        pct >= 70 -> Status.warn
        else -> Status.normal
    }
}

/** Parser masukan bebas dari pengguna/model: "30M", "30 mega", "512k", "1G"; "1h", "30m", "sejam". */
object Units {
    private val rate = Regex("""^\s*(\d+(?:[.,]\d+)?)\s*(g|gb|gbps|giga|m|mb|mbps|mega|meg|k|kb|kbps|kilo)?\s*$""", RegexOption.IGNORE_CASE)

    /** bps, atau null bila tidak terbaca. Tanpa satuan dianggap Mbps (cara bicara admin: "30" = 30 Mbps). */
    fun parseRate(s: String): Long? {
        val m = rate.matchEntire(s.trim()) ?: return null
        val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val mul = when (m.groupValues[2].lowercase()) {
            "g", "gb", "gbps", "giga" -> 1e9
            "k", "kb", "kbps", "kilo" -> 1e3
            else -> 1e6
        }
        return (n * mul).toLong()
    }

    /** "30M/10M" → (down, up). Satu nilai → (down, null). */
    fun parseRatePair(s: String): Pair<Long?, Long?> {
        val parts = s.split('/', limit = 2)
        return parseRate(parts[0]) to parts.getOrNull(1)?.let { parseRate(it) }
    }

    private val dur = Regex("""^\s*(\d+(?:[.,]\d+)?)\s*(h|j|jam|hour|hours|m|min|mnt|menit|minute|minutes|d|hari|day|days)?\s*$""", RegexOption.IGNORE_CASE)

    /** Menit, atau null. "sejam" = 60, "setengah jam" = 30, angka tanpa satuan = menit. */
    fun parseDurationMin(s: String): Int? {
        val t = s.trim().lowercase()
        if (t.isEmpty()) return null
        when (t) { "sejam" -> return 60; "setengah jam" -> return 30; "sehari" -> return 1440 }
        val m = dur.matchEntire(t) ?: return null
        val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val mul = when (m.groupValues[2]) {
            "h", "j", "jam", "hour", "hours" -> 60.0
            "d", "hari", "day", "days" -> 1440.0
            else -> 1.0
        }
        return (n * mul).toInt()
    }
}
