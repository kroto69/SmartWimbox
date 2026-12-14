package id.smartwimbox.util

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Bagian 0/2: tick polling yang belum selesai = LEWATI, jangan antre. Satu gerbang per (router, sumber).
 * [runOrSkip] mengembalikan null bila tick sebelumnya masih berjalan; [skipped] dicatat untuk SW_PERF.
 */
class TickGate {
    private val busy = AtomicBoolean(false)
    private val skips = AtomicInteger(0)
    val running: Boolean get() = busy.get()
    val skipped: Int get() = skips.get()

    suspend fun <T> runOrSkip(block: suspend () -> T): T? {
        if (!busy.compareAndSet(false, true)) { skips.incrementAndGet(); return null }
        return try { block() } finally { busy.set(false) }
    }
}
