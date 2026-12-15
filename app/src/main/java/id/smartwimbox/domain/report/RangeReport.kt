package id.smartwimbox.domain.report

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import id.smartwimbox.AppGraph
import id.smartwimbox.domain.logs.LogAnalyzer
import id.smartwimbox.domain.logs.LogRow
import id.smartwimbox.ui.theme.Status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Ringkasan satu rentang (2 jam / 24 jam / 7 hari) dari sampel metrik yang SUDAH tersimpan di HP
 * (metric_samples, ditulis oleh router_overview dan pantauan). Tidak membaca router dan tidak memakai LLM.
 * Nilai null = tidak ada sampel untuk metrik itu; UI menampilkan "–" tanpa meter.
 */
data class RangeSummary(
    val hours: Int,
    val from: Long,
    val to: Long,
    val samples: Int,
    val firstT: Long?,
    val lastT: Long?,
    val cpuAvg: Double?,
    val cpuMax: Double?,
    val wanPeakBps: Double?,
    val wanPeakAt: Long?,
    val clientsMax: Double?,
    val pingAvgMs: Double?,
    val wanCapacityMbps: Int? = null,
) {
    val cpuStatus: Status get() = when {
        cpuAvg == null -> Status.off
        cpuAvg >= 90 -> Status.crit
        cpuAvg >= 75 || (cpuMax ?: 0.0) >= 95 -> Status.warn
        else -> Status.ok
    }
    val pingStatus: Status get() = when {
        pingAvgMs == null -> Status.off
        pingAvgMs >= 300 -> Status.crit
        pingAvgMs >= 150 -> Status.warn
        else -> Status.ok
    }
    /** Persen puncak WAN terhadap kapasitas; null bila kapasitas tidak diatur (meter disembunyikan). */
    val wanPct: Int? get() = if (wanPeakBps != null && wanCapacityMbps != null && wanCapacityMbps > 0)
        (wanPeakBps * 100 / (wanCapacityMbps * 1_000_000.0)).toInt().coerceIn(0, 100) else null
    val wanStatus: Status get() = when {
        wanPeakBps == null -> Status.off
        (wanPct ?: 0) >= 90 -> Status.warn
        else -> Status.ok
    }
    val status: Status get() = when {
        samples == 0 -> Status.off
        listOf(cpuStatus, pingStatus, wanStatus).any { it == Status.crit } -> Status.crit
        listOf(cpuStatus, pingStatus, wanStatus).any { it == Status.warn } -> Status.warn
        else -> Status.ok
    }
    /** Alasan singkat untuk status (urut dari yang terburuk). */
    val reasons: List<Pair<Status, String>> get() = buildList {
        if (cpuStatus == Status.crit || cpuStatus == Status.warn) add(cpuStatus to tr(R.string.s_cpu_rata_rata_puncak_36833, cpuAvg!!.toInt(), cpuMax?.toInt() ?: "–"))
        if (pingStatus == Status.crit || pingStatus == Status.warn) add(pingStatus to tr(R.string.s_ping_rata_rata_ms_1a458, pingAvgMs!!.toInt()))
        if (wanStatus == Status.warn) add(Status.warn to tr(R.string.s_puncak_wan_kapasitas_b6fcb, wanPct))
    }.sortedBy { if (it.first == Status.crit) 0 else 1 }

    val verdict: String get() = when (status) {
        Status.off -> tr(R.string.s_belum_ada_data_64302)
        Status.ok -> tr(R.string.s_stabil_9758a)
        Status.warn -> tr(R.string.s_perlu_dicek_d9421)
        Status.crit -> tr(R.string.s_ada_masalah_c668d)
        Status.normal -> tr(R.string.s_stabil_9758a)
    }

    companion object {
        val RANGES = listOf(2 to "2J", 24 to "24J", 168 to "7H")
        fun label(hours: Int) = RANGES.firstOrNull { it.first == hours }?.second ?: "${hours}J"
        fun spanText(hours: Int) = if (hours >= 48) "${hours / 24} hari" else "$hours jam"
    }
}

/** Pola log dalam rentang: template + jumlah + 3 baris terbaru (disaring). */
data class LogPattern(
    val template: String,
    val count: Int,
    val last: Long,
    val topics: String,
    val examples: List<Pair<Long, String>>,
)

class HistoryRepo(private val g: AppGraph) {

    suspend fun summary(routerId: String, hours: Int, now: Long = System.currentTimeMillis()): RangeSummary = withContext(Dispatchers.IO) {
        val m = g.db.metrics()
        val since = now - hours * 3_600_000L
        val peak = m.peak(routerId, "wan_rx", since)
        RangeSummary(
            hours = hours, from = since, to = now,
            samples = m.count(routerId, "cpu", since) + m.count(routerId, "ppp_active", since),
            firstT = m.firstT(routerId, since), lastT = m.lastT(routerId, since),
            cpuAvg = m.avg(routerId, "cpu", since), cpuMax = m.max(routerId, "cpu", since),
            wanPeakBps = peak?.value, wanPeakAt = peak?.t,
            clientsMax = m.max(routerId, "ppp_active", since),
            pingAvgMs = m.pingAvg(routerId, since),
            wanCapacityMbps = g.db.routers().get(routerId)?.wanCapacityMbps,
        )
    }

    suspend fun logPatterns(routerId: String, hours: Int, limit: Int = 6, now: Long = System.currentTimeMillis()): List<LogPattern> = withContext(Dispatchers.IO) {
        val since = now - hours * 3_600_000L
        val rows = g.db.logs().since(routerId, since, 20_000)
        val byTemplate = rows.groupBy { LogAnalyzer.template(it.message) }
        LogAnalyzer.clusters(rows.map { LogRow(it.time, it.topics, it.message) }, since, now).take(limit).map { c ->
            val list = byTemplate[c.template].orEmpty()
            LogPattern(
                template = c.template, count = c.count, last = c.last,
                topics = list.firstOrNull()?.topics.orEmpty(),
                examples = list.sortedByDescending { it.time }.take(3).map { r ->
                    r.time to (if (g.secretFilter.keepLogLine(r.message)) g.secretFilter.text(r.message) else tr(R.string.s_baris_disembunyikan_menyebut_password_39d63))
                },
            )
        }
    }
}
