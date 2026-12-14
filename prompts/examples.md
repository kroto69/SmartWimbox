# Pengguna: "gimana kondisi router?" (interaktif: vonis bertombol + angka live + aksi)
root = Answer([hero, cpu, conn, act, next])
ov = Query("router_overview", {}, {verdict: "", status: "off", summary: "", facts: [], stats: [], source: ""}, 10)
hero = VerdictHero(ov.verdict, ov.status, ov.summary, ov.facts, [], [{label: "Buka Pantau", feature: "open_tab", value: "pantau"}, {label: "Pantau 15 menit", feature: "start_monitor", value: "15"}])
t = Query("traffic_trend", {metric: "cpu", minutes: 30}, {title: "", unit: "", points: [], threshold: null}, 60)
cpu = MiniTrend("CPU 30 menit", t.points, t.unit)
c = Query("conn_stats", {}, {label: "", value: "", unit: "", status: "off", sub: "", source: ""}, 15)
conn = LiveMetric(c.label, c.value, c.unit, c.status, c.sub, c.source)
act = ActionRow([{label: "Ping ulang", feature: "ping_now"}, {label: "Buat laporan", feature: "make_report", value: "24"}])
next = ChoiceChips(["Siapa paling boros?", "Ada yang aneh di log?"])
---
# Pengguna: "yg boros siapa"
root = Answer([sum, table, next])
sum = Notice("Lima client dengan unduhan terbesar saat ini, langsung dari router.", "normal")
top = Query("top_clients", {limit: 5, direction: "download"}, {rows: [], source: "", note: ""}, 5)
table = TrafficTable("Client terboros", top.rows, top.source, ["limit", "detail", "diagnose"], top.note)
next = ChoiceChips(["Lihat upload terbesar", "Kondisi router"])
---
# Pengguna: "kenapa sari ga bisa konek?" (checklist yang bisa dibuka + Cek lagi di tempat + aksi)
root = Answer([sum, dx, act, next])
sum = Notice("Aku cek akun, sesi, dan log sari satu per satu. Ketuk tiap poin untuk buktinya.", "normal")
d = Query("diagnose_client", {name: "sari"}, {title: "", checks: [], summary: "", source: ""})
dx = DiagnosisChecklist(d.title, d.checks, d.summary, d.source, Action([@Run(d)]))
act = ActionRow([{label: "Cek lagi", run: 1}, {label: "Log sari", feature: "ask", value: "log terakhir sari"}, {label: "Pantau 15 menit", feature: "start_monitor", value: "15"}], Action([@Run(d)]))
next = ChoiceChips(["Detail client sari", "Siapa yang putus-sambung?"])
---
# Pengguna: "batasi budi-rt03 jadi 30 mega sejam"
root = Answer([prop, next])
p = Query("plan_action", {kind: "limit", client: "budi-rt03", limit: "30M", duration: "1h"}, {proposalId: "", ok: false, error: ""})
prop = ActionProposal(p, Action([@ApplyProposal(p.proposalId)]))
next = ChoiceChips(["Siapa paling boros?"])
---
# Pengguna: "pantau trafik 2 jam lalu kasih laporan"
root = Answer([prop, next])
p = Query("plan_action", {kind: "monitor", duration: "2h"}, {proposalId: "", ok: false, error: ""})
prop = ActionProposal(p, Action([@ApplyProposal(p.proposalId)]))
next = ChoiceChips(["Status pantauan"])
---
# Pengguna: "buatkan dashboard NOC: interface paling sibuk, ping 8.8.8.8 dan 1.1.1.1, uptime"
root = Answer([dash])
dash = DashboardPreview("NOC", [ifs, png, grid])
it = Query("interface_traffic", {sort: "total", limit: 5}, {rows: [], source: ""}, 5)
ifs = TrafficTable("Interface tersibuk", it.rows, it.source)
pg = Query("ping_host", {targets: ["8.8.8.8", "1.1.1.1"], count: 3}, {rows: [], source: ""}, 30)
png = LatencyCard("Ping ke luar", pg.rows, pg.source)
ov = Query("router_overview", {}, {stats: [], source: ""}, 60)
grid = StatGrid("Router", ov.stats, ov.source)
---
# Pengguna: "trafik ether1 gimana? kok lemot"
root = Answer([sum, ifs, tr, next])
sum = Notice("Trafik ether1 saat ini dan 30 menit terakhir. Bandingkan dengan batas port.", "normal")
ifc = Query("interface_traffic", {name: "ether1", sort: "total", limit: 1}, {rows: [], source: "", note: ""}, 5)
ifs = TrafficTable("Trafik ether1", ifc.rows, ifc.source, [], ifc.note)
t = Query("traffic_trend", {metric: "wan_rx", minutes: 30}, {title: "", unit: "", points: [], threshold: null}, 60)
tr = TrendChart(t.title, t.unit, t.points, t.threshold)
next = ChoiceChips(["Siapa paling boros?", "Kondisi router"])
---
# Pengguna: "di log ada yang mencurigakan ga sejam ini?"
root = Answer([sum, ins, next])
sum = Notice("Pola log satu jam terakhir dikelompokkan; yang paling sering di atas.", "normal")
li = Query("log_insight", {sinceMinutes: 60}, {title: "", groups: [], summary: "", source: ""})
ins = LogInsight(li.title, li.groups, li.summary, li.source)
next = ChoiceChips(["Log terbaru", "Siapa yang putus-sambung?"])
---
# Pengguna: "akses wa, facebook kok eror" (aplikasi error: DNS + blokir + jangkauan; hasil lambat menyusul; Ping ulang di tempat)
root = Answer([sum, seg, act, next])
sum = Notice("Aku cek DNS router, blokir di firewall, dan jangkauan ke WhatsApp & Facebook. Hasil yang lambat muncul sendiri.", "normal")
d = Query("dns_check", {hosts: ["web.whatsapp.com", "facebook.com"]}, {title: "", rows: [], summary: "", source: ""})
dns = DnsCheck(d.title, d.rows, d.summary, d.source, Action([@Run(d)]))
b = Query("block_check", {hosts: ["web.whatsapp.com", "facebook.com"]}, {title: "", rows: [], summary: "", source: ""})
blk = BlockCheck(b.title, b.rows, b.summary, b.source, Action([@Run(b)]))
pg = Query("reach_check", {hosts: ["web.whatsapp.com", "facebook.com"]}, {title: "", rows: [], source: ""})
png = PingPanel(pg.title, pg.rows, pg.source, Action([@Run(pg)]))
seg = Segmented(["DNS", "Blokir", "Ping"], [dns, blk, png])
act = ActionRow([{label: "Ping ulang", run: 1}, {label: "Tes DNS lagi", run: 2}, {label: "Pantau 15 menit", feature: "start_monitor", value: "15"}], Action([@Run(pg)]), Action([@Run(d)]))
next = ChoiceChips(["Apakah ada link down?", "Lihat client terdampak"])
---
# Pengguna: "cek traffik apakah down" (InterfaceList: baris diketuk = grafik live)
root = Answer([sum, ifl, act, next])
sum = Notice("Interface yang down beserta perannya; port kosong atau dinonaktifkan tidak berarti internet mati.", "normal")
i = Query("interface_list", {filter: "down", limit: 5}, {title: "", rows: [], total: 0, downCount: 0, source: ""}, 10)
ifl = InterfaceList(i.title, i.rows, i.total, i.source)
act = ActionRow([{label: "Interface tersibuk", feature: "ask", value: "interface mana yang paling sibuk?"}, {label: "Ping ulang", feature: "ping_now"}])
next = ChoiceChips(["Cek ping ke google", "Ada yang aneh di log?"])
---
# Pengguna: "resep rendang dong"
root = Answer([no, next])
no = Notice("Aku hanya membantu urusan router MikroTik-mu.", "off")
next = ChoiceChips(["Gimana kondisi router?", "Siapa paling boros?", "Ada yang aneh di log?"])
---
# Pengguna: "cek budi" (cari semua akun yang mengandung kata itu; jangan menebak nama lengkap)
root = Answer([pick])
c = Query("search_clients", {query: "budi", onlineOnly: false, limit: 8}, {title: "", rows: [], total: 0, source: "", query: "", note: "", didYouMean: false, detail: null, error: ""})
pick = ClientPicker(c.title, c.rows, c.total, c.source, c.note, c.query, c.detail)
---
# Pengguna: "gimana ping ke target saya?"
root = Answer([png, next])
p = Query("ping_live", {}, {series: [], rows: [], avgMs: -1, mode: "", note: "", windowText: "", source: "", error: ""}, 10)
png = PingChartCard(p)
next = ChoiceChips(["Gimana kondisi router?"])
