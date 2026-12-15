package id.smartwimbox.domain.tools

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import id.smartwimbox.AppGraph
import id.smartwimbox.data.db.RouterEntity
import id.smartwimbox.data.router.RouterError
import id.smartwimbox.domain.ClientSearch
import id.smartwimbox.domain.Fmt
import id.smartwimbox.domain.live.TrafficLive
import id.smartwimbox.ui.components.ClientInfo
import id.smartwimbox.ui.components.ClientSearchResult
import id.smartwimbox.ui.components.NetCell
import id.smartwimbox.ui.components.NetworkInfo
import id.smartwimbox.ui.components.PingLiveInfo
import id.smartwimbox.ui.components.SysCell
import id.smartwimbox.ui.components.SystemCardInfo
import id.smartwimbox.ui.components.TrafficLiveInfo
import id.smartwimbox.ui.theme.Status
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Tool baca untuk Pantau V4 (Prompt B/C) dan pencarian client (Prompt D). Semua MEMBACA; galat dikembalikan
 * sebagai data supaya kartu menampilkan penyebab + Coba lagi, bukan memuat tanpa batas.
 */
class LiveTools(private val g: AppGraph, private val active: suspend () -> RouterEntity?) {
    private fun src(menu: String, at: Long = System.currentTimeMillis()) = "$menu · ${Fmt.hm(at)}"
    private val dayFmt get() = DateTimeFormatter.ofPattern("d MMM", Fmt.ID)

    companion object {
        const val CPU_WARN = 70
        const val CPU_CRIT = 90
        const val TEMP_WARN = 70
        const val TEMP_CRIT = 80

        fun cpuStatus(p: Int?) = when { p == null -> Status.off; p >= CPU_CRIT -> Status.crit; p >= CPU_WARN -> Status.warn; else -> Status.ok }
        fun tempStatus(t: Int?) = when { t == null -> Status.off; t >= TEMP_CRIT -> Status.crit; t >= TEMP_WARN -> Status.warn; else -> Status.ok }
    }

    // ---------------- system_info ----------------

    suspend fun systemInfo(): SystemCardInfo {
        val r = active() ?: return SystemCardInfo(error = tr(R.string.s_belum_ada_router_acb9f))
        return try {
            coroutineScope {
                // Bagian 2: nilai poller DataHub dipakai bila masih segar, jadi Query tidak menambah panggilan router.
                val sysD = async { g.hub.latest<tik.foundation.winbox.SystemInfo>(r.id, id.smartwimbox.domain.datahub.DataHub.SYSTEM, 6_000) ?: g.repo.systemInfo(r.id) }
                val healthD = async { runCatching { g.repo.health(r.id) }.getOrDefault(emptyList()) }
                val sys = sysD.await(); val health = healthD.await()
                val now = System.currentTimeMillis()
                val temp = health.firstOrNull { it.name?.contains("temperature", true) == true && it.name?.contains("cpu", true) == true }?.rawValue
                    ?: health.firstOrNull { it.name?.contains("temperature", true) == true }?.rawValue
                val cells = buildList {
                    sys.cpuLoad?.let { c ->
                        // Jumlah core dan frekuensi CPU belum dipetakan Wimb0x (LIB-REQUESTS #17): sub-baris = arsitektur.
                        add(SysCell("cpu", "CPU", "$c", "%", sys.arch.orEmpty(), c, cpuStatus(c)))
                    }
                    val total = sys.totalMemKb
                    val free = sys.freeMemKb
                    if (total != null && free != null && total > 0) {
                        val used = total - free
                        val pct = (used * 100 / total).toInt()
                        add(SysCell("mem", "Memori", Fmt.kb(used).substringBefore(' '), Fmt.kb(used).substringAfter(' '), "dari ${Fmt.kb(total)} · $pct%", pct, cpuStatus(pct)))
                    } else if (free != null) {
                        // Total memori UNMAPPED (LIB-REQUESTS #3): hanya memori bebas, tanpa meter dan tanpa persen tebakan.
                        add(SysCell("mem", "Memori", Fmt.kb(free).substringBefore(' '), Fmt.kb(free).substringAfter(' '), "bebas", -1, Status.normal))
                    }
                    sys.uptimeSec?.let { u ->
                        val since = Instant.ofEpochMilli(now - u * 1000).atZone(ZoneId.systemDefault())
                        add(SysCell("uptime", tr(R.string.s_uptime_6aafa), Fmt.uptime(u), "", "sejak ${dayFmt.format(since)}"))
                    }
                    // Suhu hanya bila board melaporkan; disk masih UNMAPPED, jadi sel disembunyikan (bukan "–").
                    temp?.let { t -> add(SysCell("temp", "Suhu", "$t", "°C", health.firstOrNull { it.name?.contains("temperature", true) == true }?.name.orEmpty(), -1, tempStatus(t))) }
                }
                SystemCardInfo(cells, sys.board ?: r.lastBoard.orEmpty(), sys.version?.let { tr(R.string.s_routeros_95243, it) } ?: "", r.host, src("/system resource", now))
            }
        } catch (e: RouterError) {
            SystemCardInfo(board = r.lastBoard.orEmpty(), host = r.host, error = e.userText)
        }
    }

    // ---------------- network_summary ----------------

    suspend fun network(): NetworkInfo {
        val r = active() ?: return NetworkInfo(error = tr(R.string.s_belum_ada_router_acb9f))
        return try {
            // Snapshot interface yang SAMA dengan kartu trafik (cache 3 dtk): jumlah sesi PPP dari interface dinamis
            // <pppoe-…>, jadi tidak ada pembacaan /ppp active di sini.
            val snap = hubSnap(r.id) ?: g.repo.ifaceSnapshot(r.id, 3_000).also { feedTraffic(r.id, it) }
            val wan = r.wanInterface?.let { w -> snap.ifaces.firstOrNull { it.info.name == w } }
                ?: snap.ifaces.filter { it.info.running == true && !it.info.name.startsWith("<") }.maxByOrNull { (it.rxBps ?: 0) + (it.txBps ?: 0) }
            val live = g.trafficLive.info(r.id, System.currentTimeMillis(), "")
            val wanName = wan?.info?.name
            val ring = if (live.name == wanName) live else null
            val rx = ring?.rx?.lastOrNull()?.toLong() ?: wan?.rxBps
            val tx = ring?.tx?.lastOrNull()?.toLong() ?: wan?.txBps
            val ping = g.pingLive.latestAvg(r.id)
            val pingCell = when {
                g.pingLive.mode(r.id) == "hp" -> NetCell("ping", tr(R.string.s_ping_6b68e), ping?.let { fmtMs(it) } ?: "–", if (ping != null) "ms" else "", tr(R.string.s_dari_hp_bukan_router_24958), Status.normal)
                ping != null -> NetCell("ping", tr(R.string.s_ping_6b68e), fmtMs(ping), "ms", tr(R.string.s_dari_kartu_ping_0af44), id.smartwimbox.domain.live.PingRules.verdict(ping, 0).status)
                else -> NetCell("ping", tr(R.string.s_ping_6b68e), "–", "", if (g.pingLive.hasCycle(r.id)) tr(R.string.s_tidak_ada_balasan_7fe25) else tr(R.string.s_ping_belum_tersedia_0c21c), Status.off)
            }
            val cells = listOf(
                NetCell("clients", tr(R.string.s_client_1bdd7), Fmt.int(snap.sessions.size), "", tr(R.string.s_ppp_online_642a5)),
                NetCell(
                    "wan", tr(R.string.s_wan_cd2b0),
                    rx?.let { Fmt.bpsParts(it).first } ?: "–", rx?.let { Fmt.bpsParts(it).second } ?: "",
                    "↑ ${tx?.let { Fmt.bps(it) } ?: "–"}" + (wanName?.let { " · $it" } ?: ""),
                    if (wan?.info?.running == false) Status.crit else Status.normal,
                ),
                pingCell,
            )
            NetworkInfo(cells, src("/interface · ping"))
        } catch (e: RouterError) {
            NetworkInfo(error = e.userText)
        }
    }

    private fun fmtMs(v: Double) = if (v < 10) "%.1f".format(Fmt.ID, v) else "%.0f".format(v)

    private fun hubSnap(routerId: String): id.smartwimbox.data.router.IfaceSnapshot? =
        g.hub.latest(routerId, id.smartwimbox.domain.datahub.DataHub.IFACE, 4_500)

    /** Sumber DataHub "iface": satu pembacaan tabel interface untuk Sistem/Client/Trafik (Bagian 2). */
    suspend fun loadIface(routerId: String): id.smartwimbox.data.router.IfaceSnapshot =
        g.repo.ifaceSnapshot(routerId, 2_500).also { feedTraffic(routerId, it) }

    fun feedTraffic(routerId: String, snap: id.smartwimbox.data.router.IfaceSnapshot) {
        g.trafficLive.feed(routerId, snap.at, snap.ifaces.filter { !it.info.disabled && !it.info.name.startsWith("<") }.map { i ->
            TrafficLive.Reading(i.info.name, i.info.type, i.info.running, i.info.rxBytes, i.info.txBytes, i.info.rxRateBps, i.info.txRateBps)
        })
    }

    // ---------------- traffic_live ----------------

    suspend fun traffic(): TrafficLiveInfo {
        val r = active() ?: return TrafficLiveInfo(error = tr(R.string.s_belum_ada_router_acb9f))
        return try {
            // Satu pembacaan tabel interface (counter semua interface sekaligus) tiap ~3 dtk; bukan daftar PPP.
            val snap = hubSnap(r.id) ?: g.repo.ifaceSnapshot(r.id, 2_500).also { feedTraffic(r.id, it) }
            g.trafficLive.info(r.id, System.currentTimeMillis(), src("/interface · counter", snap.at))
        } catch (e: RouterError) {
            g.trafficLive.info(r.id, System.currentTimeMillis(), "").copy(error = e.userText)
        }
    }

    // ---------------- ping_live ----------------

    suspend fun ping(force: Boolean = false): PingLiveInfo {
        val r = active() ?: return PingLiveInfo(error = tr(R.string.s_belum_ada_router_acb9f))
        return g.pingLive.tick(r.id, force)
    }

    // ---------------- search_clients ----------------

    /**
     * Cari di cache lokal /ppp secret (tanpa password) + sesi online. Cache basi tetap dipakai seketika dan
     * disegarkan di latar (stale-while-revalidate, 45 dtk).
     */
    suspend fun searchClients(query: String, onlineOnly: Boolean, limit: Int, prefix: Boolean = false, withDetail: suspend (String) -> ClientInfo): ClientSearchResult {
        val r = active() ?: return ClientSearchResult(error = tr(R.string.s_belum_ada_router_acb9f))
        val q = query.trim()
        return try {
            val secrets = g.repo.cachedSecrets(r.id)?.also {
                val at = g.repo.cachedSecretsAt(r.id) ?: 0
                if (System.currentTimeMillis() - at > 45_000) g.scope.launch { runCatching { g.repo.secrets(r.id, 45_000) } }
            } ?: g.repo.secrets(r.id, 45_000)
            val snap = runCatching { g.repo.ifaceSnapshot(r.id, 30_000) }.getOrNull()
            val online = snap?.sessions?.associateBy { it.session.username }.orEmpty()
            val known = secrets.map { it.name }.toSet()
            val entries = secrets.map { s ->
                val o = online[s.name]
                ClientSearch.Entry(s.name, s.comment?.let { g.secretFilter.text(it) }, s.profile, o != null, s.disabled, o?.session?.remoteAddress)
            } + online.values.filter { it.session.username !in known }.map { o ->
                // Sesi tanpa secret lokal (mis. RADIUS): tetap bisa dicari.
                ClientSearch.Entry(o.session.username, null, "", true, false, o.session.remoteAddress)
            }
            val t0 = System.nanoTime()
            val res = ClientSearch.search(q, entries, onlineOnly, limit.coerceIn(1, 20), prefix)
            id.smartwimbox.data.router.RouterPerf.record("search_clients", (System.nanoTime() - t0) / 1e6, entries.size)
            val src = src("/ppp secret · cache") + tr(R.string.s_akun_f214d, Fmt.int(entries.size))
            when {
                res.total == 0 -> ClientSearchResult(
                    tr(R.string.s_cari_0c465, q), emptyList(), 0, src, q,
                    note = tr(R.string.s_tidak_ada_akun_yang_mengandung_acffe, q, Fmt.int(entries.size)),
                )
                res.total == 1 && !res.didYouMean -> ClientSearchResult(
                    tr(R.string.s_cari_0c465, q), res.rows, 1, src, q,
                    note = tr(R.string.s_satu_satunya_yang_cocok_a00ea, res.rows[0].name),
                    detail = withDetail(res.rows[0].name),
                )
                else -> ClientSearchResult(
                    if (res.didYouMean) tr(R.string.s_mungkin_maksud_kamu_fefde) else tr(R.string.s_cari_0c465, q), res.rows, res.total, src, q,
                    note = when {
                        res.didYouMean -> tr(R.string.s_tidak_ada_yang_mengandung_ini_55be3, q)
                        res.words.all { it.length <= 2 } -> tr(R.string.s_kata_terlalu_pendek_ketik_minimal_7a4ba)
                        else -> ""
                    },
                    didYouMean = res.didYouMean,
                )
            }
        } catch (e: RouterError) {
            ClientSearchResult(tr(R.string.s_cari_0c465, q), query = q, error = e.userText)
        }
    }
}
