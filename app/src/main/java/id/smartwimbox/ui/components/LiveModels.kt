package id.smartwimbox.ui.components

import id.smartwimbox.ui.theme.Status

// Bentuk hasil tool Pantau V4 (Prompt B/C) dan pencarian client (Prompt D). Tanpa tipe Android.

/** Satu sel kartu Sistem. `pct` -1 = persen tidak diketahui (meter tidak digambar). */
data class SysCell(
    val key: String,
    val label: String,
    val value: String,
    val unit: String = "",
    val sub: String = "",
    val pct: Int = -1,
    val status: Status = Status.normal,
)

/** Hasil tool `system_info`: sel CPU/Memori/Uptime/Suhu + baris board · versi · IP. */
data class SystemCardInfo(
    val cells: List<SysCell> = emptyList(),
    val board: String = "",
    val version: String = "",
    val host: String = "",
    val source: String = "",
    val error: String = "",
)

/** Satu sel kartu Client & Jaringan. */
data class NetCell(
    val key: String,
    val label: String,
    val value: String,
    val unit: String = "",
    val sub: String = "",
    val status: Status = Status.normal,
)

/** Hasil tool `network_summary`. */
data class NetworkInfo(val cells: List<NetCell> = emptyList(), val source: String = "", val error: String = "")

/** Satu interface di selektor trafik. */
data class IfaceChip(val name: String, val kind: String = "", val rxText: String = "", val txText: String = "", val totalBps: Double = 0.0)

/**
 * Hasil tool `traffic_live`: interface terpilih + seri 60 detik. `t` = detik sebelum sekarang (0..60),
 * `rx`/`tx` bps pada titik yang sama. Throughput dihitung app dari selisih counter byte.
 */
data class TrafficLiveInfo(
    val name: String = "",
    val kind: String = "",
    val locked: Boolean = false,
    val rxText: String = "",
    val txText: String = "",
    val rxPeakText: String = "",
    val txPeakText: String = "",
    val t: List<Double> = emptyList(),
    val rx: List<Double> = emptyList(),
    val tx: List<Double> = emptyList(),
    val top: List<IfaceChip> = emptyList(),
    val all: List<IfaceChip> = emptyList(),
    val source: String = "",
    val error: String = "",
)

/** Seri ping satu target. `points` ms per siklus (10 dtk), -1 = tidak ada balasan (digambar sebagai celah). */
data class PingSeries(val target: String, val points: List<Double> = emptyList())

/** Baris ringkas satu target ping. `label` lokal: Cepat / Stabil / Lambat / Putus / DNS gagal. */
data class PingTargetRow(
    val target: String,
    val address: String = "",
    val lastText: String = "",
    val avgText: String = "",
    val lossPct: Int = 0,
    val label: String = "",
    val status: Status = Status.off,
    val note: String = "",
)

/**
 * Hasil tool `ping_live`. `mode`: router (ping dari router lewat terminal Wimb0x), hp (fallback waktu koneksi
 * TCP dari HP, diberi label jelas), atau kosong saat belum ada siklus. `avgMs` -1 = belum ada balasan.
 */
data class PingLiveInfo(
    val series: List<PingSeries> = emptyList(),
    val rows: List<PingTargetRow> = emptyList(),
    val avgMs: Double = -1.0,
    val mode: String = "",
    val note: String = "",
    val windowText: String = "",
    val source: String = "",
    val error: String = "",
)

/** Status akun PPP di hasil pencarian. */
@Suppress("EnumEntryName", "EnumNaming")
enum class ClientState { online, offline, disabled }

/** Satu akun yang cocok. `hl` = pasangan [awal, akhir) bagian `text` yang cocok (untuk ditebalkan). */
data class ClientMatch(
    val name: String,
    val address: String = "",
    val state: ClientState = ClientState.offline,
    val profile: String = "",
    val matchedIn: String = "nama",
    val text: String = "",
    val hl: List<Int> = emptyList(),
)

/** Hasil tool `search_clients`. Bila tepat satu yang cocok, `detail` berisi detail client itu. */
data class ClientSearchResult(
    val title: String = "",
    val rows: List<ClientMatch> = emptyList(),
    val total: Int = 0,
    val source: String = "",
    val query: String = "",
    val note: String = "",
    val didYouMean: Boolean = false,
    val detail: ClientInfo? = null,
    val error: String = "",
)
