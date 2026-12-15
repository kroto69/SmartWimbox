package id.smartwimbox.domain.agent

import id.smartwimbox.AppGraph
import id.smartwimbox.data.db.RouterEntity
import id.smartwimbox.data.llm.ToolCall
import id.smartwimbox.data.llm.ToolProtocol
import id.smartwimbox.data.llm.ToolSpec
import id.smartwimbox.data.router.RouterError
import id.smartwimbox.data.router.RouterRepository
import id.smartwimbox.domain.ClientSearch
import id.smartwimbox.domain.Fmt
import id.smartwimbox.domain.FuzzyClients
import id.smartwimbox.domain.diagnose.ClientFacts
import id.smartwimbox.domain.logs.LogRow
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Tool BACA untuk agent (ADR-019). Semua hanya membaca; hasil ringkas, tersaring (SecretFilter), dan patuh privasi
 * (ADR-020): nama akun hanya dari pencarian (maks 20) atau client yang ditanyakan; IP pelanggan hanya untuk client
 * yang ditanyakan; tidak ada log mentah, sandi, atau daftar pelanggan lengkap.
 */
object AgentToolSpecs {
    private fun s(vararg p: Triple<String, String, String>, required: List<String> = emptyList()) = ToolProtocol.schema(p.toList(), required)
    private fun p(n: String, t: String, d: String) = Triple(n, t, d)

    val declarePlan = ToolSpec(
        "declare_plan",
        "WAJIB dipanggil pertama, sekali. Tulis maksud pengguna (1 kalimat bahasa sehari-hari), entitas yang disebut/dirujuk, jenis, dan langkah tool yang akan dipakai.",
        buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("intent", buildJsonObject { put("type", "string"); put("description", "maksud pengguna, 1 kalimat") })
                put("kind", buildJsonObject {
                    put("type", "string"); put("description", "jenis permintaan")
                    put("enum", buildJsonArray { listOf("status", "diagnosa", "cari", "trafik", "log", "tulis", "fitur", "obrolan").forEach { add(JsonPrimitive(it)) } })
                })
                put("entities", buildJsonObject {
                    put("type", "object"); put("description", "client (nama persis bila sudah pasti), interface, target, rentang, keluhan; kosongkan yang tidak ada")
                    put("properties", buildJsonObject { listOf("client", "interface", "target", "rentang", "keluhan").forEach { k -> put(k, buildJsonObject { put("type", "string") }) } })
                })
                put("steps", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }); put("description", "nama tool yang akan dipanggil, berurutan") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("intent")); add(JsonPrimitive("kind")) })
        },
    )

    val all: List<ToolSpec> = listOf(
        declarePlan,
        ToolSpec("get_system_status", "Kondisi router sekarang: CPU, memori, uptime, suhu, versi, client online, trafik WAN.", s()),
        ToolSpec("list_interfaces", "Daftar interface (nama, jenis, running/disabled, trafik rx/tx sekarang).", s()),
        ToolSpec("get_interface_traffic", "Trafik interface sekarang, diurutkan. Kosongkan name untuk semua.", s(p("name", "string", "nama interface, opsional"), p("sort", "string", "rx|tx|total"))),
        ToolSpec("find_down_links", "Cari yang DOWN: tiap interface tidak running dengan jenis, disabled?, pernah ada trafik?, PERAN (WAN/uplink/akses/port kosong) dan RELEVAN ya/tidak; link aktif tapi trafik nol; WAN; netwatch; log 'link down' 1 jam. Pakai untuk 'apakah down / internet mati'.", s()),
        ToolSpec("get_ping_results", "Ping dari router (maks 5 dtk, lewat batas = menyusul). targets kosong = hasil ping target tersimpan; isi targets (maks 3) untuk ping baru 3 paket. Jangan panggil dua kali.", hostsSchema("targets", "IP atau host, opsional", false)),
        ToolSpec("check_dns", "Tes DNS DARI ROUTER untuk host (waktu, IP, galat) + server DNS router. Pakai untuk 'WA/Facebook/aplikasi/web error'.", hostsSchema("hosts", "1–4 domain, mis. web.whatsapp.com, facebook.com", true)),
        ToolSpec("check_reachability", "Jangkauan dari router: ping 3 paket + koneksi TCP 443 ke host. Untuk 'aplikasi X error/tidak bisa dibuka'.", hostsSchema("hosts", "1–4 domain atau IP", true)),
        ToolSpec("check_block", "Apakah host diblokir di router: firewall filter/raw drop|reject (address-list, dst-address, layer7, tls-host, content) dan DNS static yang mengarahkan domain.", hostsSchema("hosts", "1–4 domain atau IP", true)),
        ToolSpec("get_conn_stats", "Jumlah koneksi tracking vs batas (penuh = aplikasi gagal tersambung) dan jumlah aturan NAT aktif.", s()),
        ToolSpec("search_clients", "Cari akun PPPoE (lokal & RADIUS) toleran salah ketik. Kirim kata pengguna apa adanya. Hasil: kandidat + skor 0..1 + strong (1 kandidat kuat).", s(p("query", "string", "kata dari pengguna"), p("online_only", "boolean", "hanya online"), required = listOf("query"))),
        ToolSpec("get_client_detail", "Detail satu client (nama persis dari search_clients): profil, online, IP, uptime, trafik, queue.", s(p("name", "string", "nama persis"), required = listOf("name"))),
        ToolSpec("diagnose_client", "FAKTA untuk diagnosis satu client: sumber akun (lokal/RADIUS), sesi, putus 24 jam, pemakaian vs limit, ping router→client 5 paket, caller-id, CPU. Kamu yang menyimpulkan.", s(p("name", "string", "nama persis"), p("keluhan", "string", "mis. lemot, putus, tidak bisa konek"), required = listOf("name"))),
        ToolSpec("get_log_summary", "Ringkasan pola log (bukan log mentah): temuan & kelompok pesan.", s(p("minutes", "integer", "jendela menit, bawaan 60, maks 1440"), p("contains", "string", "filter teks, opsional"))),
        ToolSpec("list_profiles", "Profil PPP (nama, rate-limit) dan profil hotspot.", s()),
        ToolSpec("list_queues", "Simple queue (nama, max-limit, disabled), maks 30, tanpa IP pelanggan.", s(p("contains", "string", "filter nama, opsional"))),
        ToolSpec("list_hotspot", "Server & profil hotspot, jumlah user.", s()),
    )

    val names = all.map { it.name }.toSet()

    private fun hostsSchema(name: String, desc: String, required: Boolean) = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject { put(name, buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }); put("description", desc) }) })
        if (required) put("required", buildJsonArray { add(JsonPrimitive(name)) })
    }
}

/** Hasil satu tool: [content] ke model, [summary] untuk panel proses. */
/** [source]: asal data (snapshot | push | router | terminal | cache), untuk diagnostik per pesan (T5). */
data class ToolOutcome(val content: String, val summary: String, val ok: Boolean = true, val source: String = "")

/** Konteks satu permintaan agent: cache hasil tool dalam satu pesan, alias, entitas. */
class RunCtx(
    val router: RouterEntity,
    val aliases: AliasVault,
    memory: EntityMemory,
) {
    /** Tool berjalan paralel (ADR-022): akses lewat properti tersinkron. */
    @Volatile var memory: EntityMemory = memory
    val cache = java.util.concurrent.ConcurrentHashMap<String, ToolOutcome>()
    @Volatile var plan: Plan? = null
    data class Plan(val intent: String, val kind: String, val entities: Map<String, String>, val steps: List<String>)
}

class AgentTools(private val g: AppGraph) {
    private val maxChars = 2_400

    /** Asal data tool: tabel push bila jalur push siap, terminal untuk tool jaringan, selain itu sesi baca. */
    private fun sourceOf(name: String, ctx: RunCtx): String = when (name) {
        "declare_plan" -> ""
        "get_ping_results", "check_dns", "check_reachability", "check_block", "get_conn_stats" -> "terminal"
        "list_interfaces", "find_down_links", "get_interface_traffic" ->
            if (g.gateway.rows(ctx.router.id, id.smartwimbox.data.router.RouterGateway.Live.Interface) != null) "push" else "router"
        else -> "router"
    }

    suspend fun run(call: ToolCall, ctx: RunCtx): ToolOutcome {
        val args = call.args()
        val key = call.name + "|" + args.toString()
        ctx.cache[key]?.let { return it.copy(summary = it.summary + " (cache)", source = "cache") }
        // ADR-022: batas waktu per tool; lewat batas = "lambat", TIDAK menahan jawaban. Tool terminal dibiarkan
        // selesai di latar (SharedCalls) supaya kartu live yang sama terisi sendiri.
        val limit = ToolBudget.timeoutFor(call.name)
        val out = try {
            ToolBudget.run(g.scope, limit, call.name in ToolBudget.DETACHED) { exec(call.name, args, ctx) }
                ?: ToolOutcome(
                    "status: lambat/timeout (> ${limit / 1000} dtk), hasil belum ada. JANGAN panggil lagi. Susun jawaban dari bukti lain dan " +
                        "taruh ${ToolBudget.followUp(call.name)} supaya hasil menyusul di kartu.",
                    "lambat > ${limit / 1000} dtk · menyusul", false,
                )
        } catch (e: RouterError) {
            ToolOutcome("galat router: ${e.userText}", e.userText, false)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolOutcome("galat: ${e.message?.take(120)}", "galat", false)
        }
        val src = out.source.ifBlank { sourceOf(call.name, ctx) }
        val safe = out.copy(content = ctx.aliases.outgoing(g.secretFilter.text(out.content)).take(maxChars), source = src)
        if (call.name != "declare_plan") ctx.cache[key] = safe
        return safe
    }

    private fun str(a: JsonObject, k: String) = a[k]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
    private fun list(a: JsonObject, k: String): List<String> =
        runCatching { a[k]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } }.getOrNull()
            ?: str(a, k).split(',', ' ').filter { it.isNotBlank() }

    private suspend fun exec(name: String, a: JsonObject, ctx: RunCtx): ToolOutcome {
        val r = ctx.router
        val now = System.currentTimeMillis()
        return when (name) {
            "declare_plan" -> {
                val ents = runCatching { a["entities"]?.jsonObject?.mapValues { it.value.jsonPrimitive.contentOrNull.orEmpty() } }.getOrNull().orEmpty()
                    .mapValues { ctx.aliases.incoming(it.value) }.filterValues { it.isNotBlank() }
                val steps = runCatching { a["steps"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } }.getOrNull().orEmpty()
                ctx.plan = RunCtx.Plan(str(a, "intent"), str(a, "kind"), ents, steps)
                ctx.memory = ctx.memory.merge(ents, now)
                ToolOutcome("ok, rencana dicatat. Lanjutkan dengan tool baca.", str(a, "intent").take(80))
            }
            "get_system_status" -> {
                // ADR-024: snapshot < 5 dtk dipakai ulang (tanpa panggilan router).
                g.snapshots.get(r.id)?.takeIf { now - it.at < 5_000 }?.let { snap ->
                    return ToolOutcome(snap.toContext(now) + "(sumber: snapshot ${snap.ageSec(now)} dtk)", "snapshot ${snap.ageSec(now)} dtk", source = "snapshot")
                }
                val sys = g.tools.live.systemInfo()
                val net = g.tools.live.network()
                val lines = sys.cells.map { "${it.label}: ${it.value}${it.unit}" + (it.sub.takeIf { s -> s.isNotBlank() }?.let { s -> " ($s)" } ?: "") + st(it.status) } +
                    listOfNotNull(sys.board.takeIf { it.isNotBlank() }?.let { "board: $it" }, sys.version.takeIf { it.isNotBlank() }?.let { "versi: $it" }) +
                    net.cells.map { "${it.label}: ${it.value}${it.unit}" + (it.sub.takeIf { s -> s.isNotBlank() }?.let { s -> " ($s)" } ?: "") + st(it.status) } +
                    listOfNotNull(sys.error.takeIf { it.isNotBlank() }?.let { "galat: $it" }, net.error.takeIf { it.isNotBlank() }?.let { "galat: $it" })
                ToolOutcome(lines.joinToString("\n"), sys.cells.firstOrNull { it.key == "cpu" }?.let { "CPU ${it.value}%" } ?: "${lines.size} fakta")
            }
            "list_interfaces" -> {
                val snap = g.repo.ifaceSnapshot(r.id)
                val rows = snap.ifaces.filterNot { it.info.name.startsWith("<") }.take(40).map { i ->
                    "${i.info.name} | ${i.info.type ?: "?"} | ${if (i.info.disabled) "disabled" else if (i.info.running == false) "TIDAK running" else "running"} | rx ${i.rxBps?.let { Fmt.bps(it) } ?: "?"} tx ${i.txBps?.let { Fmt.bps(it) } ?: "?"}"
                }
                ToolOutcome("nama | jenis | status | trafik\n" + rows.joinToString("\n") + "\nWAN: ${r.wanInterface ?: "belum dipilih"}", "${rows.size} interface")
            }
            "get_interface_traffic" -> {
                val t = g.tools.interfaceTraffic(str(a, "name"), str(a, "sort").ifBlank { "total" }, 10)
                val body = t.rows.joinToString("\n") { "${it.name}: ${it.valueText}" } + (t.error.takeIf { it.isNotBlank() }?.let { "\ngalat: $it" } ?: "")
                str(a, "name").takeIf { it.isNotBlank() }?.let { ctx.memory = ctx.memory.withIface(it, now) }
                ToolOutcome(body.ifBlank { "tidak ada data" }, "${t.rows.size} interface")
            }
            "find_down_links" -> downLinks(r)
            "check_dns" -> {
                val d = g.net.dnsCheck(list(a, "hosts"))
                ToolOutcome((listOf(d.summary) + d.rows.map { "${it.host}: ${it.value} · ${it.detail}" } + listOfNotNull(d.error.takeIf { it.isNotBlank() })).joinToString("\n"), d.summary.ifBlank { d.error }.take(60), d.error.isBlank())
            }
            "check_block" -> {
                val b = g.net.blockCheck(list(a, "hosts"))
                ToolOutcome((listOf(b.summary) + b.rows.map { "${it.host}: ${it.value}\n  ${it.detail.replace("\n", "\n  ")}" } + listOfNotNull(b.error.takeIf { it.isNotBlank() })).joinToString("\n"), b.summary.ifBlank { b.error }.take(60), b.error.isBlank())
            }
            "check_reachability" -> {
                val l = g.net.reachCheck(list(a, "hosts"))
                ToolOutcome(l.rows.joinToString("\n") { "${it.target}: ping ${it.rttText} ms, loss ${it.lossPct}%${st(it.status)} · ${it.note}" } + (l.error.takeIf { it.isNotBlank() }?.let { "\ngalat: $it" } ?: ""), "${l.rows.size} host")
            }
            "get_conn_stats" -> {
                val m = g.net.connStats()
                ToolOutcome(if (m.error.isNotBlank()) m.error else "koneksi tracking: ${m.value} (${m.sub})${st(m.status)}", m.error.ifBlank { "${m.value} koneksi" }, m.error.isBlank())
            }
            "get_ping_results" -> {
                val targets = list(a, "targets").take(3)
                if (targets.isEmpty()) {
                    val p = g.tools.live.ping()
                    val rows = p.rows.map { "${it.label.ifBlank { it.target }}: terakhir ${it.lastText}, rata ${it.avgText}, loss ${it.lossPct}%${st(it.status)}" + (it.note.takeIf { n -> n.isNotBlank() }?.let { n -> " ($n)" } ?: "") }
                    ToolOutcome((rows + listOfNotNull(p.note.takeIf { it.isNotBlank() }, p.error.takeIf { it.isNotBlank() })).joinToString("\n").ifBlank { "belum ada target ping tersimpan" }, "${rows.size} target")
                } else {
                    ctx.memory = ctx.memory.copy(target = targets.first(), updatedAt = now)
                    val l = g.tools.ping(targets, 3)
                    ToolOutcome(l.rows.joinToString("\n") { "${it.target}: ${it.rttText}, loss ${it.lossPct}%${st(it.status)}" } + (l.error.takeIf { it.isNotBlank() }?.let { "\ngalat: $it" } ?: ""), "${l.rows.size} target")
                }
            }
            "search_clients" -> search(r, ctx.aliases.incoming(str(a, "query")), a["online_only"]?.jsonPrimitive?.booleanOrNull == true, ctx)
            "get_client_detail" -> {
                val n = ctx.aliases.incoming(str(a, "name"))
                val c = g.tools.clientDetail(n)
                if (c.found) ctx.memory = ctx.memory.withClient(c.name, if (c.fields.any { it.label == "secret" && "tidak ada" in it.value }) "radius" else "lokal", now)
                val body = if (!c.found) "tidak ditemukan: ${c.note}" + (c.suggestions.takeIf { it.isNotEmpty() }?.let { "; mirip: ${it.take(5).joinToString()}" } ?: "")
                else (listOf("nama: ${c.name}", "online: ${if (c.online) "ya" else "tidak"}") + c.fields.filter { it.label != "log" }.map { "${it.label}: ${it.value}" }).joinToString("\n")
                ctx.aliases.register(c.name)
                ToolOutcome(body, if (c.found) "${c.name} · ${if (c.online) "online" else "offline"}" else "tidak ditemukan")
            }
            "diagnose_client" -> diagnose(r, ctx.aliases.incoming(str(a, "name")), str(a, "keluhan"), ctx)
            "get_log_summary" -> {
                val min = (a["minutes"]?.jsonPrimitive?.intOrNull ?: 60).coerceIn(5, 1440)
                val l = g.tools.logInsight(min, str(a, "contains"))
                val body = listOf("ringkasan: ${l.summary}", "cakupan: ${l.coverage}") + l.groups.take(10).map { "${it.count}× ${it.template}${st(it.status)}" }
                ToolOutcome(body.joinToString("\n"), "${l.groups.size} pola")
            }
            "list_profiles" -> {
                val ppp = g.repo.profiles(r.id).map { "${it.name}${it.rateLimit?.let { rl -> " ($rl)" } ?: ""}" }
                val hs = runCatching { g.repo.vocab(r.id).hotspotProfiles }.getOrDefault(emptyList())
                ToolOutcome("profil PPP: ${ppp.joinToString(", ").ifBlank { "-" }}\nprofil hotspot: ${hs.joinToString(", ").ifBlank { "-" }}", "${ppp.size} profil")
            }
            "list_queues" -> {
                val f = str(a, "contains").lowercase()
                val q = g.repo.queues(r.id).filter { f.isEmpty() || it.name.lowercase().contains(f) }
                val rows = q.take(30).map { "${it.name} | ↓ ${it.maxDownBps?.let { b -> Fmt.bps(b) } ?: "-"} ↑ ${it.maxUpBps?.let { b -> Fmt.bps(b) } ?: "-"}${if (it.disabled) " | disabled" else ""}" }
                ToolOutcome("total ${q.size}\n" + rows.joinToString("\n"), "${q.size} queue")
            }
            "list_hotspot" -> {
                val o = g.crud.options(r.id, id.smartwimbox.domain.crud.CrudEntity.Hotspot)
                ToolOutcome("server: ${o.servers.joinToString().ifBlank { "-" }}\nprofil: ${o.profiles.joinToString().ifBlank { "-" }}\njumlah user: ${o.rows.size} (nonaktif ${o.rows.count { it.disabled }})", "${o.rows.size} user")
            }
            else -> ToolOutcome("tool tidak dikenal: $name. Pakai hanya tool yang tersedia.", "tidak dikenal", false)
        }
    }

    private fun st(s: id.smartwimbox.ui.theme.Status) = when (s) {
        id.smartwimbox.ui.theme.Status.crit -> " [KRITIS]"; id.smartwimbox.ui.theme.Status.warn -> " [PERHATIAN]"; else -> ""
    }

    private suspend fun downLinks(r: RouterEntity): ToolOutcome {
        val snap = g.repo.ifaceSnapshot(r.id)
        val phys = snap.ifaces.filterNot { it.info.name.startsWith("<") }
        fun link(i: id.smartwimbox.data.router.IfaceRate) = NetChecks.Link(i.info.name, i.info.type ?: "", i.info.disabled, i.info.running, i.info.rxBytes, i.info.txBytes, i.info.comment)
        val down = phys.filter { !it.info.disabled && it.info.running == false }.map { it to NetChecks.role(link(it), r.wanInterface) }
        val disabled = phys.filter { it.info.disabled }
        val zero = phys.filter { !it.info.disabled && it.info.running != false && (it.rxBps ?: -1) in 0..999 && (it.txBps ?: -1) in 0..999 }
            .map { it to NetChecks.role(link(it), r.wanInterface) }
        val wan = r.wanInterface?.let { w -> phys.firstOrNull { it.info.name == w } }
        // Bagian opsional dibatasi waktu masing-masing: hasil sebagian lebih baik daripada menahan jawaban.
        val net = kotlinx.coroutines.withTimeoutOrNull(1_500) { runCatching { g.tools.netwatch() }.getOrNull() }
        val netDown = net?.rows?.filter { it.status == id.smartwimbox.ui.theme.Status.crit }.orEmpty()
        val since = System.currentTimeMillis() / 1000 - 3600
        val linkLogs = kotlinx.coroutines.withTimeoutOrNull(1_500) { runCatching { g.repo.logs(r.id) }.getOrDefault(emptyList()) }.orEmpty()
            .filter { it.timeUnix >= since && ("link down" in it.message.lowercase() || "link up" in it.message.lowercase()) }
        val relevantDown = down.filter { it.second.second }
        val body = buildList {
            add("WAN ${r.wanInterface ?: "(belum dipilih)"}: " + (wan?.let { w -> if (w.info.running == false) "TIDAK running" else "running, rx ${w.rxBps?.let { Fmt.bps(it) } ?: "?"} tx ${w.txBps?.let { Fmt.bps(it) } ?: "?"}" } ?: "tidak ditemukan"))
            add("interface TIDAK running (${down.size}; relevan ${relevantDown.size}):" + down.joinToString("") { (i, rr) ->
                "\n  ${i.info.name} | ${i.info.type ?: "?"} | peran: ${rr.first} | relevan: ${if (rr.second) "YA" else "tidak"} | pernah ada trafik: ${if ((i.info.rxBytes ?: 0) + (i.info.txBytes ?: 0) > 0) "ya" else "tidak"}" +
                    (i.info.comment?.let { c -> " | comment: ${g.secretFilter.text(c).take(40)}" } ?: "")
            }.ifBlank { " tidak ada" })
            add("dinonaktifkan (disabled, bukan masalah): " + disabled.joinToString { it.info.name }.ifBlank { "tidak ada" })
            add("running tapi trafik ~0 (${zero.size}):" + zero.joinToString("") { (i, rr) -> "\n  ${i.info.name} | peran: ${rr.first} | relevan: ${if (rr.second && rr.first != "akses") "YA" else "kecil"}" }.ifBlank { " tidak ada" })
            add("netwatch down: " + netDown.joinToString { it.host }.ifBlank { if (net == null) "tidak terbaca" else "tidak ada" })
            add("log link down/up 1 jam: ${linkLogs.size} baris" + linkLogs.takeLast(3).joinToString("") { "\n  " + Fmt.hm(it.timeUnix * 1000) + " " + g.secretFilter.text(it.message).take(80) })
            add("client PPP online: ${snap.sessions.size}")
            add("VONIS harus konsisten: sebut nama interface down yang relevan; port kosong/disabled bukan masalah. Untuk tampilan pakai InterfaceList dengan Query(\"interface_list\", {filter: \"down\"}).")
        }
        return ToolOutcome(body.joinToString("\n"), "${down.size} down (${relevantDown.size} relevan) · ${zero.size} trafik nol")
    }

    private suspend fun entries(r: RouterEntity): Pair<List<ClientSearch.Entry>, Set<String>> {
        val secrets = g.repo.cachedSecrets(r.id) ?: g.repo.secrets(r.id, 45_000)
        val snap = runCatching { g.repo.ifaceSnapshot(r.id, 30_000) }.getOrNull()
        val online = snap?.sessions?.associateBy { it.session.username }.orEmpty()
        val known = secrets.map { it.name }.toSet()
        val list = secrets.map { s -> ClientSearch.Entry(s.name, s.comment?.let { g.secretFilter.text(it) }, s.profile, online[s.name] != null, s.disabled, null) } +
            online.values.filter { it.session.username !in known }.map { ClientSearch.Entry(it.session.username, null, "", true, false, null) }
        return list to known
    }

    private suspend fun search(r: RouterEntity, q: String, onlineOnly: Boolean, ctx: RunCtx): ToolOutcome {
        if (q.isBlank()) return ToolOutcome("query kosong", "query kosong", false)
        val (list, known) = entries(r)
        val res = FuzzyClients.search(q, if (onlineOnly) list.filter { it.online } else list, known, 20)
        res.candidates.forEach { ctx.aliases.register(it.name) }
        res.strong?.let { ctx.memory = ctx.memory.withClient(it.name, it.source, System.currentTimeMillis()) }
        val body = buildString {
            append("diperiksa ${list.size} akun; kandidat ${res.candidates.size}")
            res.strong?.let { append("; KUAT: ${it.name} (${it.source})") }
            res.candidates.forEach { c -> append("\n${c.name} | skor ${c.score} | ${c.source} | ${if (c.disabled) "disabled" else if (c.online) "online" else "offline"} | cocok di ${c.matchedIn}" + (c.profile.takeIf { it.isNotBlank() }?.let { " | profil $it" } ?: "")) }
            if (res.candidates.isEmpty()) append("\ntidak ada yang mirip. Tawarkan pengguna mengetik ulang atau mencari sebagian nama.")
            append("\nUntuk menampilkan daftar ke pengguna pakai ClientPicker dengan Query(\"search_clients\", {query: \"$q\"}).")
        }
        return ToolOutcome(body, res.strong?.let { "kuat: ${it.name}" } ?: "${res.candidates.size} kandidat")
    }

    private suspend fun diagnose(r: RouterEntity, input: String, complaint: String, ctx: RunCtx): ToolOutcome {
        val (list, known) = entries(r)
        val exact = list.firstOrNull { it.name == input }
        val name = exact?.name ?: FuzzyClients.search(input, list, known, 5).let { res ->
            res.strong?.name ?: return ToolOutcome(
                "nama belum pasti. Kandidat: " + res.candidates.joinToString { "${it.name} (${it.score})" }.ifBlank { "tidak ada" } + ". Panggil search_clients atau tanyakan pengguna lewat ClientPicker.",
                "nama belum pasti", false,
            )
        }
        ctx.aliases.register(name)
        val secrets = g.repo.cachedSecrets(r.id) ?: g.repo.secrets(r.id, 45_000)
        val sec = secrets.firstOrNull { it.name == name }
        val snap = g.repo.ifaceSnapshot(r.id)
        val s = snap.sessions.firstOrNull { it.session.username == name }
        val prof = sec?.let { x -> runCatching { g.repo.profiles(r.id) }.getOrDefault(emptyList()).firstOrNull { it.name == x.profile } }
        val addr = s?.session?.remoteAddress
        val queues = runCatching { g.repo.queues(r.id) }.getOrDefault(emptyList())
        val q = queues.firstOrNull { it.name == "sw-$name" } ?: queues.firstOrNull { it.name == "<pppoe-$name>" } ?: addr?.let { a -> queues.firstOrNull { it.target == "$a/32" } }
        val since = System.currentTimeMillis() / 1000 - 86_400
        val stored = runCatching { g.db.logs().since(r.id, since * 1000) }.getOrDefault(emptyList()).map { it.time / 1000 to it.message }
        val fresh = runCatching { g.repo.logs(r.id) }.getOrDefault(emptyList()).map { it.timeUnix to it.message }
        val logs = (stored + fresh).filter { it.first >= since && it.second.contains(name) && g.secretFilter.keepLogLine(it.second) }.distinct()
        var pingAvg: Double? = null; var pingLoss: Int? = null; var pingNote: String? = null
        if (addr != null) when (val p = kotlinx.coroutines.withTimeoutOrNull(3_000) { runCatching { g.repo.ping(r.id, addr, 5, 200, 4_500) }.getOrNull() } ?: RouterRepository.PingOutcome.Unreadable.also { pingNote = "ping lambat (> 3 dtk), menyusul di kartu" }) {
            is RouterRepository.PingOutcome.Ok -> { pingAvg = p.r.avgMs; pingLoss = p.r.lossPct }
            null -> pingNote = "ping gagal dijalankan"
            else -> if (pingNote == null) pingNote = "hasil ping tidak terbaca"
        } else pingNote = "tidak dijalankan (client offline / IP tidak diketahui)"
        val cpu = runCatching { g.repo.systemInfo(r.id).cpuLoad }.getOrNull()
        val wan = r.wanInterface?.let { w -> snap.ifaces.firstOrNull { it.info.name == w }?.txBps }
        val facts = ClientFacts.build(
            ClientFacts.Input(
                name, sec != null, sec?.disabled == true, sec?.profile, sec?.callerId, prof?.rateLimit, s != null,
                s?.session?.uptimeSec, addr, s?.session?.callerId, s?.session?.interfaceName, s?.downBps, s?.upBps,
                q?.name, q?.maxDownBps, q?.maxUpBps, logs.map { it.first to g.secretFilter.text(it.second) }, pingAvg, pingLoss, pingNote, cpu, wan,
            ),
        )
        ctx.memory = ctx.memory.withClient(name, if (sec != null) "lokal" else "radius", System.currentTimeMillis())
            .let { m -> complaint.takeIf { it.isNotBlank() }?.let { m.copy(complaint = it) } ?: m }
        val body = (facts.lines.map { "${it.first}: ${it.second}" } + "tanda: ${facts.flags.joinToString().ifBlank { "tidak ada" }}" +
            "Untuk ditampilkan: DiagnosisChecklist dengan Query(\"diagnose_client\", {name: \"$name\"}) atau ringkasan buatanmu dari fakta ini.").joinToString("\n")
        return ToolOutcome(body, "$name · ${facts.flags.size} tanda")
    }

    companion object {
        /** Lama (sebelum ADR-022): satu batas untuk semua tool. Sekarang lihat [ToolBudget]. */
        const val TOOL_TIMEOUT_MS = ToolBudget.DIAGNOSE_MS
    }
}
