package id.smartwimbox.domain.script

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import id.smartwimbox.AppGraph
import id.smartwimbox.data.db.ActionEntity
import id.smartwimbox.data.db.SafeActionEntity
import id.smartwimbox.data.db.ScriptEntity
import id.smartwimbox.domain.crud.DeadMan
import id.smartwimbox.domain.crud.RouterScripts
import id.smartwimbox.domain.login.RouterLabel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap

/**
 * Bagian 10.5: eksekusi script yang SUDAH disetujui di ScriptPreviewSheet. Urutan (ADR-016):
 *   analisis ulang → hak akses → backup sw-pre-<id> (bila ada SEDANG/TINGGI) → snapshot nilai lama → rencana
 *   pembatalan (dibangun app) → dead-man sw-rb-<id> (jam router + 90 dtk) dipasang & diverifikasi → per baris lewat
 *   terminal Wimb0x, berhenti di galat pertama → cek kesehatan → menunggu OK (sama dengan Bagian 6).
 * Jalur: terminal Wimb0x (berlaku v6 dan v7). REST tidak dipakai.
 */
class ScriptExecutor(private val g: AppGraph) {
    private val caps = ConcurrentHashMap<String, CapabilitySet>()

    /** Hak akses dari grup user router (dibaca sekali per router per proses). */
    suspend fun capabilities(routerId: String, fresh: Boolean = false): CapabilitySet {
        if (!fresh) caps[routerId]?.let { return it }
        val user = g.creds(routerId)?.username ?: error(tr(R.string.s_kredensial_tidak_ada_e5d9b))
        val qUser = RouterScripts.q(user)
        val group = ScriptAnalyzer.lastValue(g.repo.terminal(routerId, ":put [/user get [find name=$qUser] group]", 15_000))
        val policy = ScriptAnalyzer.lastValue(g.repo.terminal(routerId, ":put [/user group get [find name=${RouterScripts.q(group)}] policy]", 15_000))
        return CapabilitySet.parse(policy, group).also { caps[routerId] = it }
    }

    /** Data router untuk validasi & anti-terkunci (dari cache bila ada). */
    suspend fun facts(routerId: String): RouterFacts {
        val vocab = runCatching { g.repo.vocab(routerId) }.getOrNull()
        val queues = runCatching { g.repo.queues(routerId).map { it.name }.toSet() }.getOrDefault(emptySet())
        val appIp = phoneIp()
        val mgmt = runCatching {
            ScriptAnalyzer.mgmtInterface(g.repo.terminal(routerId, ":foreach i in=[/ip address find] do={:put ([/ip address get \$i address] . \" \" . [/ip address get \$i interface])}", 15_000), appIp)
        }.getOrNull()
        return RouterFacts(
            interfaces = vocab?.let { (it.interfaces + it.vlans).toSet() } ?: emptySet(),
            pppProfiles = vocab?.pppProfiles?.toSet() ?: emptySet(),
            hotspotProfiles = vocab?.hotspotProfiles?.toSet() ?: emptySet(),
            queues = queues,
            appIp = appIp,
            appPort = g.db.routers().get(routerId)?.port ?: 8291,
            mgmtInterface = mgmt,
            username = g.creds(routerId)?.username,
            known = vocab != null,
        )
    }

    private fun phoneIp(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().firstOrNull { it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()

    sealed interface Outcome {
        data class Armed(val id: String, val deadlineAt: Long, val health: String, val backup: String?) : Outcome
        data class Done(val id: String, val text: String) : Outcome
        /** [executed] baris yang sudah jalan (bisa diurungkan dengan "Urungkan yang sudah jalan"). */
        data class Failed(val text: String, val executed: Int = 0, val armedId: String? = null) : Outcome
    }

    /**
     * [onLine] (indeks, ok, pesan) untuk progres per baris. [typedOk] sudah dicek UI untuk risiko TINGGI.
     */
    suspend fun run(
        routerId: String, scriptId: String, title: String, purpose: String, script: String, seconds: Int,
        onLine: suspend (Int, Boolean, String) -> Unit,
    ): Outcome {
        val r = g.db.routers().get(routerId) ?: return Outcome.Failed(tr(R.string.s_router_tidak_ditemukan_d7b1e))
        if (r.readOnly) return Outcome.Failed(tr(R.string.s_dalam_mode_baca_saja_f3de5, r.name))
        val label = RouterLabel.of(r)
        val cap = runCatching { capabilities(routerId) }.getOrElse { return Outcome.Failed(tr(R.string.s_hak_akses_akun_router_tidak_62d94, it.message)) }
        cap.blockReason()?.let { return Outcome.Failed(it) }
        val facts = facts(routerId)
        val a = ScriptAnalyzer.analyze(script, scriptId, facts)
        if (!a.canRun) return Outcome.Failed(a.errors.firstOrNull() ?: tr(R.string.s_script_tidak_lolos_pemeriksaan_5b9e4))
        val cmds = a.lines.map { it.cmd }
        val writes = cmds.any { it.verb !in setOf("print", "export", "find", "get", "monitor") }
        suspend fun term(cmd: String, t: Long = 20_000) = g.repo.terminal(routerId, cmd, t)

        // 1) Backup bila ada SEDANG/TINGGI.
        var backup: String? = null
        if (a.risk.rank >= Risk.Sedang.rank) {
            val name = "sw-pre-$scriptId"
            val ok = runCatching {
                term("/system backup save name=${RouterScripts.q(name)} dont-encrypt=yes", 60_000)
                cmds.filter { it.verb != "print" }.map { it.path }.distinct().forEachIndexed { i, p -> runCatching { term("$p export file=${RouterScripts.q("$name-$i")}", 30_000) } }
                ScriptAnalyzer.lastValue(term(":put [:len [/file find where name~${RouterScripts.q(name)}]]")).toIntOrNull() ?: 0
            }.getOrDefault(0) > 0
            if (ok) backup = name
            else if (label != RouterLabel.Test) return Outcome.Failed(tr(R.string.s_backup_gagal_dibuat_script_tidak_fec16, name, label.text))
        }
        if (label == RouterLabel.Production && a.risk == Risk.Tinggi && backup == null) return Outcome.Failed(tr(R.string.s_router_produksi_risiko_tinggi_butuh_9d878))

        // 2) Snapshot nilai lama untuk set/enable/disable/remove.
        val snaps = HashMap<Int, ScriptAnalyzer.Snap>()
        for (c in cmds) {
            val props = ScriptAnalyzer.snapshotProps(c)
            if (props.isEmpty() || c.target == null) continue
            val count = if (c.target.startsWith("[")) runCatching { ScriptAnalyzer.lastValue(term(":put [:len ${c.target}]")).toIntOrNull() }.getOrNull() else 1
            if (count == 0) return Outcome.Failed(tr(R.string.s_baris_target_tidak_menemukan_entri_dcb8a, c.line, c.target))
            val old = props.associateWith { p -> if (count == 1) runCatching { ScriptAnalyzer.lastValue(term(ScriptAnalyzer.snapshotCommand(c, p)!!)) }.getOrNull() else null }
            snaps[c.line] = ScriptAnalyzer.Snap(c.line, old, count == 1)
        }
        val plan = ScriptAnalyzer.rollback(cmds, scriptId, snaps)
        if (plan.needsBackup && backup == null && label != RouterLabel.Test) return Outcome.Failed(tr(R.string.s_sebagian_baris_tidak_bisa_dibatalkan_9914e) + plan.notes.joinToString(" "))

        // 3) Dead-man (bila ada perubahan dan rencana pembatalan).
        val now = System.currentTimeMillis()
        var deadline = now
        val useNet = writes && plan.commands.isNotEmpty()
        if (useNet) {
            val clock = runCatching { DeadMan.parseClock(term("/system clock print", 15_000)) }.getOrNull() ?: return Outcome.Failed(tr(R.string.s_jam_router_tidak_terbaca_jaring_f92ad))
            runCatching { term(DeadMan.install(scriptId, clock, seconds, plan.commands), 15_000) }
            val n = runCatching { DeadMan.parseCount(term(DeadMan.count(scriptId), 10_000)) }.getOrNull()
            if (n != 1) return Outcome.Failed(tr(R.string.s_jadwal_pembatalan_tidak_terpasang_tidak_e7392))
            deadline = System.currentTimeMillis() + seconds * 1000L
        }
        val hardRemoves = cmds.filter { it.verb == "remove" }.map { ScriptAnalyzer.hardRemove(it) }
        val audit = ActionEntity(scriptId, routerId, "script", title, "{\"lines\":${cmds.size},\"risk\":\"${a.risk.label}\",\"backup\":${backup?.let { "\"$it\"" } ?: "null"}}",
            a.prepared.joinToString("\n"), "pending", reversible = useNet, createdAt = now)
        g.db.actions().insert(audit)
        if (useNet) g.db.safeActions().upsert(SafeActionEntity(scriptId, routerId, "script", title, DeadMan.name(scriptId), deadline,
            plan.commands.joinToString("\n"), "armed", now, detail = hardRemoves.joinToString("\n"), auditId = scriptId))
        g.db.scripts().upsert(ScriptEntity(scriptId, routerId, title, purpose, script, a.risk.label, "draft", now, backupName = backup))

        // 4–5) Per baris, berhenti di galat pertama. Sandi {{PWn}} dipasang di sini saja (tidak ke Room/log).
        var executed = 0
        val results = ArrayList<String>()
        try {
            for ((i, c) in cmds.withIndex()) {
                val line = g.passwords.restore(if (c.verb == "remove") ScriptAnalyzer.softRemove(c) else a.prepared[i])
                val out = runCatching { term(line, 30_000) }
                val err = out.exceptionOrNull()?.let { id.smartwimbox.data.router.RouterError.from(it).userText } ?: ScriptAnalyzer.outputError(out.getOrDefault(""))
                if (err != null) {
                    results += "${c.line}: GAGAL $err"
                    onLine(i, false, err)
                    withContext(NonCancellable) { finish(audit, "err", results, executed, useNet) }
                    return Outcome.Failed(tr(R.string.s_baris_gagal_berhenti_baris_sebelumnya_5b09e, c.line, err, executed), executed, if (useNet) scriptId else null)
                }
                executed++
                results += "${c.line}: ok"
                onLine(i, true, "ok")
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { finish(audit, "err", results + "dihentikan", executed, useNet) }
            throw e
        }
        g.repo.invalidate(routerId)
        // 6) Cek kesehatan: sesi data masih hidup + CPU.
        val health = runCatching { g.repo.systemInfo(routerId) }.fold(
            { tr(R.string.s_sesi_app_hidup_cpu_711ee, it.cpuLoad ?: "?") },
            { tr(R.string.s_peringatan_sesi_app_putus_setelah_7b92d) },
        )
        finish(audit, "ok", results + health, executed, useNet)
        g.db.scripts().get(scriptId)?.let { g.db.scripts().upsert(it.copy(status = "applied", lastRunAt = System.currentTimeMillis(), lastResult = tr(R.string.s_baris_ok_2bec2, executed))) }
        return if (useNet) Outcome.Armed(scriptId, deadline, health, backup) else Outcome.Done(scriptId, tr(R.string.s_selesai_tanpa_perubahan_yang_perlu_94aa7, health))
    }

    private suspend fun finish(audit: ActionEntity, status: String, results: List<String>, executed: Int, armed: Boolean) {
        g.db.actions().insert(audit.copy(status = status, executedAt = System.currentTimeMillis(), resultMessage = tr(R.string.s_baris_jalan_7d83d, executed) + results.takeLast(3).joinToString(" · "),
            expiresAt = if (armed && status == "ok") g.db.safeActions().get(audit.id)?.deadlineAt else null))
        if (status != "ok") g.db.scripts().get(audit.id)?.let { g.db.scripts().upsert(it.copy(status = "failed", lastRunAt = System.currentTimeMillis(), lastResult = results.lastOrNull().orEmpty())) }
    }

    /** Simpan draf ke pustaka (tanpa menjalankan). */
    suspend fun saveDraft(routerId: String, scriptId: String, title: String, purpose: String, script: String, risk: Risk) {
        val old = g.db.scripts().get(scriptId)
        g.db.scripts().upsert(ScriptEntity(scriptId, routerId, title, purpose, script, risk.label, old?.status ?: "draft", old?.createdAt ?: System.currentTimeMillis(), old?.lastRunAt, old?.lastResult.orEmpty(), old?.backupName))
    }
}
