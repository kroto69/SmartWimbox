package id.smartwimbox.domain.tools

import com.openui.annotations.OpenUIName
import com.openui.annotations.OpenUITool
import id.smartwimbox.ui.components.ActionKind
import id.smartwimbox.ui.components.BriefInfo
import id.smartwimbox.ui.components.ClientInfo
import id.smartwimbox.ui.components.Diagnosis
import id.smartwimbox.ui.components.Direction
import id.smartwimbox.ui.components.HostList
import id.smartwimbox.ui.components.LatencyList
import id.smartwimbox.ui.components.LogInsightInfo
import id.smartwimbox.ui.components.LogList
import id.smartwimbox.ui.components.MonitorInfo
import id.smartwimbox.ui.components.PppEventList
import id.smartwimbox.ui.components.ProposalInfo
import id.smartwimbox.ui.components.ReportInfo
import id.smartwimbox.ui.components.RouterOverview
import id.smartwimbox.ui.components.TrafficList
import id.smartwimbox.ui.components.TrendInfo

// Tool lokal untuk Query() — SEMUA HANYA MEMBACA (PRD §26.3). Tidak ada tool tulis, tanpa pengecualian.
// Test `NoWriteToolsTest` gagal bila ada tool bernama aksi tulis. Handler ada di RouterTools.kt.
// Bentuk hasil = bentuk props komponen (PRD §26.2). Rahasia sudah disaring sebelum dikembalikan.

/**
 * Kondisi router aktif sekarang: vonis, status, fakta, dan angka (CPU, client online, trafik WAN, uptime).
 * Hasil: verdict, status, summary, facts untuk VerdictHero; stats dan source untuk StatGrid.
 */
@OpenUIName("router_overview") @OpenUITool object RouterOverviewQ : OpenUITool.Returns<RouterOverview>

/**
 * Client PPPoE dengan trafik tertinggi saat ini, diurutkan, dengan persen terhadap batas profile.
 * Hasil: rows, source, note untuk TrafficTable.
 * @property limit jumlah baris, 1–20 (default 5)
 * @property direction download atau upload (default download)
 */
@OpenUITool data class TopClients(val limit: Int = 5, val direction: Direction = Direction.download) : OpenUITool.Returns<TrafficList>

/**
 * Detail satu client PPPoE. Nama boleh tidak lengkap atau salah ketik; app mencocokkan.
 * Hasil: name, profile, online, fields, status, suggestions untuk ClientDetailCard.
 * @property name nama client seperti diketik pengguna
 */
@OpenUITool data class ClientDetail(val name: String) : OpenUITool.Returns<ClientInfo>

/**
 * Diagnosa kenapa client PPPoE tidak bisa konek atau sering putus (secret, profile, sesi, log, queue).
 * Hasil: title, checks, summary, source untuk DiagnosisChecklist.
 * @property name nama client seperti diketik pengguna
 */
@OpenUITool data class DiagnoseClient(val name: String) : OpenUITool.Returns<Diagnosis>

/**
 * Trafik interface fisik, bridge, dan vlan (tanpa sesi pppoe) sekarang, diurutkan.
 * Hasil: rows, source untuk TrafficTable.
 * @property name nama interface tertentu, kosong = semua
 * @property sort urutkan menurut rx, tx, atau total (default total)
 * @property limit jumlah baris, 1–20 (default 5)
 */
@OpenUITool data class InterfaceTraffic(val name: String = "", val sort: String = "total", val limit: Int = 5) : OpenUITool.Returns<TrafficList>

/**
 * Log terakhir router, terbaru dulu, sudah disaring dari rahasia.
 * Hasil: title, lines, source untuk LogTail.
 * @property topic ppp, system, error, critical, atau kosong untuk semua
 * @property contains hanya baris yang memuat teks ini, opsional
 * @property limit jumlah baris, 1–50 (default 20)
 */
@OpenUITool data class RecentLogs(val topic: String = "", val contains: String = "", val limit: Int = 20) : OpenUITool.Returns<LogList>

/**
 * Client yang putus-sambung dalam jendela waktu, diurutkan menurut jumlah putus.
 * Hasil: rows, summary, source untuk TrafficTable.
 * @property sinceMinutes jendela waktu dalam menit (default 60)
 */
@OpenUITool data class PppEvents(val sinceMinutes: Int = 60) : OpenUITool.Returns<PppEventList>

/**
 * Pola dan temuan dari log router (gagal login berulang, client flapping, link naik-turun, reboot).
 * Hasil: title, groups, summary, source untuk LogInsight.
 * @property sinceMinutes jendela waktu dalam menit, maks 10080 (default 60)
 * @property contains hanya baris yang memuat teks ini, opsional
 */
@OpenUIName("log_insight") @OpenUITool data class LogInsightQ(val sinceMinutes: Int = 60, val contains: String = "") : OpenUITool.Returns<LogInsightInfo>

/**
 * Latensi dan packet loss ping dari router ke target (bukan dari HP).
 * Hasil: rows, source untuk LatencyCard. Pakai interval penyegaran minimal 15 detik.
 * @property targets 1–5 alamat IP atau host
 * @property count jumlah ping per target, 1–5 (default 3)
 */
@OpenUITool data class PingHost(val targets: List<String>, val count: Int = 3) : OpenUITool.Returns<LatencyList>

/**
 * Status host yang dipantau /tool netwatch router.
 * Hasil: rows, source untuk HostStatusList.
 */
@OpenUITool object NetwatchStatus : OpenUITool.Returns<HostList>

/**
 * Tren waktu satu metrik dari riwayat lokal (sampel dashboard dan monitor).
 * Hasil: title, unit, points, threshold untuk TrendChart.
 * @property metric wan_rx, wan_tx, cpu, ppp_active
 * @property minutes jendela waktu dalam menit (default 60)
 */
@OpenUITool data class TrafficTrend(val metric: String = "wan_rx", val minutes: Int = 60) : OpenUITool.Returns<TrendInfo>

/**
 * Monitor yang sedang berjalan untuk router aktif dan laporan terakhir.
 * Hasil: runId, title, progressPct, remainingText, metrics untuk MonitorCard.
 */
@OpenUITool object MonitorStatus : OpenUITool.Returns<MonitorInfo>

/**
 * Laporan monitoring yang sudah selesai. runId kosong = laporan terbaru.
 * Hasil: runId, title, period, highlights, stats, topClients untuk MonitorReport.
 * @property runId id monitor, opsional
 */
@OpenUIName("monitor_report") @OpenUITool data class MonitorReportQ(val runId: String = "") : OpenUITool.Returns<ReportInfo>

/**
 * Ringkasan "sejak terakhir kamu buka" untuk router aktif dari pengecekan latar.
 * Hasil: since, router, events untuk BriefCard.
 */
@OpenUITool object Brief : OpenUITool.Returns<BriefInfo>

/**
 * MEMBACA kondisi router lalu menyusun usulan perubahan: sebelum, sesudah, perintah RouterOS, dampak.
 * Tidak mengubah apa pun. Hasil utuh dipakai ActionProposal; eksekusi hanya setelah pengguna konfirmasi di app.
 * @property kind limit, remove_limit, disconnect, enable_secret, disable_secret, atau monitor
 * @property client nama client (kosong untuk monitor)
 * @property limit batas kecepatan seperti diucapkan pengguna, mis. "30M" atau "30M/10M" (download/upload)
 * @property duration durasi seperti "1h", "30m"; untuk limit opsional, untuk monitor wajib
 */
@OpenUITool data class PlanAction(
    val kind: ActionKind,
    val client: String = "",
    val limit: String = "",
    val duration: String = "",
) : OpenUITool.Returns<ProposalInfo>

/**
 * Info sistem router untuk kartu Sistem di Pantau: CPU, memori, uptime, suhu, board, versi, IP.
 * Hasil utuh dipakai SystemCard. Interval penyegaran 4 detik.
 */
@OpenUIName("system_info") @OpenUITool object SystemInfoQ : OpenUITool.Returns<id.smartwimbox.ui.components.SystemCardInfo>

/**
 * Ringkasan client dan jaringan: jumlah client online, trafik WAN unduh/unggah, ping rata-rata terakhir
 * (dari kartu ping, tanpa ping tambahan). Hasil utuh dipakai NetworkCard.
 */
@OpenUIName("network_summary") @OpenUITool object NetworkSummaryQ : OpenUITool.Returns<id.smartwimbox.ui.components.NetworkInfo>

/**
 * Trafik live 60 detik pada interface atau VLAN tersibuk (dipilih otomatis dengan histeresis, atau
 * dikunci pengguna). Hasil utuh dipakai TrafficLiveCard. Interval penyegaran 3 detik.
 */
@OpenUIName("traffic_live") @OpenUITool object TrafficLiveQ : OpenUITool.Returns<id.smartwimbox.ui.components.TrafficLiveInfo>

/**
 * Ping rata-rata dari router ke target tersimpan pengguna (10 menit terakhir, satu siklus tiap 10 detik).
 * Hasil utuh dipakai PingChartCard. Interval penyegaran 10 detik. Target diatur pengguna di app, bukan oleh model.
 */
@OpenUIName("ping_live") @OpenUITool object PingLiveQ : OpenUITool.Returns<id.smartwimbox.ui.components.PingLiveInfo>

/**
 * Cari akun PPPoE yang nama atau komentarnya MENGANDUNG kata yang diketik pengguna (online dan offline).
 * Pakai kata dari pengguna apa adanya; jangan menebak nama lengkap. Hasil: title, rows, total, source untuk
 * ClientPicker. Daftar hanya dirender app, tidak dikirim ke model.
 * @property query kata yang diketik pengguna, mis. "budi" atau "budi melati"
 * @property onlineOnly hanya yang sedang online (default false)
 * @property limit jumlah baris, 1–20 (default 8)
 * @property prefix hanya yang nama atau komentarnya DIAWALI kata itu (default false)
 */
@OpenUIName("search_clients") @OpenUITool data class SearchClients(val query: String, val onlineOnly: Boolean = false, val limit: Int = 8, val prefix: Boolean = false) : OpenUITool.Returns<id.smartwimbox.ui.components.ClientSearchResult>

// ---------------- ADR-022: keluhan layanan/aplikasi & link (semua BACA) ----------------

/**
 * Tes DNS dari router: resolve tiap host lewat DNS router (waktu, IP, galat) + server DNS router.
 * Hasil: title, rows, summary, source untuk DnsCheck. Pakai untuk "WA/Facebook/aplikasi error".
 * Tanpa interval; tombol "Tes lagi" = Action([@Run(q)]).
 * @property hosts 1–4 nama domain, mis. ["web.whatsapp.com", "facebook.com"]
 */
@OpenUIName("dns_check") @OpenUITool data class DnsCheck(val hosts: List<String>) : OpenUITool.Returns<id.smartwimbox.ui.components.NetCheckInfo>

/**
 * Cek blokir di router untuk host: aturan firewall filter/raw drop|reject (address-list, dst-address, layer7,
 * tls-host, content) dan DNS static yang mengarahkan domain. Hasil: title, rows, summary, source untuk BlockCheck.
 * @property hosts 1–4 nama domain atau IP
 */
@OpenUIName("block_check") @OpenUITool data class BlockCheck(val hosts: List<String>) : OpenUITool.Returns<id.smartwimbox.ui.components.NetCheckInfo>

/**
 * Jangkauan dari router: ping 3 paket + koneksi TCP 443 (v7) ke tiap host. Hasil: title, rows (target, rttText,
 * lossPct, status, note), source untuk PingPanel.
 * @property hosts 1–4 nama domain atau IP
 */
@OpenUIName("reach_check") @OpenUITool data class ReachCheck(val hosts: List<String>) : OpenUITool.Returns<LatencyList>

/**
 * Jumlah koneksi tracking vs batasnya dan jumlah aturan NAT aktif. Hasil: label, value, unit, status, sub,
 * source untuk LiveMetric. Interval penyegaran minimal 15 detik.
 */
@OpenUIName("conn_stats") @OpenUITool object ConnStats : OpenUITool.Returns<id.smartwimbox.ui.components.MetricInfo>

/**
 * Daftar interface dengan LED status, peran (WAN/uplink/akses/port kosong/dinonaktifkan), apakah relevan, dan
 * trafik sekarang. Hasil: title, rows, total, downCount, source untuk InterfaceList. Baris bisa diketuk (grafik live).
 * @property filter all, down, atau top (default all)
 * @property limit jumlah baris, 1–40 (default 5)
 */
@OpenUIName("interface_list") @OpenUITool data class InterfaceListQ(val filter: String = "all", val limit: Int = 5) : OpenUITool.Returns<id.smartwimbox.ui.components.IfaceListInfo>
