package id.smartwimbox.domain.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Pemeriksaan jaringan untuk keluhan layanan/aplikasi ("WA/Facebook error") dan link down — logika MURNI
 * (parser keluaran terminal RouterOS + penilaian), supaya bisa dites tanpa router. Perintah terminal yang dipakai
 * semuanya BACA (print/:resolve/ping) dan disusun app, bukan oleh model.
 */
object NetChecks {

    // ---------------- keluaran "print terse" ----------------

    private val kv = Regex("""([a-zA-Z0-9-]+)=("([^"\\]|\\.)*"|\S*)""")

    /** Satu baris `print terse` → peta kunci=nilai (+ "flags" untuk penanda X/D/I di depan). */
    fun terse(line: String): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        val head = line.trim().substringBefore('=').substringBeforeLast(' ', "")
        val flags = head.split(' ').filter { it.isNotBlank() && it.all { c -> c.isLetter() && c.isUpperCase() } }.joinToString("")
        if (flags.isNotBlank()) m["flags"] = flags
        kv.findAll(line).forEach { r -> m[r.groupValues[1]] = r.groupValues[2].removeSurrounding("\"").replace("\\\"", "\"") }
        return m
    }

    /** Pisah keluaran gabungan bertanda `##NAMA` menjadi bagian. */
    fun sections(out: String): Map<String, List<String>> {
        val res = LinkedHashMap<String, MutableList<String>>()
        var cur = "_"
        out.lines().forEach { raw ->
            val l = raw.trimEnd()
            val mark = Regex("""^##([A-Z0-9_]+)\s*(.*)$""").find(l.trim())
            if (mark != null) { cur = mark.groupValues[1]; res.getOrPut(cur) { mutableListOf() }; mark.groupValues[2].takeIf { it.isNotBlank() }?.let { res[cur]!!.add(it) } }
            else if (l.isNotBlank() && !l.trim().startsWith("[") && !l.trim().startsWith("Flags:") && !l.trim().startsWith("Columns:")) res.getOrPut(cur) { mutableListOf() }.add(l)
        }
        return res
    }

    /** Keluaran `print` biasa ("  servers: 8.8.8.8,1.1.1.1") → peta. */
    fun keyValues(lines: List<String>): Map<String, String> = lines.mapNotNull { l ->
        val i = l.indexOf(':'); if (i <= 0) null else l.substring(0, i).trim().lowercase() to l.substring(i + 1).trim()
    }.toMap()

    // ---------------- IP ----------------

    private val ipv4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

    fun ipToLong(ip: String): Long? = ipv4.matchEntire(ip.trim())?.groupValues?.drop(1)?.map { it.toInt() }?.takeIf { p -> p.all { it in 0..255 } }
        ?.fold(0L) { acc, b -> (acc shl 8) or b.toLong() }

    /** IP di dalam alamat/prefix/rentang RouterOS ("1.2.3.4", "1.2.3.0/24", "1.2.3.1-1.2.3.9"). */
    fun ipMatches(ip: String, spec: String): Boolean {
        val x = ipToLong(ip) ?: return false
        val s = spec.trim()
        if ('-' in s) { val (a, b) = s.split('-', limit = 2).map { ipToLong(it) }; return a != null && b != null && x in a..b }
        val base = ipToLong(s.substringBefore('/')) ?: return false
        val bits = s.substringAfter('/', "32").toIntOrNull()?.coerceIn(0, 32) ?: 32
        val mask = if (bits == 0) 0L else (0xFFFFFFFFL shl (32 - bits)) and 0xFFFFFFFFL
        return (x and mask) == (base and mask)
    }

    // ---------------- blokir ----------------

    data class Block(val host: String, val where: String, val detail: String)

    /**
     * Apakah [hosts] (dan IP hasil resolve-nya) diblokir: aturan filter/raw drop|reject yang memakai address-list
     * berisi host/IP itu atau dst-address yang memuatnya, aturan layer7 yang regex-nya cocok, content/tls-host,
     * dan DNS static yang mengarahkan domain itu (mis. ke 127.0.0.1 / 0.0.0.0).
     */
    fun findBlocks(
        hosts: List<String>,
        resolved: Map<String, List<String>>,
        filter: List<Map<String, String>>,
        raw: List<Map<String, String>>,
        addressList: List<Map<String, String>>,
        layer7: List<Map<String, String>>,
        dnsStatic: List<Map<String, String>>,
    ): List<Block> {
        val out = ArrayList<Block>()
        val l7ByName = layer7.associate { (it["name"] ?: "") to (it["regexp"] ?: "") }
        fun active(r: Map<String, String>) = r["disabled"] != "yes" && "X" !in (r["flags"] ?: "")
        fun domainHit(entry: String, host: String): Boolean {
            val e = entry.trim().lowercase().trimStart('*', '.'); val h = host.lowercase()
            return e.isNotBlank() && (h == e || h.endsWith(".$e") || (e.contains('.') && !e.first().isDigit() && h.contains(e)))
        }
        for (h in hosts) {
            val ips = resolved[h].orEmpty()
            // address-list yang memuat host/IP
            val lists = addressList.filter { active(it) }.filter { a ->
                val addr = a["address"].orEmpty()
                domainHit(addr, h) || ips.any { ipMatches(it, addr) }
            }.mapNotNull { it["list"] }.toSet()
            for ((table, rules) in listOf("filter" to filter, "raw" to raw)) {
                rules.filter { active(it) && (it["action"] == "drop" || it["action"] == "reject" || it["action"] == "tarpit") }.forEach { r ->
                    val why = when {
                        r["dst-address-list"]?.trimStart('!') in lists && r["dst-address-list"]?.startsWith("!") != true -> "dst-address-list=${r["dst-address-list"]}"
                        r["src-address-list"]?.trimStart('!') in lists && r["src-address-list"]?.startsWith("!") != true -> "src-address-list=${r["src-address-list"]}"
                        r["dst-address"]?.let { d -> !d.startsWith("!") && ips.any { ipMatches(it, d) } } == true -> "dst-address=${r["dst-address"]}"
                        r["layer7-protocol"]?.let { l -> l7ByName[l]?.let { rx -> runCatching { Regex(rx, RegexOption.IGNORE_CASE).containsMatchIn(h) }.getOrDefault(rx.contains(h.substringBefore('.'), true)) } } == true -> "layer7-protocol=${r["layer7-protocol"]}"
                        r["tls-host"]?.let { t -> domainHit(t.replace("*", ""), h) } == true -> "tls-host=${r["tls-host"]}"
                        r["content"]?.let { c -> c.length >= 4 && h.contains(c, true) } == true -> "content=${r["content"]}"
                        else -> null
                    }
                    if (why != null) out += Block(h, "$table ${r["chain"] ?: ""}".trim(), "$why action=${r["action"]}" + (r["comment"]?.let { " ($it)" } ?: ""))
                }
            }
            dnsStatic.filter { active(it) }.forEach { d ->
                val name = d["name"].orEmpty(); val rx = d["regexp"].orEmpty()
                val hit = (name.isNotBlank() && domainHit(name, h)) || (rx.isNotBlank() && runCatching { Regex(rx, RegexOption.IGNORE_CASE).containsMatchIn(h) }.getOrDefault(false))
                if (hit) {
                    val to = d["address"] ?: d["cname"] ?: d["type"] ?: "?"
                    val sink = to == "127.0.0.1" || to == "0.0.0.0" || to == "::" || d["type"] == "NXDOMAIN"
                    out += Block(h, "dns static", "${name.ifBlank { rx }} → $to" + if (sink) " (diarahkan ke alamat kosong)" else " (diarahkan)")
                }
            }
        }
        return out.distinct()
    }

    // ---------------- DNS ----------------

    data class Resolve(val host: String, val ips: List<String>, val ms: Long, val error: String?)

    /** Keluaran `:put [:resolve h]` yang dibungkus on-error ("OK 1.2.3.4" / "ERR ..."). */
    fun parseResolve(host: String, out: String, ms: Long): Resolve {
        val ok = Regex("""OK\s+([0-9a-fA-F:.]+)""").findAll(out).map { it.groupValues[1] }.filter { ipToLong(it) != null || ':' in it }.toList()
        if (ok.isNotEmpty()) return Resolve(host, ok.distinct(), ms, null)
        val err = when {
            "name does not exist" in out || "NXDOMAIN" in out -> "nama tidak ada (NXDOMAIN)"
            "server failure" in out -> "server DNS gagal"
            "timeout" in out.lowercase() -> "habis waktu"
            "ERR" in out -> "gagal resolve"
            else -> "tidak terbaca"
        }
        return Resolve(host, emptyList(), ms, err)
    }

    // ---------------- conn tracking ----------------

    data class Conn(val total: Long?, val max: Long?, val natRules: Int?, val enabled: String?) {
        val pct: Int? get() = if (total != null && max != null && max > 0) ((total * 100) / max).toInt() else null
    }

    fun parseConn(sec: Map<String, List<String>>): Conn {
        val kvs = keyValues(sec["TRACK"].orEmpty())
        fun n(k: String) = kvs[k]?.filter { it.isDigit() }?.toLongOrNull()
        return Conn(n("total-entries"), n("max-entries"), sec["NAT"]?.firstOrNull()?.trim()?.toIntOrNull(), kvs["enabled"])
    }

    // ---------------- perintah terminal (BACA saja, disusun app) ----------------

    object Cmd {
        /** Host sudah lolos PingParser.safeTarget (tanpa kutip/spasi/titik koma). */
        fun resolve(host: String) = ":do {:put (\"OK \" . [:resolve \"$host\"])} on-error={:put \"ERR\"}"
        const val DNS_SERVERS = "/ip dns print"
        const val BLOCK = ":put \"##FILTER\"; /ip firewall filter print terse where action~\"drop|reject|tarpit\"; " +
            ":put \"##RAW\"; /ip firewall raw print terse where action=drop; " +
            ":put \"##L7\"; /ip firewall layer7-protocol print terse; " +
            ":put \"##DNS\"; /ip dns static print terse; " +
            ":put \"##ADDR\"; /ip firewall address-list print terse"
        const val CONN = ":put \"##TRACK\"; /ip firewall connection tracking print; :put (\"##NAT \" . [/ip firewall nat print count-only where disabled=no])"
        fun tcp443(host: String) = ":do {/tool fetch url=\"https://$host/\" mode=https http-method=head keep-result=no check-certificate=no output=none; :put \"TCPOK\"} on-error={:put \"TCPERR\"}"

        /** Semua perintah di atas hanya membaca/menguji; tidak ada add/set/remove/enable/disable. */
        val WRITE_WORDS = Regex("""(?i)\b(add|set|remove|enable|disable|unset|reset|reboot|import|run)\b""")
        fun isReadOnly(cmd: String) = !WRITE_WORDS.containsMatchIn(cmd.replace("print", "").replace("count-only", ""))
    }

    // ---------------- peran interface ----------------

    data class Link(val name: String, val type: String, val disabled: Boolean, val running: Boolean?, val rxBytes: Long?, val txBytes: Long?, val comment: String?)

    /** Peran + relevansi interface yang down: WAN/uplink/pernah dipakai = relevan; port kosong/disabled = tidak. */
    fun role(l: Link, wan: String?): Pair<String, Boolean> {
        val bytes = (l.rxBytes ?: 0) + (l.txBytes ?: 0)
        val hint = (l.comment.orEmpty() + " " + l.name).lowercase()
        return when {
            l.name == wan -> "WAN" to true
            l.disabled -> "dinonaktifkan (sengaja)" to false
            listOf("uplink", "isp", "backbone", "upstream", "wan", "ptp", "radio").any { it in hint } -> "uplink" to true
            l.running == false && bytes == 0L -> "port kosong (tak pernah ada trafik sejak boot)" to false
            l.running == false -> "akses, sebelumnya ada trafik (putus)" to true
            l.type.contains("vlan", true) -> "vlan" to true
            l.type.contains("bridge", true) -> "bridge" to true
            else -> "akses" to true
        }
    }
}

/**
 * Batas waktu per tool agent (ADR-022). Tool yang lewat batas TIDAK menahan jawaban: hasilnya {status lambat} dan,
 * untuk tool terminal (ping/DNS/blokir/jangkauan), pekerjaannya dibiarkan selesai di latar supaya kartu live
 * (Query) yang sama bisa mengambil hasilnya lewat [SharedCalls].
 */
object ToolBudget {
    const val READ_MS = 4_000L
    const val PING_MS = 5_000L
    const val DIAGNOSE_MS = 6_000L
    const val NET_MS = 5_000L
    const val DNS_MS = 4_000L

    /** Tool yang dibiarkan berjalan di latar saat lewat batas (hasil menyusul ke kartu live). */
    val DETACHED = setOf("get_ping_results", "check_dns", "check_reachability", "check_block")

    fun timeoutFor(name: String): Long = when (name) {
        "get_ping_results" -> PING_MS
        "diagnose_client" -> DIAGNOSE_MS
        "check_dns" -> DNS_MS
        "check_reachability", "check_block" -> NET_MS
        "declare_plan" -> 1_000L
        else -> READ_MS
    }

    /** Query untuk kartu yang menyusul bila tool lewat batas. */
    fun followUp(name: String): String = when (name) {
        "get_ping_results" -> "PingPanel dengan Query(\"ping_host\", {targets: [...], count: 3}, ...)"
        "check_dns" -> "DnsCheck dengan Query(\"dns_check\", {hosts: [...]}, ...)"
        "check_block" -> "BlockCheck dengan Query(\"block_check\", {hosts: [...]}, ...)"
        "check_reachability" -> "PingPanel dengan Query(\"reach_check\", {hosts: [...]}, ...)"
        else -> "Notice bahwa data ini lambat; tawarkan \"Cek lagi\""
    }

    /**
     * Jalankan [block] dengan batas [limitMs]. Lewat batas → null; bila [detached], pekerjaan tetap berjalan di
     * [scope] (tidak dibatalkan), selain itu dibatalkan.
     */
    suspend fun <T> run(scope: CoroutineScope, limitMs: Long, detached: Boolean, block: suspend () -> T): T? {
        val d: Deferred<T> = scope.async(Dispatchers.IO) { block() }
        val r = withTimeoutOrNull(limitMs) { d.await() }
        if (r == null && !detached) d.cancel()
        return r
    }
}

/**
 * Menggabungkan pemanggilan identik yang sedang berjalan (ping/DNS/blokir dari agent dan dari kartu live) dan
 * menyerahkan hasil terakhir SEKALI ke pemanggil berikutnya dalam [handoffMs] (agent → kartu). Pemanggilan
 * setelah itu (mis. "Ping ulang") selalu menjalankan ulang.
 */
class SharedCalls(private val scope: CoroutineScope, private val clock: () -> Long = System::currentTimeMillis) {
    private val running = ConcurrentHashMap<String, Deferred<Any?>>()
    private val handoff = ConcurrentHashMap<String, Pair<Long, Any?>>()

    @Suppress("UNCHECKED_CAST")
    suspend fun <T> run(key: String, handoffMs: Long = 20_000, block: suspend () -> T): T {
        handoff.remove(key)?.let { (at, v) -> if (clock() - at < handoffMs) return v as T }
        val d = running.computeIfAbsent(key) {
            scope.async(Dispatchers.IO) {
                try { block().also { handoff[key] = clock() to it } } finally { running.remove(key) }
            }
        }
        return d.await() as T
    }

    /** Pemanggil pertama sudah memakai hasilnya: jangan serahkan lagi ke dirinya sendiri. */
    fun keepForNext(key: String, value: Any?) { handoff[key] = clock() to value }
}
