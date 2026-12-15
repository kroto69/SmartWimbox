package id.smartwimbox.domain.report

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import id.smartwimbox.domain.SecretFilter
import id.smartwimbox.ui.theme.Status
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Model laporan yang bisa diunduh/dibagikan. Murni Kotlin (tanpa tipe Android) supaya CSV, nama file,
// dan penyaringan rahasia bisa dites di JVM. Isi selalu disusun dari data lokal (Room + tool baca), bukan LLM.

/** Jenis laporan. [slug] dipakai di nama file. */
@Suppress("EnumEntryName", "EnumNaming")
enum class ReportKind(val slug: String, private val labelSrc: Any) {
    monitor("monitor", R.string.s_laporan_pantauan_9364a),
    brief("brief", R.string.s_sejak_terakhir_dibuka_ef62d),
    diagnosis("diagnosa", R.string.s_diagnosa_client_4ef40),
    loginsight("pola-log", R.string.s_pola_log_bfa75),
    dashboard("ringkasan", R.string.s_ringkasan_router_073ae),
    range("rentang", R.string.s_laporan_monitoring_e7c58),
;
    val label: String get() = id.smartwimbox.i18n.L10n.text(labelSrc)
}

/** Permintaan dari tombol di komponen. Hanya berisi kunci untuk mengambil ulang data lokal. */
sealed interface ReportRequest {
    val kind: ReportKind
    data class Monitor(val runId: String) : ReportRequest { override val kind get() = ReportKind.monitor }
    data object Brief : ReportRequest { override val kind get() = ReportKind.brief }
    /** [title] = judul DiagnosisChecklist; nama client diambil dari catatan tool, bukan dari teks model. */
    data class Diagnosis(val title: String) : ReportRequest { override val kind get() = ReportKind.diagnosis }
    data class LogInsight(val title: String) : ReportRequest { override val kind get() = ReportKind.loginsight }
    data object Dashboard : ReportRequest { override val kind get() = ReportKind.dashboard }
    /** Kartu laporan di Riwayat: rentang [hours] jam dari sampel metrik tersimpan. */
    data class Range(val hours: Int) : ReportRequest { override val kind get() = ReportKind.range }
}

@Suppress("EnumEntryName", "EnumNaming")
enum class ReportFormat(val ext: String, val mime: String) { pdf("pdf", "application/pdf"), csv("csv", "text/csv") }

/** Satu baris berstatus. Status selalu disertai teks (jangan hanya warna). */
data class ReportLine(val status: Status, val text: String)

data class ReportStat(val label: String, val value: String, val unit: String = "", val status: Status = Status.normal)

/**
 * Tabel rincian. [rowStatus] opsional per baris (LED + teks status di PDF, kolom "status" di CSV).
 * [monoCols] = indeks kolom berisi IP/waktu/angka (font mono di PDF).
 */
data class ReportTable(
    val title: String,
    val columns: List<String>,
    val rows: List<List<String>>,
    val rowStatus: List<Status?> = emptyList(),
    val monoCols: Set<Int> = emptySet(),
)

data class ReportDoc(
    val kind: ReportKind,
    val title: String,
    val router: String,
    val routerOs: String?,
    val rangeText: String,
    val generatedAt: Long,
    /** Waktu data terakhir diambil dari router; null bila tidak ada data router sama sekali. */
    val fetchedAt: Long?,
    val zoneId: String,
    val verdict: ReportLine?,
    val stats: List<ReportStat>,
    val highlights: List<ReportLine>,
    val tables: List<ReportTable>,
    /** Tabel yang menjadi isi CSV (data mentah). */
    val csv: ReportTable,
    val note: String = "",
    /** Bagian terpisah, hanya bila pengguna memintanya; selalu berlabel "Ringkasan AI". */
    val aiSummary: String? = null,
)

object ReportText {
    private val ID: Locale get() = id.smartwimbox.domain.Fmt.ID
    private val full get() = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm zzz", ID)
    private val short get() = DateTimeFormatter.ofPattern("d MMM HH:mm", ID)
    private val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT)

    fun full(ms: Long, zone: String): String = full.format(Instant.ofEpochMilli(ms).atZone(ZoneId.of(zone)))
    fun short(ms: Long, zone: String): String = short.format(Instant.ofEpochMilli(ms).atZone(ZoneId.of(zone)))

    /** Baris kepala laporan (PRD tugas B.5). Dipakai PDF dan pratinjau. */
    fun header(d: ReportDoc): List<Pair<String, String>> = listOf(
        tr(R.string.s_router_6dcf1) to (d.router + (d.routerOs?.let { tr(R.string.s_routeros_b8747, it) } ?: "")),
        tr(R.string.s_rentang_1d5fd) to d.rangeText,
        tr(R.string.s_dibuat_5264a) to "${full(d.generatedAt, d.zoneId)} (${d.zoneId})",
        tr(R.string.s_sumber_ff648) to (d.fetchedAt?.let { tr(R.string.s_data_dari_router_diambil_ba6ed, full(it, d.zoneId)) } ?: tr(R.string.s_data_dari_router_belum_ada_752db)),
    )

    fun statusWord(s: Status): String = when (s) {
        Status.ok -> "OK"; Status.warn -> "PERHATIAN"; Status.crit -> "KRITIS"; Status.off -> tr(R.string.s_tidak_ada_data_1060e); Status.normal -> "INFO"
    }

    /** SmartWimbox_<router>_<jenis>_<yyyyMMdd-HHmm>.<ext> (Bagian 9); router hanya huruf, angka, strip, titik. */
    fun fileName(router: String, kind: ReportKind, at: Long, zone: String, format: ReportFormat): String {
        val r = router.replace(Regex("[^A-Za-z0-9.]+"), "-").trim('-', '.').ifBlank { "router" }.take(40).trim('-', '.')
        return "SmartWimbox_${r}_${kind.slug}_${stamp.format(Instant.ofEpochMilli(at).atZone(ZoneId.of(zone)))}.${format.ext}"
    }
}

/** CSV UTF-8 dengan BOM (Excel), RFC 4180: koma, kutip ganda, CRLF. */
object CsvWriter {
    const val BOM = "﻿"

    fun escape(raw: String): String {
        // Cegah formula injection di Excel/Sheets (comment router bisa berisi "=HYPERLINK(...)").
        val v = if (raw.isNotEmpty() && (raw[0] in "=+@\t\r" || (raw[0] == '-' && raw.toDoubleOrNull() == null && raw.length > 1))) "'$raw" else raw
        return if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' } || v != v.trim()) "\"" + v.replace("\"", "\"\"") + "\"" else v
    }

    fun write(t: ReportTable): String = buildString {
        append(BOM)
        val withStatus = t.rowStatus.any { it != null }
        val cols = if (withStatus) t.columns + "status" else t.columns
        append(cols.joinToString(",") { escape(it) }).append("\r\n")
        t.rows.forEachIndexed { i, row ->
            val cells = if (withStatus) row + (t.rowStatus.getOrNull(i)?.let { ReportText.statusWord(it) } ?: "") else row
            append(cells.joinToString(",") { escape(it) }).append("\r\n")
        }
    }

    fun bytes(t: ReportTable): ByteArray = write(t).toByteArray(Charsets.UTF_8)
}

/**
 * Lewatkan SELURUH isi laporan melalui [SecretFilter] (PRD §13.2, §19): nilai rahasia tersimpan dan pola
 * "password=..." disamarkan, kolom bernama password/secret/key dibuang, teks yang menyebut password diganti.
 * [extraSecrets] = rahasia lain yang diketahui saat itu (mis. password secret PPPoE dari cache).
 */
object ReportSanitizer {
    private const val HIDDEN = "(disembunyikan: menyebut password)"

    fun apply(d: ReportDoc, f: SecretFilter, extraSecrets: List<String> = emptyList()): ReportDoc {
        val extra = extraSecrets.filter { it.length >= 4 }.sortedByDescending { it.length }
        fun s(v: String): String {
            if (!f.keepLogLine(v)) return HIDDEN
            var out = f.text(v)
            for (k in extra) if (out.contains(k)) out = out.replace(k, SecretFilter.MASK)
            return out
        }
        fun line(l: ReportLine) = l.copy(text = s(l.text))
        fun table(t: ReportTable): ReportTable {
            val keep = t.columns.indices.filter { !f.isSecretKey(t.columns[it]) }
            return t.copy(
                title = s(t.title),
                columns = keep.map { t.columns[it] },
                rows = t.rows.map { r -> keep.map { i -> s(r.getOrElse(i) { "" }) } },
                monoCols = t.monoCols.mapNotNull { m -> keep.indexOf(m).takeIf { it >= 0 } }.toSet(),
            )
        }
        return d.copy(
            title = s(d.title), router = s(d.router), routerOs = d.routerOs?.let(::s), rangeText = s(d.rangeText),
            verdict = d.verdict?.let(::line),
            stats = d.stats.map { it.copy(label = s(it.label), value = s(it.value), unit = s(it.unit)) },
            highlights = d.highlights.map(::line),
            tables = d.tables.map(::table), csv = table(d.csv), note = s(d.note),
            aiSummary = d.aiSummary?.let(::s),
        )
    }
}

/**
 * Bagian 9: tabel "Perubahan yang dilakukan" di halaman 2 dari audit lokal (Bagian 6/10). Hanya jenis, target, status,
 * dan hasil; perintah (yang bisa memuat penanda sandi) tidak dimasukkan. Tetap melewati ReportSanitizer.
 */
object ReportChanges {
    fun kindText(type: String): String = when {
        type == "script" -> tr(R.string.s_script_ee6d6)
        type.startsWith("crud_") -> type.removePrefix("crud_").split('_').let { p ->
            val ent = when (p.getOrNull(0)) { "pppoe" -> "PPPoE"; "queue" -> tr(R.string.s_queue_d325f); "hotspot" -> tr(R.string.s_hotspot_49e03); else -> p.getOrNull(0).orEmpty() }
            val op = when (p.getOrNull(1)) { "create" -> "buat"; "update" -> "ubah"; "delete" -> "hapus"; "enable" -> "aktifkan"; "disable" -> "nonaktifkan"; "batch" -> "batch"; else -> p.getOrNull(1).orEmpty() }
            "$ent $op"
        }
        else -> type.replace('_', ' ')
    }

    fun statusOf(status: String, undone: Boolean): Pair<Status, String> = when {
        undone || status == "undone" -> Status.warn to "dibatalkan"
        status == "ok" -> Status.ok to "berhasil"
        status == "pending" -> Status.normal to "berjalan"
        status == "timeout" -> Status.warn to tr(R.string.s_waktu_habis_50d70)
        else -> Status.crit to "gagal"
    }

    /** [rows] = (waktu, type, target, status, undone, hasil). */
    fun table(rows: List<Row>, zone: String): ReportTable? {
        if (rows.isEmpty()) return null
        return ReportTable(
            tr(R.string.s_perubahan_yang_dilakukan_9c831, rows.size),
            listOf(tr(R.string.s_waktu_d546c), tr(R.string.s_jenis_fabb2), tr(R.string.s_target_61ad5), tr(R.string.s_status_bae7d), tr(R.string.s_hasil_c123e)),
            rows.map { r -> listOf(ReportText.short(r.at, zone), kindText(r.type), r.target, statusOf(r.status, r.undone).second, r.result.take(120)) },
            rows.map { statusOf(it.status, it.undone).first },
            monoCols = setOf(0),
        )
    }

    data class Row(val at: Long, val type: String, val target: String, val status: String, val undone: Boolean, val result: String)
}
