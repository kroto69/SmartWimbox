package id.smartwimbox.domain.tools

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import com.openui.compose.OpenUIToolProvider
import com.openui.compose.openUITools
import id.smartwimbox.AppGraph
import id.smartwimbox.data.db.MetricSampleEntity
import id.smartwimbox.data.db.RouterEntity
import id.smartwimbox.data.router.RouterError
import id.smartwimbox.domain.Fmt
import id.smartwimbox.domain.NameResolver
import id.smartwimbox.domain.diagnose.DiagnoseInput
import id.smartwimbox.domain.diagnose.DiagnosePatterns
import id.smartwimbox.domain.diagnose.Diagnoser
import id.smartwimbox.domain.logs.LogAnalyzer
import id.smartwimbox.domain.logs.LogRow
import id.smartwimbox.domain.monitor.Report
import id.smartwimbox.domain.monitor.ReportBuilder
import id.smartwimbox.util.IoToolProvider
import id.smartwimbox.ui.components.ActionKind
import id.smartwimbox.ui.components.BriefEvent
import id.smartwimbox.ui.components.BriefInfo
import id.smartwimbox.ui.components.Check
import id.smartwimbox.ui.components.ClientInfo
import id.smartwimbox.ui.components.Diagnosis
import id.smartwimbox.ui.components.Direction
import id.smartwimbox.ui.components.Fact
import id.smartwimbox.ui.components.HostList
import id.smartwimbox.ui.components.HostRow
import id.smartwimbox.ui.components.LatencyList
import id.smartwimbox.ui.components.LatencyRow
import id.smartwimbox.ui.components.LogInsightInfo
import id.smartwimbox.ui.components.LogLine
import id.smartwimbox.ui.components.LogList
import id.smartwimbox.ui.components.MonitorInfo
import id.smartwimbox.ui.components.Point
import id.smartwimbox.ui.components.PppEventList
import id.smartwimbox.ui.components.ProposalInfo
import id.smartwimbox.ui.components.ReportInfo
import id.smartwimbox.ui.components.RouterOverview
import id.smartwimbox.ui.components.Stat
import id.smartwimbox.ui.components.TrafficList
import id.smartwimbox.ui.components.TrafficRow
import id.smartwimbox.ui.components.TrendInfo
import id.smartwimbox.ui.theme.Status
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import tik.foundation.winbox.LogEntry
import java.security.MessageDigest

/** Cache overview yang disimpan di Room (stale-while-revalidate, PRD §23.1). */
@Serializable
data class OverviewCache(
    val verdict: String, val status: String, val summary: String,
    val facts: List<Triple3>, val stats: List<Quad>, val router: String,
)
@Serializable data class Triple3(val a: String, val b: String, val s: String)
@Serializable data class Quad(val a: String, val b: String, val c: String, val s: String)

/**
 * Handler tool lokal untuk Query() (PRD §7, §22.4, §26.2). Semua MEMBACA. Galat dikembalikan sebagai data
 * yang bisa ditampilkan komponen (bukan exception), supaya layar tidak kosong.
 */
class RouterTools(private val g: AppGraph) {

    /**
     * Semua handler berjalan di Dispatchers.IO lewat [IoToolProvider] (handler OpenUI dipanggil dari main thread)
     * dan dibatasi waktu oleh [TimedToolProvider] (baca 8 dtk, ping 20 dtk; Bagian 0).
     */
    val provider: OpenUIToolProvider = CachingToolProvider(IoToolProvider(TimedToolProvider(openUITools {
        on(RouterOverviewQTool) { overview() }
        on(TopClientsTool) { topClients(it.limit, it.direction) }
        on(ClientDetailTool) { clientDetail(it.name) }
        on(DiagnoseClientTool) { diagnose(it.name) }
        on(InterfaceTrafficTool) { interfaceTraffic(it.name, it.sort, it.limit) }
        on(RecentLogsTool) { recentLogs(it.topic, it.contains, it.limit) }
        on(PppEventsTool) { pppEvents(it.sinceMinutes) }
        on(LogInsightQTool) { logInsight(it.sinceMinutes, it.contains) }
        on(PingHostTool) { ping(it.targets, it.count) }
        on(NetwatchStatusTool) { netwatch() }
        on(TrafficTrendTool) { trend(it.metric, it.minutes) }
        on(MonitorStatusTool) { monitorStatus() }
        on(MonitorReportQTool) { monitorReport(it.runId) }
        on(BriefTool) { brief() }
        on(PlanActionTool) { plan(it.kind, it.client, it.limit, it.duration) }
        on(SystemInfoQTool) { live.systemInfo() }
        on(NetworkSummaryQTool) { live.network() }
        on(TrafficLiveQTool) { live.traffic() }
        on(PingLiveQTool) { live.ping() }
        on(SearchClientsTool) { live.searchClients(it.query, it.onlineOnly, it.limit, it.prefix) { n -> clientDetail(n) } }
        on(DnsCheckTool) { g.net.dnsCheck(it.hosts) }
        on(BlockCheckTool) { g.net.blockCheck(it.hosts) }
        on(ReachCheckTool) { g.net.reachCheck(it.hosts) }
        on(ConnStatsTool) { g.net.connStats() }
        on(InterfaceListQTool) { g.net.interfaceList(it.filter, it.limit) }
    })), g.toolCache, paused = { g.hub.paused }) { g.activeRouterId }

    /** Tool Pantau V4 dan pencarian client. */
    val live by lazy { LiveTools(g) { active() } }

    private suspend fun active(): RouterEntity? = g.activeRouter()

    /**
     * Hasil tool terakhir per judul (diagnosa, pola log), supaya tombol Unduh/Bagikan memakai PERSIS
     * keluaran tool lokal, bukan props yang ditulis model, dan tetap bisa dibuat saat offline.
     */
    data class Recent<T>(val at: Long, val routerId: String, val value: T)
    val recentDiagnosis = java.util.concurrent.ConcurrentHashMap<String, Recent<Diagnosis>>()
    val recentLogInsight = java.util.concurrent.ConcurrentHashMap<String, Recent<LogInsightInfo>>()
    /** Brief terakhir per router + awal rentangnya: laporan Brief = isi kartu yang dilihat user. */
    val recentBrief = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Recent<BriefInfo>>>()
    private fun src(menu: String, at: Long = System.currentTimeMillis()) = "$menu · ${Fmt.hm(at)}"

    // ---------------- router_overview ----------------

    suspend fun overview(routerId: String? = null): RouterOverview {
        val r = (routerId?.let { g.db.routers().get(it) } ?: active()) ?: return RouterOverview(tr(R.string.s_belum_ada_router_tambahkan_di_101a0), Status.off)
        return try {
            coroutineScope {
                val sysD = async { g.repo.systemInfo(r.id) }
                val activeD = async { g.repo.pppActive(r.id).size }
                val snapD = async { runCatching { g.repo.ifaceSnapshot(r.id) }.getOrNull() }
                val healthD = async { runCatching { g.repo.health(r.id) }.getOrDefault(emptyList()) }
                val sys = sysD.await(); val activeCount = activeD.await(); val snap = snapD.await(); val health = healthD.await()
                val wanName = r.wanInterface
                val wan = snap?.ifaces?.firstOrNull { it.info.name == wanName }
                    ?: snap?.ifaces?.filter { it.info.running == true && it.info.type?.contains("ppp", true) != true }?.maxByOrNull { (it.rxBps ?: 0) + (it.info.rxBytes ?: 0) / 1_000_000 }
                val guessed = wanName == null && wan != null
                val temp = health.firstOrNull { it.name?.contains("temperature", true) == true }?.rawValue
                val topClient = snap?.sessions?.filter { it.downBps != null }?.maxByOrNull { it.downBps!! }
                val now = System.currentTimeMillis()
                g.db.metrics().insertAll(listOfNotNull(
                    sys.cpuLoad?.let { MetricSampleEntity(routerId = r.id, metric = "cpu", t = now, value = it.toDouble()) },
                    wan?.rxBps?.let { MetricSampleEntity(routerId = r.id, metric = "wan_rx", t = now, value = it.toDouble()) },
                    wan?.txBps?.let { MetricSampleEntity(routerId = r.id, metric = "wan_tx", t = now, value = it.toDouble()) },
                    MetricSampleEntity(routerId = r.id, metric = "ppp_active", t = now, value = activeCount.toDouble()),
                ))

                val problems = mutableListOf<Pair<Status, String>>()
                sys.cpuLoad?.let { c -> if (c >= 90) problems += Status.crit to tr(R.string.s_cpu_b4bd8, c) else if (c >= 75) problems += Status.warn to tr(R.string.s_cpu_b4bd8, c) }
                if (wan != null && wan.info.running == false) problems += Status.crit to tr(R.string.s_wan_down_32595, wan.info.name)
                val capBps = r.wanCapacityMbps?.let { it * 1_000_000L }
                val wanPct = if (capBps != null && wan?.rxBps != null) (wan.rxBps * 100 / capBps).toInt() else null
                if (wanPct != null && wanPct >= 90) problems += Status.warn to tr(R.string.s_wan_kapasitas_9681f, wanPct)
                if (temp != null && temp >= 70) problems += Status.warn to tr(R.string.s_suhu_c_ca559, temp)
                val status = when {
                    problems.any { it.first == Status.crit } -> Status.crit
                    problems.isNotEmpty() -> Status.warn
                    else -> Status.ok
                }
                val ident = sys.identity ?: r.name
                val verdict = when (status) {
                    Status.ok -> tr(R.string.s_sehat_client_online_b08a6, ident, Fmt.int(activeCount))
                    else -> "$ident: " + problems.joinToString(", ") { it.second } + "."
                }
                val summary = listOfNotNull(
                    topClient?.let { tr(R.string.s_paling_boros_saat_ini_50d45, it.session.username, Fmt.bps(it.downBps!!)) },
                    if (guessed) tr(R.string.s_wan_ditebak_atur_di_tab_81427, wan!!.info.name) else null,
                ).joinToString(" ")
                val (rxV, rxU) = wan?.rxBps?.let { Fmt.bpsParts(it) } ?: ("–" to "")
                val (txV, txU) = wan?.txBps?.let { Fmt.bpsParts(it) } ?: ("–" to "")
                val facts = listOf(
                    Fact(tr(R.string.s_online_c3e83), Fmt.int(activeCount) + " client"),
                    Fact(tr(R.string.s_wan_cd2b0), wan?.rxBps?.let { Fmt.bps(it) } ?: tr(R.string.s_tidak_tersedia_d6b12), if (wan?.info?.running == false) Status.crit else Status.normal),
                    Fact("CPU", sys.cpuLoad?.let { "$it%" } ?: tr(R.string.s_tidak_tersedia_d6b12), Fmt.pctStatus(sys.cpuLoad?.let { if (it >= 75) maxOf(it, 70) else it })),
                )
                val stats = listOfNotNull(
                    Stat("CPU", sys.cpuLoad?.toString() ?: "–", "%", sys.cpuLoad?.let { if (it >= 90) Status.crit else if (it >= 75) Status.warn else Status.normal } ?: Status.off),
                    Stat(tr(R.string.s_online_c3e83), Fmt.int(activeCount), "client"),
                    Stat(tr(R.string.s_uptime_6aafa), sys.uptimeSec?.let { Fmt.uptime(it) } ?: "–", ""),
                    Stat(tr(R.string.s_wan_cd2b0), rxV, rxU, if (wan?.info?.running == false) Status.crit else Status.normal),
                    Stat(tr(R.string.s_wan_84a5a), txV, txU),
                    // total memori UNMAPPED di Wimb0x: hanya free mem yang ditampilkan (PRD §7.1).
                    temp?.let { Stat(tr(R.string.s_suhu_9337b), "$it", "°C", if (it >= 70) Status.warn else Status.normal) }
                        ?: sys.freeMemKb?.let { Stat("Mem bebas", Fmt.kb(it).substringBefore(' '), Fmt.kb(it).substringAfter(' ')) },
                )
                val ov = RouterOverview(
                    verdict, status, summary, facts, stats,
                    src("/system resource · ${sys.version ?: "?"}", now), r.name,
                )
                g.db.routers().saveOverview(r.id, g.json.encodeToString(OverviewCache.serializer(), ov.toCache()), now, sys.cpuLoad)
                ov
            }
        } catch (e: RouterError) {
            cachedOverview(r)?.let { c ->
                c.copy(
                    verdict = tr(R.string.s_tidak_bisa_dihubungi_data_di_39692, r.name, r.lastOverviewAt?.let { Fmt.hm(it) } ?: "-"),
                    status = Status.off, summary = e.userText, source = tr(R.string.s_cache_b8087, r.lastOverviewAt?.let { Fmt.ago(it) } ?: ""), error = e.userText,
                )
            } ?: RouterOverview(tr(R.string.s_tidak_bisa_dihubungi_97d04, r.name), Status.off, e.userText, router = r.name, error = e.userText)
        }
    }

    fun RouterOverview.toCache() = OverviewCache(verdict, status.name, summary, facts.map { Triple3(it.label, it.value, it.status.name) }, stats.map { Quad(it.label, it.value, it.unit, it.status.name) }, router)

    /** Overview terakhir dari Room untuk tampilan instan (< 1 dtk) saat app dibuka / pindah router. */
    fun cachedOverview(r: RouterEntity): RouterOverview? = r.lastOverviewJson?.let { j ->
        runCatching { g.json.decodeFromString(OverviewCache.serializer(), j) }.getOrNull()?.let { c ->
            RouterOverview(
                c.verdict, Status.valueOf(c.status), c.summary,
                c.facts.map { Fact(it.a, it.b, Status.valueOf(it.s)) },
                c.stats.map { Stat(it.a, it.b, it.c, Status.valueOf(it.s)) },
                tr(R.string.s_cache_b8087, r.lastOverviewAt?.let { Fmt.ago(it) } ?: ""), c.router,
            )
        }
    }

    // ---------------- top_clients ----------------

    suspend fun topClients(limit: Int, direction: Direction): TrafficList {
        val r = active() ?: return TrafficList(note = tr(R.string.s_belum_ada_router_acb9f))
        return try {
            val snap = g.repo.ifaceSnapshot(r.id)
            val profiles = g.repo.profiles(r.id).associateBy { it.name }
            val secrets = g.repo.secrets(r.id).associateBy { it.name }
            val usable = snap.sessions.filter { it.session.trafficAvailable && (if (direction == Direction.download) it.downBps else it.upBps) != null }
            val excluded = snap.sessions.size - usable.size
            val rows = usable.sortedByDescending { if (direction == Direction.download) it.downBps else it.upBps }.take(limit.coerceIn(1, 20)).map { s ->
                val rate = (if (direction == Direction.download) s.downBps else s.upBps)!!
                val prof = secrets[s.session.username]?.profile?.let { profiles[it] }
                val lim = if (direction == Direction.download) prof?.rateDownBps else prof?.rateUpBps
                val pct = lim?.takeIf { it > 0 }?.let { (rate * 100 / it).toInt() }
                TrafficRow(
                    s.session.username, Fmt.bps(rate), pct ?: 0, Fmt.pctStatus(pct), prof?.name ?: "",
                    listOfNotNull(s.session.remoteAddress, lim?.let { "batas ${Fmt.bps(it)}" } ?: tr(R.string.s_tanpa_batas_profile_6a838)).joinToString(" · "),
                )
            }
            TrafficList(
                if (direction == Direction.download) tr(R.string.s_client_terboros_40d0c) else tr(R.string.s_upload_terbesar_80570), rows, src("/ppp active · interface"),
                snap.sessions.size,
                tr(R.string.s_sesi_aktif_5406b, Fmt.int(snap.sessions.size)) + if (excluded > 0) tr(R.string.s_tanpa_data_trafik_7947c, excluded) else "",
            )
        } catch (e: RouterError) {
            TrafficList(tr(R.string.s_client_terboros_40d0c), emptyList(), "", note = e.userText, error = e.userText)
        }
    }

    // ---------------- interface_traffic ----------------

    suspend fun interfaceTraffic(name: String, sort: String, limit: Int): TrafficList {
        val r = active() ?: return TrafficList(note = tr(R.string.s_belum_ada_router_acb9f))
        return try {
            val snap = g.repo.ifaceSnapshot(r.id)
            val list = snap.ifaces.filter { name.isBlank() || it.info.name.equals(name, true) }
                .filter { it.info.disabled.not() }
            val key: (id.smartwimbox.data.router.IfaceRate) -> Long = when (sort.lowercase()) {
                "rx" -> { i -> i.rxBps ?: -1 }
                "tx" -> { i -> i.txBps ?: -1 }
                else -> { i -> (i.rxBps ?: 0) + (i.txBps ?: 0) }
            }
            val rows = list.sortedByDescending(key).take(limit.coerceIn(1, 20)).map { i ->
                val speedBps = i.info.speed?.let { parseSpeed(it) }
                val total = (i.rxBps ?: 0).coerceAtLeast(i.txBps ?: 0)
                val pct = speedBps?.let { (total * 100 / it).toInt() }
                val st = if (i.info.running == false) Status.crit else Fmt.pctStatus(pct)
                TrafficRow(
                    i.info.name,
                    if (i.info.running == false) "down" else "${i.rxBps?.let { Fmt.bps(it) } ?: "–"}",
                    pct ?: 0, st, i.info.type ?: "",
                    // speed "enum-N" = field UNMAPPED di Wimb0x (docs/LIB-REQUESTS.md): disembunyikan, bukan ditampilkan mentah.
                    "↓ ${i.rxBps?.let { Fmt.bps(it) } ?: "–"} · ↑ ${i.txBps?.let { Fmt.bps(it) } ?: "–"}" + (i.info.speed?.takeUnless { it.startsWith("enum") }?.let { " · $it" } ?: ""),
                )
            }
            TrafficList(tr(R.string.s_interface_7b4db), rows, src("/interface"), list.size, if (name.isNotBlank() && rows.isEmpty()) tr(R.string.s_interface_tidak_ditemukan_8a198, name) else "")
        } catch (e: RouterError) {
            TrafficList(tr(R.string.s_interface_7b4db), emptyList(), "", note = e.userText, error = e.userText)
        }
    }

    private fun parseSpeed(s: String): Long? = when (s.uppercase()) {
        "10M" -> 10_000_000; "100M" -> 100_000_000; "1G" -> 1_000_000_000; "2.5G" -> 2_500_000_000
        "5G" -> 5_000_000_000; "10G" -> 10_000_000_000; "25G" -> 25_000_000_000; "40G" -> 40_000_000_000; "100G" -> 100_000_000_000
        else -> null
    }

    // ---------------- client_detail ----------------

    suspend fun clientDetail(input: String): ClientInfo {
        val r = active() ?: return ClientInfo(note = tr(R.string.s_belum_ada_router_acb9f))
        return try {
            val secrets = g.repo.secrets(r.id)
            val snap = g.repo.ifaceSnapshot(r.id)
            // Sesi online tanpa /ppp secret lokal (mis. RADIUS) tetap bisa dibuka: kandidat = secret + sesi aktif.
            val online = snap.sessions.map { it.session.username }
            val exact = (secrets.map { it.name } + online).firstOrNull { it == input.trim() }
            val name = exact ?: when (val res = NameResolver.resolve(input, (secrets.map { it.name } + online).distinct())) {
                is NameResolver.Result.Found -> res.name
                is NameResolver.Result.Ambiguous -> return ClientInfo(input, false, suggestions = res.candidates, note = tr(R.string.s_beberapa_client_cocok_15e37))
                is NameResolver.Result.NotFound -> return ClientInfo(input, false, suggestions = res.suggestions, note = tr(R.string.s_client_tidak_ditemukan_9e96a))
            }
            val sec = secrets.firstOrNull { it.name == name }
            val s = snap.sessions.firstOrNull { it.session.username == name }
            val prof = sec?.let { x -> g.repo.profiles(r.id).firstOrNull { it.name == x.profile } }
            val queue = g.repo.queues(r.id).firstOrNull { it.name == "sw-$name" || (s?.session?.remoteAddress != null && it.target == "${s.session.remoteAddress}/32") }
            val logs = runCatching { g.repo.logs(r.id) }.getOrDefault(emptyList()).filter { it.message.contains(name) && g.secretFilter.keepLogLine(it.message) }.takeLast(3)
            val fields = buildList {
                if (input.trim() != name) add(Fact("dicocokkan", "${input.trim()} → $name"))
                if (sec != null) {
                    add(Fact("profile", sec.profile.ifBlank { "?" } + (prof?.rateLimit?.let { " · $it" } ?: "")))
                    add(Fact("secret", if (sec.disabled) "disabled" else "aktif", if (sec.disabled) Status.crit else Status.normal))
                } else {
                    add(Fact("secret", tr(R.string.s_tidak_ada_di_router_ini_1a3cd)))
                }
                if (s != null) {
                    s.session.remoteAddress?.let { add(Fact("ip", it)) }
                    s.session.callerId?.let { add(Fact("caller-id", it)) }
                    s.session.uptimeSec?.let { add(Fact("uptime", Fmt.uptime(it))) }
                    add(Fact("↓ / ↑", "${s.downBps?.let { Fmt.bps(it) } ?: "–"} / ${s.upBps?.let { Fmt.bps(it) } ?: "–"}"))
                }
                queue?.let { add(Fact("queue", "${it.name} · ${Fmt.bps(it.maxDownBps ?: 0)} ↓", Status.warn)) }
                sec?.comment?.takeIf { it.isNotBlank() }?.let { add(Fact("comment", g.secretFilter.text(it))) }
                logs.lastOrNull()?.let { add(Fact("log", Fmt.hm(it.timeUnix * 1000) + " " + g.secretFilter.text(it.message).take(80))) }
            }
            val st = when { sec?.disabled == true -> Status.crit; s == null -> Status.warn; queue != null -> Status.warn; else -> Status.ok }
            ClientInfo(name, true, sec?.profile.orEmpty(), s != null, st, fields, emptyList(), src("/ppp secret · active"))
        } catch (e: RouterError) {
            ClientInfo(input, false, note = e.userText, fields = listOf(Fact("galat", e.userText, Status.crit)))
        }
    }

    // ---------------- diagnose_client ----------------

    suspend fun diagnose(input: String): Diagnosis {
        val res = diagnoseInner(input)
        active()?.let { r -> recentDiagnosis[res.title] = Recent(System.currentTimeMillis(), r.id, res) }
        return res
    }

    private suspend fun diagnoseInner(input: String): Diagnosis {
        val r = active() ?: return Diagnosis(tr(R.string.s_diagnosa_ee9d5), listOf(Check(tr(R.string.s_router_6dcf1), Status.off, tr(R.string.s_belum_ada_router_acb9f))))
        return try {
            val secrets = g.repo.secrets(r.id)
            val snap = g.repo.ifaceSnapshot(r.id)
            // Kandidat = secret lokal + sesi online (akun RADIUS tidak punya secret lokal).
            val names = (secrets.map { it.name } + snap.sessions.map { it.session.username }).distinct()
            val name = names.firstOrNull { it == input.trim() } ?: when (val res = NameResolver.resolve(input, names)) {
                is NameResolver.Result.Found -> res.name
                is NameResolver.Result.Ambiguous -> return Diagnosis(tr(R.string.s_diagnosa_a31f7, input), listOf(Check(tr(R.string.s_nama_client_1f678), Status.warn, tr(R.string.s_beberapa_cocok_6b815, res.candidates.joinToString(", ")))), tr(R.string.s_sebut_nama_lengkapnya_546bb), Status.warn)
                is NameResolver.Result.NotFound -> return Diagnosis(
                    tr(R.string.s_diagnosa_a31f7, input), listOf(Check(tr(R.string.s_nama_client_1f678), Status.warn, tr(R.string.s_tidak_ada_akun_lokal_atau_c5ebc, input) + if (res.suggestions.isNotEmpty()) tr(R.string.s_mungkin_daed8, res.suggestions.joinToString(", ")) else tr(R.string.s_bila_akun_radius_sedang_offline_9d652))),
                    tr(R.string.s_coba_nama_lain_atau_cari_12299), Status.warn, "/ppp secret · active",
                )
            }
            val sec = secrets.firstOrNull { it.name == name }
            val profiles = g.repo.profiles(r.id).map { it.name }.toSet()
            val sess = snap.sessions.firstOrNull { it.session.username == name }?.session
            val hourAgo = System.currentTimeMillis() / 1000 - 3600
            val logs = runCatching { g.repo.logs(r.id) }.getOrDefault(emptyList())
                .filter { it.timeUnix >= hourAgo && it.message.contains(name) }.map { it.message }
            val queue = g.repo.queues(r.id).firstOrNull { it.name == "sw-$name" }
            val d = Diagnoser.run(DiagnoseInput(name, sec != null, sec?.disabled == true, sec?.profile, profiles, sess != null, sess?.uptimeSec, sess?.remoteAddress, logs, queue?.name))
            if (input.trim() != name) d.copy(title = "${d.title} (${input.trim()} → $name)") else d
        } catch (e: RouterError) {
            Diagnosis(tr(R.string.s_diagnosa_a31f7, input), listOf(Check(tr(R.string.s_koneksi_router_7761a), Status.crit, e.userText)), tr(R.string.s_diagnosa_butuh_koneksi_ke_router_e2cc6), Status.crit)
        }
    }

    // ---------------- recent_logs ----------------

    private fun topicMatch(topic: String, l: LogEntry): Boolean {
        // Nama topik UNMAPPED di Wimb0x (hanya kode angka) → filter memakai isi pesan, tidak menebak kode.
        val m = l.message.lowercase()
        return when (topic.lowercase()) {
            "", "all", "semua" -> true
            "ppp" -> "pppoe" in m || "<ppp" in m || "ppp" in m
            "error" -> "error" in m || "failed" in m || "failure" in m
            "critical" -> "critical" in m || "reboot" in m || "watchdog" in m
            "system" -> "system" in m || "user " in m || "logged" in m
            else -> topic.lowercase() in m
        }
    }

    suspend fun recentLogs(topic: String, contains: String, limit: Int): LogList {
        val r = active() ?: return LogList(error = tr(R.string.s_belum_ada_router_acb9f))
        return try {
            val logs = g.repo.logs(r.id)
            storeLogs(r.id, logs)
            val lines = logs.asReversed().asSequence()
                .filter { g.secretFilter.keepLogLine(it.message) }
                .filter { topicMatch(topic, it) }
                .filter { contains.isBlank() || it.message.contains(contains, true) }
                .take(limit.coerceIn(1, 50))
                .map { l ->
                    val msg = g.secretFilter.text(l.message)
                    val lower = msg.lowercase()
                    LogLine(
                        Fmt.hm(l.timeUnix * 1000), l.topics.joinToString(",") { "#$it" }, msg,
                        when { "fail" in lower || "error" in lower -> Status.warn; "critical" in lower || "down" in lower -> Status.crit; else -> Status.normal },
                    )
                }.toList()
            LogList(listOfNotNull("Log", topic.takeIf { it.isNotBlank() }, contains.takeIf { it.isNotBlank() }?.let { "\"$it\"" }).joinToString(" "), lines, src("/log"))
        } catch (e: RouterError) {
            LogList("Log", emptyList(), "", e.userText)
        }
    }

    /** Simpan log ke Room (dedupe hash) supaya analisa bisa melihat ke belakang (PRD §23.4). */
    suspend fun storeLogs(routerId: String, logs: List<LogEntry>) {
        if (logs.isEmpty()) return
        val md = MessageDigest.getInstance("SHA-1")
        val rows = logs.filter { g.secretFilter.keepLogLine(it.message) }.map { l ->
            val h = md.digest("${l.timeUnix}|${l.message}".toByteArray()).joinToString("") { "%02x".format(it) }.take(20)
            id.smartwimbox.data.db.RouterLogEntity(routerId = routerId, time = l.timeUnix * 1000, topics = l.topics.joinToString(","), message = g.secretFilter.text(l.message), hash = h)
        }
        g.db.logs().insertAll(rows)
    }

    // ---------------- ppp_events ----------------

    suspend fun pppEvents(sinceMinutes: Int): PppEventList {
        val r = active() ?: return PppEventList(summary = tr(R.string.s_belum_ada_router_acb9f))
        val win = sinceMinutes.coerceIn(5, 10_080)
        val since = System.currentTimeMillis() - win * 60_000L
        runCatching { storeLogs(r.id, g.repo.logs(r.id)) }
        val rows = g.db.logs().since(r.id, since).map { LogRow(it.time, it.topics, it.message) }
        val per = rows.mapNotNull { row -> LogAnalyzer.Patterns.pppDisconnect.find(row.message)?.let { m -> (m.groupValues[1].ifBlank { m.groupValues[2] }) to row.time } }
            .filter { it.first.isNotBlank() }
            .groupBy({ it.first }, { it.second })
        val total = per.values.sumOf { it.size }
        val list = per.entries.sortedByDescending { it.value.size }.take(10).map { (n, ts) ->
            TrafficRow(n, "${ts.size}×", (ts.size * 100 / DiagnosePatterns.FLAP_THRESHOLD / 2).coerceAtMost(100), if (ts.size >= DiagnosePatterns.FLAP_THRESHOLD) Status.warn else Status.normal, "putus", "terakhir ${Fmt.hm(ts.max())}")
        }
        val earliest = g.db.logs().earliest(r.id)
        val coverage = if (earliest == null || earliest > since) tr(R.string.s_log_tersimpan_baru_mulai_74d35, earliest?.let { Fmt.dayHm(it) } ?: "sekarang") else ""
        return PppEventList(
            tr(R.string.s_putus_sambung_terakhir_e27cc, Fmt.minutes(win)), list, total,
            (if (total == 0) tr(R.string.s_tidak_ada_sesi_putus_tercatat_126e6) else tr(R.string.s_sesi_putus_dari_client_fea9e, Fmt.int(total), per.size)) + coverage,
            "/log ppp · tersimpan",
        )
    }

    // ---------------- log_insight ----------------

    suspend fun logInsight(sinceMinutes: Int, contains: String): LogInsightInfo {
        val res = logInsightInner(sinceMinutes, contains)
        active()?.let { r -> recentLogInsight[res.title] = Recent(System.currentTimeMillis(), r.id, res) }
        return res
    }

    private suspend fun logInsightInner(sinceMinutes: Int, contains: String): LogInsightInfo {
        val r = active() ?: return LogInsightInfo(summary = tr(R.string.s_belum_ada_router_acb9f))
        val win = sinceMinutes.coerceIn(5, 10_080)
        val now = System.currentTimeMillis()
        val since = now - win * 60_000L
        val fresh = runCatching { storeLogs(r.id, g.repo.logs(r.id)) }.isSuccess
        val rows = g.db.logs().since(r.id, since).map { LogRow(it.time, it.topics, it.message) }
            .filter { contains.isBlank() || it.message.contains(contains, true) }
        val dayRows = g.db.logs().since(r.id, now - 86_400_000L).size
        val earliest = g.db.logs().earliest(r.id)
        val coverage = buildString {
            if (earliest == null || earliest > since) append(tr(R.string.s_log_tersimpan_baru_mulai_sebelum_452ec, earliest?.let { Fmt.dayHm(it) } ?: "sekarang"))
            if (!fresh) append(tr(R.string.s_router_tidak_terjangkau_memakai_log_90969))
        }
        return LogAnalyzer.insight(rows, since, now, coverage.trim(), baselinePerHour = dayRows / 24.0)
    }

    // ---------------- ping_host ----------------

    /**
     * ADR-022: ping identik dari agent dan kartu live digabung ([AppGraph.shared]); per target maks ±3 dtk di
     * terminal (3 paket, interval 200 ms) supaya satu target lambat/DNS lambat tidak menahan yang lain.
     */
    suspend fun ping(targets: List<String>, count: Int): LatencyList {
        val r = active() ?: return LatencyList(error = tr(R.string.s_belum_ada_router_acb9f))
        val ts = targets.take(5)
        return g.shared.run("ping|${r.id}|${ts.joinToString()}|$count") { pingNow(r, ts, count) }
    }

    private suspend fun pingNow(r: RouterEntity, targets: List<String>, count: Int): LatencyList {
        val rows = targets.map { t ->
            val safe = id.smartwimbox.data.router.PingParser.safeTarget(t)
            if (safe == null) return@map LatencyRow(t, "–", 100, Status.off)
            try {
                val out = g.repo.ping(r.id, safe, count.coerceIn(1, 5), 200, PING_TARGET_MS)
                if (out is id.smartwimbox.data.router.RouterRepository.PingOutcome.DnsFailed) return@map LatencyRow(safe, tr(R.string.s_dns_gagal_cea6d), 100, Status.crit)
                val res = (out as? id.smartwimbox.data.router.RouterRepository.PingOutcome.Ok)?.r ?: return@map LatencyRow(safe, "–", 0, Status.off)
                val avg = res.avgMs
                val st = when { res.lossPct >= 20 || avg == null -> Status.crit; avg >= 200 -> Status.crit; avg >= 80 || res.lossPct > 0 -> Status.warn; else -> Status.ok }
                val hist = g.db.metrics().since(r.id, "ping:$safe", System.currentTimeMillis() - 3_600_000L).takeLast(19).map { it.value.toInt() }
                avg?.let { g.db.metrics().insert(MetricSampleEntity(routerId = r.id, metric = "ping:$safe", t = System.currentTimeMillis(), value = it)) }
                LatencyRow(safe, avg?.let { if (it < 10) "%.1f".format(Fmt.ID, it) else "%.0f".format(it) } ?: "–", res.lossPct, st, hist + listOfNotNull(avg?.toInt()))
            } catch (e: RouterError) {
                LatencyRow(safe, "–", 100, Status.off)
            }
        }
        return LatencyList(tr(R.string.s_ping_dari_f5bff, r.name), rows, src("/ping · router"))
    }

    // ---------------- netwatch_status ----------------

    suspend fun netwatch(): HostList {
        val r = active() ?: return HostList(error = tr(R.string.s_belum_ada_router_acb9f))
        return try {
            val rows = g.repo.netwatch(r.id).filter { !it.disabled }.map { n ->
                // Kode status netwatch mentah (0x4) belum dipetakan di Wimb0x → tidak ditebak (PRD §0.6).
                HostRow(n.host ?: "?", Status.off, n.status?.let { "kode $it" } ?: "", listOfNotNull(n.comment, tr(R.string.s_status_belum_dipetakan_70508)).joinToString(" · "))
            }
            HostList(tr(R.string.s_netwatch_36794), rows, src("/tool netwatch"))
        } catch (e: RouterError) {
            HostList(tr(R.string.s_netwatch_36794), emptyList(), "", e.userText)
        }
    }

    // ---------------- traffic_trend ----------------

    suspend fun trend(metric: String, minutes: Int): TrendInfo {
        val r = active() ?: return TrendInfo(tr(R.string.s_tren_16297))
        val m = metric.lowercase().ifBlank { "wan_rx" }
        val since = System.currentTimeMillis() - minutes.coerceIn(5, 1440) * 60_000L
        val pts = g.db.metrics().since(r.id, m, since)
        val step = (pts.size / 120 + 1)
        val sampled = pts.filterIndexed { i, _ -> i % step == 0 }
        val (unit, conv, title) = when (m) {
            "wan_rx" -> Triple("Mbps", { v: Double -> v / 1e6 }, tr(R.string.s_wan_download_c0b77))
            "wan_tx" -> Triple("Mbps", { v: Double -> v / 1e6 }, tr(R.string.s_wan_upload_9466d))
            "cpu" -> Triple("%", { v: Double -> v }, "CPU")
            "ppp_active" -> Triple("client", { v: Double -> v }, tr(R.string.s_client_aktif_974ca))
            else -> Triple("", { v: Double -> v }, m)
        }
        val threshold = when (m) {
            "cpu" -> 85.0
            "wan_rx" -> r.wanCapacityMbps?.let { it * 0.9 }
            else -> null
        }
        return TrendInfo("$title · ${Fmt.minutes(minutes)}", unit, sampled.map { Point(Fmt.hm(it.t), conv(it.value)) }, threshold, tr(R.string.s_riwayat_lokal_2f2cf))
    }

    // ---------------- monitor ----------------

    suspend fun monitorStatus(): MonitorInfo {
        val r = active() ?: return MonitorInfo()
        val run = g.db.monitor().running(r.id)
        val reports = g.db.monitor().reports(r.id, 3).map { TrafficRow(it.title, Fmt.dayHm(it.startedAt), 0, Status.normal, it.status) }
        if (run == null) return MonitorInfo(false, reports = reports)
        val last = g.db.monitor().lastSample(run.id)
        val pct = (((System.currentTimeMillis() - run.startedAt) * 100) / (run.endsAt - run.startedAt).coerceAtLeast(1)).toInt().coerceIn(0, 100)
        val left = ((run.endsAt - System.currentTimeMillis()) / 60_000).toInt().coerceAtLeast(0)
        val metrics = listOfNotNull(
            last?.wanRx?.let { Fmt.bpsParts(it).let { (v, u) -> Stat(tr(R.string.s_wan_cd2b0), v, u) } },
            last?.cpu?.let { Stat("CPU", "$it", "%") },
            last?.pppActive?.let { Stat(tr(R.string.s_online_c3e83), Fmt.int(it), "") },
        )
        return MonitorInfo(true, run.id, run.title, pct, "sisa ${Fmt.minutes(left)}", metrics, reports)
    }

    suspend fun monitorReport(runId: String): ReportInfo {
        val r = active() ?: return ReportInfo()
        val run = if (runId.isNotBlank()) g.db.monitor().run(runId) else g.db.monitor().reports(r.id, 1).firstOrNull()
        val rep = run?.reportJson?.let { runCatching { g.json.decodeFromString(Report.serializer(), it) }.getOrNull() } ?: return ReportInfo()
        return ReportBuilder.toInfo(rep)
    }

    // ---------------- brief ----------------

    suspend fun brief(routerId: String? = null): BriefInfo {
        val r = (routerId?.let { g.db.routers().get(it) } ?: active()) ?: return BriefInfo()
        val now = System.currentTimeMillis()
        val since = (r.lastOpenedAt ?: (now - 86_400_000L)).coerceAtLeast(now - 7 * 86_400_000L)
        val events = mutableListOf<BriefEvent>()
        g.db.metrics().peak(r.id, "wan_rx", since)?.let { p -> events += BriefEvent(Fmt.hm(p.t), Status.normal, tr(R.string.s_puncak_wan_cab78, Fmt.bps(p.value.toLong())), tr(R.string.s_tren_wan_hari_ini_c28c6)) }
        g.db.metrics().peak(r.id, "cpu", since)?.let { p ->
            if (p.value >= 85) events += BriefEvent(Fmt.hm(p.t), if (p.value >= 90) Status.crit else Status.warn, tr(R.string.s_cpu_sempat_32bf8, p.value.toInt()), tr(R.string.s_gimana_kondisi_router_09a50))
        }
        val rows = g.db.logs().since(r.id, since).map { LogRow(it.time, it.topics, it.message) }
        LogAnalyzer.findings(rows, null, (now - since) / 3_600_000.0).take(4).forEach { f ->
            val t = rows.filter { row -> f.evidence.any { it == row.message } }.maxOfOrNull { it.time } ?: now
            events += BriefEvent(
                Fmt.hm(t), f.severity, f.summary,
                when (f.pattern) { "brute_force" -> tr(R.string.s_log_dari_91d6a, f.key); "ppp_flap", "ppp_auth_fail" -> tr(R.string.s_diagnosa_a31f7, f.key); else -> tr(R.string.s_ada_yang_aneh_di_log_0d859) },
            )
        }
        val disc = rows.count { LogAnalyzer.Patterns.pppDisconnect.containsMatchIn(it.message) }
        if (disc > 0) events += BriefEvent(Fmt.hm(now), if (disc > 50) Status.warn else Status.normal, tr(R.string.s_sesi_putus_tercatat_fa777, Fmt.int(disc)), tr(R.string.s_siapa_yang_putus_sambung_a1ea1))
        val sorted = events.sortedBy { when (it.status) { Status.crit -> 0; Status.warn -> 1; else -> 2 } }.take(5)
        val list = if (sorted.none { it.status == Status.crit || it.status == Status.warn }) {
            listOf(BriefEvent(Fmt.hm(now), Status.ok, tr(R.string.s_semua_aman_sejak_19486, Fmt.hm(since)) + (sorted.firstOrNull()?.let { ". ${it.text}." } ?: "."), "")) + sorted.drop(1)
        } else sorted
        return BriefInfo(tr(R.string.s_sejak_63f5d, if (now - since > 12 * 3_600_000L) Fmt.dayHm(since) else Fmt.hm(since)), r.name, list)
            .also { recentBrief[r.id] = since to Recent(now, r.id, it) }
    }

    // ---------------- plan_action ----------------

    suspend fun plan(kind: ActionKind, client: String, limit: String, duration: String): ProposalInfo {
        val r = active() ?: return ProposalInfo(ok = false, error = tr(R.string.s_belum_ada_router_acb9f))
        return g.planner.plan(r.id, kind, client, limit, duration)
    }

    /** Untuk layar "Tanya" kosong: chip saran hidup dari kondisi router (PRD §24.2.1). */
    suspend fun liveSuggestions(): List<String> {
        val r = active() ?: return listOf(tr(R.string.s_tambah_router_c00b3))
        val out = mutableListOf<String>()
        withTimeoutOrNull(4_000) {
            runCatching {
                val top = topClients(1, Direction.download).rows.firstOrNull()
                if (top != null && top.pct >= 90) out += tr(R.string.s_batasi_50923, top.name)
            }
        }
        if (g.db.monitor().reports(r.id, 1).firstOrNull()?.let { System.currentTimeMillis() - (it.finishedAt ?: 0) < 6 * 3_600_000L } == true) out += tr(R.string.s_lihat_laporan_tadi_cc36a)
        val disc = g.db.logs().since(r.id, System.currentTimeMillis() - 3_600_000L).count { LogAnalyzer.Patterns.pppDisconnect.containsMatchIn(it.message) }
        if (disc >= 10) out += tr(R.string.s_siapa_yang_putus_sambung_a1ea1)
        val defaults = listOf(tr(R.string.s_gimana_kondisi_router_09a50), tr(R.string.s_siapa_paling_boros_bdab0), tr(R.string.s_cek_latensi_ke_target_saya_ba68b), tr(R.string.s_ada_yang_aneh_di_log_0d859), tr(R.string.s_cek_client_b5148))
        return (out + defaults).distinct().take(5)
    }

    /** Ambil beberapa tool sekaligus (coalesce per router). */
    suspend fun warmUp() = coroutineScope { listOf(async { runCatching { overview() } }).awaitAll() }

    companion object {
        /** Batas satu target ping di terminal (exec = batas - 2 dtk). */
        const val PING_TARGET_MS = 5_000L
    }
}
