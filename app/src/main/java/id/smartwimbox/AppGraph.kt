package id.smartwimbox

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import id.smartwimbox.data.db.AppDb
import id.smartwimbox.data.db.RouterEntity
import id.smartwimbox.data.llm.LlmFactory
import id.smartwimbox.data.prefs.Prefs
import id.smartwimbox.data.router.RouterCreds
import id.smartwimbox.data.router.RouterRepository
import id.smartwimbox.data.router.SessionPool
import id.smartwimbox.data.secure.CredentialStore
import id.smartwimbox.domain.SecretFilter
import id.smartwimbox.domain.actions.ActionExecutor
import id.smartwimbox.domain.actions.ActionPlanner
import id.smartwimbox.domain.actions.ProposalStore
import id.smartwimbox.domain.chat.ChatOrchestrator
import id.smartwimbox.domain.monitor.MonitorEngine
import id.smartwimbox.domain.tools.RouterTools
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.TimeUnit

/** Service locator sederhana (tanpa DI framework supaya startup ringan, PRD §22.1). */
class AppGraph(val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
    val db: AppDb by lazy { AppDb.build(context) }

    /**
     * Bagian 3: mode riwayat chat. "save" = Room (disk); "session" (hapus saat app ditutup) dan "off" (jangan simpan)
     * = DB chat di memori yang hilang bersama proses. Diisi dari Prefs oleh App.onCreate.
     */
    val chatMode = kotlinx.coroutines.flow.MutableStateFlow("save")
    /** Bagian 4: tab/entitas asal pertanyaan berikutnya (diisi UI, dibaca ContextBuilder). */
    @Volatile var focus: id.smartwimbox.domain.chat.ContextBuilder.Focus? = null
    private val memDb: AppDb by lazy { AppDb.memory(context) }
    fun chatDao(mode: String = chatMode.value): id.smartwimbox.data.db.ChatDao = if (mode == "save") db.chat() else memDb.chat()
    /** ADR-021: satu permintaan agent sekaligus, jeda setelah 429, latar tidak bersamaan dengan chat. */
    val gate = id.smartwimbox.data.llm.LlmGate()
    val compactor by lazy { id.smartwimbox.domain.chat.ChatCompactor({ chatDao() }, secretFilter) { if (gate.canBackground()) llmClient() else null } }
    /** Agent inti (ADR-019). */
    val agentTools by lazy { id.smartwimbox.domain.agent.AgentTools(this) }
    /** ADR-022: pemanggilan ping/DNS/blokir identik digabung; hasil agent diserahkan ke kartu live. */
    val shared by lazy { id.smartwimbox.domain.agent.SharedCalls(scope) }
    val net by lazy { id.smartwimbox.domain.tools.NetTools(this) }

    init {
        // ADR-021: log tiap permintaan LLM (asal, provider, model, kode HTTP, Retry-After, header batas laju).
        id.smartwimbox.data.llm.LlmMonitor.listener = { r ->
            if (r.httpCode == 429) gate.onRateLimited(r.retryAfterSec)
            android.util.Log.i("SW_LLM", "${r.origin}#${r.round} ${r.provider}/${r.model} http=${r.httpCode} ms=${r.ms} chars=${r.promptChars} tools=${r.tools} ra=${r.retryAfterSec} ${r.rateHeaders} ${r.error}")
            scope.launch {
                runCatching {
                    db.llmRequests().insert(id.smartwimbox.data.db.LlmRequestEntity(0, r.at, r.origin, r.round, r.provider, r.model, r.httpCode, r.retryAfterSec, r.rateHeaders, r.error, r.ms, r.promptChars, r.tools))
                }
            }
        }
    }
    val prefs by lazy { Prefs(context) }
    val credStore by lazy { CredentialStore(context) }
    val secretFilter by lazy { SecretFilter { credStore.allSecrets() } }

    /**
     * Sandi router yang TIDAK diingat (Bagian 1, "Ingat sandi" mati): hanya di memori proses ini, hilang saat
     * app ditutup atau pengguna keluar dari router. Tidak pernah ke Room, log, atau LLM.
     */
    val sessionPasswords = java.util.concurrent.ConcurrentHashMap<String, String>()

    suspend fun creds(routerId: String): RouterCreds? {
        val r = db.routers().get(routerId) ?: return null
        val pass = sessionPasswords[routerId] ?: (if (r.rememberPassword) credStore.routerPassword(routerId) else null) ?: return null
        return RouterCreds(r.id, r.name, r.host, r.port, r.username, pass)
    }

    val pool: SessionPool by lazy {
        SessionPool(scope, ::creds, onConnected = { id, info ->
            scope.launch {
                runCatching {
                    val sys = repo.systemInfo(id)
                    db.routers().saveConnect(id, System.currentTimeMillis(), sys.version, sys.board, sys.identity, info.mode, info.latencyMs)
                }
                // Pembatalan terjadwal yang terlewat saat HP/router tak terjangkau (PRD §9.3).
                runCatching { executor.catchUpExpired(id) }
            }
        })
    }
    val repo by lazy { RouterRepository(pool, ::creds).also { it.gateway = gateway } }
    /** ADR-023: tiga jalur per router (baca, push, alat). */
    val gateway by lazy {
        id.smartwimbox.data.router.RouterGateway(scope, pool, ::creds).also { gw ->
            // Sesi baca gagal lalu hangat lagi = koneksi ke router sempat putus: sambung ulang jalur push juga.
            scope.launch {
                val failed = HashSet<String>()
                pool.states.collect { m ->
                    m.forEach { (rid, st) ->
                        when (st.phase) {
                            id.smartwimbox.data.router.ConnPhase.Failed -> failed += rid
                            id.smartwimbox.data.router.ConnPhase.Warm -> if (failed.remove(rid)) gw.resync(rid)
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
    /** ADR-023: snapshot ringkas per router (memori + Room), dipakai Pantau, konteks agent, dan tool. */
    val snapshots by lazy { id.smartwimbox.domain.snapshot.SnapshotStore(this) }
    val proposals = ProposalStore()
    val planner by lazy {
        ActionPlanner(repo, db.routers(), proposals) {
            val l = prefs.lastAction()
            Triple(l.downMbps * 1_000_000L, l.upMbps * 1_000_000L, l.durationMin)
        }
    }
    val executor by lazy {
        ActionExecutor(repo, db.routers(), db.actions(), proposals, ::scheduleUndo) { id, cmd -> repo.terminal(id, cmd) }
    }
    val monitorEngine by lazy { MonitorEngine(db.monitor(), db.metrics(), json) }
    /** Router aktif (diisi AppViewModel). Dipakai cache hasil tool tanpa menyentuh Room di main thread. */
    @Volatile var activeRouterId: String? = null
    val toolCache by lazy { id.smartwimbox.domain.tools.ToolResultCache(db.toolCache(), scope) }
    /** Bagian 2: poller bersama per (router, sumber); berhenti saat tak terlihat, di latar, atau layar mati. */
    val hub by lazy { id.smartwimbox.domain.datahub.DataHub(scope) }
    val tools by lazy { RouterTools(this) }
    /** Trafik live 60 dtk per router (kartu Trafik terbesar). */
    val trafficLive by lazy { id.smartwimbox.domain.live.TrafficLive() }
    /** Ping live ke target tersimpan; ping dari router lewat terminal Wimb0x (docs/DECISIONS.md D-PING). */
    val pingLive by lazy {
        id.smartwimbox.domain.live.PingLive(
            db.pingTargets(),
            pingOnce = { rid, t -> repo.ping(rid, t, 3, 200, id.smartwimbox.domain.live.PingLive.PER_TARGET_TIMEOUT_MS) },
            saveSamples = { db.metrics().insertAll(it) },
        )
    }
    val reports by lazy { id.smartwimbox.domain.report.ReportService(this) }
    val history by lazy { id.smartwimbox.domain.report.HistoryRepo(this) }

    /** Host endpoint yang diizinkan untuk OkHttp (hanya yang diisi user). */
    @Volatile var llmHost: String? = null
    val http by lazy { LlmFactory.http { llmHost } }
    val chat by lazy { ChatOrchestrator(this) }
    /** Bagian 6: sandi dari kalimat bebas → {{PWn}} sebelum ke model/Room; nilai asli hanya di memori proses ini. */
    val passwords = id.smartwimbox.domain.crud.PasswordVault()
    /** Bagian 6: CRUD dengan jaring pengaman. */
    val crud by lazy { id.smartwimbox.domain.crud.CrudExecutor(this) }
    /** Bagian 10: Mode Script. */
    val scripts by lazy { id.smartwimbox.domain.script.ScriptExecutor(this) }

    suspend fun activeRouter(): RouterEntity? {
        val id = prefs.activeRouterId.first() ?: return db.routers().all().firstOrNull()
        return db.routers().get(id) ?: db.routers().all().firstOrNull()
    }

    suspend fun llmClient(): id.smartwimbox.data.llm.LlmClient? {
        val m = prefs.modelNow()
        if (!m.configured) return null
        llmHost = m.endpoint.toHttpUrlOrNull()?.host
        return LlmFactory.create(http, m.protocol, m.endpoint, credStore.apiKey(), m.model)
    }

    fun scheduleUndo(actionId: String, delayMs: Long) {
        val req = OneTimeWorkRequestBuilder<UndoWorker>()
            .setInitialDelay(delayMs.coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("actionId" to actionId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("undo-$actionId", ExistingWorkPolicy.REPLACE, req)
    }

    /**
     * Bagian 2: di latar belakang TIDAK ada pembacaan router kecuali Monitoring aktif (MonitorService).
     * Pengumpulan berkala 30 menit (CollectWorker) karena itu dimatikan dan jadwal lama dibatalkan (ADR-011).
     */
    fun schedulePeriodic() {
        WorkManager.getInstance(context).cancelUniqueWork("collect")
    }
}

/** Pembatalan otomatis batas berdurasi. Aksi asal sudah dikonfirmasi user di ConfirmSheet. */
class UndoWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val g = (applicationContext as App).graph
        val id = inputData.getString("actionId") ?: return Result.failure()
        val a = g.db.actions().get(id) ?: return Result.success()
        if (a.undoneAt != null || a.status != "ok") return Result.success()
        return if (g.executor.autoUndo(id)) Result.success() else if (runAttemptCount < 5) Result.retry() else Result.failure()
    }
}

/**
 * Pengumpulan berkala (30 mnt) untuk Brief dan tren: overview + log router aktif & favorit; pangkas data lama.
 * Hanya membaca router.
 */
class CollectWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val g = (applicationContext as App).graph
        val now = System.currentTimeMillis()
        val ids = (listOfNotNull(g.activeRouter()?.id) + g.db.routers().all().filter { it.favorite }.map { it.id }).distinct().take(3)
        for (id in ids) {
            val ov = runCatching { g.tools.overview(id) }.getOrNull()
            runCatching { g.tools.storeLogs(id, g.repo.logs(id)) }
            runCatching { Alerts.check(g, id, ov) }
            runCatching { g.executor.catchUpExpired(id) }
            runCatching { g.db.logs().trim(id, 20_000) }
        }
        g.db.metrics().prune(now - 7 * 86_400_000L)
        g.db.logs().prune(now - 7 * 86_400_000L)
        g.db.monitor().pruneSamples(now - 30 * 86_400_000L)
        return Result.success()
    }
}

/**
 * Notifikasi hanya untuk kondisi kritis (PRD §24.1): router tak terjangkau, CPU ≥ 90%, WAN down,
 * lonjakan gagal login. Jam tenang dihormati; satu notifikasi per jenis per router per jam.
 * Catatan: dicek tiap 30 menit oleh WorkManager, jadi "> 5 menit" dihampiri dengan "terlihat saat cek".
 */
object Alerts {
    suspend fun check(g: AppGraph, routerId: String, ov: id.smartwimbox.ui.components.RouterOverview?) {
        val r = g.db.routers().get(routerId) ?: return
        val p = g.prefs.appPrefs.first()
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val quiet = if (p.quietStart > p.quietEnd) hour >= p.quietStart || hour < p.quietEnd else hour in p.quietStart until p.quietEnd
        if (quiet) return
        val items = mutableListOf<Pair<String, String>>()
        if (ov == null || ov.error.isNotBlank()) {
            if (r.lastSeenAt == null || System.currentTimeMillis() - (r.lastSeenAt) > 5 * 60_000L) items += "down" to tr(R.string.s_tidak_bisa_dihubungi_97d04, r.name)
        } else {
            ov.facts.firstOrNull { it.label == "CPU" }?.value?.removeSuffix("%")?.toIntOrNull()?.let { if (it >= 90) items += "cpu" to "${r.name}: CPU $it%." }
            if (ov.facts.any { it.label.startsWith("WAN") && it.status == id.smartwimbox.ui.theme.Status.crit }) items += "wan" to "${r.name}: WAN down."
        }
        val since = System.currentTimeMillis() - 30 * 60_000L
        val rows = g.db.logs().since(routerId, since).map { id.smartwimbox.domain.logs.LogRow(it.time, it.topics, it.message) }
        id.smartwimbox.domain.logs.LogAnalyzer.findings(rows).firstOrNull { it.pattern == "brute_force" }?.let { items += "brute" to "${r.name}: ${it.summary}" }
        if (items.isEmpty()) return
        val sp = g.context.getSharedPreferences("alerts", Context.MODE_PRIVATE)
        val nm = g.context.getSystemService(android.app.NotificationManager::class.java)
        for ((kind, text) in items) {
            val key = "$routerId:$kind"
            if (System.currentTimeMillis() - sp.getLong(key, 0) < 3_600_000L) continue
            sp.edit().putLong(key, System.currentTimeMillis()).apply()
            val open = android.app.PendingIntent.getActivity(
                g.context, key.hashCode(),
                android.content.Intent(g.context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "pantau"),
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = androidx.core.app.NotificationCompat.Builder(g.context, id.smartwimbox.service.MonitorService.CH_ALERT)
                .setSmallIcon(R.drawable.ic_stat).setContentTitle("SmartWimbox").setContentText(text)
                .setContentIntent(open).setAutoCancel(true).addAction(0, "Buka", open).build()
            runCatching { nm.notify(key.hashCode(), n) }
        }
    }
}
