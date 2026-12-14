package id.smartwimbox.domain.actions

import id.smartwimbox.data.db.ActionDao
import id.smartwimbox.data.db.ActionEntity
import id.smartwimbox.data.db.RouterDao
import id.smartwimbox.data.router.RouterError
import id.smartwimbox.data.router.RouterRepository
import id.smartwimbox.domain.Fmt
import id.smartwimbox.domain.NameResolver
import id.smartwimbox.domain.Units
import id.smartwimbox.ui.components.ActionKind
import id.smartwimbox.ui.components.ProposalInfo
import id.smartwimbox.ui.theme.Status
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tik.foundation.winbox.PppSecretInput
import tik.foundation.winbox.QueueInput
import tik.foundation.winbox.WinboxPaths
import tik.foundation.winbox.WriteResult
import tik.foundation.winbox.escapeTerminalArg
import tik.foundation.winbox.removeQueueResult
import tik.foundation.winbox.removeRow
import tik.foundation.winbox.addQueueResult
import tik.foundation.winbox.setPppSecretResult
import tik.foundation.winbox.setQueueResult
import tik.foundation.winbox.toWriteResult
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Batas validasi (PRD §13.4). */
object Limits {
    const val MIN_BPS = 64_000L
    const val MAX_BPS = 10_000_000_000L
    const val MIN_DURATION = 1
    const val MAX_DURATION = 1440
    const val PROPOSAL_TTL_MS = 10 * 60_000L
    const val QUEUE_PREFIX = "sw-"
    /** [VERIFIKASI] PRD §9.2.5: queue baru di bawah queue dinamis PPP mungkin tidak berpengaruh. */
    const val MOVE_QUEUE_TO_TOP = true
}

/** Parameter aksi yang disimpan di audit (untuk undo). Tanpa rahasia. */
@Serializable
data class ActionParams(
    val name: String,
    val ip: String? = null,
    val downBps: Long? = null,
    val upBps: Long? = null,
    val durationMin: Int? = null,
    val prevQueueExisted: Boolean = false,
    val prevDownBps: Long? = null,
    val prevUpBps: Long? = null,
    val prevTarget: String? = null,
    val prevComment: String? = null,
    val prevDisabled: Boolean? = null,
)

/** Usulan yang disusun app. Hanya hidup di memori, kedaluwarsa 10 menit (PRD §26.3). */
data class Proposal(
    val id: String,
    val routerId: String,
    val kind: ActionKind,
    val target: String,
    val params: ActionParams,
    val title: String,
    val before: String,
    val after: String,
    val command: String,
    val impact: String,
    val reversible: Boolean,
    val warnings: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    /** Dibuat dari tombol undo (bukan dari model). */
    val undoOf: String? = null,
) {
    fun toInfo() = ProposalInfo(id, true, title, target, before, after, command, impact, reversible, if (kind == ActionKind.disconnect) Status.crit else Status.warn, "")
}

class ProposalStore {
    private val map = ConcurrentHashMap<String, Proposal>()
    fun put(p: Proposal): Proposal { prune(); map[p.id] = p; return p }
    fun get(id: String): Proposal? { prune(); return map[id] }
    fun remove(id: String) { map.remove(id) }
    private fun prune() { val now = System.currentTimeMillis(); map.values.removeIf { now - it.createdAt > Limits.PROPOSAL_TTL_MS } }
}

/** Hasil eksekusi untuk ActionResult + toast Batalkan. */
data class Outcome(val actionId: String, val ok: Boolean, val message: String, val command: String, val undoAvailable: Boolean)

private fun reject(kind: ActionKind, title: String, why: String) =
    ProposalInfo(ok = false, title = title, error = why, status = Status.crit)

fun commandFor(kind: ActionKind, p: ActionParams, untilIso: String? = null): String {
    val n = escapeTerminalArg(p.name)
    return when (kind) {
        ActionKind.limit -> buildString {
            val ml = "${Fmt.mbps(p.upBps ?: 0)}/${Fmt.mbps(p.downBps ?: 0)}"
            val comment = "SmartWimbox until ${untilIso ?: "-"} by app"
            if (p.prevQueueExisted) append("/queue simple set [find name=\"${Limits.QUEUE_PREFIX}$n\"] max-limit=$ml comment=\"$comment\"")
            else append("/queue simple add name=${Limits.QUEUE_PREFIX}$n target=${p.ip}/32 max-limit=$ml comment=\"$comment\"")
            if (Limits.MOVE_QUEUE_TO_TOP) append("\n/queue simple move [find name=\"${Limits.QUEUE_PREFIX}$n\"] destination=0")
        }
        ActionKind.remove_limit -> "/queue simple remove [find name=\"${Limits.QUEUE_PREFIX}$n\"]"
        ActionKind.disconnect -> "/ppp active remove [find name=\"$n\"]"
        ActionKind.enable_secret -> "/ppp secret enable [find name=\"$n\"]"
        ActionKind.disable_secret -> "/ppp secret disable [find name=\"$n\"]"
        ActionKind.monitor -> "# Monitor lokal di HP. Tidak ada perubahan di router."
    }
}

/**
 * plan_action: MEMBACA router lalu menyusun usulan. Tidak menulis apa pun (PRD §26.3).
 * Perintah RouterOS disusun di sini dari data router, bukan dari teks model.
 */
class ActionPlanner(
    private val repo: RouterRepository,
    private val routers: RouterDao,
    private val store: ProposalStore,
    private val lastChoice: suspend () -> Triple<Long, Long, Int>,
) {
    suspend fun plan(routerId: String, kind: ActionKind, client: String, limit: String, duration: String): ProposalInfo {
        val r = routers.get(routerId) ?: return reject(kind, "Usulan", "Belum ada router aktif.")
        if (r.readOnly && kind != ActionKind.monitor) return reject(kind, "Usulan", "${r.name} dalam mode hanya baca. Matikan mode itu di tab Router untuk mengubah router.")
        return try {
            when (kind) {
                ActionKind.monitor -> planMonitor(routerId, r.name, duration)
                else -> planClient(routerId, kind, client, limit, duration)
            }
        } catch (e: RouterError) {
            reject(kind, "Usulan", e.userText)
        }
    }

    private suspend fun planMonitor(routerId: String, routerName: String, duration: String): ProposalInfo {
        val min = Units.parseDurationMin(duration.ifBlank { "60" }) ?: return reject(ActionKind.monitor, "Pantau", "Durasi \"$duration\" tidak terbaca. Contoh: 30m, 2h.")
        if (min !in Limits.MIN_DURATION..Limits.MAX_DURATION) return reject(ActionKind.monitor, "Pantau", "Durasi pantau harus 1 menit sampai 24 jam.")
        val p = ActionParams(name = routerName, durationMin = min)
        return store.put(
            Proposal(
                UUID.randomUUID().toString(), routerId, ActionKind.monitor, routerName, p,
                "Pantau $routerName ${Fmt.minutes(min)}", "Tidak ada monitor berjalan",
                "Sampel tiap 30 dtk: CPU, WAN, client aktif, putus-sambung", commandFor(ActionKind.monitor, p),
                "Berjalan di latar dengan notifikasi tetap. Laporan disusun otomatis saat selesai. Hanya membaca router.",
                reversible = true,
            )
        ).toInfo()
    }

    private suspend fun planClient(routerId: String, kind: ActionKind, client: String, limit: String, duration: String): ProposalInfo {
        if (client.isBlank()) return reject(kind, "Usulan", "Nama client belum disebut.")
        val secrets = repo.secrets(routerId)
        val names = secrets.map { it.name }
        val name = when (val res = NameResolver.resolve(client, names)) {
            is NameResolver.Result.Found -> res.name
            is NameResolver.Result.Ambiguous -> return reject(kind, "Usulan", "Ada beberapa client cocok: ${res.candidates.joinToString(", ")}. Sebut nama lengkapnya.")
            is NameResolver.Result.NotFound -> return reject(kind, "Usulan", "Client \"$client\" tidak ditemukan." + if (res.suggestions.isNotEmpty()) " Mungkin: ${res.suggestions.joinToString(", ")}." else "")
        }
        val secret = secrets.first { it.name == name }
        val sessions = repo.ifaceSnapshot(routerId).sessions
        val sess = sessions.firstOrNull { it.session.username == name }?.session
        val queue = repo.queues(routerId, fresh = true).firstOrNull { it.name == Limits.QUEUE_PREFIX + name }
        val profile = repo.profiles(routerId).firstOrNull { it.name == secret.profile }
        val id = UUID.randomUUID().toString()
        return when (kind) {
            ActionKind.limit -> {
                val ip = sess?.remoteAddress ?: return reject(kind, "Batasi $name", "Client $name offline. Limit queue butuh IP aktif.")
                val last = lastChoice()
                val (d, u) = if (limit.isBlank()) last.first to last.second else Units.parseRatePair(limit)
                val down = d ?: return reject(kind, "Batasi $name", "Batas \"$limit\" tidak terbaca. Contoh: 30M atau 30M/10M.")
                val up = u ?: (profile?.rateUpBps?.coerceAtMost(down) ?: down)
                if (down !in Limits.MIN_BPS..Limits.MAX_BPS || up !in Limits.MIN_BPS..Limits.MAX_BPS) return reject(kind, "Batasi $name", "Batas harus antara 64 kbps dan 10 Gbps.")
                val min = if (duration.isBlank()) last.third.takeIf { it > 0 } else Units.parseDurationMin(duration)
                if (duration.isNotBlank() && min == null) return reject(kind, "Batasi $name", "Durasi \"$duration\" tidak terbaca. Contoh: 1h, 30m.")
                if (min != null && min !in Limits.MIN_DURATION..Limits.MAX_DURATION) return reject(kind, "Batasi $name", "Durasi harus 1–1440 menit.")
                val p = ActionParams(
                    name, ip, down, up, min, prevQueueExisted = queue != null,
                    prevDownBps = queue?.maxDownBps, prevUpBps = queue?.maxUpBps, prevTarget = queue?.target, prevComment = queue?.comment,
                )
                val before = queue?.let { "queue ${it.name} · ${Fmt.bps(it.maxDownBps ?: 0)} ↓ / ${Fmt.bps(it.maxUpBps ?: 0)} ↑" }
                    ?: "profile ${secret.profile.ifBlank { "?" }}" + (profile?.rateLimit?.let { " · $it" } ?: " · tanpa rate-limit")
                store.put(
                    Proposal(
                        id, routerId, kind, name, p, "Batasi $name",
                        before, "${Fmt.bps(down)} ↓ / ${Fmt.bps(up)} ↑" + (min?.let { " · ${Fmt.minutes(it)}" } ?: " · sampai dibatalkan"),
                        commandFor(kind, p, min?.let { Fmt.iso(System.currentTimeMillis() + it * 60_000L) }),
                        "Queue ${Limits.QUEUE_PREFIX}$name menarget $ip/32." + (min?.let { " Dihapus otomatis ${Fmt.minutes(it)} lagi." } ?: "") +
                            " Client lain tidak terpengaruh.",
                        reversible = true,
                    )
                ).toInfo()
            }
            ActionKind.remove_limit -> {
                queue ?: return reject(kind, "Hapus batas $name", "Tidak ada queue ${Limits.QUEUE_PREFIX}$name. Client ini tidak sedang dibatasi SmartWimbox.")
                val p = ActionParams(name, prevQueueExisted = true, prevDownBps = queue.maxDownBps, prevUpBps = queue.maxUpBps, prevTarget = queue.target, prevComment = queue.comment)
                store.put(
                    Proposal(
                        id, routerId, kind, name, p, "Hapus batas $name",
                        "queue ${queue.name} · ${Fmt.bps(queue.maxDownBps ?: 0)} ↓", "kembali ke profile ${secret.profile}",
                        commandFor(kind, p), "Kecepatan client kembali mengikuti profile.", reversible = true,
                    )
                ).toInfo()
            }
            ActionKind.disconnect -> {
                sess ?: return reject(kind, "Putus $name", "Client $name sedang tidak online.")
                val p = ActionParams(name, sess.remoteAddress)
                store.put(
                    Proposal(
                        id, routerId, kind, name, p, "Putuskan sesi $name",
                        "online · ${sess.remoteAddress ?: "-"}" + (sess.uptimeSec?.let { " · uptime ${Fmt.uptime(it)}" } ?: ""), "sesi diputus",
                        commandFor(kind, p), "Client akan menyambung ulang sendiri dalam beberapa detik. Tidak bisa dibatalkan.", reversible = false,
                    )
                ).toInfo()
            }
            ActionKind.enable_secret, ActionKind.disable_secret -> {
                val enable = kind == ActionKind.enable_secret
                if (enable && !secret.disabled) return reject(kind, "Aktifkan $name", "Secret $name sudah aktif.")
                if (!enable && secret.disabled) return reject(kind, "Nonaktifkan $name", "Secret $name sudah nonaktif.")
                val p = ActionParams(name, prevDisabled = secret.disabled)
                store.put(
                    Proposal(
                        id, routerId, kind, name, p, if (enable) "Aktifkan secret $name" else "Nonaktifkan secret $name",
                        if (secret.disabled) "disabled=yes" else "disabled=no", if (enable) "disabled=no" else "disabled=yes",
                        commandFor(kind, p),
                        if (enable) "Client bisa login lagi; minta client menyambung ulang." else "Client tidak bisa login. Sesi yang berjalan tidak diputus.",
                        reversible = true,
                    )
                ).toInfo()
            }
            ActionKind.monitor -> error("unreachable")
        }
    }

    /** Usulan undo dari riwayat (tombol Batalkan). Tetap lewat ConfirmSheet (PRD §9.1). */
    suspend fun planUndo(action: ActionEntity, json: Json): ProposalInfo {
        val p = json.decodeFromString(ActionParams.serializer(), action.paramsJson)
        val kind = ActionKind.valueOf(action.type)
        val undoKind = when (kind) {
            ActionKind.limit -> if (p.prevQueueExisted) ActionKind.limit else ActionKind.remove_limit
            ActionKind.remove_limit -> ActionKind.limit
            ActionKind.enable_secret -> ActionKind.disable_secret
            ActionKind.disable_secret -> ActionKind.enable_secret
            else -> return reject(kind, "Batalkan", "Aksi ini tidak bisa dibatalkan.")
        }
        val restore = when (kind) {
            ActionKind.limit -> if (p.prevQueueExisted) p.copy(downBps = p.prevDownBps, upBps = p.prevUpBps, durationMin = null) else p
            ActionKind.remove_limit -> p.copy(ip = p.prevTarget?.substringBefore('/'), downBps = p.prevDownBps, upBps = p.prevUpBps, prevQueueExisted = false, durationMin = null)
            else -> p.copy(prevDisabled = kind == ActionKind.disable_secret)
        }
        return store.put(
            Proposal(
                UUID.randomUUID().toString(), action.routerId, undoKind, p.name, restore, "Batalkan: ${action.type.replace('_', ' ')} ${p.name}",
                "setelah aksi ${Fmt.dayHm(action.executedAt ?: action.createdAt)}", "kondisi sebelum aksi",
                commandFor(undoKind, restore), "Mengembalikan kondisi sebelum aksi.", reversible = false, undoOf = action.id,
            )
        ).toInfo()
    }
}

/**
 * SATU-SATUNYA jalur tulis ke router (PRD §13.1). Dipanggil hanya dari tombol Terapkan di ConfirmSheet
 * dan dari pembatalan terjadwal atas aksi yang sudah dikonfirmasi. Model tidak punya referensi ke kelas ini.
 */
class ActionExecutor(
    private val repo: RouterRepository,
    private val routers: RouterDao,
    private val actions: ActionDao,
    private val store: ProposalStore,
    private val scheduleUndo: (actionId: String, delayMs: Long) -> Unit,
    private val terminal: suspend (routerId: String, command: String) -> String,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Penyesuaian dari ConfirmSheet (batas & durasi bisa diubah user sebelum Terapkan). */
    data class Override(val downBps: Long? = null, val upBps: Long? = null, val durationMin: Int? = null, val clearDuration: Boolean = false)

    fun proposal(id: String): Proposal? = store.get(id)

    suspend fun execute(proposalId: String, ov: Override? = null): Outcome {
        val prop = store.get(proposalId) ?: return Outcome("", false, "Usulan kedaluwarsa (lebih dari 10 menit). Minta usulan baru.", "", false)
        store.remove(proposalId)
        val r = routers.get(prop.routerId) ?: return Outcome("", false, "Router tidak ditemukan.", "", false)
        if (r.readOnly) return Outcome("", false, "${r.name} dalam mode hanya baca. Aksi tulis ditolak.", "", false)
        var p = prop.params
        if (ov != null && prop.kind == ActionKind.limit) {
            p = p.copy(downBps = ov.downBps ?: p.downBps, upBps = ov.upBps ?: p.upBps, durationMin = if (ov.clearDuration) null else ov.durationMin ?: p.durationMin)
        }
        validate(prop.kind, p)?.let { return Outcome("", false, it, "", false) }
        val expiresAt = p.durationMin?.let { System.currentTimeMillis() + it * 60_000L }
        val command = commandFor(prop.kind, p, expiresAt?.let { Fmt.iso(it) })
        val actionId = UUID.randomUUID().toString()
        val base = ActionEntity(
            id = actionId, routerId = prop.routerId, type = prop.kind.name, target = p.name,
            paramsJson = json.encodeToString(ActionParams.serializer(), p), commandPreview = command,
            status = "pending", reversible = prop.reversible && prop.undoOf == null, createdAt = System.currentTimeMillis(),
            expiresAt = expiresAt, undoOf = prop.undoOf,
        )
        actions.insert(base)
        val (status, msg) = try {
            run(prop.routerId, prop.kind, p, expiresAt)
        } catch (e: RouterError) {
            "err" to e.userText
        } finally {
            repo.invalidate(prop.routerId)
        }
        val ok = status == "ok"
        actions.insert(base.copy(status = status, resultMessage = msg, executedAt = System.currentTimeMillis()))
        if (ok && prop.undoOf != null) actions.markUndone(prop.undoOf, System.currentTimeMillis())
        if (ok && expiresAt != null) scheduleUndo(actionId, expiresAt - System.currentTimeMillis())
        return Outcome(actionId, ok, msg, command, ok && base.reversible)
    }

    private fun validate(kind: ActionKind, p: ActionParams): String? {
        if (kind == ActionKind.limit) {
            val d = p.downBps ?: return "Batas download belum diisi."
            val u = p.upBps ?: return "Batas upload belum diisi."
            if (d !in Limits.MIN_BPS..Limits.MAX_BPS || u !in Limits.MIN_BPS..Limits.MAX_BPS) return "Batas harus antara 64 kbps dan 10 Gbps."
            if (!p.prevQueueExisted && p.ip.isNullOrBlank()) return "IP client tidak diketahui."
        }
        p.durationMin?.let { if (it !in Limits.MIN_DURATION..Limits.MAX_DURATION) return "Durasi harus 1–1440 menit." }
        return null
    }

    private fun resultText(r: WriteResult, okText: String): Pair<String, String> = when (r) {
        is WriteResult.Ok -> "ok" to okText
        is WriteResult.Err -> "err" to r.message          // pesan router apa adanya (PRD §24.5)
        WriteResult.Timeout -> "timeout" to "Router tidak menjawab perintah tulis. Periksa hasilnya di Riwayat sebelum mencoba lagi."
    }

    /** Validasi ulang terhadap state router terkini, tulis, verifikasi. Jangan percaya angka dari model (PRD §9.1). */
    private suspend fun run(routerId: String, kind: ActionKind, p: ActionParams, expiresAt: Long?): Pair<String, String> {
        val name = p.name
        when (kind) {
            ActionKind.limit -> {
                val sess = repo.ifaceSnapshot(routerId, 0).sessions.firstOrNull { it.session.username == name }?.session
                val existing = repo.queues(routerId, fresh = true).firstOrNull { it.name == Limits.QUEUE_PREFIX + name }
                val ip = sess?.remoteAddress ?: if (existing == null) return "err" to "Client $name offline. Limit queue butuh IP aktif." else null
                val comment = "SmartWimbox until ${expiresAt?.let { Fmt.iso(it) } ?: "-"} by app"
                val w = repo.pool.use(routerId) { s ->
                    if (existing != null) s.setQueueResult(existing.rowId, QueueInput(upMaxBps = p.upBps, downMaxBps = p.downBps, comment = comment))
                    else s.addQueueResult(QueueInput(name = Limits.QUEUE_PREFIX + name, target = "$ip/32", upMaxBps = p.upBps, downMaxBps = p.downBps, comment = comment))
                }
                if (w !is WriteResult.Ok) return resultText(w, "")
                val after = repo.queues(routerId, fresh = true).firstOrNull { it.name == Limits.QUEUE_PREFIX + name }
                    ?: return "err" to "Router menerima perintah tapi queue ${Limits.QUEUE_PREFIX}$name tidak ditemukan saat diperiksa ulang."
                val verified = after.maxDownBps == p.downBps && after.maxUpBps == p.upBps
                var note = if (verified) "" else " Nilai terbaca ulang ${Fmt.bps(after.maxDownBps ?: 0)} ↓ / ${Fmt.bps(after.maxUpBps ?: 0)} ↑, periksa di WinBox."
                if (Limits.MOVE_QUEUE_TO_TOP) {
                    runCatching { terminal(routerId, "/queue simple move [find name=\"${escapeTerminalArg(Limits.QUEUE_PREFIX + name)}\"] destination=0") }
                        .onFailure { note += " Queue belum dipindah ke urutan teratas; bisa kalah oleh queue dinamis PPP." }
                }
                return "ok" to "$name dibatasi ${Fmt.bps(p.downBps ?: 0)} ↓ / ${Fmt.bps(p.upBps ?: 0)} ↑" +
                    (p.durationMin?.let { " sampai ${Fmt.hm(expiresAt!!)}" } ?: "") + "." + note
            }
            ActionKind.remove_limit -> {
                val q = repo.queues(routerId, fresh = true).firstOrNull { it.name == Limits.QUEUE_PREFIX + name }
                    ?: return "ok" to "Queue ${Limits.QUEUE_PREFIX}$name sudah tidak ada."
                val w = repo.pool.use(routerId) { it.removeQueueResult(q.rowId) }
                if (w !is WriteResult.Ok) return resultText(w, "")
                val still = repo.queues(routerId, fresh = true).any { it.name == Limits.QUEUE_PREFIX + name }
                return if (still) "err" to "Router menerima perintah tapi queue masih ada saat diperiksa ulang." else "ok" to "Batas $name dihapus."
            }
            ActionKind.disconnect -> {
                val active = repo.pppActive(routerId).firstOrNull { it.name == name } ?: return "ok" to "$name sudah tidak online."
                val w = repo.pool.use(routerId) { s -> s.removeRow(WinboxPaths.PPP_ACTIVE, active.rowId)?.toWriteResult() ?: WriteResult.Timeout }
                if (w !is WriteResult.Ok) {
                    // [VERIFIKASI] PRD §9.2: fallback terminal bila REMOVE di /ppp active ditolak.
                    runCatching { terminal(routerId, "/ppp active remove [find name=\"${escapeTerminalArg(name)}\"]") }
                        .getOrElse { return resultText(w, "") }
                }
                return "ok" to "Sesi $name diputus. Client akan menyambung ulang sendiri."
            }
            ActionKind.enable_secret, ActionKind.disable_secret -> {
                val disabled = kind == ActionKind.disable_secret
                val sec = repo.secrets(routerId).firstOrNull { it.name == name } ?: return "err" to "Secret $name tidak ditemukan."
                val w = repo.pool.use(routerId) { it.setPppSecretResult(sec.rowId, PppSecretInput(disabled = disabled)) }
                if (w !is WriteResult.Ok) return resultText(w, "")
                repo.invalidate(routerId)
                val now = repo.secrets(routerId).firstOrNull { it.name == name }
                return if (now?.disabled == disabled) "ok" to "Secret $name ${if (disabled) "dinonaktifkan" else "diaktifkan"}."
                else "err" to "Router menerima perintah tapi status secret tidak berubah saat diperiksa ulang."
            }
            ActionKind.monitor -> return "err" to "Monitor dijalankan oleh MonitorService, bukan ActionExecutor."
        }
    }

    /** Pembatalan otomatis aksi berdurasi (WorkManager atau saat app tersambung). Aksi asal sudah dikonfirmasi. */
    suspend fun autoUndo(actionId: String): Boolean {
        val a = actions.get(actionId) ?: return false
        if (a.undoneAt != null || a.status != "ok") return false
        val p = json.decodeFromString(ActionParams.serializer(), a.paramsJson)
        val (kind, params) = when (ActionKind.valueOf(a.type)) {
            ActionKind.limit -> if (p.prevQueueExisted) ActionKind.limit to p.copy(downBps = p.prevDownBps, upBps = p.prevUpBps, durationMin = null) else ActionKind.remove_limit to p
            else -> return false
        }
        val (status, msg) = try { run(a.routerId, kind, params, null) } catch (e: RouterError) { "err" to e.userText }
        val now = System.currentTimeMillis()
        actions.insert(
            ActionEntity(
                UUID.randomUUID().toString(), a.routerId, kind.name, p.name, json.encodeToString(ActionParams.serializer(), params),
                commandFor(kind, params), status, "Otomatis: batas waktu habis. $msg", false, now, now, null, a.id,
            )
        )
        if (status == "ok") actions.markUndone(a.id, now)
        return status == "ok"
    }

    /** Jalankan pembatalan yang terlewat (HP mati/tak terjangkau saat jadwal) ketika app tersambung lagi (PRD §9.3). */
    suspend fun catchUpExpired(routerId: String) {
        actions.expired(routerId, System.currentTimeMillis()).forEach { autoUndo(it.id) }
    }
}
