package id.smartwimbox.domain.datahub

import id.smartwimbox.data.router.RouterPerf
import id.smartwimbox.util.TickGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Bagian 2: satu poller bersama per (routerId, sumber), hanya hidup selama ada yang melihat.
 *
 * - Data sebagai StateFlow `stateIn(WhileSubscribed(5_000), cache)`: pelanggan terakhir pergi → poller berhenti
 *   5 dtk kemudian. Tiga kartu satu sumber = satu poller = satu panggilan per tick.
 * - App ke latar (ON_STOP) atau layar mati → SEMUA poller menunggu (tidak memanggil router) sampai kembali.
 * - Hemat baterai / baterai < 20 % → interval 2×.
 * - Tick yang belum selesai dilewati ([TickGate]); gagal → backoff 2/4/8 … maks 30 dtk, nilai terakhir tetap
 *   ditampilkan dengan jamnya ([Snap.at]) dan galat terakhir ([Snap.error]).
 * - Pindah router / keluar → [stopRouter] menghentikan semua poller router lama seketika.
 *
 * Monitoring aktif (MonitorService) TIDAK lewat hub: itu satu-satunya pembacaan di latar belakang.
 */
class DataHub(
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val stopTimeoutMs: Long = 5_000,
) {
    data class Snap<T>(val value: T? = null, val at: Long = 0, val error: String? = null, val failures: Int = 0)

    /** Sinyal siklus hidup (diisi MainActivity / receiver). */
    val foreground = MutableStateFlow(true)
    val screenOn = MutableStateFlow(true)
    val powerSave = MutableStateFlow(false)
    private val active = combine(foreground, screenOn) { f, s -> f && s }.stateIn(scope, SharingStarted.Eagerly, true)
    /** True bila pembacaan router dari UI sedang ditahan (app di latar / layar mati). */
    val paused: Boolean get() = !(foreground.value && screenOn.value)

    private class Source<T>(val key: String, val routerId: String, val job: Job, val flow: StateFlow<Snap<T>>) {
        val gate = TickGate()
        val calls = AtomicInteger(0)
        /** Bangunkan tick lebih awal (push dari router, ADR-023). */
        val wake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        @Volatile var last: Snap<T> = Snap()
    }

    private val sources = ConcurrentHashMap<String, Source<*>>()

    companion object {
        const val SYSTEM = "system"
        const val IFACE = "iface"
        const val PING = "ping"
        const val ROUTER_IF = "router_if"

        /** Interval saat terlihat (Bagian 2.5), ms. Disetel dari pengukuran di docs/PERF.md. */
        val INTERVALS = mapOf(SYSTEM to 5_000L, IFACE to 3_000L, PING to 10_000L, ROUTER_IF to 10_000L)

        /** Jeda sebelum tick berikutnya: interval normal; gagal → 2,4,8,… dtk maks 30; hemat baterai → 2×. */
        fun nextDelay(intervalMs: Long, failures: Int, powerSave: Boolean): Long {
            val base = if (failures <= 0) intervalMs else minOf(30_000L, 2_000L shl (failures - 1).coerceAtMost(4))
            return if (powerSave) base * 2 else base
        }
    }

    private fun key(routerId: String, name: String) = "$routerId|$name"

    /**
     * Aliran data sumber [name] milik [routerId]. Pemanggil yang sama mendapat StateFlow yang sama (satu poller).
     * [initial] = nilai cache untuk frame pertama.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> source(routerId: String, name: String, initial: T? = null, intervalMs: Long = INTERVALS[name] ?: 5_000L, load: suspend () -> T): StateFlow<Snap<T>> {
        val k = key(routerId, name)
        (sources[k] as Source<T>?)?.let { return it.flow }
        val job = SupervisorJob(scope.coroutineContext[Job])
        val child = CoroutineScope(scope.coroutineContext + job)
        lateinit var src: Source<T>
        val upstream = flow {
            emit(src.last)
            while (true) {
                // Latar belakang / layar mati: tidak ada panggilan router sama sekali.
                if (!active.value) active.first { it }
                val r = src.gate.runOrSkip {
                    src.calls.incrementAndGet()
                    val t0 = System.nanoTime()
                    try {
                        val v = load()
                        RouterPerf.record("hub:$name", (System.nanoTime() - t0) / 1e6)
                        Snap(v, clock(), null, 0)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        RouterPerf.record("hub:$name:fail", (System.nanoTime() - t0) / 1e6)
                        src.last.copy(error = (e as? id.smartwimbox.data.router.RouterError)?.userText ?: (e.message ?: "galat"), failures = src.last.failures + 1)
                    }
                }
                if (r != null) { src.last = r; emit(r) }
                kotlinx.coroutines.withTimeoutOrNull(nextDelay(intervalMs, src.last.failures, powerSave.value)) { src.wake.receive() }
            }
        }
        val init = Snap(initial, if (initial != null) 0 else 0)
        val flow = upstream.stateIn(child, SharingStarted.WhileSubscribed(stopTimeoutMs, 0), init)
        src = Source(k, routerId, job, flow).also { it.last = init }
        val prev = sources.putIfAbsent(k, src)
        if (prev != null) { job.cancel(); return (prev as Source<T>).flow }
        return flow
    }

    /** Nilai terakhir sumber bila lebih muda dari [maxAgeMs]; dipakai tool supaya Query tidak menambah panggilan. */
    @Suppress("UNCHECKED_CAST")
    fun <T> latest(routerId: String, name: String, maxAgeMs: Long): T? {
        val s = sources[key(routerId, name)] as Source<T>? ?: return null
        val l = s.last
        return l.value?.takeIf { l.at > 0 && clock() - l.at <= maxAgeMs }
    }

    /** Push dari router: jalankan tick sumber ini sekarang (bila sedang hidup), tidak menunggu interval. */
    fun kick(routerId: String, name: String) { sources[key(routerId, name)]?.wake?.trySend(Unit) }

    /** Jumlah panggilan load per sumber (test dan SW_PERF). */
    fun calls(routerId: String, name: String): Int = sources[key(routerId, name)]?.calls?.get() ?: 0

    fun isRunning(routerId: String, name: String): Boolean = (sources[key(routerId, name)]?.flow?.let { true } ?: false) &&
        (sources[key(routerId, name)]?.job?.isActive == true)

    /** Hentikan dan buang semua sumber milik [routerId] (pindah router / keluar). */
    fun stopRouter(routerId: String) {
        sources.values.filter { it.routerId == routerId }.forEach { s -> s.job.cancel(); sources.remove(s.key) }
    }

    fun stopAll() { sources.values.forEach { it.job.cancel() }; sources.clear() }
}
