package id.smartwimbox.domain.diagnose

import id.smartwimbox.domain.Fmt

/**
 * diagnose_client untuk agent (ADR-019): HANYA FAKTA, agent yang menyimpulkan. Murni supaya bisa dites
 * (ClientFactsTest): akun RADIUS tanpa secret lokal = NORMAL, tidak pernah "secret tidak ada" merah.
 */
object ClientFacts {
    data class Input(
        val name: String,
        /** Secret lokal ada di /ppp secret. false + ada sesi/riwayat = RADIUS. */
        val localSecret: Boolean,
        val secretDisabled: Boolean = false,
        val secretProfile: String? = null,
        val secretCallerId: String? = null,
        val profileRateLimit: String? = null,
        val online: Boolean,
        val uptimeSec: Long? = null,
        val address: String? = null,
        val callerId: String? = null,
        val sessionInterface: String? = null,
        val downBps: Long? = null,
        val upBps: Long? = null,
        /** Queue yang membatasi client (dinamis <pppoe-x>, sw-x, atau target IP): nama + max down/up. */
        val queueName: String? = null,
        val queueMaxDownBps: Long? = null,
        val queueMaxUpBps: Long? = null,
        /** Log 24 jam yang menyebut nama client (sudah disaring). */
        val logs24h: List<Pair<Long, String>> = emptyList(),
        /** Ping router → IP client (5 paket); null = tidak dijalankan. */
        val pingAvgMs: Double? = null,
        val pingLossPct: Int? = null,
        val pingNote: String? = null,
        val cpuPct: Int? = null,
        val wanDownBps: Long? = null,
        val nowSec: Long = System.currentTimeMillis() / 1000,
    )

    /** Sumber akun: "lokal" | "radius". */
    fun source(i: Input) = if (i.localSecret) "lokal" else "radius"

    private val disc = DiagnosePatterns.disconnect
    private val conn = DiagnosePatterns.connect
    private val fail = DiagnosePatterns.loginFail
    private val macRe = Regex("""(?i)\b([0-9a-f]{2}(?::[0-9a-f]{2}){5})\b""")

    data class Facts(val lines: List<Pair<String, String>>, val flags: List<String>)

    fun build(i: Input): Facts {
        val out = ArrayList<Pair<String, String>>()
        val flags = ArrayList<String>()
        fun add(k: String, v: String) { out += k to v }
        add("client", i.name)
        add("sumber_akun", if (i.localSecret) "lokal (/ppp secret ada)" else "RADIUS (tanpa secret lokal, NORMAL)")
        if (i.localSecret) {
            add("secret", if (i.secretDisabled) "disabled" else "aktif")
            if (i.secretDisabled) flags += "secret_disabled"
            i.secretProfile?.let { add("profil", it + (i.profileRateLimit?.let { r -> " (rate-limit $r)" } ?: "")) }
        }
        add("online", if (i.online) "ya" else "tidak")
        if (i.online) {
            i.uptimeSec?.let { add("uptime_sesi", Fmt.uptime(it)) }
            i.address?.let { add("ip", it) }
            i.sessionInterface?.let { add("interface_sesi", it) }
        } else flags += "offline"

        // Reconnect 24 jam dari log.
        val low = i.logs24h.map { it.first to it.second.lowercase() }
        val discN = low.count { (_, m) -> disc.any { it in m } }
        val connN = low.count { (_, m) -> conn.any { it in m } && disc.none { it in m } }
        val failN = low.count { (_, m) -> fail.any { it in m } }
        add("putus_24j", "$discN kali" + if (connN > 0) " (tersambung $connN kali)" else "")
        if (discN >= DiagnosePatterns.FLAP_THRESHOLD) flags += "sering_putus"
        if (failN > 0) { add("gagal_login_24j", "$failN kali"); flags += "gagal_login" }
        i.logs24h.maxByOrNull { it.first }?.let { add("log_terakhir", Fmt.ago(it.first * 1000, i.nowSec * 1000) + " lalu") }

        // Pemakaian vs limit.
        val limitDown = i.queueMaxDownBps ?: parseRate(i.profileRateLimit)?.second
        val limitUp = i.queueMaxUpBps ?: parseRate(i.profileRateLimit)?.first
        if (i.online) {
            add("pakai_sekarang", "↓ ${i.downBps?.let { Fmt.bps(it) } ?: "?"} / ↑ ${i.upBps?.let { Fmt.bps(it) } ?: "?"}")
        }
        if (limitDown != null && limitDown > 0) {
            val src = when { i.queueName != null -> "queue ${i.queueName}"; i.localSecret -> "profil"; else -> "RADIUS" }
            add("limit", "↓ ${Fmt.bps(limitDown)}" + (limitUp?.let { " / ↑ ${Fmt.bps(it)}" } ?: "") + " ($src)")
            i.downBps?.let { d ->
                val pct = (d * 100 / limitDown).toInt()
                add("pemakaian_vs_limit", "$pct %")
                if (pct >= 90) flags += "limit_penuh"
            }
        } else add("limit", "tidak terbaca (tidak ada queue/rate-limit yang cocok)")

        // Ping router → client.
        when {
            i.pingAvgMs != null || i.pingLossPct != null -> {
                add("ping_router_ke_client", "${i.pingAvgMs?.let { "%.0f ms".format(it) } ?: "?"} rata-rata, loss ${i.pingLossPct ?: "?"} % (5 paket)")
                if ((i.pingLossPct ?: 0) >= 20) flags += "loss_tinggi"
                if ((i.pingAvgMs ?: 0.0) >= 100) flags += "latensi_tinggi"
            }
            i.pingNote != null -> add("ping_router_ke_client", i.pingNote)
        }

        // Caller-id: berbeda dari yang dikunci di secret, atau beberapa MAC di log 24 jam.
        val macs = i.logs24h.flatMap { macRe.findAll(it.second).map { m -> m.value.lowercase() }.toList() }.toSet()
        when {
            i.secretCallerId != null && i.callerId != null && !i.secretCallerId.equals(i.callerId, true) -> { add("caller_id", "berbeda dari secret"); flags += "caller_id_berubah" }
            macs.size > 1 -> { add("caller_id", "${macs.size} perangkat berbeda di log 24 jam"); flags += "caller_id_berubah" }
            i.callerId != null -> add("caller_id", "tetap")
        }
        add("interface_error_drop", "tidak tersedia lewat WinBox API (Wimb0x belum membaca counter error)")
        i.cpuPct?.let { add("cpu_router", "$it %"); if (it >= 85) flags += "cpu_tinggi" }
        i.wanDownBps?.let { add("wan_router", "↓ ${Fmt.bps(it)}") }
        return Facts(out, flags)
    }

    /** "10M/20M" (upload/download RouterOS rx/tx) → (up, down) bps. */
    fun parseRate(s: String?): Pair<Long, Long>? {
        val first = s?.trim()?.split(' ')?.firstOrNull()?.takeIf { '/' in it } ?: return null
        val (a, b) = first.split('/', limit = 2)
        val up = id.smartwimbox.domain.Units.parseRate(a) ?: return null
        val down = id.smartwimbox.domain.Units.parseRate(b) ?: return null
        return up to down
    }
}
