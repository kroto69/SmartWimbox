package id.smartwimbox.domain.chat

import id.smartwimbox.data.db.ActionEventEntity
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.pow

/**
 * Bagian 5: chip "Sering kamu tanya" dari kebiasaan LOKAL (tabel action_events: intent tersanitasi, sumber, waktu,
 * router; tanpa data router, nama client, atau IP).
 *
 * Skor per intent = Σ peluruhan(umur, half-life 7 hari) × (1 + 0,5 bila bucket 4-jam sama dengan sekarang)
 * × (1 + 0,3 bila router sama dengan router aktif). Intent tersembunyi (tahan chip) dibuang.
 */
object Recommender {
    const val HALF_LIFE_MS = 7 * 24 * 3_600_000L
    const val MIN = 4
    const val MAX = 6
    const val MAX_CONTEXTUAL = 2

    /** Teks chip per intent. Teks ini dijawab jalur cepat (tanpa LLM) — dicek di test. */
    val CHIP = linkedMapOf(
        "kondisi_router" to "Gimana kondisi router?",
        "client_terboros" to "Siapa paling boros?",
        "latensi_target" to "Cek latensi ke target saya",
        "cek_log" to "Ada yang aneh di log?",
        "cari_client" to "Cek client",
        "trafik_interface" to "Interface tersibuk?",
        "trafik_30_menit" to "Trafik 30 menit terakhir",
        "putus_sambung" to "Siapa yang putus-sambung?",
        "log_terbaru" to "Log terbaru",
        "status_pantauan" to "Pantauan berjalan",
        "laporan" to "Laporan terakhir",
        "netwatch" to "Cek netwatch",
        "pantau_selama" to "Pantau trafik 1 jam",
    )
    /** Bawaan tanpa riwayat (urutan = prioritas). */
    val DEFAULTS = listOf("kondisi_router", "client_terboros", "latensi_target", "cek_log", "cari_client")

    fun bucket(t: Long, tz: TimeZone = TimeZone.getDefault()): Int =
        Calendar.getInstance(tz).apply { timeInMillis = t }.get(Calendar.HOUR_OF_DAY) / 4

    fun scores(events: List<ActionEventEntity>, now: Long, routerId: String?, tz: TimeZone = TimeZone.getDefault()): Map<String, Double> {
        val b = bucket(now, tz)
        val out = HashMap<String, Double>()
        for (e in events) {
            if (e.intentKey !in CHIP) continue
            val age = (now - e.t).coerceAtLeast(0)
            var s = 0.5.pow(age.toDouble() / HALF_LIFE_MS)
            if (bucket(e.t, tz) == b) s *= 1.5
            if (routerId != null && e.routerId == routerId) s *= 1.3
            out[e.intentKey] = (out[e.intentKey] ?: 0.0) + s
        }
        return out
    }

    /**
     * Daftar chip: maks [MAX_CONTEXTUAL] saran kontekstual di depan (CPU tinggi, latensi buruk, pola log), lalu intent
     * berskor tertinggi, dilengkapi bawaan sampai [MIN]..[MAX] chip.
     */
    fun chips(
        events: List<ActionEventEntity>, now: Long, routerId: String?, hidden: Set<String>,
        contextual: List<String> = emptyList(), tz: TimeZone = TimeZone.getDefault(),
    ): List<Chip> {
        val ctx = contextual.take(MAX_CONTEXTUAL).map { Chip(it, null) }
        val ranked = scores(events, now, routerId, tz).entries
            .filter { it.key !in hidden }
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .map { it.key }
        val keys = (ranked + DEFAULTS.filter { it !in hidden }).distinct().take(MAX)
        val habit = keys.map { Chip(CHIP.getValue(it), it) }
        val all = (ctx + habit).distinctBy { it.text }
        return all.take(maxOf(MIN, minOf(MAX + ctx.size, all.size)).coerceAtMost(MAX + MAX_CONTEXTUAL))
    }

    /** [key] null = saran kontekstual (tidak bisa disembunyikan permanen). */
    data class Chip(val text: String, val key: String?)

    /** Intent dari teks chip (untuk mencatat kebiasaan saat chip diketuk). */
    fun keyOf(text: String): String? = CHIP.entries.firstOrNull { it.value == text }?.key
}
