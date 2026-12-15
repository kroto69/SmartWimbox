package id.smartwimbox.domain.live

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import id.smartwimbox.data.db.MetricSampleEntity
import id.smartwimbox.data.db.PingTargetDao
import id.smartwimbox.data.db.PingTargetEntity
import id.smartwimbox.data.router.PingParser
import id.smartwimbox.data.router.RouterError
import id.smartwimbox.data.router.RouterRepository.PingOutcome
import id.smartwimbox.domain.Fmt
import id.smartwimbox.ui.components.PingLiveInfo
import id.smartwimbox.ui.components.PingSeries
import id.smartwimbox.ui.components.PingTargetRow
import id.smartwimbox.ui.theme.Status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Ambang status ping (Prompt C). Satu tempat, diuji di unit test. */
object PingRules {
    const val OK_MAX_MS = 50.0
    const val WARN_MAX_MS = 150.0
    const val WARN_MAX_LOSS = 10
    const val FAST_MS = 30.0

    data class Verdict(val status: Status, val label: String)

    /**
     * ok: rata-rata < 50 ms dan loss 0. warn: 50–150 ms atau loss 1–10 %. crit: loss > 10 % atau tidak ada
     * balasan; > 150 ms juga crit. Label: Cepat (< 30 ms) / Stabil / Lambat / Putus / DNS gagal.
     */
    fun verdict(avgMs: Double?, lossPct: Int, dnsFailed: Boolean = false): Verdict = when {
        dnsFailed -> Verdict(Status.crit, tr(R.string.s_dns_gagal_cea6d))
        avgMs == null || lossPct >= 100 -> Verdict(Status.crit, tr(R.string.s_putus_9e2db))
        lossPct > WARN_MAX_LOSS -> Verdict(Status.crit, tr(R.string.s_putus_9e2db))
        avgMs > WARN_MAX_MS -> Verdict(Status.crit, tr(R.string.s_lambat_a2eb2))
        avgMs >= OK_MAX_MS || lossPct > 0 -> Verdict(Status.warn, tr(R.string.s_lambat_a2eb2))
        avgMs < FAST_MS -> Verdict(Status.ok, tr(R.string.s_cepat_f1bbd))
        else -> Verdict(Status.ok, tr(R.string.s_stabil_9758a))
    }

    fun isIp(t: String) = t.all { it.isDigit() || it == '.' } || ':' in t
}

/** Satu siklus tidak menumpuk: bila siklus lama belum selesai, siklus baru dilewati. */
/** Gerbang lewati-tick; sekarang umum di [id.smartwimbox.util.TickGate] (Bagian 0). */
typealias CycleGate = id.smartwimbox.util.TickGate

/**
 * Ping live ke target tersimpan (Prompt C). Ping DIJALANKAN DARI ROUTER lewat terminal Wimb0x pada sesi
 * terminal terpisah (tidak menahan sesi data). Siklus tiap ≥ 10 dtk, dipicu oleh Query `ping_live` sehingga
 * hanya berjalan saat kartunya terlihat. Hasil: 60 titik (10 menit) per target di memori, agregat per menit
 * ke Room (`ping:<host>`, `pingloss:<host>`) untuk Laporan.
 */
class PingLive(
    private val dao: PingTargetDao,
    private val pingOnce: suspend (routerId: String, target: String) -> PingOutcome,
    private val saveSamples: suspend (List<MetricSampleEntity>) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    data class Cycle(val at: Long, val avgMs: Double?, val lossPct: Int, val dnsFailed: Boolean, val address: String?)

    private class State {
        val gate = CycleGate()
        /** LinkedHashMap: urutan baris = urutan target tersimpan. */
        val series = LinkedHashMap<String, ArrayDeque<Cycle>>()
        var lastCycleAt = 0L
        /** Login terminal ditolak berturut-turut; fallback "dari HP" baru dipakai setelah 2 kali (bukan gangguan sesaat). */
        var protoFails = 0
        var mode = ""
        var error = ""
        var note = ""
        val minute = HashMap<String, MutableList<Cycle>>()
        var minuteKey = 0L
    }

    private val states = ConcurrentHashMap<String, State>()
    private fun st(id: String) = states.getOrPut(id) { State() }

    companion object {
        val DEFAULT_TARGETS = listOf("8.8.8.8", "1.1.1.1", "facebook.com", "tiktok.com")
        const val MAX_TARGETS = 6
        const val CYCLE_MS = 10_000L
        const val CYCLE_TIMEOUT_MS = 8_000L
        const val PER_TARGET_TIMEOUT_MS = 3_000L
        const val WINDOW = 60
    }

    suspend fun targets(routerId: String): List<String> {
        if (dao.count(routerId) == 0) DEFAULT_TARGETS.forEachIndexed { i, h -> dao.upsert(PingTargetEntity(routerId, h, i)) }
        return dao.list(routerId).map { it.host }
    }

    /** Tambah target. Mengembalikan pesan galat bila ditolak (validasi ketat, maks 6). */
    suspend fun add(routerId: String, raw: String): String? {
        val t = PingParser.safeTarget(raw) ?: return tr(R.string.s_hanya_ipv4_ipv6_atau_nama_09eb6)
        val cur = targets(routerId)
        if (t in cur) return tr(R.string.s_sudah_ada_f2a67, t)
        if (cur.size >= MAX_TARGETS) return tr(R.string.s_maksimal_target_3f700, MAX_TARGETS)
        dao.upsert(PingTargetEntity(routerId, t, cur.size))
        return null
    }

    suspend fun remove(routerId: String, host: String): String? {
        if (targets(routerId).size <= 1) return tr(R.string.s_sisakan_minimal_satu_target_54da4)
        dao.delete(routerId, host)
        synchronized(st(routerId)) { st(routerId).series.remove(host) }
        return null
    }

    /** Rata-rata ms siklus terakhir dari target yang membalas (untuk sel "Ping rata-rata"); null = belum ada. */
    fun latestAvg(routerId: String): Double? = synchronized(st(routerId)) {
        st(routerId).series.values.mapNotNull { it.lastOrNull()?.avgMs }.takeIf { it.isNotEmpty() }?.average()
    }
    fun mode(routerId: String) = st(routerId).mode
    fun hasCycle(routerId: String) = st(routerId).lastCycleAt > 0

    /** Jalankan siklus bila sudah waktunya (atau [force]); lewati bila siklus lama masih berjalan. */
    suspend fun tick(routerId: String, force: Boolean = false): PingLiveInfo {
        val s = st(routerId)
        val due = force || now() - s.lastCycleAt >= CYCLE_MS - 500
        if (due) s.gate.runOrSkip { cycle(routerId, s) }
        return info(routerId)
    }

    private suspend fun cycle(routerId: String, s: State) {
        val list = targets(routerId)
        val at = now()
        val results = HashMap<String, Cycle>()
        var routerFailed: RouterError? = null
        withTimeoutOrNull(CYCLE_TIMEOUT_MS) {
            for ((i, t) in list.withIndex()) {
                if (routerFailed != null) break
                val out = try {
                    // Target pertama boleh memakai sisa anggaran siklus: di siklus pertama sesi terminal baru login
                    // (~2-3 dtk di RouterOS 7.25). Target berikutnya memakai batas per target.
                    withTimeoutOrNull(if (i == 0) CYCLE_TIMEOUT_MS else PER_TARGET_TIMEOUT_MS) { pingOnce(routerId, t) }
                } catch (e: RouterError) { routerFailed = e; null
                } catch (e: kotlinx.coroutines.CancellationException) { throw e
                } catch (e: Exception) { null }   // keluaran terminal tak terbaca: target ini dianggap tanpa balasan
                // Hanya yang dilaporkan ROUTER yang dihitung: balasan, loss, atau DNS gagal. Batas waktu / keluaran
                // tak terbaca di sisi app bukan paket hilang, jadi tidak dicatat (titik kosong, bukan "Putus").
                when (out) {
                    is PingOutcome.Ok -> results[t] = Cycle(at, out.r.avgMs, out.r.lossPct, false, out.r.address)
                    PingOutcome.DnsFailed -> results[t] = Cycle(at, null, 100, true, null)
                    else -> {}
                }
            }
        }
        val rf = routerFailed
        if (rf != null && rf.kind == RouterError.Kind.Protocol) s.protoFails++ else if (results.isNotEmpty()) s.protoFails = 0
        if (rf != null && rf.kind == RouterError.Kind.Protocol && s.protoFails < 2) {
            // Gangguan login terminal sesaat: sesi dibuka ulang di siklus berikutnya. Galat hanya tampil kalau
            // belum ada data sama sekali (kartu tidak boleh diam tanpa penjelasan).
            if (s.series.isEmpty()) s.error = rf.userText
            s.lastCycleAt = at
            return
        }
        val newMode = if (rf != null && rf.kind == RouterError.Kind.Protocol) "hp" else "router"
        // Ganti sumber (router ↔ HP): riwayat garis dikosongkan supaya angka dari dua sumber tidak tercampur.
        if (s.mode.isNotBlank() && s.mode != newMode && (rf == null || newMode == "hp")) synchronized(s) { s.series.clear() }
        if (rf != null && rf.kind == RouterError.Kind.Protocol) {
            // Login terminal ditolak (akun tanpa policy terminal/test) → ping dari router tidak tersedia.
            // Fallback jujur: waktu koneksi TCP 443 dari HP, diberi label "dari HP", tidak dicampur dengan data router.
            list.forEach { t -> results[t] = tcpFromPhone(t, at) }
            s.mode = "hp"
            s.error = ""
            s.note = tr(R.string.s_ping_dari_router_belum_tersedia_c91d9)
        } else if (rf != null) {
            s.error = rf.userText
            s.mode = s.mode.ifBlank { "router" }
            s.lastCycleAt = at
            return
        } else if (results.isEmpty() && list.isNotEmpty()) {
            s.error = tr(R.string.s_ping_dari_router_tidak_selesai_0a559, CYCLE_TIMEOUT_MS / 1000)
            s.mode = s.mode.ifBlank { "router" }
            s.lastCycleAt = at
            return
        } else {
            s.mode = "router"; s.error = ""; s.note = ""
        }
        synchronized(s) {
            for (t in list) {
                val c = results[t] ?: continue
                val ring = s.series.getOrPut(t) { ArrayDeque() }
                ring.addLast(c)
                while (ring.size > WINDOW) ring.removeFirst()
            }
            s.series.keys.retainAll(list.toSet())
            s.lastCycleAt = at
        }
        if (s.mode == "router") aggregate(routerId, s, at, list.associateWith { results[it] })
    }

    private suspend fun aggregate(routerId: String, s: State, at: Long, cur: Map<String, Cycle?>) {
        val key = at / 60_000
        val flush = mutableListOf<MetricSampleEntity>()
        synchronized(s) {
            if (s.minuteKey != 0L && key != s.minuteKey) {
                val t = s.minuteKey * 60_000 + 30_000
                for ((host, cs) in s.minute) {
                    val oks = cs.mapNotNull { it.avgMs }
                    if (oks.isNotEmpty()) flush += MetricSampleEntity(routerId = routerId, metric = "ping:$host", t = t, value = oks.average())
                    flush += MetricSampleEntity(routerId = routerId, metric = "pingloss:$host", t = t, value = cs.map { it.lossPct }.average())
                }
                s.minute.clear()
            }
            s.minuteKey = key
            cur.forEach { (h, c) -> if (c != null && !c.dnsFailed) s.minute.getOrPut(h) { mutableListOf() } += c }
        }
        if (flush.isNotEmpty()) runCatching { saveSamples(flush) }
    }

    private suspend fun tcpFromPhone(host: String, at: Long): Cycle = withContext(Dispatchers.IO) {
        val times = (1..3).map {
            runCatching {
                val t0 = System.nanoTime()
                Socket().use { it.connect(InetSocketAddress(host, 443), 1_000) }
                (System.nanoTime() - t0) / 1e6
            }.getOrNull()
        }
        val ok = times.filterNotNull()
        Cycle(at, ok.takeIf { it.isNotEmpty() }?.average(), (times.size - ok.size) * 100 / times.size, false, null)
    }

    fun info(routerId: String): PingLiveInfo {
        val s = st(routerId)
        synchronized(s) {
            if (s.lastCycleAt == 0L) return PingLiveInfo(error = s.error)
            val ipReplies = s.series.filterKeys { PingRules.isIp(it) }.values.any { r -> r.lastOrNull()?.avgMs != null }
            val rows = s.series.map { (t, ring) ->
                val last = ring.lastOrNull()
                val oks = ring.mapNotNull { it.avgMs }
                val avg = oks.takeIf { it.isNotEmpty() }?.average()
                val loss = ring.map { it.lossPct }.average().toInt()
                val dns = last?.dnsFailed == true
                var v = PingRules.verdict(if (last?.avgMs == null) null else avg, if (last?.avgMs == null) 100 else loss, dns)
                var note = ""
                if (!dns && last?.avgMs == null && !PingRules.isIp(t) && ipReplies) {
                    v = PingRules.Verdict(Status.warn, tr(R.string.s_tidak_membalas_1ab90))
                    note = tr(R.string.s_server_ini_mungkin_menolak_icmp_65595)
                }
                PingTargetRow(
                    t, last?.address?.takeIf { it != t } ?: "",
                    last?.avgMs?.let { ms(it) } ?: "–", avg?.let { ms(it) } ?: "–", loss, v.label, v.status, note,
                )
            }
            val src = if (s.mode == "hp") tr(R.string.s_tcp_443_dari_hp_41ad5, Fmt.hm(s.lastCycleAt)) else "/ping · router · ${Fmt.hm(s.lastCycleAt)}"
            return PingLiveInfo(
                series = s.series.map { (t, ring) -> PingSeries(t, ring.map { it.avgMs ?: -1.0 }) },
                rows = rows,
                avgMs = s.series.values.mapNotNull { it.lastOrNull()?.avgMs }.takeIf { it.isNotEmpty() }?.average() ?: -1.0,
                mode = s.mode,
                note = s.note,
                windowText = tr(R.string.s_10_menit_73c84),
                source = src,
                error = s.error,
            )
        }
    }

    private fun ms(v: Double) = if (v < 10) "%.1f".format(Fmt.ID, v) else "%.0f".format(v)
}
