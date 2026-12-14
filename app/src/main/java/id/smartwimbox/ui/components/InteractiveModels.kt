package id.smartwimbox.ui.components

import id.smartwimbox.ui.theme.Status

// Bentuk hasil tool untuk komponen interaktif (ADR-022). Tidak boleh ada tipe Android di file ini.

/** Satu baris hasil pemeriksaan (DNS/blokir): host, status, nilai singkat, detail yang bisa dibuka. */
data class NetRow(val host: String, val status: Status = Status.off, val value: String = "", val detail: String = "")

/** Hasil `dns_check` / `block_check` untuk DnsCheck / BlockCheck. */
data class NetCheckInfo(
    val title: String = "",
    val rows: List<NetRow> = emptyList(),
    val summary: String = "",
    val source: String = "",
    val error: String = "",
)

/** Satu interface untuk InterfaceList: LED status, peran, apakah relevan, trafik sekarang. */
data class IfaceRow(
    val name: String,
    val type: String = "",
    val status: Status = Status.off,
    val stateText: String = "",
    val rxText: String = "",
    val txText: String = "",
    val role: String = "",
    val relevant: Boolean = true,
)

/** Hasil `interface_list`. */
data class IfaceListInfo(
    val title: String = "",
    val rows: List<IfaceRow> = emptyList(),
    val total: Int = 0,
    val downCount: Int = 0,
    val source: String = "",
    val error: String = "",
)

/** Satu angka live (hasil `conn_stats`, atau angka lain): label, nilai, satuan, status, keterangan. */
data class MetricInfo(
    val label: String = "",
    val value: String = "",
    val unit: String = "",
    val status: Status = Status.off,
    val sub: String = "",
    val source: String = "",
    val error: String = "",
)

/**
 * Satu tombol ActionRow/VerdictHero. [feature] = fitur app (start_monitor, make_report, ping_now, open_tab,
 * open_iface, ask); [value] = nilai fitur (menit, jam, nama tab/interface, atau teks pertanyaan untuk ask);
 * [run] = 1 atau 2 untuk menjalankan aksi `run1`/`run2` (mis. `Action([@Run(pg)])` = muat ulang kartu yang sama).
 */
data class ActionItem(val label: String, val feature: String = "", val value: String = "", val run: Int = 0)
