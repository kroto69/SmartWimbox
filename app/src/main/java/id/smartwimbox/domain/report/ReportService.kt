package id.smartwimbox.domain.report

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import id.smartwimbox.AppGraph
import id.smartwimbox.data.db.RouterEntity
import id.smartwimbox.data.llm.LlmEvent
import id.smartwimbox.data.llm.LlmMessage
import id.smartwimbox.domain.Fmt
import id.smartwimbox.domain.monitor.Report
import id.smartwimbox.domain.monitor.ReportBuilder
import id.smartwimbox.ui.components.Stat
import id.smartwimbox.ui.theme.Status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.time.ZoneId

/**
 * Menyusun [ReportDoc] dari data LOKAL: Room (sampel monitor, metrik, log, overview tersimpan) dan keluaran
 * tool baca. Tidak memanggil LLM, jadi jalan tanpa API key dan saat offline. Hasil selalu lewat [ReportSanitizer].
 */
class ReportService(private val g: AppGraph) {

    class NoData(message: String) : Exception(message)

    private val zone: String get() = ZoneId.systemDefault().id

    suspend fun build(req: ReportRequest): ReportDoc = withContext(Dispatchers.IO) {
        val (doc, routerId) = when (req) {
            is ReportRequest.Monitor -> monitor(req.runId)
            ReportRequest.Brief -> brief()
            is ReportRequest.Diagnosis -> diagnosis(req.title)
            is ReportRequest.LogInsight -> logInsight(req.title)
            ReportRequest.Dashboard -> dashboard()
            is ReportRequest.Range -> range(req.hours)
        }
        ReportSanitizer.apply(doc, g.secretFilter)
    }

    private suspend fun router(id: String?): RouterEntity =
        (id?.let { g.db.routers().get(it) } ?: g.activeRouter()) ?: throw NoData(tr(R.string.s_belum_ada_router_acb9f))

    private fun stat(s: Stat) = ReportStat(s.label, s.value, s.unit, s.status)

    private fun worst(list: List<Status>): Status = when {
        Status.crit in list -> Status.crit
        Status.warn in list -> Status.warn
        list.isNotEmpty() && list.all { it == Status.off } -> Status.off
        else -> Status.ok
    }

    // ---------------- Monitor (MonitorCard / MonitorReport) ----------------

    private suspend fun monitor(runId: String): Pair<ReportDoc, String> {
        val run = (if (runId.isNotBlank()) g.db.monitor().run(runId) else null)
            ?: router(null).let { r -> g.db.monitor().running(r.id) ?: g.db.monitor().reports(r.id, 1).firstOrNull() }
            ?: throw NoData(tr(R.string.s_belum_ada_data_pantauan_26bb5))
        val r = router(run.routerId)
        val samples = g.db.monitor().samples(run.id)
        val rep: Report = run.reportJson?.let { runCatching { g.json.decodeFromString(Report.serializer(), it) }.getOrNull() }
            ?: ReportBuilder.build(run, samples, g.json, stoppedEarly = false)
        val info = ReportBuilder.toInfo(rep)
        val running = run.status == "running"
        val st = when {
            (rep.cpuPeak ?: 0) >= 90 -> Status.crit
            rep.disconnects > 0 || rep.gapSec > 0 || (rep.cpuPeak ?: 0) >= 75 -> Status.warn
            samples.none { it.ok } -> Status.off
            else -> Status.ok
        }
        val verdict = (if (running) tr(R.string.s_pantauan_masih_berjalan_55850) else "") + when (st) {
            Status.ok -> tr(R.string.s_tidak_ada_masalah_selama_pantauan_a4e76)
            Status.off -> tr(R.string.s_belum_ada_sampel_yang_berhasil_41943)
            else -> info.highlights.firstOrNull { "putus" in it || "CPU" in it || "bolong" in it } ?: "Ada yang perlu diperhatikan."
        }
        val sampleTable = ReportTable(
            tr(R.string.s_sampel_6e793, samples.size),
            listOf(tr(R.string.s_waktu_d546c), "CPU", tr(R.string.s_wan_cd2b0), tr(R.string.s_wan_84a5a), tr(R.string.s_online_c3e83)),
            samples.map { s ->
                listOf(ReportText.short(s.t, zone), s.cpu?.let { "$it%" } ?: "–", s.wanRx?.let { Fmt.bps(it) } ?: "–", s.wanTx?.let { Fmt.bps(it) } ?: "–", s.pppActive?.let { Fmt.int(it) } ?: "–")
            },
            samples.map { if (it.ok) Status.ok else Status.off },
            monoCols = setOf(0, 1, 2, 3, 4),
        )
        val tables = buildList {
            if (rep.topFlapping.isNotEmpty()) add(ReportTable(tr(R.string.s_paling_sering_putus_3f501), listOf(tr(R.string.s_client_1bdd7), tr(R.string.s_putus_9e2db)), rep.topFlapping.map { listOf(it.name, "${it.count}×") }, rep.topFlapping.map { if (it.count >= 5) Status.warn else Status.normal }, setOf(1)))
            if (rep.topTraffic.isNotEmpty()) add(ReportTable(tr(R.string.s_trafik_puncak_per_client_164de), listOf(tr(R.string.s_client_1bdd7), tr(R.string.s_download_puncak_08f5b)), rep.topTraffic.map { listOf(it.name, Fmt.bps(it.downBps)) }, monoCols = setOf(1)))
            add(sampleTable)
            logPatterns(r.id, run.startedAt, rep.endedAt)?.let(::add)
            changes(r.id, run.startedAt, rep.endedAt)?.let(::add)
        }
        val csv = ReportTable(
            "sampel", listOf("waktu", "sampel_ok", "cpu_pct", "wan_rx_bps", "wan_tx_bps", "client_aktif"),
            samples.map { s -> listOf(Fmt.iso(s.t), if (s.ok) "1" else "0", s.cpu?.toString() ?: "", s.wanRx?.toString() ?: "", s.wanTx?.toString() ?: "", s.pppActive?.toString() ?: "") },
        )
        return ReportDoc(
            ReportKind.monitor, run.title.ifBlank { tr(R.string.s_laporan_pantauan_9364a) }, r.name, r.lastVersion,
            "${ReportText.full(run.startedAt, zone)} – ${ReportText.full(rep.endedAt, zone)}" + if (running) " (berjalan)" else "",
            System.currentTimeMillis(), samples.lastOrNull { it.ok }?.t, zone,
            ReportLine(st, verdict), info.stats.map(::stat), info.highlights.map { ReportLine(Status.normal, it) },
            tables, csv,
            note = tr(R.string.s_interval_sampel_dtk_sampel_gagal_d33b0, run.intervalSec),
        ) to r.id
    }

    /** Pola log tersimpan dalam rentang (8 teratas, template tanpa IP/MAC/user). */
    private suspend fun logPatterns(routerId: String, from: Long, to: Long): ReportTable? {
        val rows = g.db.logs().since(routerId, from).filter { it.time <= to }.map { id.smartwimbox.domain.logs.LogRow(it.time, it.topics, it.message) }
        if (rows.isEmpty()) return null
        val cl = id.smartwimbox.domain.logs.LogAnalyzer.clusters(rows, from, to).take(8)
        return ReportTable(tr(R.string.s_pola_log_baris_3823f, Fmt.int(rows.size.toLong())), listOf(tr(R.string.s_pola_0ae02), tr(R.string.s_jumlah_755c9), tr(R.string.s_terakhir_298b5)),
            cl.map { listOf(it.template, Fmt.int(it.count.toLong()), ReportText.short(it.last, zone)) }, monoCols = setOf(1, 2))
    }

    private suspend fun changes(routerId: String, from: Long, to: Long): ReportTable? =
        ReportChanges.table(g.db.actions().between(routerId, from, to).map { ReportChanges.Row(it.createdAt, it.type, it.target, it.status, it.undoneAt != null, it.resultMessage) }, zone)

    // ---------------- Brief "sejak terakhir dibuka" ----------------

    private suspend fun brief(): Pair<ReportDoc, String> {
        val r = router(null)
        // Pakai brief yang terakhir ditampilkan (< 30 mnt) supaya laporan sama dengan kartu yang dilihat user;
        // "terakhir dibuka" bisa sudah bergeser sejak itu.
        val cached = g.tools.recentBrief[r.id]?.takeIf { System.currentTimeMillis() - it.second.at < 30 * 60_000L }
        val (since, rec) = cached ?: run { g.tools.brief(r.id); g.tools.recentBrief.getValue(r.id) }
        val b = rec.value
        val now = rec.at
        val st = worst(b.events.map { it.status })
        val fetched = listOfNotNull(g.db.metrics().latestT(r.id), g.db.logs().latest(r.id), r.lastSeenAt).maxOrNull()
        val table = ReportTable(
            tr(R.string.s_kejadian_8d274), listOf("Jam", tr(R.string.s_kejadian_8d274), tr(R.string.s_tindak_lanjut_0f846)),
            b.events.map { listOf(it.time, it.text, it.action) }, b.events.map { it.status }, setOf(0),
        )
        return ReportDoc(
            ReportKind.brief, tr(R.string.s_sejak_terakhir_dibuka_ef62d), r.name, r.lastVersion,
            "${ReportText.full(since, zone)} – ${ReportText.full(now, zone)}", now, fetched, zone,
            ReportLine(st, b.events.firstOrNull()?.text ?: tr(R.string.s_tidak_ada_kejadian_tercatat_f6cb4)), emptyList(),
            b.events.map { ReportLine(it.status, "${it.time} · ${it.text}") }, listOf(table),
            table.copy(title = "kejadian", columns = listOf("jam", "kejadian", "tindak_lanjut")),
            note = tr(R.string.s_disusun_dari_metrik_dan_log_44672),
        ) to r.id
    }

    // ---------------- DiagnosisChecklist ----------------

    private suspend fun diagnosis(title: String): Pair<ReportDoc, String> {
        val rec = g.tools.recentDiagnosis[title]
            ?: throw NoData(tr(R.string.s_hasil_diagnosa_ini_tidak_berasal_d179b))
        val r = router(rec.routerId)
        val d = rec.value
        val table = ReportTable(
            tr(R.string.s_pemeriksaan_ca340), listOf(tr(R.string.s_langkah_1565a), tr(R.string.s_hasil_c123e)),
            d.checks.map { listOf(it.label, it.detail) }, d.checks.map { it.status },
        )
        return ReportDoc(
            ReportKind.diagnosis, d.title, r.name, r.lastVersion, tr(R.string.s_saat_diperiksa_ecc21, ReportText.full(rec.at, zone)),
            System.currentTimeMillis(), rec.at.takeIf { d.checks.any { it.status != Status.off } }, zone,
            ReportLine(d.status, d.summary.ifBlank { d.title }), emptyList(),
            d.checks.map { ReportLine(it.status, "${it.label}: ${it.detail}".trimEnd(':', ' ')) }, listOf(table),
            table.copy(title = "pemeriksaan", columns = listOf("langkah", "hasil")),
            note = d.source.takeIf { it.isNotBlank() }?.let { tr(R.string.s_sumber_59942, it) } ?: "",
        ) to r.id
    }

    // ---------------- LogInsight ----------------

    private suspend fun logInsight(title: String): Pair<ReportDoc, String> {
        val rec = g.tools.recentLogInsight[title]
            ?: throw NoData(tr(R.string.s_pola_log_ini_tidak_berasal_c1654))
        val r = router(rec.routerId)
        val l = rec.value
        val table = ReportTable(
            tr(R.string.s_pola_0ae02), listOf(tr(R.string.s_pola_0ae02), tr(R.string.s_jumlah_755c9), tr(R.string.s_contoh_bbbaa)),
            l.groups.map { listOf(it.template, Fmt.int(it.count), it.example) }, l.groups.map { it.status }, setOf(1),
        )
        return ReportDoc(
            ReportKind.loginsight, l.title.ifBlank { tr(R.string.s_pola_log_bfa75) }, r.name, r.lastVersion, l.title.ifBlank { tr(R.string.s_log_tersimpan_93da1) },
            System.currentTimeMillis(), g.db.logs().latest(r.id), zone,
            ReportLine(l.status, l.summary.ifBlank { tr(R.string.s_tidak_ada_pola_menonjol_dee5c) }), emptyList(),
            l.groups.take(8).map { ReportLine(it.status, "${it.template} (${Fmt.int(it.count)}×)") }, listOf(table),
            ReportTable("pola", listOf("pola", "jumlah", "contoh"), l.groups.map { listOf(it.template, it.count.toString(), it.example) }, l.groups.map { it.status }),
            note = l.coverage,
        ) to r.id
    }

    // ---------------- Ringkasan dashboard (VerdictHero / router_overview) ----------------

    private suspend fun dashboard(): Pair<ReportDoc, String> {
        val r = router(null)
        // Overview tersimpan bila masih segar (< 2 mnt); kalau tidak, tool baca (yang jatuh ke cache saat offline).
        val fresh = r.lastOverviewAt?.let { System.currentTimeMillis() - it < 120_000 } == true
        val ov = (if (fresh) g.tools.cachedOverview(r) else null) ?: g.tools.overview(r.id)
        val r2 = g.db.routers().get(r.id) ?: r
        val table = ReportTable(
            tr(R.string.s_rincian_c9240), listOf(tr(R.string.s_data_e5e42), tr(R.string.s_nilai_74c54)),
            ov.facts.map { listOf(it.label, it.value) } + ov.stats.map { listOf(it.label, (it.value + " " + it.unit).trim()) },
            ov.facts.map { it.status } + ov.stats.map { it.status }, setOf(1),
        )
        return ReportDoc(
            ReportKind.dashboard, tr(R.string.s_ringkasan_1d23b, r.name), r.name, r2.lastVersion,
            r2.lastOverviewAt?.let { tr(R.string.s_kondisi_saat_ee5b0, ReportText.full(it, zone)) } ?: tr(R.string.s_belum_ada_kondisi_yang_tersimpan_e2b9b),
            System.currentTimeMillis(), r2.lastOverviewAt, zone,
            ReportLine(ov.status, ov.verdict), ov.stats.map(::stat),
            listOfNotNull(ov.summary.takeIf { it.isNotBlank() }?.let { ReportLine(Status.normal, it) }) + ov.facts.map { ReportLine(it.status, "${it.label}: ${it.value}") },
            listOf(table),
            ReportTable("ringkasan", listOf("data", "nilai"), table.rows, table.rowStatus),
            note = ov.error.takeIf { it.isNotBlank() } ?: "",
        ) to r.id
    }

    // ---------------- Laporan rentang (kartu Riwayat V4) ----------------

    private suspend fun range(hours: Int): Pair<ReportDoc, String> {
        val r = router(null)
        val now = System.currentTimeMillis()
        val s = g.history.summary(r.id, hours, now)
        if (s.samples == 0) throw NoData(tr(R.string.s_belum_ada_sampel_tersimpan_untuk_9c110, RangeSummary.spanText(hours)))
        val rows = g.db.metrics().rows(r.id, s.from)
        // Ringkasan per jam (PDF) dari sampel mentah; CSV = sampel mentah apa adanya.
        val hourly = rows.groupBy { it.t / 3_600_000L }.toSortedMap().map { (h, list) ->
            fun avg(m: String) = list.filter { it.metric == m }.map { it.value }.takeIf { it.isNotEmpty() }?.average()
            fun max(m: String) = list.filter { it.metric == m }.maxOfOrNull { it.value }
            val ping = list.filter { it.metric.startsWith("ping:") }.map { it.value }.takeIf { it.isNotEmpty() }?.average()
            listOf(
                ReportText.short(h * 3_600_000L, zone),
                avg("cpu")?.let { "${it.toInt()}%" } ?: "–",
                max("wan_rx")?.let { Fmt.bps(it.toLong()) } ?: "–",
                max("ppp_active")?.let { Fmt.int(it.toLong()) } ?: "–",
                ping?.let { "${it.toInt()} ms" } ?: "–",
            )
        }
        val stats = listOf(
            ReportStat(tr(R.string.s_cpu_rata_rata_616f4), s.cpuAvg?.let { "${it.toInt()}" } ?: "–", "%", s.cpuStatus),
            ReportStat(tr(R.string.s_cpu_puncak_8bde2), s.cpuMax?.let { "${it.toInt()}" } ?: "–", "%"),
            ReportStat(tr(R.string.s_puncak_wan_9beaa), s.wanPeakBps?.let { Fmt.bpsParts(it.toLong()).first } ?: "–", s.wanPeakBps?.let { Fmt.bpsParts(it.toLong()).second } ?: "", s.wanStatus),
            ReportStat(tr(R.string.s_client_maks_e6ae9), s.clientsMax?.let { Fmt.int(it.toLong()) } ?: "–", "client"),
            ReportStat(tr(R.string.s_ping_rata_rata_bcd9c), s.pingAvgMs?.let { "${it.toInt()}" } ?: "–", "ms", s.pingStatus),
        )
        val table = ReportTable(tr(R.string.s_per_jam_24776), listOf("Jam", tr(R.string.s_cpu_rata_3b45e), tr(R.string.s_puncak_wan_9beaa), tr(R.string.s_client_maks_e6ae9), tr(R.string.s_ping_rata_31f49)), hourly, monoCols = setOf(0, 1, 2, 3, 4))
        return ReportDoc(
            ReportKind.range, tr(R.string.s_laporan_31b05, RangeSummary.spanText(hours), r.name), r.name, r.lastVersion,
            "${ReportText.full(s.from, zone)} – ${ReportText.full(now, zone)}", now, s.lastT, zone,
            ReportLine(s.status, s.verdict + (s.reasons.takeIf { it.isNotEmpty() }?.joinToString(prefix = ": ") { it.second } ?: ".")),
            stats,
            s.reasons.map { ReportLine(it.first, it.second) },
            listOfNotNull(table, logPatterns(r.id, s.from, now), changes(r.id, s.from, now)),
            ReportTable("sampel", listOf("waktu", "metrik", "nilai"), rows.map { listOf(ReportText.short(it.t, zone), it.metric, it.value.toString()) }, monoCols = setOf(0, 2)),
            note = tr(R.string.s_disusun_dari_sampel_yang_tersimpan_b88e7, Fmt.int(s.samples.toLong())),
        ) to r.id
    }

    // ---------------- Ringkasan AI (opsional, atas permintaan) ----------------

    /**
     * Tambah bagian "Ringkasan AI". Yang dikirim ke model hanya isi laporan yang SUDAH disaring
     * ([doc] keluaran [build]); hasilnya disaring lagi. Gagal → laporan tetap jadi tanpa bagian ini.
     */
    suspend fun withAiSummary(doc: ReportDoc): ReportDoc {
        val client = g.llmClient() ?: throw NoData(tr(R.string.s_model_ai_belum_diatur_ab20d))
        val body = buildString {
            appendLine("${doc.title} · ${doc.router}")
            ReportText.header(doc).forEach { (k, v) -> appendLine("$k: $v") }
            doc.verdict?.let { appendLine(tr(R.string.s_vonis_ce958, ReportText.statusWord(it.status), it.text)) }
            doc.stats.forEach { appendLine("${it.label}: ${it.value} ${it.unit}".trim()) }
            doc.highlights.forEach { appendLine("- ${it.text}") }
            doc.tables.forEach { t -> appendLine(t.title + ": " + t.rows.take(30).joinToString(" | ") { it.joinToString(", ") }) }
        }.take(12_000)
        val system = tr(R.string.s_kamu_merangkum_laporan_jaringan_mikrotik_53aa0) +
            tr(R.string.s_gunakan_hanya_angka_yang_ada_13222)
        val sb = StringBuilder()
        withTimeout(60_000) {
            client.stream(system, listOf(LlmMessage("user", g.secretFilter.text(body))), 600).collect { ev -> if (ev is LlmEvent.Delta) sb.append(ev.text) }
        }
        val text = sb.toString().trim().ifBlank { throw NoData(tr(R.string.s_model_tidak_mengembalikan_ringkasan_48a06)) }
        return ReportSanitizer.apply(doc.copy(aiSummary = text), g.secretFilter)
    }
}
