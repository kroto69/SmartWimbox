package id.smartwimbox.data.router

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/**
 * Kunci sesi dengan dua antrean: pembaca ringan (CPU, trafik, identity) dilayani sebelum pembaca berat
 * yang sedang antre (PPP aktif, secret, log, terminal). Jadi bacaan ringan menunggu paling banyak SATU
 * operasi yang sedang berjalan, tidak pernah di belakang antrean bacaan besar (docs/PERF-ROUTER.md).
 */
internal class LaneLock {
    private var held = false
    private val light = ArrayDeque<CompletableDeferred<Unit>>()
    private val heavy = ArrayDeque<CompletableDeferred<Unit>>()

    suspend fun lock(heavyOp: Boolean) {
        val d = CompletableDeferred<Unit>()
        synchronized(this) {
            if (!held) { held = true; return }
            (if (heavyOp) heavy else light).addLast(d)
        }
        try {
            d.await()
        } catch (e: CancellationException) {
            synchronized(this) {
                // Sudah diberi kunci tepat saat dibatalkan: lepaskan lagi supaya antrean jalan.
                if (!light.remove(d) && !heavy.remove(d)) release()
            }
            throw e
        }
    }

    fun tryLock(): Boolean = synchronized(this) { if (held) false else { held = true; true } }

    fun unlock() = synchronized(this) { release() }

    val waiting: Int get() = synchronized(this) { light.size + heavy.size }

    private fun release() {
        val next = light.removeFirstOrNull() ?: heavy.removeFirstOrNull()
        if (next == null) held = false else next.complete(Unit)
    }
}
