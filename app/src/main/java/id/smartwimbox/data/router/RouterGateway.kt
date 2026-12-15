package id.smartwimbox.data.router

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import tik.foundation.winbox.LiveTable
import tik.foundation.winbox.M2Message
import tik.foundation.winbox.WinboxPaths
import tik.foundation.winbox.WinboxSubscriber
import tik.foundation.winbox.getAllRows
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * ADR-023: tiga jalur per router, terpisah supaya satu tidak menahan yang lain.
 *
 * - **Baca** ([SessionPool], WinboxSession + Mutex): tabel sesuai permintaan, keepalive, reconnect cepat.
 * - **Push** ([PushClient] = WinboxSubscriber + LiveTable): satu koneksi per router untuk banyak path. Isi awal
 *   diambil dari sesi baca, perubahan datang sendiri. Hanya EC-SRP5; router MD5 → [LiveMode.Polling] (DataHub
 *   tetap memanggil sesi baca seperti biasa). Path dilepas 5 dtk setelah penonton terakhir pergi.
 * - **Alat** (sesi terminal terpisah, `SessionPool.terminalKey`): ping ICMP, `:resolve`, perintah baca jaringan,
 *   dan eksekusi tulis HANYA lewat SafeApply. Tidak pernah memegang Mutex sesi baca.
 *
 * Push dipakai oleh [RouterRepository] (interface + counter, PPP aktif) bila tabelnya siap; kalau tidak, repo
 * membaca lewat sesi baca. Tidak ada data yang hilang saat push mati, hanya lebih lambat.
 */
class RouterGateway(
    private val scope: CoroutineScope,
    private val pool: SessionPool,
    private val credsFor: suspend (String) -> RouterCreds?,
    /** Membuka klien push (TCP + login). Bisa diganti di test. */
    private val openPush: (RouterCreds) -> PushClient = { WinboxPushClient.open(it) },
    /** Isi awal tabel (lewat sesi baca). Bisa diganti di test. */
    private val initialRows: suspend (routerId: String, path: List<Int>, withStats: Boolean) -> List<M2Message> = { id, path, stats ->
        pool.use(id, 15_000, "live_init", heavy = true) { it.getAllRows(path, stats) }
    },
    private val clock: () -> Long = System::currentTimeMillis,
    private val releaseDelayMs: Long = 5_000,
) {
    enum class LiveMode { Off, Connecting, Push, Polling, Failed }

    /** Klien push (WinboxSubscriber di app, palsu di test). */
    interface PushClient : AutoCloseable {
        val mode: String
        fun subscribe(path: List<Int>, withStats: Boolean, onUpdate: (List<M2Message>) -> Unit)
        fun unsubscribe(path: List<Int>)
    }

    /** Path yang dipakai app lewat push. */
    enum class Live(val path: List<Int>, val withStats: Boolean) {
        Interface(WinboxPaths.INTERFACE, true),
        PppActive(WinboxPaths.PPP_ACTIVE, false),
    }

    private class Table(val live: Live) {
        val table = LiveTable<M2Message> { it }
        @Volatile var ready = false
        @Volatile var at = 0L
        val version = AtomicLong(0)
        val refs = AtomicInteger(0)
        @Volatile var pinned = false
        val listeners = CopyOnWriteArrayList<(Long) -> Unit>()
        var job: Job? = null
    }

    private class RouterLive(val id: String) {
        @Volatile var client: PushClient? = null
        /** Satu pembukaan klien push sekaligus per router. */
        val open = Mutex()
        @Volatile var failures = 0
        @Volatile var retryAt = 0L
        val tables = ConcurrentHashMap<Live, Table>()
        @Volatile var stopped = false
    }

    private val routers = ConcurrentHashMap<String, RouterLive>()
    private val _modes = MutableStateFlow<Map<String, LiveMode>>(emptyMap())
    /** Status jalur push per router (diagnostik, panel proses). */
    val modes: StateFlow<Map<String, LiveMode>> = _modes
    /** Jumlah pembaruan push yang diterima per router (diagnostik, test). */
    val pushes = ConcurrentHashMap<String, AtomicLong>()

    fun mode(routerId: String): LiveMode = _modes.value[routerId] ?: LiveMode.Off
    private fun setMode(id: String, m: LiveMode) = _modes.update { it + (id to m) }

    // ---------------- Hangatkan saat router dipilih ----------------

    /**
     * Dipanggil saat router dipilih/masuk: sesi baca dihangatkan, klien push dibuka, PPP aktif dipasang permanen
     * (dipakai snapshot + pencarian client). Interface dipasang hanya selama ada penonton ([watch]).
     */
    fun prewarm(routerId: String) {
        val r = routers.getOrPut(routerId) { RouterLive(routerId) }
        r.stopped = false
        pool.warm(routerId)
        pin(routerId, Live.PppActive)
    }

    /** Pindah router / keluar: tutup push dan buang tabel. */
    fun stop(routerId: String) {
        val r = routers.remove(routerId) ?: return
        r.stopped = true
        r.tables.values.forEach { it.job?.cancel() }
        scope.launch(Dispatchers.IO) { runCatching { r.client?.close() } }
        setMode(routerId, LiveMode.Off)
    }

    // ---------------- Penonton ----------------

    /**
     * Aliran "versi" tabel [live] router [routerId]: memancar tiap ada perubahan push, maks 4×/dtk (sample 250 ms).
     * Selama dikoleksi, tabel tetap berlangganan; 5 dtk setelah kolektor terakhir pergi, berhenti berlangganan.
     */
    @OptIn(FlowPreview::class)
    fun watch(routerId: String, live: Live): Flow<Long> = callbackFlow {
        val t = acquire(routerId, live)
        val l: (Long) -> Unit = { v -> trySend(v) }
        t?.listeners?.add(l)
        if (t?.ready == true) trySend(t.version.get())
        awaitClose { t?.listeners?.remove(l); release(routerId, live) }
    }.conflate().sample(250)

    /** Baris tabel push bila siap (jalur push hidup), beserta jamnya; null = pakai sesi baca. */
    fun rows(routerId: String, live: Live): Pair<Long, List<M2Message>>? {
        val t = routers[routerId]?.tables?.get(live) ?: return null
        if (!t.ready || mode(routerId) != LiveMode.Push) return null
        return t.at to t.table.snapshot()
    }

    private fun pin(routerId: String, live: Live) {
        val t = acquire(routerId, live) ?: return
        t.pinned = true
    }

    private fun acquire(routerId: String, live: Live): Table? {
        val r = routers.getOrPut(routerId) { RouterLive(routerId) }
        if (r.stopped) return null
        val t = r.tables.getOrPut(live) { Table(live) }
        if (t.refs.incrementAndGet() == 1 && t.job?.isActive != true && !t.ready) t.job = scope.launch(Dispatchers.IO) { start(r, t) }
        return t
    }

    private fun release(routerId: String, live: Live) {
        val r = routers[routerId] ?: return
        val t = r.tables[live] ?: return
        if (t.refs.decrementAndGet() > 0 || t.pinned) return
        scope.launch {
            delay(releaseDelayMs)
            if (t.refs.get() <= 0 && !t.pinned && r.tables.remove(live, t)) {
                t.job?.cancel()
                withContext(Dispatchers.IO) { runCatching { r.client?.unsubscribe(live.path) } }
            }
        }
    }

    // ---------------- Klien push & tabel ----------------

    private suspend fun client(r: RouterLive): PushClient? {
        r.client?.let { return it }
        if (mode(r.id) == LiveMode.Polling) return null
        if (clock() < r.retryAt) return null
        val creds = credsFor(r.id) ?: return null
        setMode(r.id, LiveMode.Connecting)
        return try {
            val c = withTimeout(Timeouts.TCP_MS + Timeouts.LOGIN_MS) { withContext(Dispatchers.IO) { openPush(creds) } }
            if (r.stopped) { runCatching { c.close() }; return null }
            r.client = c; r.failures = 0
            setMode(r.id, LiveMode.Push)
            RouterPerf.record("live_connect", 0.0)
            c
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (isMd5Only(e)) {
                setMode(r.id, LiveMode.Polling)
                RouterPerf.record("live_polling_md5", 0.0)
            } else {
                r.failures++
                r.retryAt = clock() + backoffMs(r.failures)
                setMode(r.id, LiveMode.Failed)
                RouterPerf.record("live_fail", 0.0)
            }
            null
        }
    }

    private suspend fun start(r: RouterLive, t: Table) {
        val c = r.open.withLock { client(r) } ?: return
        val buffer = mutableListOf<M2Message>()
        val lock = Any()
        var live = false
        try {
            c.subscribe(t.live.path, t.live.withStats) { rows ->
                pushes.getOrPut(r.id) { AtomicLong() }.incrementAndGet()
                val apply = synchronized(lock) { if (!live) { buffer += rows; false } else true }
                if (apply && t.table.applyUpdate(rows)) changed(t)
            }
            val init = initialRows(r.id, t.live.path, t.live.withStats)
            t.table.setInitial(init)
            synchronized(lock) { live = true; t.table.applyUpdate(buffer); buffer.clear() }
            t.ready = true
            changed(t)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Push putus/galat: tutup klien supaya penonton berikutnya menyambung ulang (dengan jeda backoff).
            runCatching { r.client?.close() }
            r.client = null
            r.failures++
            r.retryAt = clock() + backoffMs(r.failures)
            if (mode(r.id) != LiveMode.Polling) setMode(r.id, LiveMode.Failed)
            t.ready = false
            if (t.pinned && !r.stopped) {
                delay(backoffMs(r.failures))
                if (!r.stopped) start(r, t)
            }
        }
    }

    private fun changed(t: Table) {
        t.at = clock()
        val v = t.version.incrementAndGet()
        t.listeners.forEach { runCatching { it(v) } }
    }

    /** Sesi baca melihat koneksi putus: push kemungkinan ikut putus, sambung ulang semua tabel router itu. */
    fun resync(routerId: String) {
        val r = routers[routerId] ?: return
        runCatching { r.client?.close() }
        r.client = null
        r.retryAt = 0
        if (mode(routerId) == LiveMode.Push) setMode(routerId, LiveMode.Connecting)
        r.tables.values.forEach { t ->
            t.ready = false
            t.job?.cancel()
            t.job = scope.launch(Dispatchers.IO) { start(r, t) }
        }
    }

    companion object {
        fun backoffMs(failures: Int): Long = minOf(60_000L, 2_000L shl (failures - 1).coerceIn(0, 5))

        /** WinboxSubscriber menolak login non-EC-SRP5 (router lama, MD5). */
        fun isMd5Only(e: Throwable): Boolean = generateSequence(e) { it.cause }.any { (it.message ?: "").contains("EC-SRP5", true) }
    }
}

/** Klien push asli: WinboxSubscriber (sesi TCP sendiri). */
class WinboxPushClient private constructor(private val sub: WinboxSubscriber) : RouterGateway.PushClient {
    override val mode: String get() = sub.sessionMode
    override fun subscribe(path: List<Int>, withStats: Boolean, onUpdate: (List<M2Message>) -> Unit) = sub.subscribe(path, onUpdate, withStats)
    override fun unsubscribe(path: List<Int>) = sub.unsubscribe(path)
    override fun close() = sub.close()

    companion object {
        fun open(c: RouterCreds): WinboxPushClient {
            val s = WinboxSubscriber(c.host, c.port, Timeouts.TCP_MS.toInt())
            try { s.connect(); s.login(c.username, c.password) } catch (e: Throwable) { runCatching { s.close() }; throw e }
            return WinboxPushClient(s)
        }
    }
}
