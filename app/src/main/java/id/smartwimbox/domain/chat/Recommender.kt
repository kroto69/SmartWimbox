package id.smartwimbox.domain.chat

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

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
        "kondisi_router" to tr(R.string.s_gimana_kondisi_router_09a50),
        "client_terboros" to tr(R.string.s_siapa_paling_boros_bdab0),
        "latensi_target" to tr(R.string.s_cek_latensi_ke_target_saya_ba68b),
        "cek_log" to tr(R.string.s_ada_yang_aneh_di_log_0d859),
        "cari_client" to tr(R.string.s_cek_client_b5148),
        "trafik_interface" to tr(R.string.s_interface_tersibuk_8c2ce),
        "trafik_30_menit" to tr(R.string.s_trafik_30_menit_terakhir_8b52a),
        "putus_sambung" to tr(R.string.s_siapa_yang_putus_sambung_a1ea1),
        "log_terbaru" to tr(R.string.s_log_terbaru_01370),
        "status_pantauan" to tr(R.string.s_pantauan_berjalan_9358d),
        "laporan" to tr(R.string.s_laporan_terakhir_3a2b8),
        "netwatch" to tr(R.string.s_cek_netwatch_020e5),
        "pantau_selama" to tr(R.string.s_pantau_trafik_1_jam_a6323),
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
