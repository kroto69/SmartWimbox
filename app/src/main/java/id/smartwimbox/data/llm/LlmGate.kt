package id.smartwimbox.data.llm

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * ADR-021: pembatas laju di HP.
 * - Satu permintaan agent berjalan sekaligus ([agent]).
 * - Setelah 429: semua permintaan latar (ringkasan) dan perbaikan otomatis ditahan sampai [blockedUntil].
 * - Ringkasan latar tidak berjalan bersamaan dengan chat dan tidak dalam [QUIET_AFTER_CHAT_MS] setelah chat.
 * - Hitung permintaan/menit (jendela geser) untuk panel audit.
 * Murni dengan jam dari luar supaya bisa dites (LlmGateTest).
 */
class LlmGate(private val clock: () -> Long = System::currentTimeMillis) {
    private val mutex = Mutex()
    @Volatile var busy = false; private set
    @Volatile var blockedUntil = 0L; private set
    @Volatile private var lastChatAt = 0L
    private val stamps = ArrayDeque<Long>()

    /** Jalankan [block] sebagai satu-satunya permintaan agent yang berjalan. */
    suspend fun <T> agent(block: suspend () -> T): T = mutex.withLock {
        busy = true
        try { block() } finally { busy = false; lastChatAt = clock() }
    }

    @Synchronized fun onRequest() {
        val now = clock()
        stamps.addLast(now)
        while (stamps.isNotEmpty() && now - stamps.first() > 60_000) stamps.removeFirst()
    }

    @Synchronized fun perMinute(): Int {
        val now = clock()
        while (stamps.isNotEmpty() && now - stamps.first() > 60_000) stamps.removeFirst()
        return stamps.size
    }

    /** Catat 429: tahan sampai Retry-After (bawaan 30 dtk bila tidak ada). */
    fun onRateLimited(retryAfterSec: Int?) {
        val until = clock() + (retryAfterSec ?: DEFAULT_COOLDOWN_SEC) * 1000L
        if (until > blockedUntil) blockedUntil = until
    }

    fun cooldownLeftSec(): Int = ((blockedUntil - clock() + 999) / 1000).toInt().coerceAtLeast(0)

    /** Boleh menjalankan pekerjaan LLM latar (ringkasan)? */
    fun canBackground(): Boolean {
        val now = clock()
        return !busy && now >= blockedUntil && now - lastChatAt >= QUIET_AFTER_CHAT_MS
    }

    /** Boleh perbaikan otomatis (sekali, tidak setelah 429)? */
    fun canRepair(lastErrorKind: LlmError.Kind?): Boolean = lastErrorKind != LlmError.Kind.RateLimit && clock() >= blockedUntil

    /** Coba ulang otomatis sekali setelah 429 hanya bila tunggunya singkat. */
    fun autoRetryDelayMs(e: LlmError): Long? {
        if (e.kind != LlmError.Kind.RateLimit) return null
        val sec = e.retryAfterSec ?: NO_HEADER_RETRY_SEC
        return if (sec <= AUTO_RETRY_MAX_SEC) sec * 1000L else null
    }

    companion object {
        const val DEFAULT_COOLDOWN_SEC = 30
        const val AUTO_RETRY_MAX_SEC = 8
        const val NO_HEADER_RETRY_SEC = 3
        const val QUIET_AFTER_CHAT_MS = 20_000L
    }
}
