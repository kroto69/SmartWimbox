package id.smartwimbox.data.router

import android.net.TrafficStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import tik.foundation.winbox.WinboxSession
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Kredensial satu router. Password hanya hidup di memori selama dipakai. */
data class RouterCreds(val id: String, val name: String, val host: String, val port: Int, val username: String, val password: String)

/** Galat router yang bisa ditindaklanjuti (PRD §24.5, §25.1). */
class RouterError(val kind: Kind, message: String, val phase: Phase? = null) : Exception(message) {
    enum class Kind { Timeout, Auth, Unreachable, NoCredentials, Protocol, Closed }

    /** Tahap yang sedang berjalan saat galat terjadi; menentukan saran tindakan. */
    enum class Phase { Tcp, Login, Read }

    /** Teks untuk pengguna, Bahasa Indonesia, dengan tindakan. */
    val userText: String
        get() = when (kind) {
            Kind.Timeout -> when (phase) {
                Phase.Tcp -> "Router tidak menjawab dalam ${Timeouts.TCP_MS / 1000} dtk. Cek: HP satu jaringan atau VPN dengan router, /ip service winbox aktif, firewall tidak memblokir port winbox."
                Phase.Login -> "Login tidak selesai dalam ${Timeouts.LOGIN_MS / 1000} dtk. Router v6 lama butuh beberapa detik; coba lagi. Bila tetap gagal, cek /ip service winbox dan grup user."
                Phase.Read -> "Router tersambung tapi tidak mengirim data tepat waktu. Coba lagi; bila berulang, CPU router mungkin penuh."
                null -> "Router tidak menjawab tepat waktu. Coba lagi."
            }
            Kind.Auth -> "Username atau password ditolak router, atau user tidak punya akses winbox."
            Kind.Unreachable -> "Router tidak terjangkau dari HP ini. Cek jaringan atau VPN, lalu coba lagi."
            Kind.NoCredentials -> "Router belum diatur. Tambahkan di tab Router."
            Kind.Protocol -> "Router menjawab dengan format tak terduga: ${message ?: ""}".trim()
            Kind.Closed -> "Sesi ditutup karena pengaturan router berubah. Coba lagi."
        }

    companion object {
        fun from(e: Throwable, phase: Phase? = null): RouterError = when (e) {
            is RouterError -> e
            is SocketTimeoutException -> RouterError(Kind.Timeout, e.message ?: "timeout", phase)
            is UnknownHostException, is NoRouteToHostException, is ConnectException -> RouterError(Kind.Unreachable, e.message ?: "unreachable", phase)
            is SocketException -> RouterError(Kind.Unreachable, e.message ?: "socket", phase)
            else -> {
                val m = e.message ?: e.javaClass.simpleName
                val l = m.lowercase()
                if ("password" in l || "ditolak" in l || "login gagal" in l || "auth" in l) RouterError(Kind.Auth, m, phase)
                else if ("timeout" in l) RouterError(Kind.Timeout, m, phase)
                else RouterError(Kind.Protocol, m, phase)
            }
        }
    }
}

/** Batas waktu per tahap (PRD §25.1). Login 10 dtk: v6 menunggu >= 3 dtk sebelum fallback MD5. */
object Timeouts {
    const val TCP_MS = 5_000L
    const val LOGIN_MS = 10_000L
    const val READ_MS = 8_000L
}

/**
 * Jalankan panggilan Wimb0x yang memblokir di [Dispatchers.IO] dengan batas waktu.
 * withTimeout saja tidak cukup: socket Java tidak berhenti karena pembatalan coroutine. Jadi bila
 * waktu habis ATAU coroutine pemanggil dibatalkan, [abort] (menutup socket) dipanggil supaya thread
 * IO lepas dan galat Timeout dikembalikan, bukan macet.
 */
private const val WINBOX_TRAFFIC_TAG = 0x8291

suspend fun <T> blockingCall(phase: RouterError.Phase, timeoutMs: Long, abort: () -> Unit, block: () -> T): T = coroutineScope {
    val done = AtomicBoolean(false)
    val fired = AtomicBoolean(false)
    val watchdog = launch(Dispatchers.IO) {
        try {
            delay(timeoutMs)
            fired.set(true)
            // Ulangi: login bisa menyambung ulang sendiri (fallback MD5) setelah socket pertama ditutup.
            while (!done.get()) { runCatching(abort); delay(300) }
        } finally {
            if (!done.get()) runCatching(abort)
        }
    }
    try {
        withContext(Dispatchers.IO) {
            // Tag lalu lintas winbox supaya StrictMode tidak mencatat UntaggedSocketViolation.
            TrafficStats.setThreadStatsTag(WINBOX_TRAFFIC_TAG)
            try { block().also { done.set(true) } } finally { TrafficStats.clearThreadStatsTag() }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Dibatalkan pemanggil: socket ditutup oleh watchdog; laporkan sebagai pembatalan, bukan galat router.
        currentCoroutineContext().ensureActive()
        if (fired.get()) throw RouterError(RouterError.Kind.Timeout, "${phase.name} > ${timeoutMs}ms", phase)
        throw RouterError.from(e, phase)
    } finally {
        done.set(true)
        watchdog.cancel()
    }
}

/** Status sesi untuk UI: hangat (terhubung), dingin (tertutup), menyambung, gagal. */
enum class ConnPhase { Cold, Connecting, Warm, Failed }
data class ConnState(val phase: ConnPhase = ConnPhase.Cold, val error: RouterError? = null, val mode: String? = null, val since: Long = System.currentTimeMillis())

/**
 * Satu WinboxSession per router, dijaga Mutex (WinboxSession tidak thread-safe, PRD A5).
 * Maks [maxWarm] sesi hangat (LRU), sesi idle > [idleMs] ditutup (PRD §23.1, §25.1).
 * Setiap panggilan dibatasi waktu: bila lewat, socket ditutup paksa supaya thread tidak macet.
 */
class SessionPool(
    private val scope: CoroutineScope,
    private val credsFor: suspend (String) -> RouterCreds?,
    private val onConnected: suspend (routerId: String, info: ConnectInfo) -> Unit = { _, _ -> },
    private val maxWarm: Int = 3,
    private val idleMs: Long = 5 * 60_000L,
    /** TCP + login. Bisa diganti di test (tanpa router) untuk menghitung jumlah login. */
    private val open: (WinboxSession, RouterCreds, Phase2) -> Unit = { s, cr, step -> if (step == Phase2.Tcp) s.connect() else s.login(cr.username, cr.password) },
) {
    enum class Phase2 { Tcp, Login }
    data class ConnectInfo(val mode: String, val latencyMs: Long)

    private class Conn(val id: String) {
        val lock = LaneLock()
        @Volatile var session: WinboxSession? = null
        /** Sesi yang sedang menyambung, supaya [close] bisa memutusnya tanpa menunggu Mutex. */
        @Volatile var connecting: WinboxSession? = null
        @Volatile var closed = false
        @Volatile var lastUsed: Long = 0
        /** Pelapor tahap login untuk layar Login (0 TCP, 1 login, 2 baca info). Null di luar [login]. */
        @Volatile var progress: ((Int) -> Unit)? = null
    }

    private val conns = java.util.concurrent.ConcurrentHashMap<String, Conn>()
    private val _states = MutableStateFlow<Map<String, ConnState>>(emptyMap())
    val states: StateFlow<Map<String, ConnState>> = _states

    init {
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(60_000)
                val now = System.currentTimeMillis()
                conns.values.filter { it.session != null && now - it.lastUsed > idleMs }.forEach { c ->
                    if (c.lock.tryLock()) try { closeConn(c) } finally { c.lock.unlock() }
                }
            }
        }
    }

    private fun setState(id: String, s: ConnState) { if (!isAux(id)) _states.update { it + (id to s) } }

    companion object {
        private const val AUX = "#terminal"
        /**
         * Kunci sesi kedua khusus terminal (ping, fallback aksi). Terukur di router nyata: ping count=3 memegang
         * sesi 2,1 dtk dan bacaan ringan menunggu sampai 2,1 dtk di belakangnya (docs/PERF-ROUTER.md). Sesi ini
         * dibuka hanya saat terminal pertama kali dipakai, tidak muncul di status UI, dan ditutup bersama routernya.
         */
        fun terminalKey(routerId: String) = routerId + AUX
        fun isAux(id: String) = id.endsWith(AUX)
        fun baseId(id: String) = id.removeSuffix(AUX)
    }

    private fun closeConn(c: Conn) {
        runCatching { c.session?.close() }
        c.session = null
        if (_states.value[c.id]?.phase != ConnPhase.Failed) setState(c.id, ConnState(ConnPhase.Cold))
    }

    /** Tutup sesi lain bila lebih dari [maxWarm] hangat; hanya yang sedang tidak dipakai. */
    private fun evict(keep: String) {
        val warm = conns.values.filter { it.session != null && it.id != keep && !isAux(it.id) }.sortedBy { it.lastUsed }
        val excess = warm.size + 1 - maxWarm
        warm.take(excess.coerceAtLeast(0)).forEach { c -> if (c.lock.tryLock()) try { closeConn(c) } finally { c.lock.unlock() } }
    }

    private suspend fun connect(c: Conn): WinboxSession {
        val creds = withContext(Dispatchers.IO) { credsFor(baseId(c.id)) } ?: throw RouterError(RouterError.Kind.NoCredentials, "no credentials")
        setState(c.id, ConnState(ConnPhase.Connecting))
        val s = WinboxSession(creds.host, creds.port, connectTimeoutMs = Timeouts.TCP_MS.toInt(), readTimeoutMs = Timeouts.LOGIN_MS.toInt())
        c.connecting = s
        try {
            c.progress?.invoke(0)
            val t0 = System.currentTimeMillis()
            val tcpNs = RouterPerf.now()
            blockingCall(RouterError.Phase.Tcp, Timeouts.TCP_MS, s::close) { open(s, creds, Phase2.Tcp) }
            RouterPerf.record("tcp_connect", RouterPerf.msSince(tcpNs))
            val latency = System.currentTimeMillis() - t0
            val loginNs = RouterPerf.now()
            c.progress?.invoke(1)
            blockingCall(RouterError.Phase.Login, Timeouts.LOGIN_MS, s::close) { open(s, creds, Phase2.Login) }
            // MD5 = router lama: angka ini TERMASUK tunggu EC-SRP5 3 dtk di dalam Wimb0x (tidak bisa dipisah dari luar).
            RouterPerf.record(if (s.sessionMode.contains("MD5", true)) "login_md5" else "login_ecsrp5", RouterPerf.msSince(loginNs))
            c.progress?.invoke(2)
            if (s.isConnected) runCatching { blockingCall(RouterError.Phase.Read, Timeouts.READ_MS, s::close) { RouterReads.identity(s) } }
            RouterPerf.connected(c.id)
            if (c.closed) throw RouterError(RouterError.Kind.Closed, "closed while connecting")
            c.session = s
            setState(c.id, ConnState(ConnPhase.Warm, mode = s.sessionMode))
            // Diluncurkan terpisah oleh pemanggil; tidak boleh memanggil use() di sini (Mutex tidak reentrant).
            if (!isAux(c.id)) runCatching { onConnected(c.id, ConnectInfo(s.sessionMode, latency)) }
            return s
        } catch (e: Throwable) {
            runCatching { s.close() }
            if (e is CancellationException) { setState(c.id, ConnState(ConnPhase.Cold)); throw e }
            val err = RouterError.from(e)
            RouterPerf.record("connect_fail:${err.phase?.name?.lowercase() ?: "other"}:${err.kind.name.lowercase()}", 0.0)
            if (!c.closed) setState(c.id, ConnState(ConnPhase.Failed, err))
            throw err
        } finally {
            c.connecting = null
        }
    }

    /**
     * Jalankan [block] dengan sesi router [routerId] di Dispatchers.IO, di bawah Mutex router itu.
     * Tahap TCP, login, dan baca masing-masing dibatasi [Timeouts]; galat apa pun dipetakan ke [RouterError]
     * dan sesi ditutup supaya panggilan berikutnya menyambung ulang.
     */
    suspend fun <T> use(
        routerId: String,
        timeoutMs: Long = Timeouts.READ_MS,
        op: String = "use",
        heavy: Boolean = false,
        block: (WinboxSession) -> T,
    ): T {
        val c = conns.getOrPut(routerId) { Conn(routerId) }
        val waitNs = RouterPerf.now()
        // 0 = antre, 1 = berjalan, 2 = ditinggal pemanggil sebelum sempat berjalan.
        val state = AtomicInteger(0)
        // Dijalankan di scope pool, BUKAN di coroutine pemanggil: bila pemanggil batal (pindah tab, Query
        // dievaluasi ulang) saat bacaan sedang berjalan, bacaan diselesaikan dan sesi tetap hangat.
        // Sebelumnya pembatalan menutup socket → login ulang (≥ 3 dtk di v6). Lihat SessionReuseTest.
        val job = scope.async(Dispatchers.IO) {
            c.lock.lock(heavy)
            try {
                if (!state.compareAndSet(0, 1)) throw CancellationException("ditinggal pemanggil")
                RouterPerf.record("mutex_wait:$op", RouterPerf.msSince(waitNs))
                val holdNs = RouterPerf.now()
                try { useLocked(c, routerId, timeoutMs, block) } finally { RouterPerf.record("hold:$op", RouterPerf.msSince(holdNs)) }
            } finally {
                c.lock.unlock()
            }
        }
        try {
            return job.await()
        } catch (e: CancellationException) {
            // Masih antre → buang dari antrean. Sudah berjalan → biarkan selesai (hasil dibuang).
            if (state.compareAndSet(0, 2)) job.cancel()
            throw e
        }
    }

    private suspend fun <T> useLocked(c: Conn, routerId: String, timeoutMs: Long, block: (WinboxSession) -> T): T {
        return run {
            if (c.closed) throw RouterError(RouterError.Kind.Closed, "closed")
            c.lastUsed = System.currentTimeMillis()
            evict(routerId)
            val s = c.session ?: connect(c)
            try {
                blockingCall(RouterError.Phase.Read, timeoutMs, s::close) { block(s) }.also { c.lastUsed = System.currentTimeMillis() }
            } catch (e: Throwable) {
                c.session = null
                runCatching { s.close() }
                if (e is CancellationException) { setState(routerId, ConnState(ConnPhase.Cold)); throw e }
                val err = RouterError.from(e, RouterError.Phase.Read)
                setState(routerId, ConnState(ConnPhase.Failed, err))
                throw err
            }
        }
    }

    fun state(routerId: String): ConnState = _states.value[routerId] ?: ConnState()

    /**
     * Tutup sesi satu router (mis. setelah kredensial diubah atau router dihapus).
     * Tidak menunggu Mutex: socket ditutup langsung, jadi panggilan yang sedang berjalan gagal cepat
     * dan melepas Mutex sendiri. Menunggu Mutex di sini dulu membuat Simpan tertahan sampai
     * sambungan ke router tak terjangkau habis waktunya.
     */
    suspend fun close(routerId: String) {
        if (!isAux(routerId)) close(terminalKey(routerId))
        val c = conns.remove(routerId) ?: run { _states.update { it - routerId }; return }
        c.closed = true
        withContext(Dispatchers.IO) {
            runCatching { c.connecting?.close() }
            runCatching { c.session?.close() }
        }
        c.session = null
        _states.update { it - routerId }
    }

    /** True bila router punya sesi WinBox yang sedang terbuka (login instan, Bagian 1). */
    fun isWarm(routerId: String): Boolean = conns[routerId]?.session != null

    /**
     * Login dari layar Login (Bagian 1). Sesi hangat dipakai ulang tanpa jaringan. Selain itu sambung dengan
     * batas waktu per tahap; [onStep] menerima 0 (TCP), 1 (login), 2 (baca info), 3 (selesai). Galat dilempar
     * sebagai [RouterError] dengan tahapnya.
     */
    suspend fun login(routerId: String, onStep: (Int) -> Unit): ConnectInfo? {
        val c = conns.getOrPut(routerId) { Conn(routerId) }
        if (c.session != null) { onStep(3); return null }
        c.progress = onStep
        try {
            use(routerId, Timeouts.READ_MS, "login") { }
        } finally {
            c.progress = null
        }
        onStep(3)
        return state(routerId).mode?.let { ConnectInfo(it, 0) }
    }

    /** Hangatkan sesi tanpa menunggu (pindah router). */
    fun warm(routerId: String) {
        scope.launch(Dispatchers.IO) { runCatching { use(routerId) { } } }
    }
}
