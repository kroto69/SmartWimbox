package id.smartwimbox.data.router

import id.smartwimbox.domain.chat.ContextBuilder.Vocab as RouterVocab
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tik.foundation.winbox.InterfaceInfo
import tik.foundation.winbox.LogEntry
import tik.foundation.winbox.NetwatchRow
import tik.foundation.winbox.PppActive
import tik.foundation.winbox.PppProfile
import tik.foundation.winbox.PppSession
import tik.foundation.winbox.QueueRow
import tik.foundation.winbox.SystemHealthSensor
import tik.foundation.winbox.SystemInfo
import tik.foundation.winbox.WinboxPaths
import tik.foundation.winbox.WinboxSession
import tik.foundation.winbox.getAllRows
import tik.foundation.winbox.getInterfaces
import tik.foundation.winbox.itemId
import tik.foundation.winbox.getLogs
import tik.foundation.winbox.getNetwatch
import tik.foundation.winbox.getPppActive
import tik.foundation.winbox.getPppProfiles
import tik.foundation.winbox.getQueues
import tik.foundation.winbox.getSystemHealth
import tik.foundation.winbox.getSystemInfo
import tik.foundation.winbox.parseInterfaceRow
import tik.foundation.winbox.parsePppSessionRow
import tik.foundation.winbox.str
import java.util.concurrent.ConcurrentHashMap

/** Satu sesi PPP dengan rate yang sudah dihitung. Arah: down = PppSession.txBytes (KDoc Wimb0x). */
data class SessionRate(
    val session: PppSession,
    val downBps: Long?,
    val upBps: Long?,
)

/** Interface non-PPP dengan rate. */
data class IfaceRate(val info: InterfaceInfo, val rxBps: Long?, val txBps: Long?)

/** Satu snapshot tabel interface (withStats) yang dipakai bersama top_clients, interface_traffic, overview. */
data class IfaceSnapshot(val at: Long, val ifaces: List<IfaceRate>, val sessions: List<SessionRate>)

/**
 * Akses baca router. Semua lewat [SessionPool] (Mutex per router, Dispatchers.IO).
 * - Permintaan identik dalam 1 detik digabung (PRD §25.4.9).
 * - Snapshot interface di-cache 5 detik (PRD §7.2 performa).
 * - Profile di-cache 10 menit (PRD §15.3).
 */
class RouterRepository(val pool: SessionPool, private val credsFor: suspend (String) -> RouterCreds?) {
    private class Cached(val at: Long, val value: Any?)
    private val cache = ConcurrentHashMap<String, Cached>()
    private val inflight = ConcurrentHashMap<String, Deferred<Any?>>()
    private val rateCalc = RateCalculator()
    private val snapshotLock = ConcurrentHashMap<String, Mutex>()

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> cached(key: String, ttlMs: Long, load: suspend () -> T): T {
        val now = System.currentTimeMillis()
        cache[key]?.let { if (now - it.at < ttlMs) return it.value as T }
        inflight[key]?.let { return it.await() as T }
        val d = CompletableDeferred<Any?>()
        val prev = inflight.putIfAbsent(key, d)
        if (prev != null) return prev.await() as T
        try {
            val v = load()
            cache[key] = Cached(System.currentTimeMillis(), v)
            d.complete(v)
            return v
        } catch (e: Throwable) {
            d.completeExceptionally(e)
            throw e
        } finally {
            inflight.remove(key)
        }
    }

    /** Akun /ppp secret dari cache saja (tanpa jaringan), untuk pencarian client instan. */
    @Suppress("UNCHECKED_CAST")
    fun cachedSecrets(routerId: String): List<SecretLite>? = cache["$routerId|secrets"]?.value as? List<SecretLite>
    fun cachedSecretsAt(routerId: String): Long? = cache["$routerId|secrets"]?.at

    companion object {
        /** Daftar PPP aktif (~1500 baris di CCR) dibaca paling cepat tiap 20 dtk; top-N dihitung dari cache. Tarik-segarkan membuang cache. */
        const val PPP_ACTIVE_TTL_MS = 20_000L
        /** Opsi login konsol RouterOS: c=tanpa warna, e=dumb, t=tanpa deteksi kapabilitas, w/h=ukuran. */
        const val TERMINAL_LOGIN_SUFFIX = "+cetw511h4098"
    }

    fun invalidate(routerId: String) { cache.keys.filter { it.startsWith("$routerId|") }.forEach { cache.remove(it) } }

    private suspend fun <T> read(routerId: String, what: String, ttlMs: Long = 1_000, timeoutMs: Long = 8_000, heavy: Boolean = false, block: (WinboxSession) -> T): T =
        cached("$routerId|$what", ttlMs) { pool.use(routerId, timeoutMs, what, heavy, block) }

    suspend fun systemInfo(id: String): SystemInfo = read(id, "sys", 1_000) { RouterReads.systemInfo(it) }
    suspend fun health(id: String): List<SystemHealthSensor> = read(id, "health", 10_000) { s -> RouterPerf.time("read:health", { it.size }) { runCatching { s.getSystemHealth() }.getOrDefault(emptyList()) } }
    suspend fun pppActive(id: String): List<PppActive> =
        gateway?.rows(id, RouterGateway.Live.PppActive)?.second?.mapNotNull { tik.foundation.winbox.parsePppActiveRow(it) } ?: read(id, "active", PPP_ACTIVE_TTL_MS, 12_000, heavy = true) { RouterReads.pppActive(it) }
    /**
     * /ppp secret TANPA password (parser [SecretLiteParser]). Nama profile di-resolve dari tabel profile
     * (parser Wimb0x tidak mengisinya, sehingga sebelumnya semua secret tampil "tanpa batas profile").
     */
    suspend fun secrets(id: String, ttlMs: Long = 30_000): List<SecretLite> {
        val profileNames = runCatching { profiles(id) }.getOrDefault(emptyList())
            .mapNotNull { p -> SecretLiteParser.rowNumber(p.rowId)?.let { it to p.name } }.toMap()
        return read(id, "secrets", ttlMs, 12_000, heavy = true) { s ->
            RouterReads.rows(s, "ppp_secret", WinboxPaths.PPP_SECRET) { SecretLiteParser.parse(it, profileNames) }
        }
    }
    suspend fun profiles(id: String): List<PppProfile> = read(id, "profiles", 10 * 60_000L) { s -> RouterPerf.time("read:ppp_profile", { it.size }) { s.getPppProfiles() } }
    suspend fun queues(id: String, fresh: Boolean = false): List<QueueRow> = read(id, "queues", if (fresh) 0 else 3_000, heavy = true) { s -> RouterPerf.time("read:queue", { it.size }) { s.getQueues() } }
    suspend fun logs(id: String): List<LogEntry> = read(id, "logs", 3_000, 12_000, heavy = true) { RouterReads.logs(it) }
    suspend fun netwatch(id: String): List<NetwatchRow> = read(id, "netwatch", 5_000) { s -> RouterPerf.time("read:netwatch", { it.size }) { s.getNetwatch() } }

    /**
     * Snapshot tabel interface + sesi PPP dengan rate. Rate dari router bila ada; jika tidak,
     * dari selisih bytes terhadap snapshot sebelumnya (≤ 60 dtk), atau sampel kedua 2 dtk kemudian.
     */
    suspend fun ifaceSnapshot(id: String, maxAgeMs: Long = 5_000): IfaceSnapshot {
        // ADR-023: tabel interface dari jalur push (tanpa panggilan router) bila sedang dipantau.
        gateway?.rows(id, RouterGateway.Live.Interface)?.let { (at, rows) -> return liveSnapshot(id, at, rows) }
        return cached("$id|iface", maxAgeMs) {
            snapshotLock.getOrPut(id) { Mutex() }.withLock {
                var snap = readSnapshot(id)
                if (rateCalc.needsSecondSample(id, snap)) {
                    delay(2_000)
                    snap = readSnapshot(id)
                }
                snap
            }
        }
    }

    /** Jalur push terpasang untuk router ini (diisi AppGraph). Null = selalu lewat sesi baca. */
    @Volatile var gateway: RouterGateway? = null
    private val liveSnaps = ConcurrentHashMap<String, IfaceSnapshot>()

    private fun liveSnapshot(id: String, at: Long, rows: List<tik.foundation.winbox.M2Message>): IfaceSnapshot {
        liveSnaps[id]?.takeIf { it.at == at }?.let { return it }
        val infos = rows.mapNotNull { parseInterfaceRow(it) }
        val sessions = rows.mapNotNull { parsePppSessionRow(it) }
        return rateCalc.apply(id, at, infos, sessions).also { liveSnaps[id] = it; cache["$id|iface"] = Cached(at, it) }
    }

    private suspend fun readSnapshot(id: String): IfaceSnapshot {
        val rows = pool.use(id, 15_000, "interface") { RouterReads.interfaceRows(it) }
        val now = System.currentTimeMillis()
        val p0 = RouterPerf.now()
        val infos = rows.mapNotNull { parseInterfaceRow(it) }
        val sessions = rows.mapNotNull { parsePppSessionRow(it) }
        RouterPerf.record("parse:interface", RouterPerf.msSince(p0), rows.size)
        return rateCalc.apply(id, now, infos, sessions)
    }

    // ---- Terminal (ping latency, fallback aksi). Satu sesi terminal dipakai ulang per router (PRD §22.4). ----
    private val terminals = ConcurrentHashMap<String, Pair<Int, Long>>()

    suspend fun terminal(id: String, command: String, timeoutMs: Long = 20_000): String {
        val creds = credsFor(id) ?: throw RouterError(RouterError.Kind.NoCredentials, "no credentials")
        // Galat terminal (login terminal gagal, keluaran tak terbaca) dikembalikan sebagai nilai, bukan dilempar
        // di dalam pool.use: sesi WinBox utama masih sehat dan tidak boleh dibuang (sebelumnya → login ulang).
        // Sesi terpisah: ping tidak menahan sesi bacaan (SessionPool.terminalKey).
        val result: Result<String> = pool.use(SessionPool.terminalKey(id), timeoutMs, "terminal", heavy = true) { s ->
            val key = System.identityHashCode(s)
            val reused = terminals[id]?.takeIf { it.first == key }?.second
            val sid = reused ?: run {
                val t = s.openTerminal()
                val t0 = RouterPerf.now()
                // "+cetw511h4098" = tanpa warna, mode dumb, tanpa deteksi terminal, lebar 511. Tanpa ini RouterOS v7
                // mengirim ESC[6n dan menunggu balasan posisi kursor yang tidak dikirim Wimb0x → login terminal
                // tidak pernah selesai (terukur: gagal setelah 10 dtk; dengan sufiks 1,5 dtk). docs/PERF-ROUTER.md.
                val ok = s.terminalLogin(t, creds.username + TERMINAL_LOGIN_SUFFIX, creds.password, 10_000)
                RouterPerf.record(if (ok) "terminal_login" else "terminal_login_fail", RouterPerf.msSince(t0))
                if (!ok) {
                    runCatching { s.closeTerminal(t) }
                    return@use Result.failure(RouterError(RouterError.Kind.Protocol, "login terminal gagal"))
                }
                terminals[id] = key to t
                t
            }
            // Terminal dipakai ulang: prompt dari perintah sebelumnya sudah terbaca, padahal terminalExec menunggu
            // prompt sampai 10 dtk sebelum mengirim. Baris kosong memancing prompt baru (terukur 12,0 → 2,1 dtk).
            if (reused != null) runCatching { s.terminalSend(sid, 0, "\r".toByteArray()) }
            val t1 = RouterPerf.now()
            try {
                Result.success(s.terminalExec(sid, command, (timeoutMs - 2_000).toInt())).also { RouterPerf.record("terminal_exec", RouterPerf.msSince(t1)) }
            } catch (e: java.io.IOException) {
                terminals.remove(id)
                throw e
            } catch (e: Exception) {
                terminals.remove(id)
                Result.failure(e)
            }
        }
        return result.getOrThrow()
    }

    /** Hasil satu ping dari router. */
    sealed interface PingOutcome {
        data class Ok(val r: PingParser.Result) : PingOutcome
        data object DnsFailed : PingOutcome
        data object Unreadable : PingOutcome
        data object Invalid : PingOutcome
    }

    /**
     * Ping dari router lewat terminal Wimb0x (sesi terminal terpisah, tidak menahan sesi data).
     * interval 200ms: 3 paket ≈ 0,5 dtk per target (terukur di RB5009 v7.25.2, docs/DECISIONS.md D-PING).
     */
    suspend fun ping(id: String, target: String, count: Int, intervalMs: Int = 200, timeoutMs: Long = 20_000): PingOutcome {
        val t = PingParser.safeTarget(target) ?: return PingOutcome.Invalid
        val out = terminal(id, "/ping address=$t count=${count.coerceIn(1, 5)} interval=${intervalMs.coerceIn(100, 1000)}ms", timeoutMs)
        if (PingParser.isResolveFailure(out)) return PingOutcome.DnsFailed
        return PingParser.parse(out)?.let { PingOutcome.Ok(it) } ?: PingOutcome.Unreadable
    }

    /**
     * Password /ppp secret SATU akun, dibaca dari router saat pengguna mengetuk Tampilkan. Sengaja tidak lewat
     * [read]/cache: tidak disimpan di memori app, Room, log (RouterPerf hanya mencatat jumlah baris), atau laporan.
     * Kosong bila akun router tidak punya policy "sensitive".
     */
    suspend fun secretPassword(id: String, name: String): String? =
        pool.use(id, 12_000, "secret_reveal", heavy = true) { s ->
            s.getAllRows(WinboxPaths.PPP_SECRET)
                .firstOrNull { it.str(tik.foundation.winbox.VersionedKeys.PPP_NAME) == name }
                ?.str(tik.foundation.winbox.m2Key(tik.foundation.winbox.PppSecretFields.PASSWORD, tik.foundation.winbox.M2Ns.USER))
        }

    /**
     * Bagian 4: kosakata router untuk konteks AI (nama interface/VLAN, profil PPP, profil & server hotspot, queue
     * induk). Satu pembacaan berat, cache 10 menit; tabel hotspot yang tidak ada (paket mati) diabaikan.
     */
    suspend fun vocab(id: String): RouterVocab =
        read(id, "vocab", 10 * 60_000L, 15_000, heavy = true) { s ->
            RouterPerf.time("read:vocab", { it.interfaces.size + it.pppProfiles.size }) {
                val ifs = runCatching { s.getInterfaces() }.getOrDefault(emptyList())
                    .filter { !it.name.startsWith("<") }
                val vlans = ifs.filter { it.type?.contains("vlan", true) == true || it.name.contains("vlan", true) }.map { it.name }
                val qRows = runCatching { s.getAllRows(WinboxPaths.QUEUE_SIMPLE) }.getOrDefault(emptyList())
                val byId = qRows.mapNotNull { r ->
                    val idv = (r.itemId()?.value as? tik.foundation.winbox.M2Value.U32)?.v?.toInt()
                        ?: (r.itemId()?.value as? tik.foundation.winbox.M2Value.U8)?.v
                    val q = tik.foundation.winbox.parseQueueRow(r)
                    if (idv != null && q != null) idv to q.name else null
                }.toMap()
                val parents = qRows.mapNotNull { tik.foundation.winbox.parseQueueExtra(it).parentIdx }.toSet().mapNotNull { byId[it] }
                RouterVocab(
                    interfaces = ifs.filter { it.name !in vlans }.map { it.name },
                    vlans = vlans,
                    pppProfiles = runCatching { s.getPppProfiles().map { it.name } }.getOrDefault(emptyList()),
                    hotspotProfiles = runCatching { s.getAllRows(WinboxPaths.HOTSPOT_USER_PROFILE).mapNotNull { tik.foundation.winbox.parseHsUserProfileRow(it)?.name } }.getOrDefault(emptyList()),
                    hotspotServers = runCatching { s.getAllRows(WinboxPaths.HOTSPOT_SERVER).mapNotNull { tik.foundation.winbox.parseHsServerRow(it)?.name } }.getOrDefault(emptyList()),
                    queueParents = parents,
                    at = System.currentTimeMillis(),
                )
            }
        }

    /** Kosakata dari cache saja (tanpa jaringan); null bila belum pernah dibaca. */
    fun cachedVocab(id: String): RouterVocab? = cache["$id|vocab"]?.value as? RouterVocab

    /** Daftar nama interface untuk dropdown WAN (tanpa sesi dinamis). */
    suspend fun interfaceNames(id: String): List<String> =
        ifaceSnapshot(id, 30_000).ifaces.map { it.info.name }
}

/**
 * Hitung rate dari dua sampel bytes (Δbytes×8/Δt). Pure, bisa dites tanpa router.
 * Arah PPP: txBytes = download klien, rxBytes = upload klien (KDoc Wimb0x PppSession).
 * Sesi dengan trafficAvailable=false tidak diberi rate (dikeluarkan dari ranking).
 */
class RateCalculator(private val maxGapMs: Long = 60_000) {
    private data class Sample(val at: Long, val bytes: Map<String, Pair<Long, Long>>)
    private val last = ConcurrentHashMap<String, Sample>()

    fun needsSecondSample(routerId: String, snap: IfaceSnapshot): Boolean {
        val missingIface = snap.ifaces.any { it.info.running == true && (it.rxBps == null || it.txBps == null) && it.info.rxBytes != null }
        val missingPpp = snap.sessions.any { it.session.trafficAvailable && it.downBps == null }
        val prev = last[routerId]
        return (missingIface || missingPpp) && (prev == null || snap.at - prev.at < 1_000)
    }

    fun apply(routerId: String, now: Long, infos: List<InterfaceInfo>, sessions: List<PppSession>): IfaceSnapshot {
        val prev = last[routerId]?.takeIf { now - it.at in 1_000..maxGapMs }
        val dt = prev?.let { (now - it.at) / 1000.0 }
        fun delta(key: String, cur: Long?, idx: Int): Long? {
            if (prev == null || dt == null || cur == null) return null
            val p = prev.bytes[key] ?: return null
            val old = if (idx == 0) p.first else p.second
            val d = cur - old
            return if (d < 0) null else (d * 8 / dt).toLong()   // counter reset → tidak diketahui
        }
        val byName = infos.associateBy { it.name }
        val ifaces = infos.filterNot { it.name.startsWith("<") }.map { i ->
            IfaceRate(i, i.rxRateBps ?: delta("if:" + i.name, i.rxBytes, 0), i.txRateBps ?: delta("if:" + i.name, i.txBytes, 1))
        }
        val sess = sessions.map { s ->
            if (!s.trafficAvailable) SessionRate(s, null, null) else {
                val info = byName[s.interfaceName]
                SessionRate(
                    s,
                    downBps = info?.txRateBps ?: delta("pp:" + s.interfaceName, s.txBytes, 1),
                    upBps = info?.rxRateBps ?: delta("pp:" + s.interfaceName, s.rxBytes, 0),
                )
            }
        }
        val bytes = HashMap<String, Pair<Long, Long>>()
        infos.forEach { i -> if (i.rxBytes != null && i.txBytes != null) bytes["if:" + i.name] = i.rxBytes!! to i.txBytes!! }
        sessions.forEach { s -> if (s.trafficAvailable) bytes["pp:" + s.interfaceName] = s.rxBytes to s.txBytes }
        last[routerId] = Sample(now, bytes)
        return IfaceSnapshot(now, ifaces, sess)
    }
}
