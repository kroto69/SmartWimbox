package id.smartwimbox.data.router

import android.util.Log
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * Pencatat waktu per tahap akses router (docs/PERF-ROUTER.md). Hanya angka dan nama operasi:
 * TIDAK pernah isi data router, host, atau kredensial. Log ke logcat tag [TAG].
 *
 * Operasi yang dicatat:
 *  tcp_connect, login_ecsrp5 / login_md5 (md5 = termasuk tunggu EC-SRP5 3 dtk di library),
 *  first_request (identity, permintaan teringan setelah login), mutex_wait:<op>, hold:<op>,
 *  read:<reader> + parse:<reader> (dengan jumlah baris dan byte M2), reconnect.
 */
object RouterPerf {
    const val TAG = "SW_PERF"
    private const val KEEP = 300

    @Volatile var enabled = true
    @Volatile var logcat = true

    data class Stat(val op: String, val count: Int, val avgMs: Double, val p50Ms: Double, val p95Ms: Double, val maxMs: Double, val rows: Int?, val bytes: Long?) {
        val rowsPerSec: Double? get() = rows?.takeIf { avgMs > 0 }?.let { it * 1000.0 / avgMs }
    }

    private class Series { val ms = ArrayDeque<Double>(); var rows: Int? = null; var bytes: Long? = null }
    private val series = ConcurrentHashMap<String, Series>()
    private val connects = ConcurrentLinkedDeque<Pair<String, Long>>()

    fun now(): Long = System.nanoTime()
    fun msSince(t0: Long): Double = (System.nanoTime() - t0) / 1_000_000.0

    fun record(op: String, ms: Double, rows: Int? = null, bytes: Long? = null) {
        if (!enabled) return
        val s = series.getOrPut(op) { Series() }
        synchronized(s) {
            s.ms.addLast(ms); if (s.ms.size > KEEP) s.ms.removeFirst()
            if (rows != null) s.rows = rows
            if (bytes != null) s.bytes = bytes
        }
        if (logcat) runCatching {
            Log.i(TAG, buildString {
                append("op=").append(op).append(" ms=").append(String.format(Locale.ROOT, "%.1f", ms))
                rows?.let { append(" rows=").append(it) }
                bytes?.let { append(" bytes=").append(it) }
                if (rows != null && ms > 0) append(" rows_per_s=").append(String.format(Locale.ROOT, "%.0f", rows * 1000.0 / ms))
            })
        }
    }

    inline fun <T> time(op: String, rows: (T) -> Int? = { null }, block: () -> T): T {
        val t0 = now()
        val r = block()
        record(op, msSince(t0), rows(r))
        return r
    }

    /** Sambungan baru per router. Yang kedua dst. dalam proses yang sama = reconnect. */
    fun connected(routerId: String) {
        val first = connects.none { it.first == routerId }
        connects.addLast(routerId to System.currentTimeMillis())
        while (connects.size > 500) connects.pollFirst()
        if (!first) record("reconnect", 0.0)
    }

    /** Reconnect (bukan sambungan pertama) dalam 10 menit terakhir, semua router. */
    fun reconnectsLast10Min(): Int {
        val since = System.currentTimeMillis() - 10 * 60_000L
        val seen = HashSet<String>()
        var n = 0
        connects.forEach { (id, t) -> if (!seen.add(id) && t >= since) n++ }
        return n
    }

    fun snapshot(): List<Stat> = series.entries.map { (op, s) ->
        synchronized(s) {
            val sorted = s.ms.sorted()
            fun pct(p: Double) = if (sorted.isEmpty()) 0.0 else sorted[((sorted.size - 1) * p).toInt()]
            Stat(op, sorted.size, sorted.average().takeIf { !it.isNaN() } ?: 0.0, pct(0.5), pct(0.95), sorted.lastOrNull() ?: 0.0, s.rows, s.bytes)
        }
    }.sortedBy { it.op }

    fun reset() { series.clear(); connects.clear() }

    /** Tabel markdown dari angka saja, untuk disalin ke docs/PERF-ROUTER.md. */
    fun table(title: String = "app"): String = buildString {
        appendLine("| $title · operasi | n | rata ms | p50 | p95 | maks | baris | byte M2 | baris/dtk |")
        appendLine("|---|---|---|---|---|---|---|---|---|")
        snapshot().forEach { s ->
            appendLine(String.format(Locale.ROOT, "| %s | %d | %.1f | %.1f | %.1f | %.1f | %s | %s | %s |",
                s.op, s.count, s.avgMs, s.p50Ms, s.p95Ms, s.maxMs, s.rows?.toString() ?: "", s.bytes?.toString() ?: "",
                s.rowsPerSec?.let { String.format(Locale.ROOT, "%.0f", it) } ?: ""))
        }
        appendLine("reconnect 10 mnt terakhir: ${reconnectsLast10Min()}")
    }
}
