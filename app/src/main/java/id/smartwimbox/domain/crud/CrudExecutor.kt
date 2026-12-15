package id.smartwimbox.domain.crud

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import id.smartwimbox.AppGraph
import id.smartwimbox.data.db.ActionEntity
import id.smartwimbox.data.db.SafeActionEntity
import id.smartwimbox.data.router.RouterPerf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import tik.foundation.winbox.HsUserInput
import tik.foundation.winbox.M2Field
import tik.foundation.winbox.M2Value
import tik.foundation.winbox.PppSecretInput
import tik.foundation.winbox.QueueInput
import tik.foundation.winbox.WinboxPaths
import tik.foundation.winbox.WinboxSession
import tik.foundation.winbox.WriteResult
import tik.foundation.winbox.addHsUserResult
import tik.foundation.winbox.addPppSecretResult
import tik.foundation.winbox.addQueueResult
import tik.foundation.winbox.getAllRows
import tik.foundation.winbox.parseHsServerRow
import tik.foundation.winbox.parseHsUserProfileRow
import tik.foundation.winbox.parseHsUserRow
import tik.foundation.winbox.removeHsUserResult
import tik.foundation.winbox.removePppSecretResult
import tik.foundation.winbox.removeQueueResult
import tik.foundation.winbox.setHsUserResult
import tik.foundation.winbox.setPppSecretResult
import tik.foundation.winbox.setQueueResult
import java.util.UUID

/**
 * Bagian 6: eksekusi CRUD dengan jaring pengaman. Urutan wajib (ADR-015):
 *   baca data nyata + validasi → bangun pembatalan → baca jam ROUTER → pasang jadwal `sw-rb-<id>` → baca ulang
 *   jadwal terpasang (gagal = tidak diterapkan) → catat di Room → terapkan lewat Wimb0x → baca ulang hasil.
 * OK → hapus jadwal (diverifikasi; Delete baru dihapus permanen di sini). Urungkan → jalankan pembatalan + hapus jadwal.
 * Waktu habis tanpa OK → router membatalkan sendiri walau HP mati.
 *
 * Sandi hanya lewat tulis M2 Wimb0x (tidak lewat terminal, tidak di teks jadwal, tidak di Room/log).
 */
class CrudExecutor(private val g: AppGraph) {
    /** Satu entri (tanpa sandi). */
    data class Row(val id: M2Field, val name: String, val profile: String? = null, val disabled: Boolean = false, val comment: String? = null, val maxLimit: String? = null, val target: String? = null)

    /** Pilihan nyata untuk dropdown + nama yang ada (cek duplikat). */
    data class Options(val rows: List<Row>, val profiles: List<String>, val servers: List<String>, val readAt: Long)

    data class Preview(
        val id: String,
        val form: CrudForm,
        val diffs: List<Diff>,
        val command: String,
        val impact: String,
        val errors: Map<String, String>,
        val rollback: Rollback,
        val routerName: String,
        val label: String,
        val readOnly: Boolean,
        val codes: List<Vouchers.Code> = emptyList(),
        val backupReminder: Boolean = false,
    ) {
        val canApply get() = errors.isEmpty() && !readOnly
    }

    sealed interface Outcome {
        data class Armed(val id: String, val deadlineAt: Long, val verified: String, val codes: List<Vouchers.Code>) : Outcome
        /** Tanpa jaring pengaman (ubah sandi) atau "Terapkan langsung" di router Uji. */
        data class Done(val id: String, val verified: String) : Outcome
        data class Failed(val text: String) : Outcome
    }

    private val profileIds = HashMap<String, Map<String, Long>>()

    // ---------------- Baca ----------------

    suspend fun options(routerId: String, entity: CrudEntity): Options = when (entity) {
        CrudEntity.Pppoe -> {
            val secrets = g.repo.secrets(routerId, ttlMs = 0)
            val profiles = g.repo.profiles(routerId)
            profileIds["$routerId|ppp"] = profiles.associate { it.name to idOf(it.rowId) }
            Options(secrets.map { Row(it.rowId, it.name, it.profile, it.disabled, it.comment) }, profiles.map { it.name }, emptyList(), System.currentTimeMillis())
        }
        CrudEntity.Queue -> {
            val qs = g.repo.queues(routerId, fresh = true)
            Options(qs.map { Row(it.rowId, it.name, null, it.disabled, it.comment, CrudValidator.formatRate(it.maxUpBps, it.maxDownBps), it.target) }, emptyList(), emptyList(), System.currentTimeMillis())
        }
        CrudEntity.Hotspot -> g.repo.pool.use(routerId, 15_000, "crud_hotspot_read", heavy = true) { s ->
            val profs = s.getAllRows(WinboxPaths.HOTSPOT_USER_PROFILE).mapNotNull { parseHsUserProfileRow(it) }
            val byIdx = profs.associate { idOf(it.rowId) to it.name }
            profileIds["$routerId|hs"] = profs.associate { it.name to idOf(it.rowId) }
            val users = s.getAllRows(WinboxPaths.HOTSPOT_USER).mapNotNull { parseHsUserRow(it) }
            Options(
                users.map { Row(it.rowId, it.name, it.profileIdx?.toLong()?.let(byIdx::get), it.disabled, it.comment) },
                profs.map { it.name },
                runCatching { s.getAllRows(WinboxPaths.HOTSPOT_SERVER).mapNotNull { parseHsServerRow(it)?.name } }.getOrDefault(emptyList()),
                System.currentTimeMillis(),
            )
        }
    }

    private fun idOf(f: M2Field): Long = when (val v = f.value) { is M2Value.U32 -> v.v; is M2Value.U8 -> v.v.toLong(); else -> -1 }

    // ---------------- Pratinjau ----------------

    suspend fun preview(routerId: String, form: CrudForm, opts: Options): Preview {
        val r = g.db.routers().get(routerId) ?: error("router")
        val label = id.smartwimbox.domain.login.RouterLabel.of(r)
        val id = UUID.randomUUID().toString().replace("-", "").take(10)
        val names = opts.rows.map { it.name }.toSet()
        val errors = CrudValidator.errors(form, names, opts.profiles.takeIf { form.entity != CrudEntity.Queue }, opts.servers.takeIf { form.entity == CrudEntity.Hotspot && it.isNotEmpty() }).toMutableMap()
        val before = opts.rows.firstOrNull { it.name.equals(form.target, true) }
        val snapshot = before?.let { Snapshot(it.name, it.profile, it.disabled, it.maxLimit, it.target, it.comment) }
        val rollback = RollbackPlanner.plan(form, id, snapshot)
        val codes = if (form.op == CrudOp.Batch && errors.isEmpty()) runCatching { Vouchers.generate(form, names) }.getOrElse { errors["count"] = it.message ?: "kode"; emptyList() } else emptyList()
        val diffs = when (form.op) {
            CrudOp.Create -> listOfNotNull(
                Diff(tr(R.string.s_nama_79d12), null, form.name),
                if (form.entity != CrudEntity.Queue) Diff(tr(R.string.s_sandi_afe49), null, "••••") else null,
                form.profile.takeIf { it.isNotBlank() || form.entity != CrudEntity.Queue }?.let { Diff(tr(R.string.s_profil_669fe), null, it.ifBlank { "default" }) },
                form.queueTarget.takeIf { it.isNotBlank() }?.let { Diff(tr(R.string.s_target_61ad5), null, it) },
                form.maxLimit.takeIf { it.isNotBlank() }?.let { Diff(tr(R.string.s_max_limit_up_down_37ab5), null, it) },
            )
            CrudOp.Update -> listOfNotNull(
                form.name.takeIf { it.isNotBlank() && it != form.target }?.let { Diff(tr(R.string.s_nama_79d12), before?.name, it) },
                form.profile.takeIf { it.isNotBlank() }?.let { Diff(tr(R.string.s_profil_669fe), before?.profile, it) },
                form.password.takeIf { it.isNotBlank() }?.let { Diff(tr(R.string.s_sandi_afe49), tr(R.string.s_tidak_dibaca_cd6e8), "••••") },
                form.maxLimit.takeIf { it.isNotBlank() }?.let { Diff(tr(R.string.s_max_limit_up_down_37ab5), before?.maxLimit, it) },
                form.queueTarget.takeIf { it.isNotBlank() }?.let { Diff(tr(R.string.s_target_61ad5), before?.target, it) },
            )
            CrudOp.Delete -> listOf(Diff(tr(R.string.s_status_bae7d), if (before?.disabled == true) "nonaktif" else "aktif", tr(R.string.s_nonaktif_dihapus_saat_ok_1ed0d)))
            CrudOp.Enable -> listOf(Diff(tr(R.string.s_status_bae7d), if (before?.disabled == true) "nonaktif" else "aktif", "aktif"))
            CrudOp.Disable -> listOf(Diff(tr(R.string.s_status_bae7d), if (before?.disabled == true) "nonaktif" else "aktif", "nonaktif"))
            CrudOp.Batch -> listOf(Diff(tr(R.string.s_user_baru_21ab7), null, "${form.count} (${form.prefix}…)"), Diff(tr(R.string.s_profil_669fe), null, form.profile.ifBlank { "default" }))
        }
        val impact = impact(routerId, form, opts)
        if (r.readOnly) errors["router"] = tr(R.string.s_dalam_mode_baca_saja_matikan_4fb03, r.name)
        return Preview(id, form, diffs, RouterScripts.preview(form, id), impact, errors, rollback, r.name, label.text, r.readOnly, codes,
            backupReminder = form.op == CrudOp.Batch && form.count >= 50)
    }

    private suspend fun impact(routerId: String, f: CrudForm, opts: Options): String = when {
        f.op == CrudOp.Batch -> tr(R.string.s_user_hotspot_dibuat_per_25_c7817, f.count)
        f.entity == CrudEntity.Pppoe && f.op != CrudOp.Create -> {
            val sessions = runCatching { g.repo.pppActive(routerId).count { it.name.equals(f.target, true) } }.getOrDefault(0)
            tr(R.string.s_1_akun_5a045) + if (sessions > 0) tr(R.string.s_terhubung_sesi_555bc, sessions) + (if (f.op == CrudOp.Delete || f.op == CrudOp.Disable) tr(R.string.s_tetap_terhubung_sampai_putus_sendiri_3cc76) else "") else ""
        }
        f.entity == CrudEntity.Queue && f.op == CrudOp.Create -> tr(R.string.s_1_queue_queue_sudah_ada_dacf3, opts.rows.size)
        else -> "1 ${f.entity.label.lowercase()}"
    }

    // ---------------- Terapkan (Aman) ----------------

    /**
     * [safe] = dengan jaring pengaman (wajib untuk router Produksi). [onProgress] untuk batch (dibuat, total).
     * [shouldStop] = tombol Batalkan batch.
     */
    suspend fun apply(routerId: String, p: Preview, seconds: Int, safe: Boolean, onProgress: suspend (Int, Int) -> Unit = { _, _ -> }, shouldStop: () -> Boolean = { false }): Outcome {
        if (!p.canApply) return Outcome.Failed(p.errors.values.firstOrNull() ?: tr(R.string.s_tidak_bisa_diterapkan_360bc))
        val r = g.db.routers().get(routerId) ?: return Outcome.Failed(tr(R.string.s_router_tidak_ditemukan_d7b1e))
        val production = id.smartwimbox.domain.login.RouterLabel.of(r) == id.smartwimbox.domain.login.RouterLabel.Production
        if (!safe && production && p.rollback.safetyNet) return Outcome.Failed(tr(R.string.s_router_produksi_hanya_bisa_diubah_2aab4))
        val f = p.form
        val now = System.currentTimeMillis()
        val useNet = safe && p.rollback.safetyNet
        var deadline = now
        if (useNet) {
            // 1) jam router → 2) pasang jadwal → 3) baca ulang. Gagal = tidak ada perubahan.
            val clock = runCatching { DeadMan.parseClock(g.repo.terminal(routerId, "/system clock print", 15_000)) }.getOrNull()
                ?: return Outcome.Failed(tr(R.string.s_jam_router_tidak_terbaca_jaring_2c432))
            val install = runCatching { DeadMan.install(p.id, clock, seconds, p.rollback.commands) }.getOrElse { return Outcome.Failed(tr(R.string.s_perintah_pembatalan_tidak_sah_7e89c, it.message)) }
            val out = runCatching { g.repo.terminal(routerId, install, 15_000) }.getOrElse { return Outcome.Failed("Gagal memasang jadwal pembatalan; tidak ada yang diubah.") }
            val n = runCatching { DeadMan.parseCount(g.repo.terminal(routerId, DeadMan.count(p.id), 10_000)) }.getOrNull()
            if (n != 1) {
                RouterPerf.record("crud_net_fail", 0.0)
                return Outcome.Failed("Jadwal pembatalan tidak terpasang (${out.lineSequence().firstOrNull { it.contains("failure", true) || it.contains("error", true) } ?: "tidak ditemukan"}). Tidak ada yang diubah. Akun router butuh policy write + policy + test.")
            }
            deadline = System.currentTimeMillis() + seconds * 1000L
        }
        val audit = ActionEntity(p.id, routerId, "crud_${f.entity.name.lowercase()}_${f.op.name.lowercase()}", f.target.ifBlank { f.name.ifBlank { f.prefix } },
            "{\"count\":${if (f.op == CrudOp.Batch) f.count else 1}}", p.command, "pending", reversible = useNet, createdAt = now)
        g.db.actions().insert(audit)
        if (useNet) g.db.safeActions().upsert(SafeActionEntity(p.id, routerId, "crud", "${f.op.label} ${f.entity.label} ${audit.target}", DeadMan.name(p.id), deadline,
            p.rollback.commands.joinToString("\n"), "armed", now, auditId = p.id))

        val result = try {
            write(routerId, p, onProgress, shouldStop)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            WriteFail(id.smartwimbox.data.router.RouterError.from(e).userText)
        }
        if (result is WriteFail) {
            // Sebagian batch mungkin sudah dibuat: jalankan pembatalan sekarang, lalu buang jadwal.
            withContext(NonCancellable) {
                if (useNet) runCatching { rollbackNow(routerId, p.id) }
                g.db.actions().insert(audit.copy(status = "err", resultMessage = result.text, executedAt = System.currentTimeMillis()))
            }
            return Outcome.Failed(result.text)
        }
        g.repo.invalidate(routerId)
        val verified = runCatching { verify(routerId, f) }.getOrElse { tr(R.string.s_baca_ulang_gagal_2d997, it.message) }
        g.db.actions().insert(audit.copy(status = "ok", resultMessage = verified, executedAt = System.currentTimeMillis(), expiresAt = if (useNet) deadline else null))
        val codes = (result as? WriteOk)?.codes ?: emptyList()
        if (!useNet) {
            if (f.op == CrudOp.Delete) runCatching { finalizeDelete(routerId, f) }
            return Outcome.Done(p.id, verified)
        }
        return Outcome.Armed(p.id, deadline, verified, codes)
    }

    private sealed interface WriteResultX
    private data class WriteOk(val codes: List<Vouchers.Code> = emptyList()) : WriteResultX
    private data class WriteFail(val text: String) : WriteResultX

    private fun WriteResult.text(): String? = when (this) {
        is WriteResult.Ok -> null
        is WriteResult.Err -> message
        WriteResult.Timeout -> tr(R.string.s_router_tidak_menjawab_perintah_tulis_b037f)
    }

    private suspend fun write(routerId: String, p: Preview, onProgress: suspend (Int, Int) -> Unit, shouldStop: () -> Boolean): WriteResultX {
        val f = p.form
        val tag = listOf("sw:${p.id}", f.comment).filter { it.isNotBlank() }.joinToString(" ")
        suspend fun <T> w(op: String, block: (WinboxSession) -> T): T = g.repo.pool.use(routerId, 15_000, op, heavy = true, block)
        suspend fun rowOf(name: String): Row? = options(routerId, f.entity).rows.firstOrNull { it.name.equals(name, true) }
        val pppProfile = profileIds["$routerId|ppp"]?.get(f.profile.ifBlank { "default" })
        val hsProfile = profileIds["$routerId|hs"]?.get(f.profile.ifBlank { "default" })
        val res: WriteResult = when (f.entity) {
            CrudEntity.Pppoe -> when (f.op) {
                CrudOp.Create -> w("crud_add") { it.addPppSecretResult(PppSecretInput(name = f.name, password = f.password, service = 3, profileId = pppProfile, comment = tag)) }
                CrudOp.Update -> { val row = rowOf(f.target) ?: return WriteFail(tr(R.string.s_entri_tidak_ditemukan_1f853))
                    w("crud_set") { it.setPppSecretResult(row.id, PppSecretInput(name = f.name.takeIf { n -> n.isNotBlank() && n != f.target }, password = f.password.ifBlank { null },
                        profileId = f.profile.takeIf { p2 -> p2.isNotBlank() }?.let { pppProfile })) } }
                CrudOp.Delete, CrudOp.Disable -> { val row = rowOf(f.target) ?: return WriteFail(tr(R.string.s_entri_tidak_ditemukan_1f853)); w("crud_disable") { it.setPppSecretResult(row.id, PppSecretInput(disabled = true)) } }
                CrudOp.Enable -> { val row = rowOf(f.target) ?: return WriteFail(tr(R.string.s_entri_tidak_ditemukan_1f853)); w("crud_enable") { it.setPppSecretResult(row.id, PppSecretInput(disabled = false)) } }
                CrudOp.Batch -> return WriteFail(tr(R.string.s_batch_hanya_untuk_hotspot_122a3))
            }
            CrudEntity.Queue -> {
                val rate = CrudValidator.parseRate(f.maxLimit)
                when (f.op) {
                    CrudOp.Create -> w("crud_add") { it.addQueueResult(QueueInput(name = f.name, target = f.queueTarget.let { t -> if ('/' in t) t else "$t/32" }, upMaxBps = rate?.first, downMaxBps = rate?.second, comment = tag)) }
                    CrudOp.Update -> { val row = rowOf(f.target) ?: return WriteFail(tr(R.string.s_entri_tidak_ditemukan_1f853))
                        w("crud_set") { it.setQueueResult(row.id, QueueInput(name = f.name.takeIf { n -> n.isNotBlank() && n != f.target }, target = f.queueTarget.ifBlank { null }, upMaxBps = rate?.first, downMaxBps = rate?.second)) } }
                    CrudOp.Delete, CrudOp.Disable -> { val row = rowOf(f.target) ?: return WriteFail(tr(R.string.s_entri_tidak_ditemukan_1f853)); w("crud_disable") { it.setQueueResult(row.id, QueueInput(disabled = true)) } }
                    CrudOp.Enable -> { val row = rowOf(f.target) ?: return WriteFail(tr(R.string.s_entri_tidak_ditemukan_1f853)); w("crud_enable") { it.setQueueResult(row.id, QueueInput(disabled = false)) } }
                    CrudOp.Batch -> return WriteFail(tr(R.string.s_batch_hanya_untuk_hotspot_122a3))
                }
            }
            CrudEntity.Hotspot -> when (f.op) {
                CrudOp.Create -> w("crud_add") { it.addHsUserResult(HsUserInput(name = f.name, password = f.password, profileId = hsProfile, limitUptimeSec = CrudValidator.uptimeSec(f.limitUptime), comment = tag)) }
                CrudOp.Update -> { val row = rowOf(f.target) ?: return WriteFail(tr(R.string.s_entri_tidak_ditemukan_1f853))
                    w("crud_set") { it.setHsUserResult(row.id, HsUserInput(name = f.name.takeIf { n -> n.isNotBlank() && n != f.target }, password = f.password.ifBlank { null }, profileId = f.profile.takeIf { p2 -> p2.isNotBlank() }?.let { hsProfile })) } }
                CrudOp.Delete, CrudOp.Disable -> { val row = rowOf(f.target) ?: return WriteFail(tr(R.string.s_entri_tidak_ditemukan_1f853)); w("crud_disable") { it.setHsUserResult(row.id, HsUserInput(disabled = true)) } }
                CrudOp.Enable -> { val row = rowOf(f.target) ?: return WriteFail(tr(R.string.s_entri_tidak_ditemukan_1f853)); w("crud_enable") { it.setHsUserResult(row.id, HsUserInput(disabled = false)) } }
                CrudOp.Batch -> return batch(routerId, p, tag, hsProfile, onProgress, shouldStop)
            }
        }
        return res.text()?.let { WriteFail(it) } ?: WriteOk()
    }

    /** Hotspot batch: per 25, berhenti bila CPU router > 85 % atau dibatalkan pengguna. */
    private suspend fun batch(routerId: String, p: Preview, tag: String, profileId: Long?, onProgress: suspend (Int, Int) -> Unit, shouldStop: () -> Boolean): WriteResultX {
        val f = p.form
        val codes = p.codes
        var done = 0
        for (chunk in codes.chunked(25)) {
            if (shouldStop()) return WriteFail(tr(R.string.s_dibatalkan_setelah_dari_yang_sudah_7e23d, done, codes.size))
            val cpu = runCatching { g.repo.systemInfo(routerId).cpuLoad }.getOrNull()
            if (cpu != null && cpu > 85) return WriteFail(tr(R.string.s_cpu_router_85_dihentikan_setelah_8c562, cpu, done, codes.size))
            val err = g.repo.pool.use(routerId, 30_000, "crud_batch", heavy = true) { s ->
                for (c in chunk) {
                    val r = s.addHsUserResult(HsUserInput(name = c.user, password = c.password, profileId = profileId, limitUptimeSec = CrudValidator.uptimeSec(f.limitUptime), comment = tag))
                    if (r !is WriteResult.Ok) return@use r.text()
                }
                null
            }
            if (err != null) return WriteFail(tr(R.string.s_setelah_dari_1625e, err, done, codes.size))
            done += chunk.size
            onProgress(done, codes.size)
        }
        return WriteOk(codes)
    }

    /** Baca ulang hasil (Bagian 6.5). */
    private suspend fun verify(routerId: String, f: CrudForm): String {
        val rows = options(routerId, f.entity).rows
        return when (f.op) {
            CrudOp.Create -> rows.firstOrNull { it.name == f.name }?.let { tr(R.string.s_terbaca_di_router_28c68, it.name) + (it.profile?.let { p -> tr(R.string.s_profil_183cd, p) } ?: "") + (it.maxLimit?.let { m -> " · $m" } ?: "") } ?: tr(R.string.s_peringatan_entri_belum_terbaca_di_fc91f)
            CrudOp.Batch -> "${rows.count { it.comment?.contains("sw:") == true && it.name.startsWith(f.prefix) }} user batch terbaca di router."
            CrudOp.Update -> rows.firstOrNull { it.name == f.name.ifBlank { f.target } || it.name == f.target }?.let { tr(R.string.s_terbaca_95209, it.name) + (it.profile?.let { p -> tr(R.string.s_profil_183cd, p) } ?: "") + (it.maxLimit?.let { m -> " · $m" } ?: "") } ?: tr(R.string.s_peringatan_entri_tidak_terbaca_2f797)
            CrudOp.Delete, CrudOp.Disable -> rows.firstOrNull { it.name.equals(f.target, true) }?.let { if (it.disabled) tr(R.string.s_terbaca_nonaktif_b3e00, it.name) else tr(R.string.s_peringatan_masih_aktif_097e7, it.name) } ?: tr(R.string.s_entri_tidak_ada_42b18)
            CrudOp.Enable -> rows.firstOrNull { it.name.equals(f.target, true) }?.let { if (!it.disabled) tr(R.string.s_terbaca_aktif_1279d, it.name) else tr(R.string.s_peringatan_masih_nonaktif_6abdb) } ?: tr(R.string.s_entri_tidak_ada_42b18)
        }
    }

    // ---------------- OK / Urungkan / jadwal yatim ----------------

    /** OK, permanenkan: hapus jadwal lalu verifikasi terhapus. Delete baru dihapus permanen di sini. */
    suspend fun confirm(actionId: String): Result<String> = runCatching {
        val a = g.db.safeActions().get(actionId) ?: error(tr(R.string.s_aksi_tidak_ditemukan_57a02))
        if (a.status != "armed") error(if (a.status == "confirmed") tr(R.string.s_sudah_dipermanenkan_b7eda) else tr(R.string.s_aksi_sudah_dibatalkan_c59b2))
        // Delete: jenis dan target dari audit (tanpa sandi), supaya OK dari notifikasi juga menghapus permanen.
        val form = g.db.actions().get(actionId)?.let { au ->
            val parts = au.type.split('_')
            val ent = CrudEntity.entries.firstOrNull { it.name.equals(parts.getOrNull(1), true) }
            val op = CrudOp.entries.firstOrNull { it.name.equals(parts.getOrNull(2), true) }
            if (ent != null && op != null) CrudForm(ent, op, target = au.target) else null
        }
        if (System.currentTimeMillis() > a.deadlineAt + 2_000) error(tr(R.string.s_waktu_sudah_habis_router_sudah_5a71c))
        g.repo.terminal(a.routerId, DeadMan.remove(actionId), 15_000)
        val n = DeadMan.parseCount(g.repo.terminal(a.routerId, DeadMan.count(actionId), 10_000))
        if (n != 0) error(tr(R.string.s_jadwal_pembatalan_masih_ada_di_168f1))
        if (form?.op == CrudOp.Delete) finalizeDelete(a.routerId, form)
        // Mode Script: baris remove dijalankan sebagai disable; hapus permanen baru sekarang.
        if (a.kind == "script") a.detail.lines().filter { it.isNotBlank() }.forEach { line ->
            val out = g.repo.terminal(a.routerId, line, 20_000)
            id.smartwimbox.domain.script.ScriptAnalyzer.outputError(out)?.let { e -> error(tr(R.string.s_hapus_permanen_gagal_jadwal_sudah_6aa18, line, e)) }
        }
        g.db.safeActions().upsert(a.copy(status = "confirmed", resolvedAt = System.currentTimeMillis()))
        g.db.actions().get(actionId)?.let { g.db.actions().insert(it.copy(expiresAt = null, resultMessage = it.resultMessage + tr(R.string.s_ok_dipermanenkan_36c67))) }
        tr(R.string.s_perubahan_dipermanenkan_jadwal_sudah_dih_1142c, DeadMan.name(actionId))
    }

    private suspend fun finalizeDelete(routerId: String, f: CrudForm) {
        val row = options(routerId, f.entity).rows.firstOrNull { it.name.equals(f.target, true) } ?: return
        val r = g.repo.pool.use(routerId, 15_000, "crud_remove", heavy = true) { s ->
            when (f.entity) {
                CrudEntity.Pppoe -> s.removePppSecretResult(row.id)
                CrudEntity.Queue -> s.removeQueueResult(row.id)
                CrudEntity.Hotspot -> s.removeHsUserResult(row.id)
            }
        }
        r.text()?.let { error(tr(R.string.s_hapus_permanen_gagal_11c5e, it)) }
        g.repo.invalidate(routerId)
    }

    /** Urungkan sekarang: jalankan perintah pembatalan (sama dengan isi jadwal), lalu hapus jadwal. */
    suspend fun undoNow(actionId: String): Result<String> = runCatching {
        val a = g.db.safeActions().get(actionId) ?: error(tr(R.string.s_aksi_tidak_ditemukan_57a02))
        rollbackNow(a.routerId, actionId)
        tr(R.string.s_perubahan_dibatalkan_a20d6)
    }

    private suspend fun rollbackNow(routerId: String, actionId: String) {
        val a = g.db.safeActions().get(actionId)
        a?.rollback?.lines()?.filter { it.isNotBlank() }?.forEach { g.repo.terminal(routerId, it, 20_000) }
        g.repo.terminal(routerId, DeadMan.remove(actionId), 15_000)
        g.repo.invalidate(routerId)
        a?.let { g.db.safeActions().upsert(it.copy(status = "rolledback", resolvedAt = System.currentTimeMillis())) }
        g.db.actions().markUndone(actionId, System.currentTimeMillis())
    }

    /**
     * Saat login (Bagian 6.6d): jadwal sw-rb-* di router dibandingkan dengan catatan lokal. Yang sudah OK/dibatalkan
     * tapi jadwalnya masih ada → dibersihkan. Aksi lokal yang waktunya sudah lewat dan jadwalnya hilang → dicatat
     * "dibatalkan router". Sisanya dikembalikan untuk ditampilkan.
     */
    suspend fun checkSchedules(routerId: String): DeadMan.Check {
        val names = DeadMan.parseNames(g.repo.terminal(routerId, DeadMan.LIST, 15_000))
        val now = System.currentTimeMillis()
        val armed = g.db.safeActions().armed(routerId)
        val onRouter = names.map { it.removePrefix(DeadMan.PREFIX) }.toSet()
        armed.filter { it.id !in onRouter && it.deadlineAt < now }.forEach {
            g.db.safeActions().upsert(it.copy(status = "rolledback", resolvedAt = now, detail = tr(R.string.s_waktu_habis_router_membatalkan_sendiri_1d652)))
            g.db.actions().markUndone(it.id, now)
        }
        val resolved = onRouter.filter { id -> g.db.safeActions().get(id)?.status in setOf("confirmed", "rolledback", "failed") }.toSet()
        val check = DeadMan.check(names, armed.filter { it.deadlineAt >= now || it.id in onRouter }.map { it.id }.toSet(), resolved)
        check.orphan.forEach { id -> runCatching { g.repo.terminal(routerId, DeadMan.remove(id), 15_000) } }
        return check
    }

    suspend fun removeSchedule(routerId: String, actionId: String) { g.repo.terminal(routerId, DeadMan.remove(actionId), 15_000) }
}
