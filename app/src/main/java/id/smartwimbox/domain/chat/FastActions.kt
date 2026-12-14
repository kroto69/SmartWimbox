package id.smartwimbox.domain.chat

import id.smartwimbox.domain.monitor.MonitorMetrics

/**
 * Perintah AKSI yang diurai lokal tanpa LLM (Bagian 2.6 dan 6): hasilnya membuka formulir/lembar yang sudah terisi,
 * bukan menjalankan apa pun. Sandi yang diketik pengguna tidak pernah keluar dari HP lewat jalur ini.
 */
sealed interface FastAction {
    /** "pantau trafik 1 jam", "pantau cpu sampai dihentikan". */
    data class Monitor(val minutes: Int?, val metrics: Set<String>, val untilStopped: Boolean) : FastAction
    /** Bagian 6: "buatkan pppoe nama Jooni sandi 222 profile hemat" → formulir terisi (sandi tidak keluar dari HP). */
    data class Crud(val form: id.smartwimbox.domain.crud.CrudForm) : FastAction
}

object FastActions {
    private val monitorHeads = setOf("pantau", "pantaukan", "monitor", "awasi")

    fun parse(text: String): FastAction? {
        id.smartwimbox.domain.crud.CrudParser.parse(text)?.let { return FastAction.Crud(it) }
        val t = IntentRouter.tokens(text)
        if (t.isEmpty() || t.size > 10) return null
        return monitor(t)
    }

    private fun monitor(t: List<String>): FastAction.Monitor? {
        if (t.first() !in monitorHeads) return null
        // "pantauan" = status pantauan (jalur cepat lain); "pantau" tanpa durasi/metrik = biar model atau lembar kosong.
        val until = "dihentikan" in t || "terus" in t || ("sampai" in t && "berhenti" in t) || "stop" in t
        val minutes = IntentRouter.minutesOf(t)
        val metrics = MonitorMetrics.fromWords(t)
        if (minutes == null && !until && metrics.isEmpty() && "selama" !in t) return null
        return FastAction.Monitor(if (until) null else minutes ?: 60, metrics, until)
    }
}
