package id.smartwimbox.ui.components

import id.smartwimbox.ui.theme.Status

// Data class bersama: bentuk output tool lokal = bentuk props komponen (PRD §26.2).
// Tidak boleh ada tipe Android di file ini (export spec berjalan di JVM).

/** Satu fakta pendek: label + nilai berformat. */
data class Fact(val label: String, val value: String, val status: Status = Status.normal)

/** Satu angka ringkasan. */
data class Stat(val label: String, val value: String, val unit: String = "", val status: Status = Status.normal)

/** Satu baris tabel trafik. Sama persis dengan baris hasil tool `top_clients`/`interface_traffic`/`ppp_events`. */
data class TrafficRow(
    val name: String,
    val valueText: String,
    val pct: Int = 0,
    val status: Status = Status.normal,
    val badge: String = "",
    val detail: String = "",
)

/** Satu langkah diagnosa. `fixAction` = nama aksi app (mis. enable_secret), kosong bila tidak ada. */
data class Check(
    val label: String,
    val status: Status = Status.off,
    val detail: String = "",
    val fixAction: String = "",
    val fixLabel: String = "",
    val target: String = "",
    /** Bukti detail yang tampil saat baris dibuka (ketuk). */
    val evidence: String = "",
)

/** Satu kejadian di catatan serah terima ("Sejak terakhir kamu buka"). `action` = pertanyaan lanjutan. */
data class BriefEvent(val time: String, val status: Status, val text: String, val action: String = "")

/** Latensi ke satu target dari router. */
data class LatencyRow(
    val target: String,
    val rttText: String,
    val lossPct: Int = 0,
    val status: Status = Status.normal,
    val points: List<Int> = emptyList(),
    /** Keterangan singkat (mis. "DNS gagal", "TCP 443 ok"). */
    val note: String = "",
)

/** Status satu host netwatch. */
data class HostRow(val host: String, val status: Status, val since: String = "", val comment: String = "")

/** Satu pola log hasil pengelompokan. */
data class LogGroup(
    val template: String,
    val count: Int,
    val status: Status = Status.normal,
    val example: String = "",
    val histogram: List<Int> = emptyList(),
    val action: String = "",
)

/** Satu baris log mentah (sudah disaring dari rahasia). */
data class LogLine(val time: String, val topics: String, val message: String, val status: Status = Status.normal)

/** Satu titik tren. `t` label waktu singkat (mis. "17:05"). */
data class Point(val t: String, val v: Double)

/** Arah trafik client. */
@Suppress("EnumEntryName", "EnumNaming")
enum class Direction { download, upload }

/** Aksi baris tabel yang dijalankan app tanpa AI. */
@Suppress("EnumEntryName", "EnumNaming")
enum class RowAction { detail, limit, disconnect, diagnose }

/** Jenis perubahan yang bisa direncanakan `plan_action`. */
@Suppress("EnumEntryName", "EnumNaming")
enum class ActionKind { limit, remove_limit, disconnect, enable_secret, disable_secret, monitor }

/**
 * Usulan perubahan yang disusun app (bukan model). Perintah RouterOS dibuat app.
 * `ok=false` berarti usulan ditolak validasi; `error` berisi alasannya.
 */
data class ProposalInfo(
    val proposalId: String = "",
    val ok: Boolean = false,
    val title: String = "",
    val target: String = "",
    val before: String = "",
    val after: String = "",
    val commandPreview: String = "",
    val impact: String = "",
    val reversible: Boolean = false,
    val status: Status = Status.normal,
    val error: String = "",
)

// ---------- Bentuk hasil tool (satu objek per tool) ----------

data class RouterOverview(
    val verdict: String = "",
    val status: Status = Status.off,
    val summary: String = "",
    val facts: List<Fact> = emptyList(),
    val stats: List<Stat> = emptyList(),
    val source: String = "",
    val router: String = "",
    val error: String = "",
)

data class TrafficList(
    val title: String = "",
    val rows: List<TrafficRow> = emptyList(),
    val source: String = "",
    val total: Int = 0,
    val note: String = "",
    val error: String = "",
)

data class ClientInfo(
    val name: String = "",
    val found: Boolean = false,
    val profile: String = "",
    val online: Boolean = false,
    val status: Status = Status.off,
    val fields: List<Fact> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val source: String = "",
    val note: String = "",
)

data class Diagnosis(
    val title: String = "",
    val checks: List<Check> = emptyList(),
    val summary: String = "",
    val status: Status = Status.off,
    val source: String = "",
)

data class LogList(val title: String = "", val lines: List<LogLine> = emptyList(), val source: String = "", val error: String = "")

data class PppEventList(
    val title: String = "",
    val rows: List<TrafficRow> = emptyList(),
    val totalDisconnects: Int = 0,
    val summary: String = "",
    val source: String = "",
)

data class MonitorInfo(
    val active: Boolean = false,
    val runId: String = "",
    val title: String = "",
    val progressPct: Int = 0,
    val remainingText: String = "",
    val metrics: List<Stat> = emptyList(),
    val reports: List<TrafficRow> = emptyList(),
)

data class ReportInfo(
    val found: Boolean = false,
    val runId: String = "",
    val title: String = "",
    val period: String = "",
    val highlights: List<String> = emptyList(),
    val stats: List<Stat> = emptyList(),
    val topClients: List<TrafficRow> = emptyList(),
)

data class LatencyList(val title: String = "", val rows: List<LatencyRow> = emptyList(), val source: String = "", val error: String = "")

data class HostList(val title: String = "", val rows: List<HostRow> = emptyList(), val source: String = "", val error: String = "")

data class LogInsightInfo(
    val title: String = "",
    val groups: List<LogGroup> = emptyList(),
    val summary: String = "",
    val status: Status = Status.off,
    val coverage: String = "",
    val source: String = "",
)

data class BriefInfo(val since: String = "", val router: String = "", val events: List<BriefEvent> = emptyList())

data class TrendInfo(
    val title: String = "",
    val unit: String = "",
    val points: List<Point> = emptyList(),
    val threshold: Double? = null,
    val source: String = "",
)
