package id.smartwimbox.util

import id.smartwimbox.data.router.RouterPerf

/**
 * Pencatat waktu sisi UI (docs/PERF.md), ditulis ke tabel yang sama dengan [RouterPerf] (tag SW_PERF).
 * Hanya angka dan nama operasi, tanpa isi data.
 *
 *  tab_return:<tab>  ketuk tab -> komposisi pertama komponen yang sudah berisi angka router.
 *  ui_emit           berapa kali source streaming diterbitkan ke UI.
 *  ui_scroll         auto-scroll yang benar-benar dijalankan selama streaming.
 */
object UiPerf {
    @Volatile private var mark: Pair<String, Long>? = null
    @Volatile private var askMark: Long? = null

    /** Pertanyaan dijawab jalur cepat: ukur ketuk -> kartu pertama berisi angka router. */
    fun askTapped() { askMark = System.nanoTime() }

    /** Dipanggil dari klik tab. Hanya Pantau yang diukur (angka router pertama). */
    fun tabTapped(tab: String) {
        mark = if (tab == "Pantau") tab to System.nanoTime() else null
    }

    /** Dipanggil komponen saat dikomposisi DENGAN data (bukan skeleton). Mencatat sekali per ketukan tab. */
    fun dataShown() {
        askMark?.let { a -> askMark = null; RouterPerf.record("fastpath_card", (System.nanoTime() - a) / 1_000_000.0) }
        val m = mark ?: return
        mark = null
        RouterPerf.record("tab_return:${m.first.lowercase()}", (System.nanoTime() - m.second) / 1_000_000.0)
    }

    fun count(op: String) = RouterPerf.record(op, 0.0)

    private val counters = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()

    /** Hitung komposisi ulang (pengganti Layout Inspector di build release). Murah: satu increment. */
    fun recompose(name: String) { counters.getOrPut(name) { java.util.concurrent.atomic.AtomicInteger() }.incrementAndGet() }

    /** Tulis lalu nolkan penghitung, mis. setelah satu jawaban selesai di-stream. */
    fun flushCounters(tag: String) {
        counters.forEach { (k, v) -> RouterPerf.record("$tag:$k", 0.0, rows = v.getAndSet(0)) }
    }
}
