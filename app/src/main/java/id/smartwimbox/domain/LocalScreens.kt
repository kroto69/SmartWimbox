package id.smartwimbox.domain

import id.smartwimbox.ui.components.ActionKind

/**
 * Layar OpenUI Lang yang disusun app tanpa LLM (jalur cepat, PRD §22.2 / §24.2).
 * Dipakai untuk: tombol baris tabel, chip saran yang sudah dikenal, dashboard default, dan saat model belum diatur.
 * Semua data tetap lewat Query() ke tool lokal; tidak ada angka tertanam.
 */
object LocalScreens {
    /** Kutip string untuk OpenUI Lang (JSON string). */
    fun q(s: String): String = buildString {
        append('"')
        for (c in s) when (c) {
            '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\r' -> {}; '\t' -> append(' ')
            else -> if (c < ' ') append(' ') else append(c)
        }
        append('"')
    }

    private const val OV_DEF = "{verdict: \"\", status: \"off\", summary: \"\", facts: [], stats: [], source: \"\"}"

    fun overview(): String = """
        root = Answer([hero, grid, next])
        ov = Query("router_overview", {}, $OV_DEF, 10)
        hero = VerdictHero(ov.verdict, ov.status, ov.summary, ov.facts)
        grid = StatGrid("Kondisi", ov.stats, ov.source)
        next = ChoiceChips(["Siapa paling boros?", "Ada yang aneh di log?", "Siapa yang putus-sambung?"])
    """.trimIndent()

    fun topClients(direction: String = "download"): String = """
        root = Answer([table, next])
        top = Query("top_clients", {limit: 5, direction: ${q(direction)}}, {rows: [], source: "", note: ""}, 5)
        table = TrafficTable(${q(if (direction == "upload") "Upload terbesar" else "Client terboros")}, top.rows, top.source, ["limit", "detail", "diagnose"], top.note)
        next = ChoiceChips([${q(if (direction == "upload") "Client terboros" else "Lihat upload terbesar")}, "Kondisi router"])
    """.trimIndent()

    fun clientDetail(name: String): String = """
        root = Answer([card, next])
        c = Query("client_detail", {name: ${q(name)}}, {name: "", profile: "", online: false, fields: [], status: "off", suggestions: []})
        card = ClientDetailCard(c.name, c.profile, c.online, c.fields, c.status, c.suggestions)
        next = ChoiceChips([${q("Diagnosa $name")}, ${q("Log $name")}])
    """.trimIndent()

    fun diagnose(name: String): String = """
        root = Answer([dx, next])
        d = Query("diagnose_client", {name: ${q(name)}}, {title: "", checks: [], summary: "", source: ""})
        dx = DiagnosisChecklist(d.title, d.checks, d.summary, d.source)
        next = ChoiceChips([${q("Log $name")}, ${q("Detail $name")}])
    """.trimIndent()

    fun logs(contains: String = "", topic: String = ""): String = """
        root = Answer([tail])
        l = Query("recent_logs", {topic: ${q(topic)}, contains: ${q(contains)}, limit: 20}, {title: "", lines: [], source: ""}, 15)
        tail = LogTail(${q(if (contains.isBlank()) "Log terbaru" else "Log $contains")}, l.lines, l.source)
    """.trimIndent()

    fun logInsight(minutes: Int = 60): String = """
        root = Answer([ins, next])
        i = Query("log_insight", {sinceMinutes: $minutes}, {title: "", groups: [], summary: "", source: ""})
        ins = LogInsight(i.title, i.groups, i.summary, i.source)
        next = ChoiceChips(["Log terbaru", "Siapa yang putus-sambung?"])
    """.trimIndent()

    fun pppEvents(minutes: Int = 60): String = """
        root = Answer([tbl, next])
        e = Query("ppp_events", {sinceMinutes: $minutes}, {title: "", rows: [], summary: "", source: ""})
        tbl = TrafficTable(e.title, e.rows, e.source, ["diagnose", "detail"], e.summary)
        next = ChoiceChips(["Ada yang aneh di log?", "Kondisi router"])
    """.trimIndent()

    fun proposal(kind: ActionKind, client: String = "", limit: String = "", duration: String = ""): String = """
        root = Answer([prop])
        p = Query("plan_action", {kind: ${q(kind.name)}, client: ${q(client)}, limit: ${q(limit)}, duration: ${q(duration)}}, {proposalId: "", ok: false, error: ""})
        prop = ActionProposal(p, Action([@ApplyProposal(p.proposalId)]))
    """.trimIndent()

    fun monitorStatus(): String = """
        root = Answer([mon])
        m = Query("monitor_status", {}, {runId: "", title: "", progressPct: 0, remainingText: "", metrics: []}, 30)
        mon = MonitorCard(m.runId, m.title, m.progressPct, m.remainingText, m.metrics)
    """.trimIndent()

    fun report(runId: String = ""): String = """
        root = Answer([rep])
        r = Query("monitor_report", {runId: ${q(runId)}}, {runId: "", title: "", period: "", highlights: [], stats: [], topClients: []})
        rep = MonitorReport(r.runId, r.title, r.period, r.highlights, r.stats, r.topClients)
    """.trimIndent()

    fun ping(targets: List<String>): String = """
        root = Answer([png])
        pg = Query("ping_host", {targets: [${targets.joinToString(", ") { q(it) }}], count: 3}, {rows: [], source: ""}, 30)
        png = LatencyCard("Ping dari router", pg.rows, pg.source)
    """.trimIndent()

    fun interfaceTraffic(name: String = ""): String = """
        root = Answer([tbl, next])
        ifc = Query("interface_traffic", {name: ${q(name)}, sort: "total", limit: 5}, {title: "", rows: [], source: "", note: ""}, 5)
        tbl = TrafficTable(${q(if (name.isBlank()) "Interface tersibuk" else "Trafik $name")}, ifc.rows, ifc.source, [], ifc.note)
        next = ChoiceChips(["Trafik 30 menit terakhir", "Siapa paling boros?"])
    """.trimIndent()

    /** Daftar interface di tab Router: dibaca sekali saat dibuka (tanpa interval = tanpa polling baru). */
    fun routerInterfaces(): String = """
        root = Answer([tbl])
        ifc = Query("interface_traffic", {name: "", sort: "total", limit: 6}, {title: "", rows: [], source: "", note: ""}, 10)
        tbl = TrafficTable("Interface", ifc.rows, ifc.source, [], ifc.note)
    """.trimIndent()

    fun latency(targets: List<String>): String = """
        root = Answer([png, next])
        pg = Query("ping_host", {targets: [${targets.joinToString(", ") { q(it) }}], count: 3}, {rows: [], source: ""}, 30)
        png = LatencyCard("Latensi dari router", pg.rows, pg.source)
        next = ChoiceChips(["Gimana kondisi router?", "Ada yang aneh di log?"])
    """.trimIndent()

    fun trafficTrend(minutes: Int = 30): String = """
        root = Answer([dn, up, next])
        rx = Query("traffic_trend", {metric: "wan_rx", minutes: $minutes}, {title: "", unit: "", points: [], threshold: null}, 60)
        dn = TrendChart(rx.title, rx.unit, rx.points, rx.threshold)
        tx = Query("traffic_trend", {metric: "wan_tx", minutes: $minutes}, {title: "", unit: "", points: [], threshold: null}, 60)
        up = TrendChart(tx.title, tx.unit, tx.points, tx.threshold)
        next = ChoiceChips(["Siapa paling boros?", "Interface tersibuk"])
    """.trimIndent()

    fun netwatch(): String = """
        root = Answer([nw])
        n = Query("netwatch_status", {}, {title: "", rows: [], source: ""}, 30)
        nw = HostStatusList("Netwatch", n.rows, n.source)
    """.trimIndent()

    fun trend(metric: String = "wan_rx", minutes: Int = 60): String = """
        root = Answer([ch])
        t = Query("traffic_trend", {metric: ${q(metric)}, minutes: $minutes}, {title: "", unit: "", points: [], threshold: null}, 60)
        ch = TrendChart(t.title, t.unit, t.points, t.threshold)
    """.trimIndent()

    fun notice(text: String, status: String = "normal", chips: List<String> = emptyList()): String = buildString {
        append(if (chips.isEmpty()) "root = Answer([n])\n" else "root = Answer([n, next])\n")
        append("n = Notice(${q(text)}, ${q(status)})")
        if (chips.isNotEmpty()) append("\nnext = ChoiceChips([${chips.joinToString(", ") { q(it) }}])")
    }

    private const val SYS_DEF = "{cells: [], board: \"\", version: \"\", host: \"\", source: \"\", error: \"\"}"
    private const val NET_DEF = "{cells: [], source: \"\", error: \"\"}"
    private const val TRF_DEF = "{name: \"\", kind: \"\", locked: false, rxText: \"\", txText: \"\", rxPeakText: \"\", txPeakText: \"\", t: [], rx: [], tx: [], top: [], all: [], source: \"\", error: \"\"}"
    private const val PING_DEF = "{series: [], rows: [], avgMs: -1, mode: \"\", note: \"\", windowText: \"\", source: \"\", error: \"\"}"

    /**
     * Dashboard "Ringkasan" bawaan Pantau V4 (Prompt B/C): Sistem, Client & jaringan, Trafik terbesar, Ping,
     * lalu Brief "sejak terakhir dibuka". Vonis dan daftar pemakaian teratas tidak lagi di Pantau.
     */
    fun defaultDashboard(): String = """
        root = Answer([sys, net, trf, png, brief])
        s = Query("system_info", {}, $SYS_DEF, 5)
        sys = SystemCard(s)
        n = Query("network_summary", {}, $NET_DEF, 5)
        net = NetworkCard(n)
        t = Query("traffic_live", {}, $TRF_DEF, 3)
        trf = TrafficLiveCard(t)
        p = Query("ping_live", {}, $PING_DEF, 10)
        png = PingChartCard(p)
        b = Query("brief", {}, {since: "", router: "", events: []}, 300)
        brief = BriefCard(b.since, b.events, b.router)
    """.trimIndent()

    /** Penanda dashboard bawaan V4; dashboard bawaan lama (tanpa ini) diganti sekali, yang lama bisa dikembalikan. */
    const val DEFAULT_MARK = "SystemCard(s)"

    /** Latensi ke target tersimpan (chip "Cek latensi ke target saya"): hasil siklus terbaru + Ping ulang. */
    fun latencySaved(): String = """
        root = Answer([png, next])
        p = Query("ping_live", {}, $PING_DEF, 10)
        png = PingChartCard(p)
        next = ChoiceChips(["Gimana kondisi router?", "Interface tersibuk"])
    """.trimIndent()

    /** Pencarian client (Prompt D): semua akun yang MENGANDUNG kata, lalu pilih satu. Tanpa LLM. */
    fun searchClients(query: String, onlineOnly: Boolean = false, prefix: Boolean = false): String = """
        root = Answer([pick])
        c = Query("search_clients", {query: ${q(query)}, onlineOnly: $onlineOnly, limit: 8, prefix: $prefix}, {title: "", rows: [], total: 0, source: "", query: "", note: "", didYouMean: false, detail: null, error: ""})
        pick = ClientPicker(c.title, c.rows, c.total, c.source, c.note, c.query, c.detail)
    """.trimIndent()

    /** "Kenapa trafik <interface> tinggi?" dari kartu Trafik: data interface + tren + client terboros, tanpa LLM. */
    fun trafficWhy(iface: String): String = """
        root = Answer([tbl, top, next])
        ifc = Query("interface_traffic", {name: ${q(iface)}, sort: "total", limit: 1}, {title: "", rows: [], source: "", note: ""}, 5)
        tbl = TrafficTable(${q("Trafik $iface")}, ifc.rows, ifc.source, [], ifc.note)
        tc = Query("top_clients", {limit: 5, direction: "download"}, {rows: [], source: "", note: ""}, 15)
        top = TrafficTable("Client terboros", tc.rows, tc.source, ["limit", "detail", "diagnose"], tc.note)
        next = ChoiceChips(["Trafik 30 menit terakhir", "Lihat upload terbesar"])
    """.trimIndent()

    /** Semua template dengan argumen contoh, untuk tes parse. */
    fun all(): List<Pair<String, String>> = listOf(
        "overview" to overview(), "top" to topClients(), "topUp" to topClients("upload"),
        "detail" to clientDetail("budi \"rt03\""), "diagnose" to diagnose("sari"), "logs" to logs("sari"),
        "insight" to logInsight(), "ppp" to pppEvents(), "proposal" to proposal(ActionKind.limit, "budi", "30M", "1h"),
        "monitor" to monitorStatus(), "report" to report("x"), "ping" to ping(listOf("8.8.8.8")), "netwatch" to netwatch(),
        "trend" to trend(), "notice" to notice("halo", "ok", listOf("a")), "dashboard" to defaultDashboard(),
        "iface" to interfaceTraffic("ether1"), "ifaceAll" to interfaceTraffic(), "latency" to latency(listOf("8.8.8.8", "google.com")),
        "trend30" to trafficTrend(30), "routerIf" to routerInterfaces(),
        "latencySaved" to latencySaved(), "search" to searchClients("budi \"x\""), "searchOnline" to searchClients("budi", true, true),
        "trafficWhy" to trafficWhy("ether1"),
    )

    /** Jalur cepat: lihat [id.smartwimbox.domain.chat.IntentRouter]. Null = kirim ke model. */
    fun match(text: String): String? = id.smartwimbox.domain.chat.IntentRouter.route(text)?.source
}
