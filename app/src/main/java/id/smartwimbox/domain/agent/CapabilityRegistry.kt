package id.smartwimbox.domain.agent

import id.smartwimbox.domain.LocalScreens

/**
 * Semua kemampuan app yang dikenal agent (ADR-019). Fitur baru WAJIB didaftarkan di sini dengan satu contoh
 * few-shot; `CapabilityRegistryTest` gagal bila ada tool agent atau fitur [Features] tanpa entri/contoh.
 */
object CapabilityRegistry {
    /** [via]: "tool:<nama>" (baca, dipanggil agent), "ui:<Komponen>" (ditulis di jawaban), "feature:<id>" (FeatureButton). */
    data class Cap(val id: String, val title: String, val via: List<String>, val ask: String, val example: String)

    private fun q(s: String) = LocalScreens.q(s)
    private fun notice(text: String, status: String) = "n = Notice(${q(text)}, ${q(status)})"
    private fun chips(vararg c: String) = "next = ChoiceChips([${c.joinToString(", ") { q(it) }}])"
    private fun feature(id: String, label: String, value: String = "") = "b = FeatureButton(${q(id)}, ${q(label)}, ${q(value)})"
    private const val IFL_DOWN = "i = Query(\"interface_list\", {filter: \"down\", limit: 5}, {title: \"\", rows: [], total: 0, downCount: 0, source: \"\"}, 10)\nifl = InterfaceList(i.title, i.rows, i.total, i.source)"
    private const val DIAG = "d = Query(\"diagnose_client\", {name: \"raka-sukamaju\"}, {title: \"\", checks: [], summary: \"\", source: \"\"})\ndx = DiagnosisChecklist(d.title, d.checks, d.summary, d.source, Action([@Run(d)]))"

    /** Contoh interaktif utama: aplikasi error / link down (vonis bertombol + checklist + kartu live + ActionRow). */
    val APP_ERROR = """
root = Answer([hero, dx, seg, act, next])
hero = VerdictHero("Link aman; DNS router lambat ke web.whatsapp.com", "warn", "WAN ether1 running. ether5 down tapi port kosong (tidak relevan). Tidak ada blokir untuk WA/Facebook.", [], [], [{label: "Tes DNS lagi", run: 1}, {label: "Pantau 15 menit", feature: "start_monitor", value: "15"}], Action([@Run(d)]))
dx = DiagnosisChecklist("Cek WA & Facebook", [{label: "Link & WAN", status: "ok", detail: "ether1 running; 1 interface down tapi port kosong", evidence: "ether5: down, tak pernah ada trafik sejak boot → tidak relevan"}, {label: "DNS router", status: "warn", detail: "web.whatsapp.com 2100 ms, facebook.com 90 ms"}, {label: "Blokir firewall/DNS", status: "ok", detail: "tidak ada aturan drop, address-list, atau DNS static untuk domain ini"}, {label: "Ping & TCP 443", status: "normal", detail: "menyusul di kartu Ping"}], "Paling mungkin: DNS router lambat. Coba ganti server DNS router.", "router")
d = Query("dns_check", {hosts: ["web.whatsapp.com", "facebook.com"]}, {title: "", rows: [], summary: "", source: ""})
dns = DnsCheck(d.title, d.rows, d.summary, d.source, Action([@Run(d)]))
pg = Query("reach_check", {hosts: ["web.whatsapp.com", "facebook.com"]}, {title: "", rows: [], source: ""})
png = PingPanel(pg.title, pg.rows, pg.source, Action([@Run(pg)]))
$IFL_DOWN
seg = Segmented(["DNS", "Ping", "Interface down"], [dns, png, ifl])
act = ActionRow([{label: "Ping ulang", run: 1}, {label: "Lihat client terdampak", feature: "ask", value: "client mana yang terdampak?"}, {label: "Buat laporan", feature: "make_report", value: "24"}], Action([@Run(pg)]))
next = ChoiceChips(["Cek server DNS router", "Siapa paling boros?"])
""".trim()

    val all: List<Cap> = listOf(
        Cap("status", "Kondisi router (CPU, memori, client, WAN)", listOf("tool:get_system_status", "ui:VerdictHero", "ui:LiveMetric", "ui:MiniTrend"),
            "gimana kondisi router?", """
root = Answer([hero, cpu, conn, act, next])
ov = Query("router_overview", {}, {verdict: "", status: "off", summary: "", facts: [], stats: [], source: ""}, 10)
hero = VerdictHero(ov.verdict, ov.status, ov.summary, ov.facts, [], [{label: "Buka Pantau", feature: "open_tab", value: "pantau"}, {label: "Pantau 15 menit", feature: "start_monitor", value: "15"}])
t = Query("traffic_trend", {metric: "cpu", minutes: 30}, {title: "", unit: "", points: [], threshold: null}, 60)
cpu = MiniTrend("CPU 30 menit", t.points, t.unit)
c = Query("conn_stats", {}, {label: "", value: "", unit: "", status: "off", sub: "", source: ""}, 15)
conn = LiveMetric(c.label, c.value, c.unit, c.status, c.sub, c.source)
act = ActionRow([{label: "Ping ulang", feature: "ping_now"}, {label: "Buat laporan", feature: "make_report", value: "24"}])
next = ChoiceChips(["Siapa paling boros?", "Ada yang aneh di log?"])
""".trim()),
        Cap("down", "Cek link/interface mati atau trafik nol (\"down\"): sebut interface down + perannya", listOf("tool:find_down_links", "tool:list_interfaces", "tool:get_interface_traffic", "ui:InterfaceList", "feature:open_iface"),
            "cek traffik apakah down", """
root = Answer([hero, ifl, act, next])
hero = VerdictHero("Internet aman; 2 port down tapi tidak dipakai", "ok", "WAN ether1 running dengan trafik. ether4 dan ether5 down: port kosong, tak pernah ada trafik sejak boot.", [], [], [{label: "Muat ulang", run: 1}], Action([@Run(i)]))
$IFL_DOWN
act = ActionRow([{label: "Interface tersibuk", feature: "ask", value: "interface mana yang paling sibuk?"}, {label: "Pantau 15 menit", feature: "start_monitor", value: "15"}])
next = ChoiceChips(["Cek ping ke google", "Ada yang aneh di log?"])
""".trim()),
        Cap("app_error", "Aplikasi/web error (WA, Facebook, game): cek DNS router, blokir, jangkauan + TCP 443, conntrack", listOf("tool:check_dns", "tool:check_block", "tool:check_reachability", "tool:get_conn_stats", "ui:DnsCheck", "ui:BlockCheck", "ui:PingPanel", "ui:Segmented", "ui:ActionRow"),
            "pantau traffik, apakah down? ini akses wa, facebook kok eror", APP_ERROR),
        Cap("ping", "Latensi/loss dari router ke target (lambat = menyusul di kartu)", listOf("tool:get_ping_results", "ui:PingPanel", "ui:PingChartCard", "feature:ping_targets", "feature:ping_now"),
            "cek latensi", """
root = Answer([n, png, act])
${notice("Ping ke target tersimpan normal, tanpa loss.", "ok")}
p = Query("ping_live", {}, {series: [], rows: [], avgMs: -1, mode: "", note: "", windowText: "", source: "", error: ""}, 10)
png = PingChartCard(p)
act = ActionRow([{label: "Ping ulang", feature: "ping_now"}, {label: "Atur target ping", feature: "ping_targets"}])
""".trim()),
        Cap("search", "Cari client (toleran salah ketik, lokal & RADIUS)", listOf("tool:search_clients", "ui:ClientPicker"),
            "cek rka", LocalScreens.searchClients("rka")),
        Cap("detail", "Detail satu client (tombol Diagnosa/Batasi di kartu)", listOf("tool:get_client_detail", "ui:ClientDetailCard"),
            "budi aktif?", LocalScreens.clientDetail("budi-rt02")),
        Cap("diagnose", "Diagnosis client (lemot/putus/tidak konek) dengan bukti + saran", listOf("tool:diagnose_client", "ui:DiagnosisChecklist", "ui:QueueForm"),
            "cek raka, katanya lemot, cek kesehatannya", """
root = Answer([hero, dx, act, next])
hero = VerdictHero("Raka lemot karena limit 5 Mbps terpakai 98%", "warn", "Ping router ke perangkatnya 4 ms tanpa loss; tidak sering putus.", [], [], [{label: "Naikkan ke 10M", feature: "ask", value: "naikkan limit dia ke 10M"}, {label: "Cek lagi", run: 1}], Action([@Run(d)]))
$DIAG
act = ActionRow([{label: "Pantau dia 15 menit", feature: "start_monitor", value: "15"}, {label: "Log dia", feature: "ask", value: "log raka-sukamaju"}])
next = ChoiceChips(["Batasi dia 5M", "Siapa paling boros?"])
""".trim()),
        Cap("top", "Client paling boros", listOf("ui:TrafficTable"), "siapa paling boros?", LocalScreens.topClients()),
        Cap("logs", "Pola log (bukan log mentah)", listOf("tool:get_log_summary", "ui:LogInsight", "ui:Expandable"), "ada yang aneh di log?", LocalScreens.logInsight()),
        Cap("profiles", "Profil PPP/hotspot dan queue", listOf("tool:list_profiles", "tool:list_queues", "tool:list_hotspot"),
            "profil apa saja yang ada?", "root = Answer([n])\n" + notice("Profil PPP: 5M, 10M, 20M. Profil hotspot: voucher-1h.", "normal")),
        Cap("crud", "Buat/ubah/hapus PPPoE, queue, voucher hotspot (formulir → pratinjau → Terapkan Aman)", listOf("ui:PppoeForm", "ui:QueueForm", "ui:HotspotBatchForm"),
            "batasi dia 5M", "root = Answer([f])\nf = QueueForm(\"update\", \"raka-sukamaju\", \"\", \"\", \"5M/5M\")"),
        Cap("script", "Konfigurasi lain lewat Mode Script (usulan, diperiksa app, disetujui pengguna)", listOf("ui:ScriptProposal"),
            "buatkan firewall anti brute force winbox", "root = Answer([s])\ns = ScriptProposal(\"Anti brute force WinBox\", \"Blokir IP yang gagal login berulang\", \"/ip firewall filter add chain=input protocol=tcp dst-port=8291 src-address-list=wb_black action=drop comment=sw:<SCRIPT_ID>\")"),
        Cap("monitor", "Mulai pemantauan X menit", listOf("feature:start_monitor", "ui:MonitorCard"),
            "pantau trafik 1 jam", "root = Answer([n, b])\n" + notice("Siap memantau trafik WAN selama 1 jam di latar.", "normal") + "\n" + feature("start_monitor", "Mulai pantau 1 jam", "60")),
        Cap("report", "Buat laporan PDF/CSV", listOf("feature:make_report"),
            "buatkan laporan 24 jam", "root = Answer([b])\n" + feature("make_report", "Unduh laporan 24 jam (PDF)", "24")),
        Cap("pin", "Sematkan jawaban ke Pantau", listOf("feature:pin_answer"), "sematkan ini ke pantau", "root = Answer([b])\n" + feature("pin_answer", "Sematkan ke Pantau")),
        Cap("tabs", "Buka tab Pantau/Riwayat/Router; grafik live satu interface", listOf("feature:open_tab", "feature:open_iface"), "lihat grafik ether1",
            "root = Answer([act])\nact = ActionRow([{label: \"Grafik live ether1\", feature: \"open_iface\", value: \"ether1\"}, {label: \"Buka Pantau\", feature: \"open_tab\", value: \"pantau\"}])"),
        Cap("router", "Ganti router", listOf("feature:switch_router"), "ganti ke router lain", "root = Answer([b])\n" + feature("switch_router", "Pilih router")),
        Cap("followup", "Pertanyaan lanjutan dari tombol", listOf("feature:ask", "ui:ActionRow"), "lihat client terdampak",
            "root = Answer([act])\nact = ActionRow([{label: \"Lihat client terdampak\", feature: \"ask\", value: \"client mana yang terdampak?\"}])"),
        Cap("help", "Menjelaskan kemampuan app", listOf("ui:Notice", "ui:ChoiceChips"),
            "bisa apa saja?", "root = Answer([n, next])\n" + notice("Saya bisa cek kondisi router, cari & diagnosa client, cek link down, DNS/blokir untuk aplikasi yang error, ping, log, formulir PPPoE/queue/voucher, script konfigurasi, pantauan, dan laporan.", "normal") + "\n" + chips("Gimana kondisi router?", "WA error, kenapa?", "Siapa paling boros?", "Buatkan laporan 24 jam")),
    )

    /** Teks statis untuk system prompt (identik antar-permintaan → ikut prompt caching). */
    fun promptText(): String = buildString {
        appendLine("## Kemampuan app (pakai ini, jangan menolak fitur yang ada)")
        all.forEach { c -> appendLine("- ${c.title}: ${c.via.joinToString(", ")}. Contoh: \"${c.ask}\"") }
        appendLine()
        appendLine("## Contoh jawaban akhir (data asli selalu lewat Query; nama dari hasil tool)")
        all.filter { it.id in setOf("app_error", "down", "diagnose", "status", "crud", "help") }.forEach { c ->
            appendLine("Pengguna: ${c.ask}")
            appendLine(c.example)
            appendLine()
        }
    }
}

/** Fitur app yang bisa dipicu tombol FeatureButton (host app yang menjalankan; tidak ada yang menulis ke router). */
object Features {
    val ids = setOf("start_monitor", "make_report", "pin_answer", "ping_targets", "switch_router", "open_tab", "open_iface", "ping_now", "ask")
}
