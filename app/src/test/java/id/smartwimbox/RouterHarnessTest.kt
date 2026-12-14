package id.smartwimbox

import tik.foundation.winbox.getAllRows
import tik.foundation.winbox.str
import id.smartwimbox.data.router.RouterPerf
import id.smartwimbox.data.router.RouterReads
import org.junit.Assume
import org.junit.Test
import tik.foundation.winbox.WinboxSession
import java.io.File
import java.util.Locale
import java.util.Properties

/**
 * Harness PC (docs/PERF-ROUTER.md, Langkah 2.1). Memakai Wimb0x dan RouterReads yang SAMA dengan app.
 * Tidak berjalan kecuali ada file konfigurasi di LUAR repo:
 *
 *   ~/.config/smartwimbox/harness.properties   (atau path di env SW_HARNESS)
 *     r1.label=ccr-v7          # nama bebas, hanya ini yang dicetak
 *     r1.host=192.168.88.1
 *     r1.port=8291
 *     r1.user=admin
 *     r1.password=...          # atau r1.password_env=NAMA_ENV
 *
 * Jalankan:  ./gradlew :app:testDebugUnitTest --tests '*RouterHarnessTest*' --rerun
 * Hasil: app/build/reports/router-harness.md (hanya angka; host & kredensial tidak dicetak).
 */
class RouterHarnessTest {
    private data class Target(val label: String, val host: String, val port: Int, val user: String, val password: String)

    private fun config(): List<Target> {
        val f = File(System.getenv("SW_HARNESS") ?: (System.getProperty("user.home") + "/.config/smartwimbox/harness.properties"))
        if (!f.isFile) return emptyList()
        val p = Properties().apply { f.inputStream().use { load(it) } }
        return p.stringPropertyNames().filter { it.endsWith(".host") }.map { it.removeSuffix(".host") }.sorted().mapNotNull { k ->
            val pass = p.getProperty("$k.password") ?: p.getProperty("$k.password_env")?.let { System.getenv(it) } ?: return@mapNotNull null
            Target(p.getProperty("$k.label") ?: k, p.getProperty("$k.host"), p.getProperty("$k.port")?.toInt() ?: 8291, p.getProperty("$k.user") ?: "admin", pass)
        }
    }

    /** RTT ICMP dari PC (ping sistem). Null bila ping tidak tersedia/diblokir. */
    private fun icmp(host: String): String {
        return runCatching {
            val pr = ProcessBuilder("ping", "-c", "10", "-i", "0.2", "-q", host).redirectErrorStream(true).start()
            val out = pr.inputStream.bufferedReader().readText(); pr.waitFor()
            Regex("""= ([\d.]+)/([\d.]+)/([\d.]+)""").find(out)?.let { "min/avg/max ${it.groupValues[1]}/${it.groupValues[2]}/${it.groupValues[3]} ms" }
                ?: Regex("""(\d+)% packet loss""").find(out)?.let { "loss ${it.groupValues[1]}%" } ?: "tidak terbaca"
        }.getOrDefault("ping tidak tersedia")
    }

    @Test fun measure() {
        val targets = config()
        Assume.assumeTrue("Tidak ada ~/.config/smartwimbox/harness.properties; harness dilewati.", targets.isNotEmpty())
        RouterPerf.logcat = false
        val report = StringBuilder("# Harness PC (Wimb0x yang sama dengan app)\n\n")
        for (t in targets) {
            RouterPerf.reset()
            report.appendLine("## ${t.label}\n")
            report.appendLine("- ICMP dari PC: ${icmp(t.host)}")
            val s = WinboxSession(t.host, t.port, connectTimeoutMs = 5_000, readTimeoutMs = 15_000)
            try {
                RouterPerf.time("tcp_connect") { s.connect() }
                val t0 = RouterPerf.now()
                s.login(t.user, t.password)
                RouterPerf.record(if (s.sessionMode.contains("MD5", true)) "login_md5" else "login_ecsrp5", RouterPerf.msSince(t0))
                report.appendLine("- mode sesi: ${s.sessionMode}")
                RouterReads.identity(s)                              // first_request
                repeat(30) { RouterReads.identity(s) }               // request ringan
                repeat(30) { RouterReads.systemInfo(s) }             // /system resource
                repeat(10) { RouterReads.pppActive(s) }              // daftar PPP aktif
                repeat(10) { RouterReads.interfaceRows(s) }          // interface + stats
                repeat(5) { RouterReads.logs(s) }                    // log
            } catch (e: Exception) {
                report.appendLine("- GAGAL: ${e.javaClass.simpleName}") // pesan bisa memuat host; tidak dicetak
            } finally {
                runCatching { s.close() }
            }
            report.appendLine().appendLine(RouterPerf.table("PC ${t.label}"))
        }
        val out = File("build/reports/router-harness.md")
        out.parentFile.mkdirs()
        out.writeText(report.toString())
        println(report)
        println(String.format(Locale.ROOT, "-> %s", out.absolutePath))
    }

    /** Ping lewat terminal yang dipakai ulang: tanpa vs dengan baris kosong sebelum perintah (prompt baru). */
    @Test fun terminalReuse() {
        val t = config().firstOrNull()
        Assume.assumeTrue("Tidak ada konfigurasi harness.", t != null)
        t!!
        val s = WinboxSession(t.host, t.port, connectTimeoutMs = 5_000, readTimeoutMs = 15_000)
        val sb = StringBuilder("# Terminal dipakai ulang (${t.label})\n\n| langkah | ms |\n|---|---|\n")
        fun step(name: String, block: () -> Unit) { val t0 = System.nanoTime(); block(); sb.append(String.format(Locale.ROOT, "| %s | %.0f |\n", name, (System.nanoTime() - t0) / 1e6)) }
        try {
            s.connect(); s.login(t.user, t.password)
            var sid = 0L
            step("openTerminal + terminalLogin") { sid = s.openTerminal(); check(s.terminalLogin(sid, t.user + "+cetw511h4098", t.password, 10_000)) }
            step("ping count=3 ke-1") { s.terminalExec(sid, "/ping address=8.8.8.8 count=3", 18_000) }
            step("ping count=3 ke-2 (tanpa dorongan)") { s.terminalExec(sid, "/ping address=8.8.8.8 count=3", 18_000) }
            var out = ""
            step("ping count=3 ke-3 (baris kosong dulu)") { s.terminalSend(sid, 0, "\r".toByteArray()); out = s.terminalExec(sid, "/ping address=8.8.8.8 count=3", 18_000) }
            sb.append("\nhasil ke-3 terbaca: ${id.smartwimbox.data.router.PingParser.parse(out) != null}\n")
            var out4 = ""
            step("ping count=3 ke-4 (baris kosong dulu)") { s.terminalSend(sid, 0, "\r".toByteArray()); out4 = s.terminalExec(sid, "/ping address=8.8.8.8 count=3", 18_000) }
            sb.append("hasil ke-4 terbaca: ${id.smartwimbox.data.router.PingParser.parse(out4) != null}\n")
            step("identity sesudah terminal") { RouterReads.identity(s) }
            runCatching { s.closeTerminal(sid) }
        } finally { runCatching { s.close() } }
        File("build/reports/router-terminal.md").apply { parentFile.mkdirs() }.writeText(sb.toString())
        println(sb)
    }

    /**
     * Format keluaran /ping di router nyata untuk PingLive (Prompt C): interval pendek, DNS gagal, target diam.
     * Hanya target publik yang dicetak; tidak ada data router.
     */
    @Test fun pingProbe() {
        val t = config().firstOrNull()
        Assume.assumeTrue("Tidak ada konfigurasi harness.", t != null)
        t!!
        val s = WinboxSession(t.host, t.port, connectTimeoutMs = 5_000, readTimeoutMs = 15_000)
        val sb = StringBuilder("# Probe ping (${t.label})\n\n")
        try {
            s.connect(); s.login(t.user, t.password)
            val sid = s.openTerminal()
            check(s.terminalLogin(sid, t.user + "+cetw511h4098", t.password, 10_000))
            for (cmd in listOf(
                "/ping address=1.1.1.1 count=3 interval=200ms",
                "/ping address=facebook.com count=3 interval=200ms",
                "/ping address=tidak-ada-sama-sekali.invalid count=3 interval=200ms",
                "/ping address=192.0.2.1 count=3 interval=200ms",
            )) {
                s.terminalSend(sid, 0, "\r".toByteArray())
                val t0 = System.nanoTime()
                val out = runCatching { s.terminalExec(sid, cmd, 8_000) }.getOrElse { "EXC ${it::class.simpleName}: ${it.message}" }
                sb.append("## `$cmd` (${(System.nanoTime() - t0) / 1_000_000} ms)\n```\n$out\n```\nparse: ${id.smartwimbox.data.router.PingParser.parse(out)}\n\n")
            }
            runCatching { s.closeTerminal(sid) }
        } finally { runCatching { s.close() } }
        File("build/reports/router-ping-probe.md").apply { parentFile.mkdirs() }.writeText(sb.toString())
    }

    /**
     * Probe /ppp secret: hanya JUMLAH (baris, disabled, punya profile, nama profile terbaca, field password ada/tidak).
     * Tidak mencetak nama, komentar, atau isi password. Laporan: build/reports/router-secret-probe.md.
     */
    @Test fun secretProbe() {
        val t = config().firstOrNull()
        Assume.assumeTrue("Tidak ada konfigurasi harness.", t != null)
        t!!
        val s = WinboxSession(t.host, t.port, connectTimeoutMs = 5_000, readTimeoutMs = 15_000)
        try {
            s.connect(); s.login(t.user, t.password)
            val profiles = s.getAllRows(tik.foundation.winbox.WinboxPaths.PPP_PROFILE)
            val profileNames = profiles.mapNotNull { p ->
                val id = p.fields.firstOrNull { it.key == 0xFE0001 }?.let { id.smartwimbox.data.router.SecretLiteParser.rowNumber(it) } ?: return@mapNotNull null
                val n = p.str(tik.foundation.winbox.m2Key(1, tik.foundation.winbox.M2Ns.USER)) ?: return@mapNotNull null
                id to n
            }.toMap()
            val rows = s.getAllRows(tik.foundation.winbox.WinboxPaths.PPP_SECRET)
            val parsed = rows.mapNotNull { id.smartwimbox.data.router.SecretLiteParser.parse(it, profileNames) }
            val pw = tik.foundation.winbox.m2Key(2, tik.foundation.winbox.M2Ns.USER)
            File("build/reports/router-secret-probe.md").apply { parentFile.mkdirs() }.writeText(
                "# Probe secret\n\nprofiles=${profiles.size} profileNames=${profileNames.size}\nrows=${rows.size} parsed=${parsed.size} " +
                    "disabled=${parsed.count { it.disabled }} profileRef=${parsed.count { it.profileRef != null }} profileName=${parsed.count { it.profile.isNotBlank() }} " +
                    "rowsWithPasswordField=${rows.count { r -> r.fields.any { it.key == pw } }}\n",
            )
        } finally { runCatching { s.close() } }
    }

    /** Diagnosa login terminal: ukuran tiap pesan dan apakah "Login:" datang utuh atau terpecah. Tidak mencetak isi. */
    @Test fun terminalLoginTrace() {
        val t = config().firstOrNull()
        Assume.assumeTrue("Tidak ada konfigurasi harness.", t != null)
        t!!
        val s = WinboxSession(t.host, t.port, connectTimeoutMs = 5_000, readTimeoutMs = 15_000)
        val sb = StringBuilder("# Jejak login terminal (${t.label})\n\n")
        try {
            s.connect(); s.login(t.user, t.password)
            val sid = s.openTerminal()
            s.terminalSend(sid, 0, null)
            val acc = StringBuilder()
            val t0 = System.currentTimeMillis()
            var n = 0
            while (System.currentTimeMillis() - t0 < 4_000) {
                val m = s.readMessage(500) ?: continue
                val raw = m.fields.firstOrNull { it.key == 0x2 }?.value as? tik.foundation.winbox.M2Value.Raw
                n++
                val txt = raw?.b?.toString(Charsets.UTF_8) ?: ""
                acc.append(txt)
                sb.append("pesan $n: ${raw?.b?.size ?: -1} byte, berisi 'Login:'=${txt.contains("Login:")}, kunci=${m.fields.map { Integer.toHexString(it.key) }}\n")
            }
            sb.append("\nterkumpul ${acc.length} char; berisi 'Login:'=${acc.contains("Login:")}; 'ogin'=${acc.contains("ogin")}\n")
            // Lanjut: kirim user, tunggu Password:, kirim password, catat bentuk keluaran (bendera saja).
            s.terminalSend(sid, 0, "${t.user}\n".toByteArray())
            val after = StringBuilder(); var msgs = 0; var sentPass = false; var tPass = 0L
            val t1 = System.currentTimeMillis()
            while (System.currentTimeMillis() - t1 < 8_000) {
                val m = s.readMessage(500) ?: continue
                val raw = (m.fields.firstOrNull { it.key == 0x2 }?.value as? tik.foundation.winbox.M2Value.Raw)?.b ?: continue
                val txt = raw.toString(Charsets.UTF_8)
                if (!sentPass) {
                    if ((after.append(txt)).contains("Password:")) { s.terminalSend(sid, 0, "${t.password}\n".toByteArray()); sentPass = true; after.setLength(0); tPass = System.currentTimeMillis() }
                } else {
                    msgs++; after.append(txt)
                    if (msgs <= 8) sb.append("sesudah password pesan $msgs: ${raw.size} byte, '] >'=${txt.contains("] >")}, 'MikroTik'=${txt.contains("MikroTik")}\n")
                }
            }
            sb.append("Password: terlihat=$sentPass; sesudah password: $msgs pesan, ${after.length} char\n")
            sb.append("terkumpul berisi: '] >'=${after.contains("] >")} 'MikroTik'=${after.contains("MikroTik")} 'RouterOS'=${after.contains("RouterOS")} 'failed'=${after.contains("failed")} '[?'=${after.contains("[?")}\n")
            val clean = after.toString().replace(Regex("\u001b\\[[0-9;?]*[A-Za-z]"), "").replace("\r", "")
            sb.append("urutan kendali sesudah password: ${after.toString().replace("\u001b", "<ESC>").replace("\r", "\\r").replace("\n", "\\n")}\n")
            sb.append("akhir teks bersih (40 char terakhir): ${clean.takeLast(40).replace("\n", "\\n")}\n")
            sb.append("teks terkumpul (tanpa kredensial, sebelum login): ${acc.toString().replace("\u001b", "<ESC>").replace("\r", "\\r").replace("\n", "\\n").take(300)}\n")
            runCatching { s.closeTerminal(sid) }
        } finally { runCatching { s.close() } }
        println(sb)
        File("build/reports/router-terminal-trace.md").apply { parentFile.mkdirs() }.writeText(sb.toString())
    }
}
