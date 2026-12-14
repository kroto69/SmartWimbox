package id.smartwimbox.domain.tools

import id.smartwimbox.AppGraph
import id.smartwimbox.data.db.RouterEntity
import id.smartwimbox.data.router.PingParser
import id.smartwimbox.domain.Fmt
import id.smartwimbox.domain.agent.NetChecks
import id.smartwimbox.ui.components.IfaceListInfo
import id.smartwimbox.ui.components.IfaceRow
import id.smartwimbox.ui.components.LatencyList
import id.smartwimbox.ui.components.MetricInfo
import id.smartwimbox.ui.components.NetCheckInfo
import id.smartwimbox.ui.components.NetRow
import id.smartwimbox.ui.theme.Status

/**
 * Tool BACA untuk keluhan layanan/aplikasi dan link down (ADR-022): DNS dari router, blokir (firewall filter/raw,
 * address-list, layer7, DNS static), jangkauan (ping + TCP 443), conntrack, dan daftar interface berperan.
 * Dipakai bersama oleh agent (AgentTools) dan kartu live (Query). Pemanggilan identik digabung lewat
 * [id.smartwimbox.domain.agent.SharedCalls]: hasil agent diserahkan ke kartu, "Tes lagi" menjalankan ulang.
 */
class NetTools(private val g: AppGraph) {
    private suspend fun active(): RouterEntity? = g.activeRouter()
    private fun src(menu: String) = "$menu · ${Fmt.hm(System.currentTimeMillis())}"
    private fun hostsOf(hosts: List<String>) = hosts.mapNotNull { PingParser.safeTarget(it) }.distinct().take(4)

    suspend fun resolveAll(r: RouterEntity, hosts: List<String>): List<NetChecks.Resolve> = hosts.map { h ->
        val t0 = System.currentTimeMillis()
        val out = runCatching { g.repo.terminal(r.id, NetChecks.Cmd.resolve(h), 6_000) }.getOrElse { "ERR ${it.message}" }
        NetChecks.parseResolve(h, out, System.currentTimeMillis() - t0)
    }

    suspend fun dnsCheck(hosts: List<String>): NetCheckInfo {
        val r = active() ?: return NetCheckInfo(error = "Belum ada router.")
        val hs = hostsOf(hosts)
        if (hs.isEmpty()) return NetCheckInfo("DNS dari router", error = "Host tidak valid.")
        return g.shared.run("dns|${r.id}|${hs.joinToString()}") {
            val servers = runCatching { NetChecks.keyValues(g.repo.terminal(r.id, NetChecks.Cmd.DNS_SERVERS, 5_000).lines()) }.getOrDefault(emptyMap())
            val res = resolveAll(r, hs)
            val rows = res.map { x ->
                val st = when { x.error != null -> Status.crit; x.ms >= 1_500 -> Status.warn; else -> Status.ok }
                NetRow(x.host, st, x.error ?: "${x.ms} ms", if (x.error != null) "Router gagal resolve: ${x.error}" else "→ ${x.ips.take(3).joinToString()}" + if (x.ms >= 1_500) " (lambat)" else "")
            }
            val srv = listOfNotNull(servers["servers"]?.takeIf { it.isNotBlank() }, servers["dynamic-servers"]?.takeIf { it.isNotBlank() }).joinToString(", ")
            val bad = rows.count { it.status == Status.crit }; val slow = rows.count { it.status == Status.warn }
            NetCheckInfo(
                "DNS dari router", rows,
                when { bad > 0 -> "$bad host gagal di-resolve router"; slow > 0 -> "DNS router lambat ($slow host ≥ 1,5 dtk)"; else -> "DNS router normal" } +
                    (srv.takeIf { it.isNotBlank() }?.let { " · server $it" } ?: ""),
                src(":resolve · /ip dns"),
            )
        }
    }

    suspend fun blockCheck(hosts: List<String>): NetCheckInfo {
        val r = active() ?: return NetCheckInfo(error = "Belum ada router.")
        val hs = hostsOf(hosts)
        if (hs.isEmpty()) return NetCheckInfo("Blokir di router", error = "Host tidak valid.")
        return g.shared.run("block|${r.id}|${hs.joinToString()}") {
            val resolved = resolveAll(r, hs).associate { it.host to it.ips }
            val sec = NetChecks.sections(g.repo.terminal(r.id, NetChecks.Cmd.BLOCK, 8_000))
            fun t(k: String) = sec[k].orEmpty().map { NetChecks.terse(it) }.filter { it.size > 1 }
            val blocks = NetChecks.findBlocks(hs, resolved, t("FILTER"), t("RAW"), t("ADDR"), t("L7"), t("DNS"))
            val rows = hs.map { h ->
                val b = blocks.filter { it.host == h }
                if (b.isEmpty()) NetRow(h, Status.ok, "tidak diblokir", "Diperiksa: filter ${t("FILTER").size}, raw ${t("RAW").size} aturan drop; address-list ${t("ADDR").size}; layer7 ${t("L7").size}; DNS static ${t("DNS").size}.")
                else NetRow(h, Status.crit, "DIBLOKIR (${b.size})", b.joinToString("\n") { "${it.where}: ${it.detail}" })
            }
            val n = rows.count { it.status == Status.crit }
            NetCheckInfo("Blokir di router", rows, if (n == 0) "Tidak ditemukan blokir untuk host ini" else "$n host diblokir aturan router", src("/ip firewall · /ip dns static"))
        }
    }

    /** Ping (3 paket) + TCP 443 dari router. Hasil berbentuk LatencyList supaya bisa dipakai PingPanel. */
    suspend fun reachCheck(hosts: List<String>): LatencyList {
        val r = active() ?: return LatencyList(error = "Belum ada router.")
        val hs = hostsOf(hosts)
        return g.shared.run("reach|${r.id}|${hs.joinToString()}") {
            val ping = g.tools.ping(hs, 3)
            val rows = ping.rows.map { row ->
                val tcp = runCatching { g.repo.terminal(r.id, NetChecks.Cmd.tcp443(row.target), 6_000) }.getOrDefault("")
                val note = when { "TCPOK" in tcp -> "TCP 443 tersambung"; "TCPERR" in tcp -> "TCP 443 gagal / tidak diizinkan"; else -> "TCP 443 tidak teruji" }
                row.copy(note = listOf(row.note, note).filter { it.isNotBlank() }.joinToString(" · "),
                    status = if ("TCPERR" in tcp && row.status == Status.ok) Status.warn else row.status)
            }
            LatencyList("Jangkauan dari router", rows, src("/ping · /tool fetch"), ping.error)
        }
    }

    suspend fun connStats(): MetricInfo {
        val r = active() ?: return MetricInfo(error = "Belum ada router.")
        return try {
            val c = NetChecks.parseConn(NetChecks.sections(g.repo.terminal(r.id, NetChecks.Cmd.CONN, 6_000)))
            val st = when { c.pct == null -> Status.normal; c.pct!! >= 90 -> Status.crit; c.pct!! >= 70 -> Status.warn; else -> Status.ok }
            MetricInfo("Koneksi (conntrack)", c.total?.let { Fmt.int(it) } ?: "–", "", st,
                listOfNotNull(c.max?.let { "batas ${Fmt.int(it)}" }, c.pct?.let { "$it%" }, c.natRules?.let { "NAT aktif $it aturan" }).joinToString(" · "),
                src("/ip firewall connection tracking"))
        } catch (e: Exception) {
            MetricInfo("Koneksi (conntrack)", error = "Tidak terbaca: ${e.message?.take(60)}")
        }
    }

    /** Daftar interface + peran. filter: all | down | top. */
    suspend fun interfaceList(filter: String = "all", limit: Int = 5): IfaceListInfo {
        val r = active() ?: return IfaceListInfo(error = "Belum ada router.")
        return try {
            val snap = g.repo.ifaceSnapshot(r.id)
            val all = snap.ifaces.filterNot { it.info.name.startsWith("<") }.map { i ->
                val (role, relevant) = NetChecks.role(NetChecks.Link(i.info.name, i.info.type ?: "", i.info.disabled, i.info.running, i.info.rxBytes, i.info.txBytes, i.info.comment), r.wanInterface)
                val down = !i.info.disabled && i.info.running == false
                val st = when { i.info.disabled -> Status.off; down && relevant -> Status.crit; down -> Status.off; else -> Status.ok }
                IfaceRow(i.info.name, i.info.type ?: "", st, when { i.info.disabled -> "disabled"; down -> "down"; else -> "up" },
                    i.rxBps?.let { Fmt.bps(it) } ?: "–", i.txBps?.let { Fmt.bps(it) } ?: "–", role, relevant) to ((i.rxBps ?: 0) + (i.txBps ?: 0))
            }
            val rows = when (filter) {
                "down" -> all.filter { it.first.stateText == "down" }.sortedByDescending { it.first.relevant }
                "top" -> all.sortedByDescending { it.second }
                else -> all.sortedWith(compareByDescending<Pair<IfaceRow, Long>> { it.first.status == Status.crit }.thenByDescending { it.second })
            }.map { it.first }
            IfaceListInfo(
                when (filter) { "down" -> "Interface down"; "top" -> "Interface tersibuk"; else -> "Interface" },
                rows.take(limit.coerceIn(1, 40)), rows.size, all.count { it.first.stateText == "down" }, src("/interface"),
            )
        } catch (e: Exception) {
            IfaceListInfo(error = "Tidak terbaca: ${e.message?.take(60)}")
        }
    }
}
