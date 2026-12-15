package id.smartwimbox.domain

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import id.smartwimbox.ui.theme.Status
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Format angka Indonesia (1.482; 1,23 Gbps), satuan selalu ditulis (PRD §15.2, §24.5). */
object Fmt {
    /** T6: locale angka/tanggal mengikuti bahasa app (id-ID: 1.482 dan 1,5; en-US: 1,482 dan 1.5). */
    val ID: Locale get() = id.smartwimbox.i18n.L10n.locale
    private class Formats(l: Locale) {
        val sym = DecimalFormatSymbols(l)
        val int = DecimalFormat("#,##0", sym)
        val one = DecimalFormat("#,##0.0", sym)
        val two = DecimalFormat("#,##0.00", sym)
    }
    @Volatile private var cached: Pair<Locale, Formats>? = null
    private val f: Formats get() = cached?.takeIf { it.first == ID }?.second ?: Formats(ID).also { cached = ID to it }
    private val int get() = f.int
    private val one get() = f.one
    private val two get() = f.two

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
            // T6: satuan ringkas mengikuti bahasa (ID: h=hari, j=jam, dtk; EN: d, h, s).
            d > 0 -> if (id.smartwimbox.i18n.L10n.isIndonesian) "${d}h ${h}j" else "${d}d ${h}h"
            h > 0 -> if (id.smartwimbox.i18n.L10n.isIndonesian) "${h}j ${m}m" else "${h}h ${m}m"
            m > 0 -> "${m}m"
            else -> if (id.smartwimbox.i18n.L10n.isIndonesian) "$sec dtk" else "$sec s"
        }
    }

    private val hm = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    private val dHm get() = DateTimeFormatter.ofPattern("d MMM HH:mm", ID)
    fun hm(ms: Long): String = hm.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    fun dayHm(ms: Long): String = dHm.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    fun iso(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toOffsetDateTime().toString()

    /** "3 dtk lalu", "5 mnt lalu", "2 jam lalu". */
    fun ago(ms: Long, now: Long = System.currentTimeMillis()): String {
        val s = ((now - ms) / 1000).coerceAtLeast(0)
        return when {
            s < 60 -> tr(R.string.s_dtk_lalu_06ee4, s)
            s < 3600 -> tr(R.string.s_mnt_lalu_d9b58, s / 60)
            s < 86400 -> tr(R.string.s_jam_lalu_64ccc, s / 3600)
            else -> tr(R.string.s_hari_lalu_706aa, s / 86400)
        }
    }

    /** Durasi menit ringkas: "1 jam", "30 menit", "1 jam 30 menit". */
    fun minutes(min: Int): String {
        val h = min / 60; val m = min % 60
        val idn = id.smartwimbox.i18n.L10n.isIndonesian
        return listOfNotNull(if (h > 0) (if (idn) "$h jam" else "$h h") else null, if (m > 0) (if (idn) "$m menit" else "$m min") else null).joinToString(" ").ifBlank { tr(R.string.s_0_menit_34d71) }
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
        when (t) { "sejam" -> return 60; tr(R.string.s_setengah_jam_ec2c4) -> return 30; "sehari" -> return 1440 }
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
