package id.smartwimbox.domain.logs

import id.smartwimbox.domain.Fmt
import id.smartwimbox.ui.components.LogGroup
import id.smartwimbox.ui.components.LogInsightInfo
import id.smartwimbox.ui.theme.Status

/** Satu baris log tersimpan/terbaca, sudah disaring rahasia. */
data class LogRow(val time: Long, val topics: String, val message: String)

/** Temuan pola bawaan (PRD §23.4.3). */
data class Finding(val pattern: String, val severity: Status, val summary: String, val count: Int, val evidence: List<String>, val key: String? = null)

/**
 * Pra-proses log deterministik (PRD §23.4): normalisasi ke template, kelompokkan, deteksi pola.
 * Model tidak pernah menerima log mentah; komponen LogInsight menampilkan hasil ini langsung.
 */
object LogAnalyzer {
    private val ipRe = Regex("""\b\d{1,3}(?:\.\d{1,3}){3}(?::\d+)?\b""")
    private val macRe = Regex("""\b[0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5}\b""")
    private val pppRe = Regex("""<(pppoe|l2tp|pptp|sstp|ovpn)-[^>]+>""")
    private val userRe = Regex("""(?i)\b(user|for)\s+([\w.\-@]+)""")
    private val numRe = Regex("""\b\d+\b""")

    /** Pola, konstanta supaya mudah ditambah. */
    object Patterns {
        val adminLoginFail = Regex("""(?i)login failure for user (\S+) from (\S+) via (winbox|ssh|api|telnet|web|ftp)""")
        val pppAuthFail = Regex("""(?i)<pppoe-([^>]+)>.*(authentication failed|login failed)|(\S+): authentication failed""")
        val pppDisconnect = Regex("""(?i)<pppoe-([^>]+)>.*disconnected|(\S+) logged out""")
        val linkDown = Regex("""(?i)(\S+) link down""")
        val dhcpConflict = Regex("""(?i)(dhcp.*(conflict|offering lease .* without success|pool.*(empty|exhausted)))""")
        val reboot = Regex("""(?i)(router rebooted|system,? ?rebooted|watchdog|kernel failure|reboot)""")
        const val BRUTE_FORCE_MIN = 10
        const val FLAP_MIN = 5
        const val LINK_FLAP_MIN = 3
    }

    fun template(message: String): String =
        message.replace(pppRe) { "<${it.groupValues[1]}-{user}>" }
            .replace(macRe, "{mac}")
            .replace(ipRe, "{ip}")
            .replace(userRe) { "${it.groupValues[1]} {user}" }
            .replace(numRe, "{n}")
            .trim()

    data class Cluster(val template: String, val count: Int, val first: Long, val last: Long, val example: String, val histogram: List<Int>)

    fun clusters(rows: List<LogRow>, from: Long, to: Long, buckets: Int = 12): List<Cluster> {
        val span = (to - from).coerceAtLeast(1)
        return rows.groupBy { template(it.message) }.map { (t, list) ->
            val hist = IntArray(buckets)
            list.forEach { r -> hist[(((r.time - from).toDouble() / span) * buckets).toInt().coerceIn(0, buckets - 1)]++ }
            Cluster(t, list.size, list.minOf { it.time }, list.maxOf { it.time }, list.maxBy { it.time }.message, hist.toList())
        }.sortedByDescending { it.count }
    }

    fun findings(rows: List<LogRow>, baselinePerHour: Double? = null, windowHours: Double = 1.0): List<Finding> {
        val out = mutableListOf<Finding>()
        // Brute force: gagal login admin berulang dari IP yang sama.
        rows.mapNotNull { r -> Patterns.adminLoginFail.find(r.message)?.let { it.groupValues[2] to r } }
            .groupBy({ it.first }, { it.second }).filter { it.value.size >= Patterns.BRUTE_FORCE_MIN }
            .forEach { (ip, list) ->
                val via = Patterns.adminLoginFail.find(list.first().message)?.groupValues?.get(3) ?: "winbox"
                out += Finding("brute_force", Status.crit, "IP $ip mencoba login $via ${Fmt.int(list.size)}×", list.size, list.take(3).map { it.message }, ip)
            }
        // PPPoE authentication failed per user.
        rows.mapNotNull { r -> Patterns.pppAuthFail.find(r.message)?.let { m -> (m.groupValues[1].ifBlank { m.groupValues[3] }) to r } }
            .groupBy({ it.first }, { it.second }).filter { it.key.isNotBlank() && it.value.size >= 3 }
            .forEach { (u, list) -> out += Finding("ppp_auth_fail", Status.warn, "$u gagal autentikasi PPPoE ${list.size}×", list.size, list.take(3).map { it.message }, u) }
        // Flapping client.
        rows.mapNotNull { r -> Patterns.pppDisconnect.find(r.message)?.let { m -> (m.groupValues[1].ifBlank { m.groupValues[2] }) to r } }
            .groupBy({ it.first }, { it.second }).filter { it.key.isNotBlank() && it.value.size >= Patterns.FLAP_MIN }
            .forEach { (u, list) -> out += Finding("ppp_flap", Status.warn, "$u putus-sambung ${list.size}×", list.size, list.take(3).map { it.message }, u) }
        // Link flapping.
        rows.mapNotNull { r -> Patterns.linkDown.find(r.message)?.let { it.groupValues[1] to r } }
            .groupBy({ it.first }, { it.second }).filter { it.value.size >= Patterns.LINK_FLAP_MIN }
            .forEach { (i, list) -> out += Finding("link_flap", Status.crit, "Interface $i link down ${list.size}×", list.size, list.take(3).map { it.message }, i) }
        rows.filter { Patterns.dhcpConflict.containsMatchIn(it.message) }.takeIf { it.isNotEmpty() }?.let { list ->
            out += Finding("dhcp", Status.warn, "Masalah DHCP (konflik/pool habis) ${list.size}×", list.size, list.take(3).map { it.message })
        }
        rows.filter { Patterns.reboot.containsMatchIn(it.message) }.takeIf { it.isNotEmpty() }?.let { list ->
            out += Finding("reboot", Status.crit, "Router reboot/watchdog terdeteksi ${list.size}×", list.size, list.take(3).map { it.message })
        }
        // Lonjakan jumlah log dibanding rata-rata 24 jam.
        if (baselinePerHour != null && baselinePerHour > 0) {
            val perHour = rows.size / windowHours.coerceAtLeast(0.1)
            if (perHour > baselinePerHour * 2 && rows.size >= 50) {
                out += Finding("spike", Status.warn, "Jumlah log ${"%.1f".format(perHour / baselinePerHour)}× rata-rata 24 jam", rows.size, emptyList())
            }
        }
        return out.sortedWith(compareBy<Finding> { if (it.severity == Status.crit) 0 else 1 }.thenByDescending { it.count })
    }

    /** Hasil untuk komponen LogInsight: temuan dulu, lalu cluster terbesar. Maks ±4 KB bila dikirim ke model. */
    fun insight(rows: List<LogRow>, from: Long, to: Long, coverageNote: String, baselinePerHour: Double? = null): LogInsightInfo {
        val hours = (to - from) / 3_600_000.0
        val f = findings(rows, baselinePerHour, hours)
        val cl = clusters(rows, from, to)
        val groups = mutableListOf<LogGroup>()
        f.forEach { fi ->
            val c = cl.firstOrNull { c -> fi.evidence.firstOrNull()?.let { template(it) == c.template } == true }
            groups += LogGroup(
                fi.summary, fi.count, fi.severity, fi.evidence.firstOrNull() ?: "", c?.histogram ?: emptyList(),
                when (fi.pattern) {
                    "ppp_flap", "ppp_auth_fail" -> fi.key?.let { "Diagnosa $it" } ?: ""
                    "brute_force" -> "Log dari ${fi.key}"
                    else -> ""
                },
            )
        }
        cl.filter { c -> groups.none { it.example.isNotBlank() && template(it.example) == c.template } }.take((8 - groups.size).coerceAtLeast(3)).forEach { c ->
            groups += LogGroup(c.template, c.count, Status.normal, c.example, c.histogram)
        }
        val status = when {
            f.any { it.severity == Status.crit } -> Status.crit
            f.isNotEmpty() -> Status.warn
            else -> Status.ok
        }
        val summary = buildString {
            append(if (f.isEmpty()) "Tidak ada pola mencurigakan" else "${f.size} temuan")
            append(" dari ${Fmt.int(rows.size)} baris log. ")
            append(coverageNote)
        }.trim()
        return LogInsightInfo(
            title = "Log ${Fmt.minutes(((to - from) / 60_000).toInt())} terakhir",
            groups = groups.take(10), summary = summary, status = status, coverage = coverageNote, source = "/log · tersimpan",
        )
    }
}
