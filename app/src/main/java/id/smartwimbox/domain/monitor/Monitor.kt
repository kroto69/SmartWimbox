package id.smartwimbox.domain.monitor

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import id.smartwimbox.data.db.MonitorDao
import id.smartwimbox.data.db.MonitorRunEntity
import id.smartwimbox.data.db.MonitorSampleEntity
import id.smartwimbox.data.db.MetricDao
import id.smartwimbox.data.db.MetricSampleEntity
import id.smartwimbox.data.router.RateCalculator
import id.smartwimbox.data.router.RouterCreds
import id.smartwimbox.domain.Fmt
import id.smartwimbox.ui.components.ReportInfo
import id.smartwimbox.ui.components.Stat
import id.smartwimbox.ui.components.TrafficRow
import id.smartwimbox.ui.theme.Status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tik.foundation.winbox.WinboxPaths
import tik.foundation.winbox.WinboxSession
import tik.foundation.winbox.getAllRows
import tik.foundation.winbox.getPppActive
import tik.foundation.winbox.getSystemInfo
import tik.foundation.winbox.parseInterfaceRow
import tik.foundation.winbox.parsePppSessionRow
import kotlin.coroutines.coroutineContext

@Serializable
data class SampleExtra(val gone: List<String> = emptyList(), val came: List<String> = emptyList(), val top: List<TopEntry> = emptyList())

@Serializable
data class TopEntry(val name: String, val downBps: Long)

@Serializable
data class Report(
    val runId: String,
    val title: String,
    val startedAt: Long,
    val endedAt: Long,
    val samples: Int,
    val cpuAvg: Double? = null,
    val cpuPeak: Int? = null,
    val cpuPeakAt: Long? = null,
    val wanRxAvg: Long? = null,
    val wanRxPeak: Long? = null,
    val wanRxPeakAt: Long? = null,
    val wanTxPeak: Long? = null,
    val pppMin: Int? = null,
    val pppMax: Int? = null,
    val disconnects: Int = 0,
    val topFlapping: List<Pair2> = emptyList(),
    val topTraffic: List<TopEntry> = emptyList(),
    val gapSec: Long = 0,
    val stoppedEarly: Boolean = false,
)

@Serializable
data class Pair2(val name: String, val count: Int)

/** Laporan disusun deterministik di Kotlin (PRD §10.4), tanpa LLM. */
object ReportBuilder {
    fun build(run: MonitorRunEntity, samples: List<MonitorSampleEntity>, json: Json, stoppedEarly: Boolean = false): Report {
        val ok = samples.filter { it.ok }
        val cpu = ok.mapNotNull { s -> s.cpu?.let { s.t to it } }
        val rx = ok.mapNotNull { s -> s.wanRx?.let { s.t to it } }
        val tx = ok.mapNotNull { s -> s.wanTx?.let { s.t to it } }
        val ppp = ok.mapNotNull { it.pppActive }
        val extras = samples.mapNotNull { s -> s.extraJson?.let { runCatching { json.decodeFromString(SampleExtra.serializer(), it) }.getOrNull() } }
        val gone = extras.flatMap { it.gone }
        val flap = gone.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(5).map { Pair2(it.key, it.value) }
        val top = extras.flatMap { it.top }.groupBy { it.name }.map { (n, l) -> TopEntry(n, l.maxOf { it.downBps }) }.sortedByDescending { it.downBps }.take(5)
        // Celah data: sampel gagal × interval.
        val gap = samples.count { !it.ok } * run.intervalSec.toLong()
        return Report(
            run.id, run.title, run.startedAt, samples.lastOrNull()?.t ?: run.startedAt, samples.size,
            cpuAvg = cpu.takeIf { it.isNotEmpty() }?.map { it.second }?.average(),
            cpuPeak = cpu.maxByOrNull { it.second }?.second, cpuPeakAt = cpu.maxByOrNull { it.second }?.first,
            wanRxAvg = rx.takeIf { it.isNotEmpty() }?.map { it.second }?.average()?.toLong(),
            wanRxPeak = rx.maxByOrNull { it.second }?.second, wanRxPeakAt = rx.maxByOrNull { it.second }?.first,
            wanTxPeak = tx.maxOfOrNull { it.second },
            pppMin = ppp.minOrNull(), pppMax = ppp.maxOrNull(),
            disconnects = gone.size, topFlapping = flap, topTraffic = top, gapSec = gap, stoppedEarly = stoppedEarly,
        )
    }

    fun toInfo(r: Report): ReportInfo {
        val highlights = buildList {
            r.wanRxPeak?.let { add(tr(R.string.s_puncak_wan_cab78, Fmt.bps(it)) + (r.wanRxPeakAt?.let { t -> " pukul ${Fmt.hm(t)}" } ?: "") + ".") }
            r.cpuPeak?.let { add(tr(R.string.s_cpu_rata_rata_puncak_0c1d4, "%.0f".format(r.cpuAvg ?: 0.0), it) + (r.cpuPeakAt?.let { t -> " pukul ${Fmt.hm(t)}" } ?: "") + ".") }
            if (r.pppMin != null && r.pppMax != null) add(tr(R.string.s_client_aktif_0c7af, Fmt.int(r.pppMin), Fmt.int(r.pppMax)))
            add(if (r.disconnects == 0) tr(R.string.s_tidak_ada_sesi_putus_41c2d) else tr(R.string.s_sesi_putus_dfc4a, Fmt.int(r.disconnects)) + (r.topFlapping.firstOrNull()?.let { tr(R.string.s_terbanyak_44424, it.name, it.count) } ?: "."))
            if (r.gapSec > 0) add(tr(R.string.s_data_bolong_karena_router_tidak_4b14f, Fmt.minutes((r.gapSec / 60).toInt().coerceAtLeast(1))))
            if (r.stoppedEarly) add(tr(R.string.s_dihentikan_sebelum_waktunya_f71e4))
        }
        val stats = listOfNotNull(
            r.wanRxPeak?.let { Fmt.bpsParts(it).let { (v, u) -> Stat(tr(R.string.s_wan_puncak_41d22), v, u) } },
            r.cpuPeak?.let { Stat(tr(R.string.s_cpu_puncak_8bde2), "$it", "%", Fmt.pctStatus(it)) },
            Stat(tr(R.string.s_putus_9e2db), Fmt.int(r.disconnects), "sesi", if (r.disconnects > 0) Status.warn else Status.ok),
            r.pppMax?.let { Stat(tr(R.string.s_client_maks_e6ae9), Fmt.int(it), "") },
            Stat(tr(R.string.s_sampel_3e6b9), Fmt.int(r.samples), ""),
            Stat(tr(R.string.s_celah_d8c75), if (r.gapSec == 0L) "0" else Fmt.int(r.gapSec / 60), "mnt", if (r.gapSec > 0) Status.warn else Status.ok),
        )
        val top = if (r.topFlapping.isNotEmpty()) r.topFlapping.map { TrafficRow(it.name, "${it.count}×", (it.count * 10).coerceAtMost(100), if (it.count >= 5) Status.warn else Status.normal, "putus") }
        else r.topTraffic.map { TrafficRow(it.name, Fmt.bps(it.downBps), 0, Status.normal, "puncak") }
        return ReportInfo(true, r.runId, r.title, "${Fmt.dayHm(r.startedAt)}–${Fmt.hm(r.endedAt)}", highlights, stats, top)
    }
}

/**
 * Sampling monitor (PRD §10). Memakai sesi WinBox SENDIRI (bukan SessionPool), supaya ganti router
 * di app tidak mengganggu monitor (PRD §23.1, §25.1). Router putus → backoff 5, 10, 20, maks 60 dtk; sampel gagal = celah.
 */
class MonitorEngine(
    private val dao: MonitorDao,
    private val metrics: MetricDao,
    private val json: Json,
) {
    data class Live(val cpu: Int?, val wanRx: Long?, val wanTx: Long?, val ppp: Int?, val ok: Boolean)

    /**
     * Monitoring aktif (Bagian 2.6): HANYA membaca, sesi sendiri, interval [MonitorRunEntity.intervalSec] (15–30 dtk).
     * Hanya metrik terpilih yang dibaca (daftar PPP aktif tidak dibaca bila "Sesi PPP" tidak dipilih). Sampel digabung
     * per menit ([MinuteAggregator]); peringatan ambang lewat [onAlert] dengan debounce ([MonitorAlerts]).
     * [ping] = rata-rata RTT ke target dari router (null bila tidak dipilih/gagal).
     */
    suspend fun run(
        run: MonitorRunEntity,
        creds: RouterCreds,
        wan: String?,
        selected: Set<String> = MonitorMetrics.DEFAULT,
        ping: (suspend () -> Double?)? = null,
        alerts: MonitorAlerts = MonitorAlerts(),
        onAlert: suspend (MonitorAlerts.Alert) -> Unit = {},
        onSample: suspend (Live, Int) -> Unit,
    ) {
        var session: WinboxSession? = null
        val rates = RateCalculator(maxGapMs = (run.intervalSec * 3_000L).coerceAtLeast(60_000))
        val agg = MinuteAggregator(run.id, json)
        var prevNames: Set<String>? = null
        var backoff = 5_000L
        var n = 0
        val wantPpp = MonitorMetrics.PPP in selected
        val wantWan = MonitorMetrics.WAN in selected || wantPpp
        suspend fun store(row: MonitorSampleEntity?) {
            row ?: return
            dao.insertSample(row)
            this@MonitorEngine.metrics.insertAllAgg(row, agg.lastPingAvg, run.routerId)
        }
        try {
            while (coroutineContext.isActive && System.currentTimeMillis() < run.endsAt) {
                val t = System.currentTimeMillis()
                var pingMs: Double? = null
                val live = try {
                    val s = session ?: withContext(Dispatchers.IO) {
                        runInterruptible { WinboxSession(creds.host, creds.port, 5000, 10_000).apply { connect(); login(creds.username, creds.password) } }
                    }.also { session = it }
                    val sample = withContext(Dispatchers.IO) {
                        runInterruptible {
                            val sys = s.getSystemInfo()
                            val names = if (wantPpp) s.getPppActive().map { it.name }.toSet() else null
                            val rows = if (wantWan) s.getAllRows(WinboxPaths.INTERFACE, withStats = true) else emptyList()
                            Triple(sys, names, rows)
                        }
                    }
                    val (sys, names, rows) = sample
                    val snap = rates.apply(run.routerId, t, rows.mapNotNull { parseInterfaceRow(it) }, rows.mapNotNull { parsePppSessionRow(it) })
                    val wanIf = snap.ifaces.firstOrNull { it.info.name == wan }
                        ?: snap.ifaces.filter { it.info.running == true }.maxByOrNull { it.info.rxBytes ?: 0 }
                    val gone = if (names != null) prevNames?.let { it - names } ?: emptySet() else emptySet()
                    val came = if (names != null) prevNames?.let { names - it } ?: emptySet() else emptySet()
                    if (names != null) prevNames = names
                    val top = if (n % 5 == 0) snap.sessions.filter { it.downBps != null }.sortedByDescending { it.downBps }.take(5).map { TopEntry(it.session.username, it.downBps!!) } else emptyList()
                    pingMs = if (MonitorMetrics.LATENCY in selected) runCatching { ping?.invoke() }.getOrNull() else null
                    val cpu = sys.cpuLoad
                    store(agg.add(MinuteAggregator.In(t, true, cpu, wanIf?.rxBps, wanIf?.txBps, names?.size ?: snap.sessions.size.takeIf { wantWan && !wantPpp }, gone, came, top, pingMs)))
                    backoff = 5_000L
                    Live(cpu, wanIf?.rxBps, wanIf?.txBps, names?.size, true)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    runCatching { session?.close() }
                    session = null
                    store(agg.add(MinuteAggregator.In(t, false, null, null, null, null)))
                    Live(null, null, null, null, false)
                }
                alerts.check(t, live.ok, live.cpu.takeIf { MonitorMetrics.CPU in selected }, pingMs, live.ppp, run.title.removePrefix("Pantau ").substringBefore(' ')).forEach { onAlert(it) }
                n++
                onSample(live, n)
                val wait = if (live.ok) run.intervalSec * 1000L else backoff.also { backoff = (backoff * 2).coerceAtMost(60_000) }
                delay(wait.coerceAtMost((run.endsAt - System.currentTimeMillis()).coerceAtLeast(0)))
            }
        } finally {
            withContext(kotlinx.coroutines.NonCancellable) { runCatching { store(agg.flush()) } }
            runCatching { session?.close() }
        }
    }

    /** Agregat menit → metric_samples (tren & laporan Riwayat). */
    private suspend fun MetricDao.insertAllAgg(row: MonitorSampleEntity, pingAvg: Double?, routerId: String) {
        insertAll(listOfNotNull(
            row.cpu?.let { MetricSampleEntity(routerId = routerId, metric = "cpu", t = row.t, value = it.toDouble()) },
            row.wanRx?.let { MetricSampleEntity(routerId = routerId, metric = "wan_rx", t = row.t, value = it.toDouble()) },
            row.wanTx?.let { MetricSampleEntity(routerId = routerId, metric = "wan_tx", t = row.t, value = it.toDouble()) },
            row.pppActive?.let { MetricSampleEntity(routerId = routerId, metric = "ppp_active", t = row.t, value = it.toDouble()) },
            pingAvg?.let { MetricSampleEntity(routerId = routerId, metric = "ping:monitor", t = row.t, value = it) },
        ))
    }
}

/** Metrik yang bisa dipilih untuk Monitoring aktif (Bagian 2.6). */
object MonitorMetrics {
    const val LATENCY = "latency"
    const val WAN = "wan"
    const val CPU = "cpu"
    const val PPP = "ppp"
    val ALL = listOf(LATENCY, WAN, CPU, PPP)
    val DEFAULT = setOf(WAN, CPU, PPP)
    fun label(m: String) = when (m) { LATENCY -> tr(R.string.s_latensi_target_4e827); WAN -> tr(R.string.s_trafik_wan_c4c14); CPU -> "CPU"; PPP -> tr(R.string.s_sesi_ppp_0287c); else -> m }

    /** "sampai dihentikan" dibatasi 7 hari supaya service tidak hidup selamanya tanpa disadari. */
    const val UNTIL_STOPPED_MIN = 7 * 24 * 60
    /** Pilihan durasi (menit); null = sampai dihentikan. */
    val DURATIONS: List<Int?> = listOf(15, 60, 120, 360, null)

    /** Interval sampel: 15 dtk untuk pantauan pendek, 30 dtk selebihnya (Bagian 2.6: 15–30 dtk). */
    fun intervalSec(minutes: Int?): Int = if (minutes != null && minutes <= 15) 15 else 30

    /** Kata di chat → metrik ("pantau trafik 1 jam" → WAN). Kosong = bawaan. */
    fun fromWords(words: List<String>): Set<String> = buildSet {
        if (words.any { it in setOf("trafik", "traffic", "wan", "bandwidth", "internet") }) add(WAN)
        if (words.any { it in setOf("cpu", "beban", "load") }) add(CPU)
        if (words.any { it in setOf("ping", "latensi", "latency") }) add(LATENCY)
        if (words.any { it in setOf("ppp", "pppoe", "client", "klien", "sesi", "pelanggan") }) add(PPP)
    }
}

/**
 * Agregat per menit (Bagian 2.6): sampel 15/30 dtk digabung jadi satu baris Room per menit (rata-rata CPU/WAN/ping,
 * maksimum PPP, gabungan putus/sambung). Murni supaya bisa diuji.
 */
class MinuteAggregator(private val runId: String, private val json: Json) {
    private var minute = -1L
    private val cpu = mutableListOf<Int>(); private val rx = mutableListOf<Long>(); private val tx = mutableListOf<Long>()
    private var ppp: Int? = null; private var okAny = false; private var n = 0
    private val gone = LinkedHashSet<String>(); private val came = LinkedHashSet<String>(); private var top: List<TopEntry> = emptyList()
    private val ping = mutableListOf<Double>()

    data class In(val t: Long, val ok: Boolean, val cpu: Int?, val wanRx: Long?, val wanTx: Long?, val ppp: Int?, val gone: Collection<String> = emptyList(), val came: Collection<String> = emptyList(), val top: List<TopEntry> = emptyList(), val pingMs: Double? = null)

    /** Tambah sampel; mengembalikan baris menit SEBELUMNYA bila menit berganti. */
    fun add(s: In): MonitorSampleEntity? {
        val m = s.t / 60_000
        val out = if (minute >= 0 && m != minute) flush() else null
        minute = m
        n++; okAny = okAny || s.ok
        s.cpu?.let { cpu += it }; s.wanRx?.let { rx += it }; s.wanTx?.let { tx += it }; s.pingMs?.let { ping += it }
        s.ppp?.let { ppp = maxOf(ppp ?: 0, it) }
        gone += s.gone; came += s.came
        if (s.top.isNotEmpty()) top = s.top
        return out
    }

    /** Baris menit berjalan (dipanggil juga saat pantauan selesai). */
    fun flush(): MonitorSampleEntity? {
        if (n == 0) return null
        val row = MonitorSampleEntity(
            runId = runId, t = minute * 60_000, ok = okAny,
            cpu = cpu.takeIf { it.isNotEmpty() }?.average()?.toInt(),
            wanRx = rx.takeIf { it.isNotEmpty() }?.average()?.toLong(),
            wanTx = tx.takeIf { it.isNotEmpty() }?.average()?.toLong(),
            pppActive = ppp,
            extraJson = json.encodeToString(SampleExtra.serializer(), SampleExtra(gone.toList(), came.toList(), top)),
        )
        lastPingAvg = ping.takeIf { it.isNotEmpty() }?.average()
        cpu.clear(); rx.clear(); tx.clear(); ping.clear(); gone.clear(); came.clear(); top = emptyList(); ppp = null; okAny = false; n = 0
        return row
    }

    /** Rata-rata ping menit yang baru di-flush (disimpan ke metric_samples). */
    var lastPingAvg: Double? = null; private set
}

/**
 * Peringatan Monitoring (Bagian 2.6): ambang lokal, harus terlewati [confirmSamples] sampel berturut-turut
 * (debounce), lalu jeda [cooldownMs] per jenis supaya tidak spam. Kembali normal juga dilaporkan sekali.
 */
class MonitorAlerts(
    private val cpuCrit: Int = 90,
    private val pingCritMs: Double = 150.0,
    private val pppDropPct: Int = 20,
    private val confirmSamples: Int = 2,
    private val cooldownMs: Long = 15 * 60_000L,
) {
    data class Alert(val kind: String, val text: String, val recovered: Boolean = false)
    private val streak = HashMap<String, Int>()
    private val firing = HashMap<String, Boolean>()
    private val lastAt = HashMap<String, Long>()
    private var pppBase: Int? = null

    fun check(now: Long, ok: Boolean, cpu: Int?, pingMs: Double?, ppp: Int?, routerName: String): List<Alert> {
        val out = mutableListOf<Alert>()
        fun eval(kind: String, breach: Boolean, text: String, okText: String) {
            val s = if (breach) (streak[kind] ?: 0) + 1 else 0
            streak[kind] = s
            val on = firing[kind] == true
            if (!on && s >= confirmSamples && now - (lastAt[kind] ?: Long.MIN_VALUE / 2) >= cooldownMs) {
                firing[kind] = true; lastAt[kind] = now; out += Alert(kind, text)
            } else if (on && !breach) {
                firing[kind] = false; out += Alert(kind, okText, recovered = true)
            }
        }
        eval("down", !ok, tr(R.string.s_tidak_terjangkau_eb773, routerName), tr(R.string.s_terjangkau_lagi_907cb, routerName))
        if (cpu != null) eval("cpu", cpu >= cpuCrit, "$routerName: CPU $cpu%.", "$routerName: CPU kembali normal ($cpu%).")
        if (pingMs != null) eval("ping", pingMs >= pingCritMs, "$routerName: latensi ${pingMs.toInt()} ms.", "$routerName: latensi normal (${pingMs.toInt()} ms).")
        if (ppp != null) {
            val base = pppBase
            if (base == null || ppp > base) pppBase = ppp
            val drop = base != null && base >= 10 && ppp < base * (100 - pppDropPct) / 100
            eval("ppp", drop, "$routerName: sesi PPP turun ke $ppp (sebelumnya $base).", "$routerName: sesi PPP pulih ($ppp).")
            if (!drop && base != null && ppp < base) pppBase = maxOf(ppp, base * 9 / 10)
        }
        return out
    }
}
