package id.smartwimbox.ui

import com.openui.compose.OpenUIState

/**
 * State OpenUI milik app untuk layar yang sering ditinggal lalu dibuka lagi (dashboard Pantau, pesan
 * chat terakhir). OpenUI mempertahankan sesi (hasil Query, state form) selama [OpenUIState] milik app
 * belum ditutup; saat tak ada view yang menempel, polling-nya dijeda. Jadi kembali ke tab = angka
 * terakhir di frame pertama, lalu Query lanjut menyegarkan, tanpa parse ulang dan tanpa skeleton.
 *
 * LRU: entri tertua ditutup (sesinya dilepas) bila lebih dari [max]. Hanya diakses dari main thread.
 */
class KeptViews(private val max: Int = 16) {
    class Entry(val state: OpenUIState, private val original: String, private val seeded: String) {
        /** Source yang dirender: versi berisi cache bila source tidak berubah sejak entri dibuat. */
        fun display(source: String) = if (source == original) seeded else source
    }

    private val map = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>): Boolean {
            val drop = size > max
            if (drop) runCatching { eldest.value.state.close() }
            return drop
        }
    }

    val size: Int get() = map.size

    fun obtain(key: String, saved: String?, source: String, seed: (String) -> String): Entry =
        map[key] ?: Entry(if (saved.isNullOrBlank()) OpenUIState() else OpenUIState(saved), source, seed(source)).also { map[key] = it }

    /** Tutup semua entri yang kuncinya diawali [prefix] (mis. tarik-segarkan satu dashboard). */
    fun drop(prefix: String) {
        val it = map.entries.iterator()
        while (it.hasNext()) { val e = it.next(); if (e.key.startsWith(prefix)) { runCatching { e.value.state.close() }; it.remove() } }
    }

    fun clear() { map.values.forEach { runCatching { it.state.close() } }; map.clear() }
}
