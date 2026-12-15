package id.smartwimbox.domain.script

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import id.smartwimbox.domain.crud.RouterScripts

/*
 * Bagian 10: Mode Script. Script dari model hanyalah USULAN: diurai, diperiksa, dan dinilai risikonya di HP
 * (lokal, murni, teruji), lalu hanya dijalankan setelah pengguna menyetujui di ScriptPreviewSheet.
 */

enum class Risk(private val labelSrc: Any, val rank: Int) { Rendah("RENDAH", 0), Sedang("SEDANG", 1), Tinggi("TINGGI", 2), Ditolak("DITOLAK", 3) ;
    val label: String get() = id.smartwimbox.i18n.L10n.text(labelSrc)
}

/** Satu perintah RouterOS hasil urai. [target] = isi `[find …]` / nomor untuk set/remove/enable/disable. */
data class ScriptCmd(
    val line: Int,
    val raw: String,
    val path: String,
    val verb: String,
    val args: Map<String, String>,
    val target: String? = null,
)

data class LineCheck(
    val cmd: ScriptCmd,
    val risk: Risk,
    val text: String,
    val errors: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
)

data class Analysis(
    val lines: List<LineCheck>,
    val parseError: String? = null,
    /** Script yang akan dijalankan (placeholder SCRIPT_ID diganti, comment sw:<id> dipasang pada add). */
    val prepared: List<String> = emptyList(),
) {
    val risk: Risk get() = if (parseError != null) Risk.Ditolak else lines.maxByOrNull { it.risk.rank }?.risk ?: Risk.Rendah
    val errors get() = (listOfNotNull(parseError) + lines.flatMap { l -> l.errors.map { tr(R.string.s_baris_a9d73, l.cmd.line, it) } })
    val canRun get() = parseError == null && lines.isNotEmpty() && lines.none { it.errors.isNotEmpty() || it.risk == Risk.Ditolak }
    /** "Yang berubah": jumlah per menu dan jenis. */
    fun changes(): List<String> = lines.groupBy { it.cmd.path }.map { (p, ls) ->
        val add = ls.count { it.cmd.verb == "add" }; val set = ls.count { it.cmd.verb in setOf("set", "enable", "disable") }; val rm = ls.count { it.cmd.verb == "remove" }
        "$p: " + listOfNotNull(add.takeIf { it > 0 }?.let { "$it baru" }, set.takeIf { it > 0 }?.let { "$it diubah" }, rm.takeIf { it > 0 }?.let { "$it dihapus" }).joinToString(", ").ifEmpty { "dibaca" }
    }
}

/** Data router yang dipakai validasi dan anti-terkunci. */
data class RouterFacts(
    val interfaces: Set<String> = emptySet(),
    val pppProfiles: Set<String> = emptySet(),
    val hotspotProfiles: Set<String> = emptySet(),
    val queues: Set<String> = emptySet(),
    /** IP HP (sumber koneksi app) bila diketahui. */
    val appIp: String? = null,
    /** Port yang dipakai app (WinBox 8291). */
    val appPort: Int = 8291,
    /** Interface tempat app terhubung bila diketahui (anti-terkunci). */
    val mgmtInterface: String? = null,
    /** User router yang dipakai app (untuk /user set pada user aktif). */
    val username: String? = null,
    val known: Boolean = false,
)

object ScriptAnalyzer {
    const val ID_PLACEHOLDER = "<SCRIPT_ID>"

    // ---------------- a) Parser ----------------

    private val verbs = setOf("add", "set", "remove", "enable", "disable", "print", "export", "move", "unset", "comment", "reset-counters", "reset", "run", "save", "load", "shutdown", "reboot", "reset-configuration", "find", "get", "edit", "monitor", "make-static", "disable-running-check")

    /** Pecah per perintah: baris lanjutan `\`, komentar `#`, blok `/path { … }`, pemisah `;`, path konteks. */
    private val pwMark = Regex("""\{\{PW(\d+)}}""")
    private val pwBack = Regex("""⟦PW(\d+)⟧""")
    private fun back(s: String) = pwBack.replace(s) { "{{PW${it.groupValues[1]}}}" }

    /** Penanda sandi {{PWn}} dilindungi supaya kurawalnya tidak dibaca sebagai blok. */
    fun parse(script: String): Result<List<ScriptCmd>> = parseRaw(pwMark.replace(script) { "⟦PW${it.groupValues[1]}⟧" }).map { cmds ->
        cmds.map { c -> c.copy(raw = back(c.raw), args = c.args.mapValues { back(it.value) }, target = c.target?.let(::back)) }
    }

    private fun parseRaw(script: String): Result<List<ScriptCmd>> = runCatching {
        // Gabung baris lanjutan; simpan nomor baris awal.
        val logical = ArrayList<Pair<Int, String>>()
        var buf = StringBuilder(); var start = 0
        script.replace("\r\n", "\n").split('\n').forEachIndexed { i, rawLine ->
            val line = rawLine.trimEnd()
            if (buf.isEmpty()) start = i + 1
            if (line.endsWith("\\") && !line.endsWith("\\\\")) { buf.append(line.dropLast(1)).append(' '); return@forEachIndexed }
            buf.append(line)
            logical += start to buf.toString(); buf = StringBuilder()
        }
        if (buf.isNotBlank()) error(tr(R.string.s_baris_lanjutan_di_akhir_script_8a94d))
        val out = ArrayList<ScriptCmd>()
        var ctx = ""
        val blockStack = ArrayList<String>()
        for ((ln, text0) in logical) {
            val text = stripComment(text0).trim()
            if (text.isEmpty()) continue
            for (piece in splitTop(text, ln)) {
                var p = piece.trim()
                if (p.isEmpty()) continue
                // Penutup blok.
                while (p.startsWith("}")) { if (blockStack.isEmpty()) error("Baris $ln: '}' tanpa pembuka."); ctx = blockStack.removeAt(blockStack.lastIndex); p = p.drop(1).trim() }
                if (p.isEmpty()) continue
                if (p.startsWith(":")) {
                    val word = p.drop(1).substringBefore(' ').substringBefore('{')
                    out += ScriptCmd(ln, p, ":", word, emptyMap()); continue
                }
                // "/path {"  → buka blok; "/path" saja → ganti konteks; "/path verb args" → perintah.
                val opens = p.endsWith("{")
                if (opens) p = p.dropLast(1).trim()
                val (path, rest) = if (p.startsWith("/")) splitPath(p) else ctx to p
                if (opens) { blockStack += ctx; ctx = path; if (rest.isNotBlank()) error(tr(R.string.s_baris_blok_harus_berupa_menu_339bf, ln)); continue }
                if (rest.isBlank()) { ctx = path; continue }
                if (path.isBlank()) error(tr(R.string.s_baris_perintah_tanpa_menu_0e676, ln, rest.take(30)))
                out += command(ln, p, path, rest)
            }
        }
        if (blockStack.isNotEmpty()) error(tr(R.string.s_blok_tidak_ditutup_225d2))
        out
    }

    private fun stripComment(s: String): String {
        var inQ = false; var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && inQ) { i += 2; continue }
            if (c == '"') inQ = !inQ
            if (c == '#' && !inQ && (i == 0 || s[i - 1].isWhitespace())) return s.substring(0, i)
            i++
        }
        return s
    }

    /** Pisah `;` dan `{ }` di tingkat atas (bukan di dalam kutip/[ ]). Kutip/kurung tak seimbang = galat. */
    private fun splitTop(s: String, ln: Int): List<String> {
        val out = ArrayList<String>(); val sb = StringBuilder()
        var inQ = false; var sq = 0; var i = 0
        while (i < s.length) {
            val c = s[i]
            if (inQ) {
                sb.append(c)
                if (c == '\\' && i + 1 < s.length) { sb.append(s[i + 1]); i += 2; continue }
                if (c == '"') inQ = false
                i++; continue
            }
            when (c) {
                '"' -> { inQ = true; sb.append(c) }
                '[' -> { sq++; sb.append(c) }
                ']' -> { sq--; if (sq < 0) error(tr(R.string.s_baris_tanpa_b5dcb, ln)); sb.append(c) }
                ';' -> if (sq == 0) { out += sb.toString(); sb.clear() } else sb.append(c)
                '{' -> if (sq == 0) { sb.append('{'); out += sb.toString(); sb.clear() } else sb.append(c)
                '}' -> if (sq == 0) { out += sb.toString(); out += "}"; sb.clear() } else sb.append(c)
                else -> sb.append(c)
            }
            i++
        }
        if (inQ) error(tr(R.string.s_baris_tanda_kutip_tidak_ditutup_025fb, ln))
        if (sq != 0) error(tr(R.string.s_baris_kurung_tidak_seimbang_15431, ln))
        out += sb.toString()
        return out
    }

    private fun splitPath(p: String): Pair<String, String> {
        val words = p.split(Regex("""\s+"""))
        val pathWords = ArrayList<String>()
        var i = 0
        // "/ip firewall filter add …": path = kata sampai bertemu verb atau argumen (mengandung '=').
        while (i < words.size) {
            val w = words[i]
            if (i > 0 && (w in verbs || '=' in w || w.startsWith("[") || w.startsWith("\""))) break
            pathWords += w.removePrefix("/").ifEmpty { "" }
            i++
        }
        val path = "/" + pathWords.filter { it.isNotEmpty() }.joinToString(" ")
        return path to words.drop(i).joinToString(" ")
    }

    private fun command(ln: Int, raw: String, path: String, rest: String): ScriptCmd {
        val tokens = tokens(rest)
        val verb = tokens.firstOrNull()?.lowercase() ?: error(tr(R.string.s_baris_perintah_kosong_4e295, ln))
        var target: String? = null
        val args = LinkedHashMap<String, String>()
        for (t in tokens.drop(1)) {
            val eq = t.indexOf('=')
            when {
                t.startsWith("[") -> target = t
                eq > 0 -> args[t.substring(0, eq).lowercase()] = unquote(t.substring(eq + 1))
                target == null && verb in setOf("set", "remove", "enable", "disable", "unset", "move", "comment", "reset-counters") -> target = t
                else -> args[t.lowercase()] = ""
            }
        }
        args["numbers"]?.let { if (target == null) target = it }
        return ScriptCmd(ln, raw, path.trim(), verb, args, target)
    }

    /** Token dipisah spasi, menghormati kutip dan [ ]. */
    fun tokens(s: String): List<String> {
        val out = ArrayList<String>(); val sb = StringBuilder()
        var inQ = false; var sq = 0; var i = 0
        while (i < s.length) {
            val c = s[i]
            if (inQ) { sb.append(c); if (c == '\\' && i + 1 < s.length) { sb.append(s[i + 1]); i += 2; continue }; if (c == '"') inQ = false; i++; continue }
            when {
                c == '"' -> { inQ = true; sb.append(c) }
                c == '[' -> { sq++; sb.append(c) }
                c == ']' -> { sq--; sb.append(c) }
                c.isWhitespace() && sq == 0 -> { if (sb.isNotEmpty()) { out += sb.toString(); sb.clear() } }
                else -> sb.append(c)
            }
            i++
        }
        if (sb.isNotEmpty()) out += sb.toString()
        return out
    }

    fun unquote(v: String): String = if (v.length >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
        val inner = v.substring(1, v.length - 1)
        val sb = StringBuilder(); var i = 0
        while (i < inner.length) { val c = inner[i]; if (c == '\\' && i + 1 < inner.length) { sb.append(inner[i + 1]); i += 2 } else { sb.append(c); i++ } }
        sb.toString()
    } else v

    // ---------------- b–f) Analisis ----------------

    private val passwordKeys = Regex("(?i)^(password|passphrase|secret|wpa2?-pre-shared-key|pre-shared-key|auth-key|key|private-key|psk)$")
    private val placeholderPw = Regex("""^\{\{PW\d+}}$""")
    private val mgmtServices = setOf("winbox", "api", "api-ssl", "www-ssl", "www", "ssh")

    fun analyze(script: String, scriptId: String, facts: RouterFacts = RouterFacts()): Analysis {
        val withId = script.replace(ID_PLACEHOLDER, scriptId)
        val cmds = parse(withId).getOrElse { return Analysis(emptyList(), tr(R.string.s_script_tidak_bisa_diurai_cd5e5, it.message)) }
        if (cmds.isEmpty()) return Analysis(emptyList(), tr(R.string.s_script_kosong_63154))
        val lines = cmds.map { check(it, scriptId, facts) }
        val prepared = cmds.map { prepare(it, scriptId) }
        return Analysis(lines, null, prepared)
    }

    private fun check(c: ScriptCmd, id: String, f: RouterFacts): LineCheck {
        val err = ArrayList<String>(); val warn = ArrayList<String>()
        val p = c.path.lowercase(); val v = c.verb
        fun deny(why: String) = LineCheck(c, Risk.Ditolak, why, listOf(why))

        // DITOLAK: perintah skrip, berbahaya, atau dengan sandi tertulis.
        if (p == ":") return deny(if (v == "execute") ":execute tidak diizinkan." else tr(R.string.s_perintah_skrip_tidak_dijalankan_di_a0866, v))
        if (p == "/import" || v == "import" || p.startsWith("/import")) return deny("/import tidak diizinkan.")
        if (p.startsWith("/tool fetch") || (p == "/tool" && v == "fetch")) return deny("/tool fetch tidak diizinkan.")
        if (p == "/system" && v in setOf("reboot", "shutdown", "reset-configuration")) return deny("/system $v tidak diizinkan dari app.")
        if (p == "/system reset-configuration" || p == "/system reboot" || p == "/system shutdown") return deny(tr(R.string.s_tidak_diizinkan_dari_app_199d2, c.path))
        if (p == "/system backup" && v == "load") return deny("/system backup load tidak diizinkan.")
        if (p == "/system script" && v == "run") return deny("/system script run tidak diizinkan.")
        if (p == "/file" && v == "remove") return deny("/file remove tidak diizinkan.")
        if (p == "/user" && v == "remove") return deny("/user remove tidak diizinkan.")
        if (p == "/user" && v in setOf("set", "disable") && f.username != null && (c.target?.contains(f.username) == true || c.args["name"] == f.username)) return deny("Mengubah user yang dipakai app tidak diizinkan.")
        if (p == "/certificate" && v == "remove") return deny("/certificate remove tidak diizinkan.")
        if (p == "/ip service" && v in setOf("disable", "set", "remove")) {
            val svc = (c.target.orEmpty() + " " + c.args["name"].orEmpty()).lowercase()
            if (mgmtServices.any { it in svc } || c.target == null) return deny(tr(R.string.s_mengubah_service_yang_dipakai_app_7492a))
        }
        c.args.forEach { (k, value) ->
            if (passwordKeys.matches(k) && value.isNotEmpty() && !placeholderPw.matches(value)) return deny("Sandi tertulis di script ($k=…). Pakai penanda {{PW1}}.")
        }
        if (v !in verbs) err += tr(R.string.s_perintah_tidak_dikenal_68be7, v)

        // f) Sanitasi nilai: tanpa karakter kontrol, tanpa substitusi perintah/variabel di nilai.
        c.args.forEach { (k, value) ->
            if (!RouterScripts.safe(value)) err += tr(R.string.s_nilai_berisi_karakter_kontrol_1ba83, k)
            if ('[' in value || ']' in value) err += tr(R.string.s_nilai_berisi_penyisipan_perintah_ae212, k)
            if ('$' in value) err += tr(R.string.s_nilai_berisi_variabel_tidak_didukung_1fce5, k)
            if (';' in value && k != "on-event") err += tr(R.string.s_nilai_berisi_0a812, k)
        }
        c.target?.let { t ->
            if (t.startsWith("[") && !Regex("""^\[\s*find(\s+where)?\b[^\[\]]*]$""").matches(t)) err += "Target harus [find …] sederhana."
            if ('$' in t) err += tr(R.string.s_target_berisi_dd9bf)
        }
        if (v in setOf("set", "remove", "enable", "disable", "unset") && c.target == null) err += tr(R.string.s_tidak_ada_target_mis_find_35343)
        if (v in setOf("set", "remove", "enable", "disable") && c.target?.let { it.startsWith("[") && Regex("""^\[\s*find\s*]$""").matches(it) } == true) err += "[find] tanpa syarat mengenai SEMUA entri."

        // c) Validasi terhadap data router.
        if (f.known) {
            listOf("interface", "in-interface", "out-interface", "master-interface", "bridge").forEach { k ->
                c.args[k]?.takeIf { it.isNotBlank() && !it.startsWith("!") && it !in f.interfaces && !(p.endsWith("bridge") && k == "bridge" && v == "add") }?.let {
                    if (!(p == "/interface vlan" && k == "interface" && it in f.interfaces) && !(p == "/interface bridge" && v == "add")) err += tr(R.string.s_interface_tidak_ada_di_router_a9e15, it)
                }
            }
            if (p == "/ppp secret" || p == "/ppp profile" && v != "add") c.args["profile"]?.takeIf { it.isNotBlank() && it !in f.pppProfiles }?.let { err += tr(R.string.s_profil_ppp_tidak_ada_e2399, it) }
            if (p == "/ip hotspot user") c.args["profile"]?.takeIf { it.isNotBlank() && it !in f.hotspotProfiles }?.let { err += tr(R.string.s_profil_hotspot_tidak_ada_81e93, it) }
            if (v == "add" && p == "/interface vlan") c.args["name"]?.takeIf { it in f.interfaces }?.let { err += tr(R.string.s_interface_sudah_ada_4c551, it) }
            if (v == "add" && p == "/queue simple") c.args["name"]?.takeIf { it in f.queues }?.let { err += tr(R.string.s_queue_sudah_ada_f7367, it) }
            if (v == "add" && p == "/ppp profile") c.args["name"]?.takeIf { it in f.pppProfiles }?.let { err += tr(R.string.s_profil_sudah_ada_7660d, it) }
        }

        // d) Risiko.
        var risk = when (v) {
            "print", "export", "find", "get", "monitor" -> Risk.Rendah
            "add" -> Risk.Rendah
            "set", "enable", "disable", "unset", "move", "comment", "reset-counters" -> Risk.Sedang
            "remove" -> Risk.Tinggi
            else -> Risk.Tinggi
        }
        if (p.startsWith("/ip firewall address-list") && risk < Risk.Sedang) risk = Risk.Sedang
        if (p.startsWith("/queue") || p.endsWith("profile")) if (risk < Risk.Sedang) risk = Risk.Sedang
        val action = c.args["action"]?.lowercase()
        val chain = c.args["chain"]?.lowercase()
        if (p == "/ip firewall filter" && chain in setOf("input", "forward") && action in setOf("drop", "reject", "tarpit")) risk = Risk.Tinggi
        if (p.startsWith("/ip firewall nat") || p.startsWith("/ip route") || p.startsWith("/routing") || p.startsWith("/ipv6 route")) if (v != "print") risk = Risk.Tinggi
        if (p.startsWith("/ip service") || p.startsWith("/user") || p.startsWith("/system scheduler") || p.startsWith("/system script")) if (v != "print") risk = Risk.Tinggi
        if (p.startsWith("/system scheduler") && (c.args["name"]?.startsWith("sw-rb-") == true || c.target?.contains("sw-rb-") == true)) return deny("Jadwal sw-rb-* milik jaring pengaman app.")

        // e) Anti-terkunci.
        val lock = lockout(c, f)
        if (lock != null) { risk = Risk.Tinggi; warn += lock }

        if (risk < Risk.Tinggi && v in setOf("set", "enable", "disable") && p.startsWith("/interface") && f.mgmtInterface != null && c.target?.contains(f.mgmtInterface) == true) {
            risk = Risk.Tinggi; warn += tr(R.string.s_mengubah_interface_yang_dipakai_app_0db38, f.mgmtInterface)
        }
        if (v == "add" && c.args["comment"]?.contains("sw:$id") != true) warn += "comment=\"sw:$id\" ditambahkan app (untuk pembatalan)."
        return LineCheck(c, risk, translate(c), err, warn)
    }

    /** Anti-terkunci: drop/reject input yang bisa mengenai IP HP / port app, perubahan IP/bridge/service manajemen. */
    fun lockout(c: ScriptCmd, f: RouterFacts): String? {
        val p = c.path.lowercase()
        val msg = tr(R.string.s_bisa_memutus_akses_kamu_ke_db2d2)
        if (p == "/ip firewall filter" && c.verb in setOf("add", "set", "enable") ) {
            val chain = c.args["chain"]?.lowercase()
            val action = c.args["action"]?.lowercase()
            if (chain == "input" && action in setOf("drop", "reject", "tarpit")) {
                val src = c.args["src-address"]
                val port = c.args["dst-port"]
                val proto = c.args["protocol"]?.lowercase()
                // Tidak mengenai app bila: sumber tertentu yang bukan IP HP, port lain, atau protokol bukan tcp.
                if (proto != null && proto != "tcp" && proto != "6") return null
                if (port != null && !portMatches(port, f.appPort)) return null
                if (src != null && !src.startsWith("!") && f.appIp != null && !ipInCidr(f.appIp, src)) return null
                if (src != null && src.startsWith("!") && f.appIp != null && ipInCidr(f.appIp, src.drop(1))) return null
                return tr(R.string.s_aturan_drop_input_ini_bisa_9ed0d, msg, f.appIp ?: "tidak diketahui", f.appPort)
            }
            if (c.verb == "set" && c.target != null) return tr(R.string.s_mengubah_aturan_firewall_input_yang_152a6, msg)
        }
        if (p == "/ip address" && c.verb in setOf("set", "remove", "disable")) return tr(R.string.s_mengubah_alamat_ip_router_6f665, msg)
        if (p == "/interface bridge port" && c.verb in setOf("set", "remove", "disable", "add")) return if (c.verb == "add") null else tr(R.string.s_mengubah_port_bridge_0e6d6, msg)
        if (p == "/ip service" && c.verb != "print") return msg
        return null
    }

    fun portMatches(spec: String, port: Int): Boolean {
        val neg = spec.startsWith("!")
        val hit = spec.removePrefix("!").split(',').any { part ->
            val r = part.split('-').mapNotNull { it.trim().toIntOrNull() }
            when (r.size) { 1 -> r[0] == port; 2 -> port in r[0]..r[1]; else -> false }
        }
        return hit != neg
    }

    fun ipInCidr(ip: String, cidr: String): Boolean {
        fun v(s: String): Long? { val p = s.split('.').mapNotNull { it.toIntOrNull() }; return if (p.size == 4 && p.all { it in 0..255 }) p.fold(0L) { a, b -> (a shl 8) or b.toLong() } else null }
        if ('-' in cidr) { val (a, b) = cidr.split('-', limit = 2); val x = v(ip) ?: return false; return (v(a) ?: return false) <= x && x <= (v(b) ?: return false) }
        val base = v(cidr.substringBefore('/')) ?: return false
        val bits = cidr.substringAfter('/', "32").toIntOrNull()?.coerceIn(0, 32) ?: 32
        val x = v(ip) ?: return false
        val mask = if (bits == 0) 0L else (0xFFFFFFFFL shl (32 - bits)) and 0xFFFFFFFFL
        return (x and mask) == (base and mask)
    }

    /** Baris yang dijalankan: add tanpa comment sw:<id> diberi comment itu (comment pengguna dipertahankan di belakang). */
    fun prepare(c: ScriptCmd, id: String): String {
        if (c.path == ":") return c.raw
        val base = c.path + " " + c.verb + (c.target?.let { " $it" } ?: "")
        val args = LinkedHashMap(c.args)
        if (c.verb == "add") {
            val old = args["comment"].orEmpty()
            if (!old.contains("sw:$id")) args["comment"] = listOf("sw:$id", old).filter { it.isNotBlank() }.joinToString(" ")
        }
        args.remove("numbers")
        return base + args.entries.joinToString("") { (k, v) -> if (v.isEmpty() && k !in setOf("comment", "name")) " $k" else " $k=${RouterScripts.q(v)}" }
    }

    // ---------------- Terjemahan per baris ----------------

    private val menuNames = mapOf(
        "/ip firewall filter" to tr(R.string.s_aturan_firewall_9c856), "/ip firewall nat" to tr(R.string.s_aturan_nat_c2fe0), "/ip firewall mangle" to tr(R.string.s_aturan_mangle_b06df),
        "/ip firewall address-list" to "address-list", "/ip address" to tr(R.string.s_alamat_ip_7070b), "/ip route" to "rute", "/interface vlan" to "VLAN",
        "/interface bridge" to "bridge", "/interface bridge port" to tr(R.string.s_port_bridge_c21b2), "/ip pool" to tr(R.string.s_pool_ip_776af), "/ip dhcp-server" to tr(R.string.s_server_dhcp_e9b77),
        "/ip dhcp-server network" to tr(R.string.s_jaringan_dhcp_b324a), "/ppp profile" to tr(R.string.s_profil_ppp_bc501), "/ppp secret" to tr(R.string.s_akun_pppoe_ff5d3), "/queue simple" to tr(R.string.s_simple_queue_298d5),
        "/queue tree" to tr(R.string.s_queue_tree_c107c), "/ip hotspot user" to tr(R.string.s_user_hotspot_2d91b), "/ip dns static" to tr(R.string.s_dns_statis_4beeb), "/system scheduler" to "jadwal",
        "/ip service" to "service", "/user" to tr(R.string.s_user_router_2d498), "/interface" to "interface", "/tool netwatch" to "netwatch",
    )

    fun translate(c: ScriptCmd): String {
        val menu = menuNames[c.path.lowercase()] ?: c.path
        val verb = when (c.verb) { "add" -> tr(R.string.s_menambah_c220d); "set" -> tr(R.string.s_mengubah_aafa8); "remove" -> tr(R.string.s_menghapus_f6d40); "enable" -> tr(R.string.s_mengaktifkan_b4975); "disable" -> tr(R.string.s_menonaktifkan_0ca0d); "print", "export" -> tr(R.string.s_menampilkan_ef55a); else -> c.verb }
        val a = c.args
        val detail = buildList {
            a["chain"]?.let { add("chain $it") }
            a["action"]?.let { add(when (it) { "drop" -> "blokir"; "accept" -> "izinkan"; "reject" -> "tolak"; "add-src-to-address-list" -> tr(R.string.s_masukkan_sumber_ke_list_86495, a["address-list"].orEmpty()); "masquerade" -> "masquerade"; else -> it }) }
            a["protocol"]?.let { add(it) }
            a["dst-port"]?.let { add("port $it") }
            a["src-address-list"]?.let { add(tr(R.string.s_dari_list_c1360, it)) }
            a["src-address"]?.let { add("dari $it") }
            a["connection-state"]?.let { add("koneksi $it") }
            a["address"]?.let { add(it) }
            a["list"]?.let { add("list $it") }
            a["name"]?.let { add("\"$it\"") }
            a["vlan-id"]?.let { add("VLAN $it") }
            a["interface"]?.let { add("di $it") }
            a["max-limit"]?.let { add("limit $it") }
            a["timeout"]?.let { add("selama $it") }
        }
        val tgt = c.target?.let { " " + it.removePrefix("[").removeSuffix("]").removePrefix("find").trim().removePrefix("where").trim() }.orEmpty()
        return "$verb $menu$tgt" + if (detail.isNotEmpty()) ": " + detail.joinToString(", ") else ""
    }

    // ---------------- Rencana pembatalan (dibangun APP) ----------------

    /** Snapshot satu target: nilai lama properti yang diubah. null nilai = tidak terbaca (baris tak bisa dibatalkan). */
    data class Snap(val line: Int, val old: Map<String, String?>, val single: Boolean)

    /** Properti yang dibaca sebelum eksekusi untuk tiap set/enable/disable/remove. */
    fun snapshotProps(c: ScriptCmd): List<String> = when (c.verb) {
        "set" -> c.args.keys.filter { it != "numbers" }.toList()
        "enable", "disable", "remove" -> listOf("disabled")
        else -> emptyList()
    }

    /** Perintah baca snapshot (terminal): satu nilai per baris, "~" bila properti kosong. */
    fun snapshotCommand(c: ScriptCmd, prop: String): String? {
        val t = c.target ?: return null
        return ":put [${c.path} get $t ${prop}]"
    }

    data class Plan(val commands: List<String>, val notes: List<String>, val needsBackup: Boolean)

    /**
     * add → hapus entri ber-comment sw:<id> (per menu); set/enable/disable → kembalikan snapshot; remove → dijalankan
     * sebagai disable dulu (hapus permanen saat OK), pembatalan = kembalikan status disabled lama. Urutan terbalik.
     * Baris tanpa snapshot yang terbaca → catatan "butuh backup".
     */
    fun rollback(cmds: List<ScriptCmd>, id: String, snaps: Map<Int, Snap>): Plan {
        val out = ArrayList<String>(); val notes = ArrayList<String>(); var backup = false
        val addMenus = LinkedHashSet<String>()
        for (c in cmds.reversed()) {
            when (c.verb) {
                "add" -> addMenus += c.path
                "set", "enable", "disable", "remove" -> {
                    val s = snaps[c.line]
                    if (s == null || !s.single || s.old.values.any { it == null }) { notes += tr(R.string.s_baris_nilai_lama_tidak_terbaca_cfda2, c.line); backup = true; continue }
                    // set name=… mengubah kunci find: pembatalan mencari dengan nama baru.
                    val find = c.args["name"]?.takeIf { c.verb == "set" }?.let { "[find name=${RouterScripts.q(it)}]" } ?: c.target!!
                    val sets = s.old.entries.joinToString(" ") { (k, v) -> if (v.isNullOrEmpty() || v == "~") "!$k" else "$k=${RouterScripts.q(v)}" }
                    val setLine = "${c.path} set $find $sets"
                    out += if (sets.contains("!")) {
                        // Properti yang tadinya kosong dikembalikan dengan unset.
                        val unsets = s.old.filter { it.value.isNullOrEmpty() || it.value == "~" }.keys
                        val vals = s.old.filter { !it.value.isNullOrEmpty() && it.value != "~" }.entries.joinToString(" ") { (k, v) -> "$k=${RouterScripts.q(v!!)}" }
                        listOfNotNull(vals.takeIf { it.isNotBlank() }?.let { "${c.path} set $find $it" }, unsets.takeIf { it.isNotEmpty() }?.let { "${c.path} unset $find value-name=${it.joinToString(",")}" }).joinToString("; ")
                    } else setLine
                }
                "print", "export", "find", "get", "monitor" -> {}
                else -> { notes += tr(R.string.s_baris_tidak_punya_pembatalan_otomatis_1251b, c.line, c.verb); backup = true }
            }
        }
        addMenus.forEach { m -> out += "$m remove [find comment~${RouterScripts.q("sw:$id")}]" }
        return Plan(out, notes, backup)
    }

    /** Baris yang dijalankan untuk remove: nonaktifkan dulu (hapus permanen saat OK). */
    fun softRemove(c: ScriptCmd): String = "${c.path} disable ${c.target}"
    fun hardRemove(c: ScriptCmd): String = "${c.path} remove ${c.target}"

    /** Nilai dari `:put …`: baris terakhir yang bukan prompt/echo. */
    fun lastValue(out: String): String = out.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !Regex("""^\[[^\]]*@[^\]]*]\s*>""").containsMatchIn(it) && !it.startsWith(":put") }.lastOrNull().orEmpty()

    /** "192.168.88.1/24 bridge1" per baris → interface yang jaringannya memuat [ip]. */
    fun mgmtInterface(out: String, ip: String?): String? {
        ip ?: return null
        return out.lineSequence().map { it.trim().split(Regex("""\s+""")) }.filter { it.size >= 2 && '/' in it[0] }
            .firstOrNull { ipInCidr(ip, it[0]) }?.get(1)
    }

    /** Galat dari keluaran terminal RouterOS. null = berhasil. */
    fun outputError(out: String): String? {
        val pats = listOf("failure:", "syntax error", "expected ", "bad command name", "input does not match", "no such item", "invalid value", "ambiguous value", "not enough permissions", "already have", "value of ", "missing value", "couldn't", "error")
        return out.lineSequence().map { it.trim() }.firstOrNull { l -> pats.any { l.contains(it, ignoreCase = true) } }
    }
}

/** Hak akses dari policy grup user router (Bagian 10.1). */
data class CapabilitySet(val policies: Set<String>, val group: String? = null) {
    val canWrite get() = "write" in policies
    val canPolicy get() = "policy" in policies
    val canTest get() = "test" in policies
    val full get() = setOf("read", "write", "policy", "test", "sensitive").all { it in policies }

    /** Alasan Terapkan dimatikan, atau null. Dead-man butuh write+policy+test (scheduler). */
    fun blockReason(): String? = when {
        !canWrite -> tr(R.string.s_akun_ini_tidak_punya_hak_16592)
        !canPolicy || !canTest -> tr(R.string.s_akun_ini_tidak_punya_policy_ac2c1)
        else -> null
    }

    companion object {
        /** "local,telnet,ssh,…,read,write,!dude" → set tanpa yang diawali "!". */
        fun parse(policy: String, group: String? = null) = CapabilitySet(
            policy.split(',', ';', ' ', '\n', '\r').map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("!") }.toSet(), group,
        )
    }
}
