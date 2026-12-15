package id.smartwimbox.ui

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import kotlinx.serialization.builtins.serializer
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import id.smartwimbox.App
import id.smartwimbox.data.db.ActionEntity
import id.smartwimbox.data.db.DashboardEntity
import id.smartwimbox.data.db.MonitorRunEntity
import id.smartwimbox.data.db.RouterEntity
import id.smartwimbox.data.prefs.AppPrefs
import id.smartwimbox.data.prefs.LastActionChoice
import id.smartwimbox.data.prefs.ModelProfile
import id.smartwimbox.data.router.ConnState
import id.smartwimbox.domain.Fmt
import id.smartwimbox.domain.LocalScreens
import id.smartwimbox.domain.actions.ActionExecutor
import id.smartwimbox.domain.actions.Limits
import id.smartwimbox.domain.actions.Outcome
import id.smartwimbox.domain.actions.Proposal
import id.smartwimbox.service.MonitorService
import id.smartwimbox.ui.components.ActionKind
import id.smartwimbox.ui.components.RowAction
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

enum class Tab(private val labelSrc: Any, val icon: id.smartwimbox.ui.components.SwIcon) {
    Pantau(R.string.s_pantau_b74f5, id.smartwimbox.ui.components.SwIcon.pantau),
    Tanya(R.string.s_tanya_323ab, id.smartwimbox.ui.components.SwIcon.tanya),
    Riwayat(R.string.s_riwayat_bdeac, id.smartwimbox.ui.components.SwIcon.riwayat),
    Router(R.string.s_router_6dcf1, id.smartwimbox.ui.components.SwIcon.router),
;
    val label: String get() = id.smartwimbox.i18n.L10n.text(labelSrc)
}

/** Isi ConfirmSheet: usulan dari app + nilai yang bisa diubah user (limit & durasi). */
data class ConfirmUi(
    val proposal: Proposal,
    val downMbps: String = "",
    val upMbps: String = "",
    val durationMin: Int? = null,
    val running: Boolean = false,
    val error: String? = null,
    /** Monitoring aktif: metrik terpilih (Bagian 2.6). */
    val metrics: Set<String> = id.smartwimbox.domain.monitor.MonitorMetrics.DEFAULT,
    /** Monitoring: durasi null = sampai dihentikan. */
    val untilStopped: Boolean = false,
)

/** Layar tingkat atas (Bagian 1). Null = sedang memutuskan (frame pertama, < 100 ms). */
enum class Screen { Locked, Login, Main }

/** Progres login satu router: [step] 0 TCP, 1 login, 2 baca info, 3 selesai. */
data class LoginUi(
    val routerId: String,
    val step: Int = 0,
    val error: String? = null,
    val needPassword: Boolean = false,
    val note: String? = null,
    val running: Boolean = false,
)

/** Permintaan biometrik/PIN perangkat (kunci app dan Terapkan). Dijawab AppShell lewat DeviceAuth. */
data class AuthRequest(val title: String, val subtitle: String?, val onResult: (DeviceAuthResult) -> Unit, val id: Long = System.nanoTime())
enum class DeviceAuthResult { Ok, Failed, NotSecure }

data class Toast(
    val text: String, val ok: Boolean = true, val undoActionId: String? = null, val undoRouter: RouterEntity? = null,
    /** Urungkan umum (Bersihkan chat, hapus percakapan, sembunyikan chip). */
    val undoLabel: String? = null, val undo: (() -> Unit)? = null, val durationMs: Long? = null,
    val id: Long = System.nanoTime(),
)

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(app: Application) : AndroidViewModel(app) {
    companion object { const val PAGE = 20 }
    val g = (app as App).graph
    private val started = SharingStarted.WhileSubscribed(5_000)

    val routers: StateFlow<List<RouterEntity>> = g.db.routers().observeAll().stateIn(viewModelScope, started, emptyList())
    private val activeId = g.prefs.activeRouterId.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val active: StateFlow<RouterEntity?> = combine(routers, activeId) { list, id -> list.firstOrNull { it.id == id } ?: list.firstOrNull() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val conn: StateFlow<Map<String, ConnState>> = g.pool.states
    val prefs: StateFlow<AppPrefs> = g.prefs.appPrefs.stateIn(viewModelScope, SharingStarted.Eagerly, AppPrefs())
    val model: StateFlow<ModelProfile> = g.prefs.model.stateIn(viewModelScope, SharingStarted.Eagerly, ModelProfile())
    val onboarded = g.prefs.onboarded.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val tab = MutableStateFlow(Tab.Pantau)
    val screen = MutableStateFlow<Screen?>(null)
    val login = MutableStateFlow<LoginUi?>(null)
    val authRequest = MutableStateFlow<AuthRequest?>(null)
    private var loginJob: kotlinx.coroutines.Job? = null
    val confirm = MutableStateFlow<ConfirmUi?>(null)
    val toast = MutableStateFlow<Toast?>(null)
    val pickerOpen = MutableStateFlow(false)
    /** Lembar Atur target ping (Prompt C). */
    val pingTargetsOpen = MutableStateFlow(false)
    /** Isi kolom tanya tanpa mengirim (chip "Cari dengan kata lain"). */
    val prefill = MutableStateFlow<String?>(null)
    /** Naik setiap "Coba lagi" di kartu Pantau: PantauScreen membuat ulang dashboard. */
    val pantauRetry = MutableStateFlow(0)
    val threadId = MutableStateFlow<String?>(null)
    val pinSuggestion = MutableStateFlow<String?>(null)
    /** Cache tampilan Riwayat per (router, jam rentang): kembali ke tab langsung terisi. Main thread saja. */
    val rangeCache = HashMap<Pair<String, Int>, id.smartwimbox.domain.report.RangeSummary>()
    val patternCache = HashMap<Pair<String, Int>, List<id.smartwimbox.domain.report.LogPattern>>()
    /** Lembar Unduh/Bagikan laporan yang sedang terbuka. */
    val export = MutableStateFlow<id.smartwimbox.ui.report.ExportRequest?>(null)
    val streaming = g.chat.streaming
    /** Sesi OpenUI yang dipertahankan antar-tab (dashboard + pesan terakhir). Hanya main thread. */
    val kept = KeptViews(max = 16)
    /** Router yang cache hasil tool-nya sudah dimuat dari Room (Pantau menunggu ini supaya frame pertama berisi angka). */
    val cacheReadyFor = MutableStateFlow<String?>(null)

    /** Tab Tanya memuat [PAGE] pesan terakhir; scroll ke atas menambah satu halaman. */
    val messageLimit = MutableStateFlow(PAGE)
    val messages = combine(threadId, messageLimit, g.chatMode) { id, n, m -> Triple(id, n, m) }
        .flatMapLatest { (id, n, m) -> if (id == null) flowOf(emptyList()) else g.chatDao(m).lastMessages(id, n) }
        .stateIn(viewModelScope, started, emptyList())
    val messageCount = combine(threadId, g.chatMode) { id, m -> id to m }
        .flatMapLatest { (id, m) -> if (id == null) flowOf(0) else g.chatDao(m).countMessages(id) }
        .stateIn(viewModelScope, started, 0)
    /** Thread aktif (ringkasan untuk penanda "Pesan sebelumnya diringkas untuk AI"). */
    val thread = combine(threadId, g.chatMode) { id, m -> id to m }
        .flatMapLatest { (id, m) -> if (id == null) flowOf(null) else g.chatDao(m).observeThread(id) }
        .stateIn(viewModelScope, started, null)
    fun loadOlder() { messageLimit.value += PAGE }
    val threads = combine(active, g.chatMode) { r, m -> r to m }
        .flatMapLatest { (r, m) -> if (r == null) flowOf(emptyList()) else g.chatDao(m).threads(r.id) }
        .stateIn(viewModelScope, started, emptyList())
    val dashboards: StateFlow<List<DashboardEntity>> = active.flatMapLatest { r -> if (r == null) emptyFlow() else g.db.dashboards().observe(r.id) }
        .stateIn(viewModelScope, started, emptyList())
    val actions: StateFlow<List<ActionEntity>> = g.db.actions().observeAll().stateIn(viewModelScope, started, emptyList())
    val runs: StateFlow<List<MonitorRunEntity>> = g.db.monitor().observeAll().stateIn(viewModelScope, started, emptyList())

    init {
        viewModelScope.launch {
            active.collect { r ->
                g.activeRouterId = r?.id
                if (r != null) {
                    withContext(Dispatchers.IO) { g.toolCache.preload(r.id) }
                    cacheReadyFor.value = r.id
                    ensureDefaultDashboard(r)
                    // Layar Login tampil dulu: sesi hanya dihangatkan setelah pengguna masuk (atau masuk otomatis).
                    if (screen.value == Screen.Main) { g.gateway.prewarm(r.id); g.snapshots.start(r.id) }
                    threadId.value = g.chatDao().latestThread(r.id)?.id
                }
            }
        }
        viewModelScope.launch {
            val p = g.prefs.now()
            Tab.entries.firstOrNull { it.name.equals(p.startTab, true) }?.let { tab.value = it }
            if (p.appLock) screen.value = Screen.Locked else decideStart()
        }
    }

    // ---------------- Bagian 1: kunci app, login, keluar ----------------

    /** Masuk otomatis ke router terakhir (Pantau dari cache, sambung di latar) atau layar Login. */
    private suspend fun decideStart() {
        val t0 = System.nanoTime()
        val p = g.prefs.now()
        val list = withContext(Dispatchers.IO) { g.db.routers().all() }
        val last = g.prefs.activeRouterId.first()
        val target = id.smartwimbox.domain.login.LoginLogic.autoLoginTarget(p.autoLogin, p.loggedOut, last, list)
        if (target != null && (target.rememberPassword || g.sessionPasswords.containsKey(target.id))) {
            screen.value = Screen.Main
            g.gateway.prewarm(target.id); g.snapshots.start(target.id)
            if (!target.readOnly) viewModelScope.launch { delay(3_000); checkSchedules(target.id) }
        } else {
            screen.value = Screen.Login
            // Agent inti §1: hangatkan koneksi router terakhir sambil di Login (tanpa pindah layar) → 1 ketukan cepat.
            list.firstOrNull { it.id == last }?.takeIf { !p.loggedOut && (it.rememberPassword || g.sessionPasswords.containsKey(it.id)) }?.let { g.pool.warm(it.id) }
        }
        lastRouterId.value = last
        id.smartwimbox.data.router.RouterPerf.record("start_decide:${screen.value?.name?.lowercase()}", (System.nanoTime() - t0) / 1e6)
    }

    /** Dipanggil AppShell setelah biometrik/PIN berhasil di layar terkunci. */
    fun unlocked() { viewModelScope.launch { decideStart() } }

    /** Minta biometrik/PIN perangkat; hasil lewat [onResult] di main thread. */
    fun requestAuth(title: String, subtitle: String? = null, onResult: (DeviceAuthResult) -> Unit) {
        authRequest.value = AuthRequest(title, subtitle, onResult)
    }

    suspend fun auth(title: String, subtitle: String? = null): DeviceAuthResult =
        kotlinx.coroutines.suspendCancellableCoroutine { cont -> requestAuth(title, subtitle) { r -> if (cont.isActive) cont.resumeWith(Result.success(r)) } }

    fun openLogin() { screen.value = Screen.Login }
    /** Router terakhir: paling atas dan disorot di layar Login. */
    val lastRouterId = MutableStateFlow<String?>(null)

    /**
     * Masuk ke router [r] (layar Login dan pemilih router). Sesi hangat dipakai ulang (< 300 ms). Router lama:
     * poller dihentikan. [password] diisi dari dialog bila sandi tidak diingat.
     */
    fun loginTo(r: RouterEntity, password: String? = null) {
        loginJob?.cancel()
        loginJob = viewModelScope.launch {
            val t0 = System.nanoTime()
            if (password != null) {
                if (r.rememberPassword) withContext(Dispatchers.IO) { g.credStore.setRouterPassword(r.id, password) }
                else g.sessionPasswords[r.id] = password
            }
            val hasPass = g.sessionPasswords.containsKey(r.id) ||
                (r.rememberPassword && withContext(Dispatchers.IO) { g.credStore.routerPassword(r.id) } != null)
            if (!hasPass && !g.pool.isWarm(r.id)) { login.value = LoginUi(r.id, needPassword = true); return@launch }
            login.value = LoginUi(r.id, running = true)
            try {
                val info = g.pool.login(r.id) { step -> login.value = login.value?.takeIf { it.routerId == r.id }?.copy(step = step) }
                val old = active.value?.id
                if (old != null && old != r.id) stopRouterPollers(old)
                g.prefs.setActiveRouter(r.id)
                g.prefs.setLoggedOut(false)
                id.smartwimbox.data.router.RouterPerf.record("login_ui", (System.nanoTime() - t0) / 1e6)
                login.value = null
                pickerOpen.value = false
                screen.value = Screen.Main
                g.gateway.prewarm(r.id); g.snapshots.start(r.id)
                if (!r.readOnly) viewModelScope.launch { delay(3_000); checkSchedules(r.id) }
                id.smartwimbox.domain.login.LoginLogic.modeNote(info?.mode ?: g.pool.state(r.id).mode)?.let { toast.value = Toast("${r.name}: $it (login lebih lambat).") }
            } catch (e: kotlinx.coroutines.CancellationException) {
                login.value = null
                throw e
            } catch (e: Exception) {
                val err = id.smartwimbox.data.router.RouterError.from(e)
                // Sandi ditolak dan sandi tidak diingat: buang dari memori supaya diminta lagi.
                if (err.kind == id.smartwimbox.data.router.RouterError.Kind.Auth) g.sessionPasswords.remove(r.id)
                login.value = LoginUi(r.id, step = login.value?.step ?: 0, error = id.smartwimbox.domain.login.LoginLogic.errorText(err, r.port),
                    needPassword = err.kind == id.smartwimbox.data.router.RouterError.Kind.Auth && !r.rememberPassword)
            }
        }
    }

    fun cancelLogin() { loginJob?.cancel(); login.value = null }

    /** Keluar dari router (tab Router): tutup sesi, hentikan polling, kembali ke Login. */
    fun logout() {
        val r = active.value ?: run { screen.value = Screen.Login; return }
        viewModelScope.launch {
            stopRouterPollers(r.id)
            g.pool.close(r.id)
            g.sessionPasswords.remove(r.id)
            g.prefs.setLoggedOut(true)
            kept.clear()
            screen.value = Screen.Login
        }
    }

    /** Hentikan semua poller milik router (pindah router / keluar). DataHub ditambah di Bagian 2. */
    private fun stopRouterPollers(routerId: String) {
        g.hub.stopRouter(routerId)
        g.gateway.stop(routerId)
        g.snapshots.stop(routerId)
    }

    fun toggleFavorite(r: RouterEntity) { viewModelScope.launch { g.db.routers().setFavorite(r.id, !r.favorite) } }
    fun setAutoLogin(v: Boolean) = viewModelScope.launch { g.prefs.setAutoLogin(v) }
    fun setAppLock(v: Boolean) {
        if (!v) { viewModelScope.launch { g.prefs.setAppLock(false) }; return }
        // Nyalakan hanya setelah verifikasi berhasil (membuktikan perangkat punya kunci).
        requestAuth(tr(R.string.s_nyalakan_kunci_app_1b0e2), tr(R.string.s_verifikasi_dengan_biometrik_atau_pin_788ee)) { res ->
            when (res) {
                DeviceAuthResult.Ok -> viewModelScope.launch { g.prefs.setAppLock(true) }
                DeviceAuthResult.NotSecure -> toast.value = Toast(tr(R.string.s_perangkat_belum_punya_pin_sidik_b9339), false)
                DeviceAuthResult.Failed -> {}
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        kept.clear()
        // "Sejak terakhir kamu buka" dihitung dari waktu ini (PRD §24.1).
        active.value?.let { r -> g.scope.launch { g.db.routers().setOpened(r.id, System.currentTimeMillis()) } }
    }

    fun markOpened() {
        // Pemilih file / lembar bagikan laporan menghentikan activity, tapi user belum benar-benar pergi.
        if (export.value != null) return
        active.value?.let { r -> g.scope.launch { g.db.routers().setOpened(r.id, System.currentTimeMillis()) } }
    }

    private suspend fun ensureDefaultDashboard(r: RouterEntity) {
        val now = System.currentTimeMillis()
        if (g.db.dashboards().count(r.id) == 0) {
            g.db.dashboards().upsert(DashboardEntity(UUID.randomUUID().toString(), r.id, tr(R.string.s_ringkasan_d28fe), LocalScreens.defaultDashboard(), isDefault = true, createdAt = now, updatedAt = now))
            return
        }
        // Dashboard bawaan versi lama (vonis + pemakaian teratas) diganti sekali ke tata letak Pantau V4.
        // Source lama disimpan di previousSource, jadi tombol "Kembalikan" tetap bisa memulihkannya.
        g.db.dashboards().list(r.id).filter { it.isDefault && !it.source.contains(LocalScreens.DEFAULT_MARK) }.forEach { d ->
            g.db.dashboards().upsert(d.copy(source = LocalScreens.defaultDashboard(), previousSource = d.source, stateJson = null, updatedAt = now))
        }
    }

    // ---------------- Pantau V4: trafik, ping, coba lagi ----------------

    fun selectIface(name: String?) {
        val r = active.value ?: return
        g.trafficLive.lock(r.id, name)
        toast.value = Toast(if (name == null) tr(R.string.s_trafik_kembali_otomatis_d7c98) else tr(R.string.s_trafik_dikunci_ke_cf12c, name), true)
    }

    fun pingNow() {
        val r = active.value ?: return
        g.scope.launch { runCatching { g.pingLive.tick(r.id, force = true) } ; pantauRetry.value++ }
    }

    fun retryRouter() {
        val r = active.value ?: return
        g.repo.invalidate(r.id)
        pantauRetry.value++
    }

    fun warmClients() {
        val r = active.value ?: return
        g.scope.launch { runCatching { g.repo.secrets(r.id, 45_000) } }
    }

    /** Password secret dibaca saat diminta; hasil hanya ke callback UI (tidak disimpan, tidak dicatat). */
    fun revealSecret(name: String, onResult: (String?) -> Unit) {
        val r = active.value ?: return onResult(null)
        viewModelScope.launch {
            val p = withContext(Dispatchers.IO) { runCatching { g.repo.secretPassword(r.id, name) }.getOrNull() }
            onResult(p?.takeIf { it.isNotEmpty() })
        }
    }

    suspend fun pingTargets(): List<String> = g.pingLive.targets(active.value?.id ?: return emptyList())
    suspend fun addPingTarget(raw: String): String? = active.value?.let { g.pingLive.add(it.id, raw) } ?: tr(R.string.s_belum_ada_router_acb9f)
    suspend fun removePingTarget(host: String): String? = active.value?.let { g.pingLive.remove(it.id, host) } ?: tr(R.string.s_belum_ada_router_acb9f)

    // ---------------- Router ----------------

    /** Pilih router dari pemilih/daftar = masuk ke router itu (Bagian 1). */
    fun setActive(id: String) {
        val r = routers.value.firstOrNull { it.id == id } ?: return
        loginTo(r)
    }

    fun deleteRouter(r: RouterEntity) {
        viewModelScope.launch {
            g.db.routers().delete(r.id)
            g.pool.close(r.id)
            toast.value = Toast("${r.name} dihapus.", undoRouter = r)
            // Kredensial dihapus setelah jendela Batalkan lewat.
            delay(5_500)
            if (g.db.routers().get(r.id) == null) withContext(Dispatchers.IO) { g.credStore.setRouterPassword(r.id, null) }
        }
    }

    fun restoreRouter(r: RouterEntity) {
        viewModelScope.launch { g.db.routers().upsert(r); toast.value = null }
    }

    fun setReadOnly(r: RouterEntity, v: Boolean) {
        viewModelScope.launch { g.db.routers().upsert(r.copy(readOnly = v)) }
    }

    // ---------------- Chat ----------------

    init { viewModelScope.launch { threadId.collect { messageLimit.value = PAGE } } }

    fun newThread() { g.chat.cancel(); threadId.value = null; g.focus = null }

    // ---------------- Bagian 3: Bersihkan, Riwayat, mode ----------------

    /** Cadangan untuk Urungkan (5 dtk) setelah Bersihkan / hapus percakapan. Hanya di memori. */
    private var undoChat: Pair<List<id.smartwimbox.data.db.ChatThreadEntity>, List<id.smartwimbox.data.db.ChatMessageEntity>>? = null

    /** Bersihkan: hentikan jawaban, kosongkan percakapan aktif. Urungkan 5 dtk. */
    fun clearThread() {
        val id = threadId.value ?: return
        g.chat.cancel()
        deleteThreads(listOf(id), tr(R.string.s_percakapan_dibersihkan_bc01f))
        threadId.value = null
    }

    fun deleteThread(id: String) = deleteThreads(listOf(id), tr(R.string.s_percakapan_dihapus_91ba1)).also { if (threadId.value == id) threadId.value = null }

    fun deleteAllThreads() {
        val r = active.value ?: return
        g.chat.cancel()
        viewModelScope.launch {
            val ids = g.chatDao().threadsOnce(r.id).map { it.id }
            deleteThreads(ids, tr(R.string.s_percakapan_dihapus_bb3df, ids.size))
            threadId.value = null
        }
    }

    private fun deleteThreads(ids: List<String>, msg: String) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val dao = g.chatDao()
            val ts = ids.mapNotNull { dao.thread(it) }
            val ms = ids.flatMap { dao.messagesOnce(it) }
            undoChat = ts to ms
            ids.forEach { dao.deleteMessagesOf(it); dao.deleteThread(it) }
            ids.forEach { kept.drop("msg:") }
            toast.value = Toast(msg, true, undoLabel = tr(R.string.s_urungkan_1b8cf), undo = { restoreChat() }, durationMs = 5_000)
        }
    }

    private fun restoreChat() {
        val (ts, ms) = undoChat ?: return
        undoChat = null
        viewModelScope.launch {
            val dao = g.chatDao()
            ts.forEach { dao.upsertThread(it) }
            dao.insertMessages(ms)
            ts.maxByOrNull { it.updatedAt }?.let { threadId.value = it.id }
        }
    }

    fun setAiClientNames(on: Boolean) { viewModelScope.launch { g.prefs.setAiClientNames(on) } }

    /** Bagian 5: catat intent TERSANITASI (kunci intent saja, tanpa teks pertanyaan/nama) untuk chip saran. */
    private fun recordHabit(routerId: String, text: String, source: String) {
        val key = if (id.smartwimbox.domain.chat.FastActions.parse(text) is id.smartwimbox.domain.chat.FastAction.Monitor) "pantau_selama"
            else id.smartwimbox.domain.chat.IntentRouter.route(text)?.intent?.let { if (it == "detail_client" || it == "diagnosa_client") "cari_client" else it }
        if (key == null || key !in id.smartwimbox.domain.chat.Recommender.CHIP) return
        g.scope.launch(Dispatchers.IO) {
            runCatching {
                val now = System.currentTimeMillis()
                g.db.actionEvents().insert(id.smartwimbox.data.db.ActionEventEntity(routerId = routerId, intentKey = key, source = source, t = now))
                g.db.actionEvents().prune(now - 60L * 24 * 3_600_000L)
            }
        }
    }

    /** Chip saran Tanya: kontekstual (maks 2) + kebiasaan, 4–6 chip. */
    suspend fun chips(): List<id.smartwimbox.domain.chat.Recommender.Chip> = withContext(Dispatchers.IO) {
        val r = active.value
        val now = System.currentTimeMillis()
        val events = runCatching { g.db.actionEvents().since(now - 60L * 24 * 3_600_000L) }.getOrDefault(emptyList())
        val ctx = mutableListOf<String>()
        if (r != null) {
            val cache = g.toolCache
            fun cached(tool: String) = id.smartwimbox.ui.openui.QuerySeed.key(tool, "{}")?.let { cache.get(r.id, it, now) }
            val cpu = id.smartwimbox.domain.chat.ContextBuilder.stateFromCells(cached("system_info")).firstOrNull { it.startsWith("CPU ") }
                ?.removePrefix("CPU ")?.substringBefore(' ')?.toIntOrNull()
            if (cpu != null && cpu >= 85) ctx += tr(R.string.s_kenapa_cpu_tinggi_0ae1e)
            val lat = id.smartwimbox.domain.chat.ContextBuilder.latencyFrom(cached("ping_live"))?.filter { it.isDigit() }?.toIntOrNull()
            if (lat != null && lat >= 100) ctx += tr(R.string.s_kenapa_latensi_tinggi_a1845)
            runCatching { withTimeoutOrNull(4_000) { g.tools.liveSuggestions() } }.getOrNull()
                ?.filter { id.smartwimbox.domain.chat.Recommender.keyOf(it) == null && it != tr(R.string.s_cek_client_b5148) && it != tr(R.string.s_tambah_router_c00b3) }
                ?.let { ctx += it }
        }
        id.smartwimbox.domain.chat.Recommender.chips(events, now, r?.id, prefs.value.hiddenChips, ctx)
    }

    /** Tahan chip = sembunyikan (Urungkan 5 dtk). Saran kontekstual tidak punya kunci → tidak disimpan. */
    fun hideChip(text: String) {
        val key = id.smartwimbox.domain.chat.Recommender.keyOf(text) ?: return
        viewModelScope.launch {
            g.prefs.hideChip(key)
            toast.value = Toast(tr(R.string.s_chip_disembunyikan_d6a3e, text), undoLabel = tr(R.string.s_urungkan_1b8cf), undo = { viewModelScope.launch { g.prefs.unhideChip(key) } }, durationMs = 5_000)
        }
    }

    /** Bagian 5: hapus kebiasaan lokal (action_events) yang dipakai saran chip. */
    fun clearHabits() {
        viewModelScope.launch {
            g.db.actionEvents().clear()
            g.prefs.clearHiddenChips()
            toast.value = Toast(tr(R.string.s_kebiasaan_untuk_saran_dihapus_abcbd))
        }
    }

    fun setChatMode(mode: String) {
        viewModelScope.launch {
            g.chat.cancel()
            g.prefs.setChatMode(mode)
            g.chatMode.value = mode
            threadId.value = null
            toast.value = Toast(when (mode) {
                "session" -> tr(R.string.s_percakapan_baru_hanya_di_memori_947cd)
                "off" -> tr(R.string.s_percakapan_tidak_disimpan_riwayat_disemb_bac04)
                else -> tr(R.string.s_percakapan_disimpan_dan_diringkas_otomat_86813)
            })
        }
    }

    fun ask(text: String, forceLlm: Boolean = false, source: String = "chat") {
        val r = active.value ?: run { toast.value = Toast(tr(R.string.s_tambahkan_router_dulu_di_tab_e4e45), false); return }
        if (!forceLlm) recordHabit(r.id, text, source)
        // Bagian 4: asal pertanyaan. Fokus entitas (detail client) bertahan selama masih di Tanya.
        if (tab.value != Tab.Tanya || g.focus == null) g.focus = id.smartwimbox.domain.chat.ContextBuilder.Focus(tab.value.name)
        tab.value = Tab.Tanya
        // ADR-018: semua pesan lewat agent. FastActions (formulir tanpa AI) hanya bila model belum diatur.
        viewModelScope.launch {
            if (!g.prefs.modelNow().configured) id.smartwimbox.domain.chat.FastActions.parse(text)?.let { a -> handleFastAction(r, text, a); return@launch }
            g.chat.send(r, threadId.value, text, forceLlm, origin = source) { threadId.value = it }
            checkPinSuggestion(r, text)
        }
    }

    /** Aksi yang diurai lokal: buka lembar terisi, catat di percakapan tanpa LLM (< 300 ms). */
    private fun handleFastAction(r: RouterEntity, text: String, a: id.smartwimbox.domain.chat.FastAction) {
        when (a) {
            is id.smartwimbox.domain.chat.FastAction.Monitor -> {
                openMonitor(a.minutes, a.metrics, a.untilStopped)
                g.chat.addLocal(r, threadId.value, text, LocalScreens.notice(tr(R.string.s_lembar_pantau_sudah_terisi_periksa_9dbaf), "ok", listOf("pantauan"))) { threadId.value = it }
            }
            is id.smartwimbox.domain.chat.FastAction.Crud -> {
                if (r.readOnly) { toast.value = Toast(tr(R.string.s_dalam_mode_baca_saja_matikan_4fb03, r.name), false); return }
                openCrud(a.form)
                // Teks yang disimpan di percakapan: sandi diganti penanda, nilai asli hanya di formulir.
                val shown = g.passwords.mask(text)
                g.chat.addLocal(r, threadId.value, shown, LocalScreens.notice(tr(R.string.s_formulir_sudah_terisi_tanpa_ai_bb4da, a.form.op.label.lowercase(), a.form.entity.label), "ok")) { threadId.value = it }
            }
        }
    }

    private suspend fun checkPinSuggestion(r: RouterEntity, text: String) {
        val q = text.trim().lowercase()
        if (q.length < 4) return
        val since = System.currentTimeMillis() - 7 * 86_400_000L
        val count = g.chatDao().userTextsSince(r.id, since).count { it.trim().lowercase() == q }
        if (count >= 3 && q !in g.prefs.pinSuggested()) {
            g.prefs.addPinSuggested(q)
            pinSuggestion.value = text.trim()
        }
    }

    fun pin(question: String) {
        val r = active.value ?: return
        viewModelScope.launch {
            val src = LocalScreens.match(question)
                ?: messages.value.lastOrNull { it.role == "assistant" && it.openUiSource.isNotBlank() && it.error == null }?.openUiSource
                ?: return@launch
            saveDashboard(r, question.take(24), src)
            pinSuggestion.value = null
        }
    }

    fun cancelStream() = g.chat.cancel()

    // ---------------- Bagian 6: CRUD dengan Terapkan (Aman) ----------------

    val crud = MutableStateFlow<CrudUi?>(null)
    private var crudJob: kotlinx.coroutines.Job? = null
    @Volatile private var crudStop = false

    /** Buka formulir (dari chat, Kelola, atau OpenUI). Pilihan dropdown dibaca dari router (data nyata). */
    fun openCrud(form: id.smartwimbox.domain.crud.CrudForm) {
        val r = active.value ?: return
        crud.value = CrudUi(CrudUi.Step.Form, form, loading = true)
        crudJob?.cancel()
        crudJob = viewModelScope.launch {
            val opts = runCatching { withContext(Dispatchers.IO) { kotlinx.coroutines.withTimeout(20_000) { g.crud.options(r.id, form.entity) } } }
            crud.value = crud.value?.copy(options = opts.getOrNull(), loading = false,
                loadError = opts.exceptionOrNull()?.let { id.smartwimbox.data.router.RouterError.from(it).userText })
        }
    }

    fun editCrud(f: (id.smartwimbox.domain.crud.CrudForm) -> id.smartwimbox.domain.crud.CrudForm) {
        crud.value = crud.value?.let { it.copy(form = f(it.form), step = CrudUi.Step.Form, preview = null) }
    }

    fun crudUi(f: (CrudUi) -> CrudUi) { crud.value = crud.value?.let(f) }

    fun crudPreview() {
        val r = active.value ?: return
        val ui = crud.value ?: return
        val opts = ui.options ?: return
        crud.value = ui.copy(working = true)
        viewModelScope.launch {
            val p = runCatching { withContext(Dispatchers.IO) { kotlinx.coroutines.withTimeout(20_000) { g.crud.preview(r.id, ui.form, opts) } } }
            crud.value = crud.value?.copy(working = false, step = if (p.isSuccess) CrudUi.Step.Preview else CrudUi.Step.Form, preview = p.getOrNull(),
                message = p.exceptionOrNull()?.let { id.smartwimbox.data.router.RouterError.from(it).userText }, ok = p.isSuccess)
        }
    }

    /** Terapkan (Aman): biometrik/PIN dulu, lalu jaring pengaman + tulis. [safe] false = "Terapkan langsung" (router Uji). */
    fun crudApply(safe: Boolean = true) {
        val r = active.value ?: return
        val ui = crud.value ?: return
        val p = ui.preview ?: return
        val production = id.smartwimbox.domain.login.RouterLabel.of(r) == id.smartwimbox.domain.login.RouterLabel.Production
        if (ui.needsTypedName(production) && ui.typedName.trim() != ui.typedTarget()) {
            crud.value = ui.copy(message = tr(R.string.s_ketik_untuk_melanjutkan_b8bbd, ui.typedTarget()), ok = false); return
        }
        crudStop = false
        crudJob = viewModelScope.launch {
            val a = auth(tr(R.string.s_terapkan_perubahan_c6ebd), "${p.form.op.label} ${p.form.entity.label} di ${r.name}")
            if (a == DeviceAuthResult.Failed) { crud.value = crud.value?.copy(message = tr(R.string.s_verifikasi_dibatalkan_f181f), ok = false); return@launch }
            crud.value = crud.value?.copy(step = CrudUi.Step.Applying, message = null, progress = null)
            val seconds = g.prefs.now().safeCountdownSec
            val out = withContext(Dispatchers.IO) {
                kotlinx.coroutines.withTimeoutOrNull(15 * 60_000L) {
                    g.crud.apply(r.id, p, seconds, safe, onProgress = { d, t -> crud.value = crud.value?.copy(progress = d to t) }, shouldStop = { crudStop })
                } ?: id.smartwimbox.domain.crud.CrudExecutor.Outcome.Failed(tr(R.string.s_terlalu_lama_periksa_riwayat_sebelum_5cbbb))
            }
            when (out) {
                is id.smartwimbox.domain.crud.CrudExecutor.Outcome.Armed -> {
                    crud.value = crud.value?.copy(step = CrudUi.Step.Armed, actionId = out.id, deadlineAt = out.deadlineAt, verified = out.verified, codes = out.codes)
                    id.smartwimbox.service.SafeApplyService.start(getApplication(), out.id, "${p.form.op.label} ${p.form.entity.label}", out.deadlineAt)
                }
                is id.smartwimbox.domain.crud.CrudExecutor.Outcome.Done -> crud.value = crud.value?.copy(step = CrudUi.Step.Done, actionId = out.id, verified = out.verified, message = tr(R.string.s_diterapkan_tanpa_jaring_pengaman_9b92b), ok = true)
                is id.smartwimbox.domain.crud.CrudExecutor.Outcome.Failed -> crud.value = crud.value?.copy(step = CrudUi.Step.Preview, message = out.text, ok = false)
            }
        }
    }

    fun crudStopBatch() { crudStop = true }

    fun crudConfirm() {
        val ui = crud.value ?: return
        val aid = ui.actionId ?: return
        crud.value = ui.copy(working = true)
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { g.crud.confirm(aid) }
            crud.value = crud.value?.copy(working = false, step = if (res.isSuccess) CrudUi.Step.Done else CrudUi.Step.Armed,
                message = res.getOrNull() ?: (res.exceptionOrNull()?.message ?: tr(R.string.s_gagal_224bc)), ok = res.isSuccess)
            if (res.isSuccess) id.smartwimbox.service.SafeApplyService.stop(getApplication(), aid)
        }
    }

    fun crudUndo() {
        val ui = crud.value ?: return
        val aid = ui.actionId ?: return
        crud.value = ui.copy(working = true)
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { g.crud.undoNow(aid) }
            crud.value = crud.value?.copy(working = false, step = if (res.isSuccess) CrudUi.Step.Done else CrudUi.Step.Armed,
                message = res.getOrNull() ?: (tr(R.string.s_urungkan_gagal_d7c59) + (res.exceptionOrNull()?.message ?: "") + ". Router tetap membatalkan saat waktu habis."), ok = res.isSuccess)
            if (res.isSuccess) id.smartwimbox.service.SafeApplyService.stop(getApplication(), aid)
        }
    }

    /** Menutup lembar saat menunggu OK TIDAK membatalkan: router membatalkan sendiri saat waktu habis. */
    fun closeCrud() {
        val ui = crud.value
        if (ui?.step == CrudUi.Step.Armed && System.currentTimeMillis() < ui.deadlineAt) toast.value = Toast(tr(R.string.s_belum_dipermanenkan_router_membatalkan_o_3dc5f, Fmt.hm(ui.deadlineAt)), false)
        if (ui?.step != CrudUi.Step.Applying) { crudJob?.cancel(); crud.value = null }
    }

    /** Bagian 6.6d: jadwal sw-rb-* saat login. */
    val pendingSafe = MutableStateFlow<id.smartwimbox.domain.crud.DeadMan.Check?>(null)

    private fun checkSchedules(routerId: String) {
        // Bagian 10.1: hak akses akun router dibaca saat login (sekali per proses).
        viewModelScope.launch { runCatching { withContext(Dispatchers.IO) { kotlinx.coroutines.withTimeout(20_000) { g.scripts.capabilities(routerId, fresh = true) } } } }
        viewModelScope.launch {
            val c = runCatching { withContext(Dispatchers.IO) { kotlinx.coroutines.withTimeout(25_000) { g.crud.checkSchedules(routerId) } } }.getOrNull()
            pendingSafe.value = c?.takeIf { it.pending.isNotEmpty() || it.unknown.isNotEmpty() }
            if (c != null && c.orphan.isNotEmpty()) toast.value = Toast(tr(R.string.s_jadwal_pembatalan_lama_dibersihkan_dari_dd179, c.orphan.size))
        }
    }

    /** Lanjutkan aksi yang menunggu konfirmasi (dari daftar saat login atau notifikasi). */
    fun resumeSafe(actionId: String) {
        viewModelScope.launch {
            val a = g.db.safeActions().get(actionId) ?: return@launch
            crud.value = CrudUi(CrudUi.Step.Armed, id.smartwimbox.domain.crud.CrudForm(id.smartwimbox.domain.crud.CrudEntity.Pppoe, id.smartwimbox.domain.crud.CrudOp.Create),
                actionId = a.id, deadlineAt = a.deadlineAt, verified = a.title)
        }
    }

    /** Jadwal sw-rb-* yang tidak dikenal HP ini: hapus (tanpa membatalkan perubahannya) setelah pengguna memilih. */
    fun removeUnknownSchedule(actionId: String) {
        val r = active.value ?: return
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { g.crud.removeSchedule(r.id, actionId) } }
                .onSuccess { pendingSafe.value = pendingSafe.value?.let { it.copy(unknown = it.unknown - actionId) } }
                .onFailure { toast.value = Toast(tr(R.string.s_gagal_menghapus_jadwal_cacd4, it.message), false) }
        }
    }

    // ---------------- Bagian 10: Mode Script ----------------

    val script = MutableStateFlow<ScriptUi?>(null)
    private var scriptJob: kotlinx.coroutines.Job? = null

    /** Dari kartu ScriptProposal / pustaka: buka pratinjau dan analisis lokal (tidak ada yang dijalankan). */
    fun openScript(title: String, purpose: String, script0: String, rollbackHint: String = "", notes: String = "", reuseId: String? = null) {
        val r = active.value ?: return
        val sid = reuseId ?: java.util.UUID.randomUUID().toString().replace("-", "").take(10)
        script.value = ScriptUi(sid, title.ifBlank { tr(R.string.s_script_ee6d6) }, purpose, script0.trim(), rollbackHint, notes)
        scriptJob?.cancel()
        scriptJob = viewModelScope.launch { analyzeScript(r.id) }
    }

    private suspend fun analyzeScript(routerId: String) {
        val ui = script.value ?: return
        script.value = ui.copy(analyzing = true)
        val facts = runCatching { withContext(Dispatchers.IO) { kotlinx.coroutines.withTimeout(25_000) { g.scripts.facts(routerId) } } }.getOrDefault(id.smartwimbox.domain.script.RouterFacts())
        val caps = runCatching { withContext(Dispatchers.IO) { kotlinx.coroutines.withTimeout(20_000) { g.scripts.capabilities(routerId) } } }
        val a = id.smartwimbox.domain.script.ScriptAnalyzer.analyze(ui.script, ui.id, facts)
        script.value = script.value?.copy(analysis = a, caps = caps.getOrNull(), capsError = caps.exceptionOrNull()?.let { tr(R.string.s_hak_akses_tidak_terbaca_89269, it.message) }, analyzing = false)
    }

    fun editScript(text: String) {
        val r = active.value ?: return
        script.value = script.value?.copy(script = text, step = ScriptUi.Step.Preview, message = null)
        scriptJob?.cancel()
        scriptJob = viewModelScope.launch { delay(400); analyzeScript(r.id) }
    }

    fun scriptUi(f: (ScriptUi) -> ScriptUi) { script.value = script.value?.let(f) }

    /** Minta AI merevisi ("tanpa baris 3"): dikirim sebagai pertanyaan biasa; script baru tampil sebagai kartu baru. */
    fun reviseScript(instruction: String) {
        val ui = script.value ?: return
        script.value = null
        ask(tr(R.string.s_revisi_script_script_sekarang_4baf3, ui.title, instruction, ui.script), forceLlm = true)
    }

    fun saveScriptDraft() {
        val r = active.value ?: return
        val ui = script.value ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { g.scripts.saveDraft(r.id, ui.id, ui.title, ui.purpose, ui.script, ui.analysis?.risk ?: id.smartwimbox.domain.script.Risk.Tinggi) }
            toast.value = Toast(tr(R.string.s_disimpan_di_pustaka_script_tab_bab36))
        }
    }

    fun runScript() {
        val r = active.value ?: return
        val ui = script.value ?: return
        val a = ui.analysis ?: return
        if (!a.canRun) return
        if (a.risk == id.smartwimbox.domain.script.Risk.Tinggi && (ui.typedName.trim() != r.name || !ui.understood)) {
            script.value = ui.copy(message = tr(R.string.s_risiko_tinggi_ketik_dan_centang_a7fe3, r.name), ok = false); return
        }
        scriptJob?.cancel()
        scriptJob = viewModelScope.launch {
            val auth = auth(tr(R.string.s_jalankan_script_5b508), tr(R.string.s_di_risiko_5528d, ui.title, r.name, a.risk.label))
            if (auth == DeviceAuthResult.Failed) { script.value = script.value?.copy(message = tr(R.string.s_verifikasi_dibatalkan_f181f), ok = false); return@launch }
            script.value = script.value?.copy(step = ScriptUi.Step.Running, progress = emptyMap(), message = null)
            val seconds = maxOf(90, g.prefs.now().safeCountdownSec)
            val out = withContext(Dispatchers.IO) {
                kotlinx.coroutines.withTimeoutOrNull(10 * 60_000L) {
                    g.scripts.run(r.id, ui.id, ui.title, ui.purpose, ui.script, seconds) { i, ok, msg ->
                        script.value = script.value?.let { it.copy(progress = it.progress + (i to (ok to msg))) }
                    }
                } ?: id.smartwimbox.domain.script.ScriptExecutor.Outcome.Failed(tr(R.string.s_terlalu_lama_periksa_riwayat_b4bd1))
            }
            when (out) {
                is id.smartwimbox.domain.script.ScriptExecutor.Outcome.Armed -> {
                    script.value = script.value?.copy(step = ScriptUi.Step.Armed, armedId = out.id, deadlineAt = out.deadlineAt, health = out.health, backup = out.backup)
                    id.smartwimbox.service.SafeApplyService.start(getApplication(), out.id, tr(R.string.s_script_60dbb, ui.title), out.deadlineAt)
                }
                is id.smartwimbox.domain.script.ScriptExecutor.Outcome.Done -> script.value = script.value?.copy(step = ScriptUi.Step.Done, message = out.text, ok = true)
                is id.smartwimbox.domain.script.ScriptExecutor.Outcome.Failed -> script.value = script.value?.copy(step = ScriptUi.Step.Failed, message = out.text, ok = false, armedId = out.armedId, executed = out.executed)
            }
        }
    }

    fun scriptConfirm() {
        val ui = script.value ?: return
        val aid = ui.armedId ?: return
        script.value = ui.copy(working = true)
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { g.crud.confirm(aid) }
            script.value = script.value?.copy(working = false, step = if (res.isSuccess) ScriptUi.Step.Done else ScriptUi.Step.Armed, message = res.getOrNull() ?: res.exceptionOrNull()?.message, ok = res.isSuccess)
            if (res.isSuccess) id.smartwimbox.service.SafeApplyService.stop(getApplication(), aid)
        }
    }

    /** Urungkan sekarang / "Urungkan yang sudah jalan" (setelah galat). */
    fun scriptUndo() {
        val ui = script.value ?: return
        val aid = ui.armedId ?: return
        script.value = ui.copy(working = true)
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { g.crud.undoNow(aid) }
            if (res.isSuccess) withContext(Dispatchers.IO) { g.db.scripts().get(aid)?.let { g.db.scripts().upsert(it.copy(status = "undone")) } }
            script.value = script.value?.copy(working = false, step = if (res.isSuccess) ScriptUi.Step.Done else ui.step, message = res.getOrNull() ?: (tr(R.string.s_urungkan_gagal_d7c59) + res.exceptionOrNull()?.message + ". Router tetap membatalkan saat waktu habis."), ok = res.isSuccess)
            if (res.isSuccess) id.smartwimbox.service.SafeApplyService.stop(getApplication(), aid)
        }
    }

    fun closeScript() {
        val ui = script.value ?: return
        if (ui.step == ScriptUi.Step.Running) return
        if (ui.step == ScriptUi.Step.Armed && System.currentTimeMillis() < ui.deadlineAt) toast.value = Toast(tr(R.string.s_belum_dipermanenkan_router_membatalkan_o_3dc5f, Fmt.hm(ui.deadlineAt)), false)
        if (ui.step == ScriptUi.Step.Failed && ui.armedId != null) toast.value = Toast(tr(R.string.s_baris_yang_sudah_jalan_dibatalkan_7af65), false)
        scriptJob?.cancel(); script.value = null
    }

    val scriptLibrary = g.db.scripts().observeAll().stateIn(viewModelScope, started, emptyList())

    fun showToast(text: String) { toast.value = Toast(text) }

    fun deleteScript(id: String) { viewModelScope.launch { g.db.scripts().delete(id) } }

    /** Bagian 4: "Jelaskan" untuk jawaban jalur cepat. */
    fun explain(m: id.smartwimbox.data.db.ChatMessageEntity) {
        val r = active.value ?: return
        g.focus = id.smartwimbox.domain.chat.ContextBuilder.Focus("Tanya")
        g.chat.explain(r, m, m.text)
    }

    fun local(userText: String, source: String) {
        val r = active.value ?: return
        tab.value = Tab.Tanya
        g.chat.addLocal(r, threadId.value, userText, source) { threadId.value = it }
    }

    fun repair(messageId: String, errors: List<String>) {
        val r = active.value ?: return
        viewModelScope.launch { g.chatDao().message(messageId)?.let { g.chat.repair(r, it, errors) } }
    }

    fun saveMessageState(messageId: String, json: String) {
        g.scope.launch { g.chatDao().saveState(messageId, json) }
    }

    // ---------------- Dashboard ----------------

    fun saveDashboard(r: RouterEntity, title: String, source: String) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val n = g.db.dashboards().count(r.id)
            g.db.dashboards().upsert(DashboardEntity(UUID.randomUUID().toString(), r.id, title.ifBlank { tr(R.string.s_dashboard_d87f4) }, source, sortOrder = n, createdAt = now, updatedAt = now))
            toast.value = Toast(tr(R.string.s_disimpan_ke_pantau_4a4c8, title.ifBlank { "Dashboard" }))
        }
    }

    fun deleteDashboard(d: DashboardEntity) {
        viewModelScope.launch {
            g.db.dashboards().delete(d.id)
            toast.value = Toast("${d.name} dihapus.")
        }
    }

    fun updateDashboard(d: DashboardEntity, newSource: String) {
        viewModelScope.launch {
            g.db.dashboards().upsert(d.copy(source = newSource, previousSource = d.source, stateJson = null, updatedAt = System.currentTimeMillis()))
        }
    }

    fun revertDashboard(d: DashboardEntity) {
        val prev = d.previousSource ?: return
        viewModelScope.launch { g.db.dashboards().upsert(d.copy(source = prev, previousSource = null, stateJson = null, updatedAt = System.currentTimeMillis())) }
    }

    fun saveDashboardState(id: String, json: String) {
        g.scope.launch { g.db.dashboards().saveState(id, json) }
    }

    // ---------------- Aksi: semua tulis lewat ConfirmSheet ----------------

    /** Tombol baris tabel. Detail/diagnosa = layar lokal; limit/putus = usulan → ConfirmSheet. */
    /** Bagian 4: catat layar/entitas asal untuk konteks pertanyaan berikutnya. */
    fun setFocus(kind: String?, name: String?) {
        g.focus = id.smartwimbox.domain.chat.ContextBuilder.Focus(tab.value.name, kind, name)
    }

    /** ADR-019: tombol kartu → AKSI terstruktur ke agent (nama persis, bukan teks yang diurai ulang). */
    fun agentAction(a: id.smartwimbox.domain.agent.AgentAction) {
        val r = active.value ?: return
        tab.value = Tab.Tanya
        a.entitas["client"]?.let { setFocus("client", it) }
        g.chat.send(r, threadId.value, "", action = a, origin = "tombol") { threadId.value = it }
    }

    /** ADR-022: lembar grafik trafik live satu interface (dari InterfaceList). */
    val ifaceSheet = MutableStateFlow<String?>(null)

    /** FeatureButton dari agent (CapabilityRegistry): hanya membuka layar/lembar app. */
    fun feature(feature: String, value: String) {
        when (feature) {
            "start_monitor" -> openMonitor(value.filter { it.isDigit() }.toIntOrNull()?.coerceIn(5, 7 * 1440) ?: 60)
            "make_report" -> export.value = id.smartwimbox.ui.report.ExportRequest(
                id.smartwimbox.domain.report.ReportRequest.Range(value.filter { it.isDigit() }.toIntOrNull()?.coerceIn(1, 168) ?: 24), share = false,
                format = id.smartwimbox.domain.report.ReportFormat.pdf)
            "pin_answer" -> messages.value.lastOrNull { it.role == "assistant" && it.openUiSource.isNotBlank() && it.error == null }?.let { m ->
                active.value?.let { saveDashboard(it, "Disematkan", m.openUiSource) }
            }
            "ping_targets" -> pingTargetsOpen.value = true
            "switch_router" -> pickerOpen.value = true
            "open_tab" -> Tab.entries.firstOrNull { it.name.equals(value.trim(), true) }?.let { tab.value = it }
            "open_iface" -> if (value.isNotBlank()) ifaceSheet.value = value.trim()
            "ping_now" -> { pingNow(); toast.value = Toast(tr(R.string.s_ping_ulang_dari_router_a820a)) }
            "ask" -> if (value.isNotBlank()) ask(value, source = "tombol")
            else -> toast.value = Toast(tr(R.string.s_fitur_belum_dikenal_9bae6, feature), false)
        }
    }

    /** 👍/👎 + "Bukan ini maksud saya" (ADR-019 §8). Disimpan lokal, tanpa angka/nama pelanggan. */
    fun feedback(m: id.smartwimbox.data.db.ChatMessageEntity, value: Int, correction: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            g.chatDao().setFeedback(m.id, value)
            val msgs = g.chatDao().messagesOnce(m.threadId)
            val q = msgs.lastOrNull { it.role == "user" && it.createdAt <= m.createdAt }?.text ?: return@launch
            val memory = id.smartwimbox.domain.agent.EntityMemory.fromJson(g.chatDao().thread(m.threadId)?.entitiesJson)
            val names = listOfNotNull(memory.client)
            val L = id.smartwimbox.domain.agent.AgentLearning
            val qLang = id.smartwimbox.i18n.LangDetect.detect(q).ifBlank { id.smartwimbox.i18n.L10n.lang.value }
            val trace = id.smartwimbox.domain.agent.AgentTrace.fromJson(m.traceJson)
            when {
                value > 0 && trace != null -> {
                    g.db.agentMemory().upsert(id.smartwimbox.data.db.AgentMemoryEntity("ex-" + m.id, "example", L.sanitize(q, names), L.exampleContent(trace, m.openUiSource), System.currentTimeMillis(), lang = qLang))
                    g.db.agentMemory().trim("example", L.MAX_EXAMPLES)
                }
                value < 0 && !correction.isNullOrBlank() -> {
                    g.db.agentMemory().upsert(id.smartwimbox.data.db.AgentMemoryEntity("le-" + m.id, "lesson", L.sanitize(q, names), L.lessonContent(q, correction, names), System.currentTimeMillis(), lang = qLang))
                    g.db.agentMemory().trim("lesson", L.MAX_LESSONS)
                }
            }
            withContext(Dispatchers.Main) {
                toast.value = Toast(when { value > 0 -> tr(R.string.s_terima_kasih_dipakai_sebagai_contoh_0e965); correction.isNullOrBlank() -> tr(R.string.s_dicatat_d450e); else -> tr(R.string.s_dicatat_sebagai_pelajaran_d3f1e) })
            }
            if (value < 0 && !correction.isNullOrBlank()) withContext(Dispatchers.Main) { ask(correction) }
        }
    }

    val agentMemory = g.db.agentMemory().observe().stateIn(viewModelScope, started, emptyList())
    fun deleteAgentMemory(id: String) { viewModelScope.launch { g.db.agentMemory().delete(id) } }
    fun clearAgentMemory() { viewModelScope.launch { g.db.agentMemory().clear(); toast.value = Toast(tr(R.string.s_contoh_dan_pelajaran_ai_dihapus_1fcf7)) } }
    val llmLog = g.db.llmRequests().observe(30).stateIn(viewModelScope, started, emptyList())
    fun setStrictPrivacy(v: Boolean) { viewModelScope.launch { g.prefs.setStrictPrivacy(v) } }
    /** T4: segarkan snapshot (bila > 5 dtk) selagi pengguna mengetik, supaya konteks agent segar tanpa menunggu. */
    fun prefetchSnapshot() {
        val r = active.value ?: return
        val s = g.snapshots.get(r.id)
        if (s == null || System.currentTimeMillis() - s.at > 5_000) g.scope.launch { runCatching { g.snapshots.refresh(r.id) } }
    }
    fun setAppLang(v: String) = id.smartwimbox.i18n.L10n.set(g.context, v)
    fun setAiLang(v: String) { viewModelScope.launch { g.prefs.setAiLang(v) } }
    fun setDemoMode(v: Boolean) { viewModelScope.launch { g.prefs.setDemoMode(v) } }
    fun setToolModel(m: String) { viewModelScope.launch { g.prefs.setModel(g.prefs.modelNow().copy(toolModel = m.trim())) } }

    /** Kartu galat AI: Coba lagi (pertanyaan atau aksi yang sama). */
    fun retryAi(info: id.smartwimbox.domain.chat.AiErrorInfo) {
        val a = id.smartwimbox.domain.agent.AgentAction.fromJson(info.actionJson)
        if (a != null) agentAction(a) else ask(info.question, source = "ulang")
    }

    /** Kartu galat AI → buka Pengaturan Model AI (tab Router). */
    val openModelSettings = MutableStateFlow(false)
    fun showModelSettings() { tab.value = Tab.Router; openModelSettings.value = true }
    private var modelTestRequested = false
    /** Kartu galat AI → "Uji model": buka Model AI dan langsung uji. */
    fun testModel() { modelTestRequested = true; showModelSettings() }
    fun consumeModelTestRequest(): Boolean = modelTestRequested.also { modelTestRequested = false }

    fun rowAction(action: RowAction, name: String) {
        when (action) {
            RowAction.detail -> agentAction(id.smartwimbox.domain.agent.AgentAction("detail", mapOf("client" to name)))
            RowAction.diagnose -> agentAction(id.smartwimbox.domain.agent.AgentAction("diagnosa", mapOf("client" to name)))
            RowAction.limit -> planAndConfirm(ActionKind.limit, name)
            RowAction.disconnect -> planAndConfirm(ActionKind.disconnect, name)
        }
    }

    /** Tombol perbaikan di DiagnosisChecklist. */
    fun fix(action: String, target: String) {
        val kind = ActionKind.entries.firstOrNull { it.name == action } ?: return
        planAndConfirm(kind, target)
    }

    private fun planAndConfirm(kind: ActionKind, client: String) {
        val r = active.value ?: return
        viewModelScope.launch {
            val info = g.planner.plan(r.id, kind, client, "", "")
            if (!info.ok) { toast.value = Toast(info.error, false); return@launch }
            openConfirm(info.proposalId)
        }
    }

    /** Dipanggil oleh @ApplyProposal (ketukan Terapkan di kartu ActionProposal). Hanya membuka sheet. */
    fun openConfirm(proposalId: String) {
        val p = g.executor.proposal(proposalId)
        if (p == null) { toast.value = Toast(tr(R.string.s_usulan_kedaluwarsa_minta_usulan_baru_38d6d), false); return }
        viewModelScope.launch {
            val last = g.prefs.lastAction()
            confirm.value = ConfirmUi(
                p,
                downMbps = p.params.downBps?.let { Fmt.mbps(it) } ?: last.downMbps.toString(),
                upMbps = p.params.upBps?.let { Fmt.mbps(it) } ?: last.upMbps.toString(),
                durationMin = p.params.durationMin ?: if (p.kind == ActionKind.monitor) 60 else null,
            )
        }
    }

    fun dismissConfirm() { if (confirm.value?.running != true) confirm.value = null }

    fun editConfirm(f: (ConfirmUi) -> ConfirmUi) { confirm.value = confirm.value?.let(f)?.copy(error = null) }

    /**
     * SATU-SATUNYA tempat UI memanggil ActionExecutor (PRD §13.1). Dipanggil oleh tombol Terapkan di ConfirmSheet.
     */
    fun applyConfirmed(onDone: (Boolean) -> Unit = {}) {
        val ui = confirm.value ?: return
        if (ui.running) return
        confirm.value = ui.copy(running = true)
        viewModelScope.launch {
            val p = ui.proposal
            if (p.kind == ActionKind.monitor) {
                val r = g.db.routers().get(p.routerId)
                val M = id.smartwimbox.domain.monitor.MonitorMetrics
                val min = if (ui.untilStopped) M.UNTIL_STOPPED_MIN else ui.durationMin ?: 60
                if (!ui.untilStopped && min !in Limits.MIN_DURATION..Limits.MAX_DURATION) { confirm.value = ui.copy(running = false, error = tr(R.string.s_durasi_harus_1_1440_menit_c9cb4)); return@launch }
                if (ui.metrics.isEmpty()) { confirm.value = ui.copy(running = false, error = tr(R.string.s_pilih_minimal_satu_yang_dipantau_f2216)); return@launch }
                val now = System.currentTimeMillis()
                val metricsJson = g.json.encodeToString(kotlinx.serialization.builtins.ListSerializer(String.serializer()), ui.metrics.toList())
                val run = MonitorRunEntity(
                    UUID.randomUUID().toString(), p.routerId,
                    tr(R.string.s_pantau_b8a94, r?.name ?: "") + if (ui.untilStopped) tr(R.string.s_sampai_dihentikan_bdac8) else Fmt.minutes(min), metricsJson,
                    M.intervalSec(if (ui.untilStopped) null else min), now, now + min * 60_000L, "running",
                )
                g.db.monitor().upsertRun(run)
                g.proposals.remove(p.id)
                runCatching { MonitorService.start(getApplication()) }
                confirm.value = null
                toast.value = Toast(if (ui.untilStopped) tr(R.string.s_pantauan_dimulai_hentikan_dari_notifikas_5efca) else tr(R.string.s_pantauan_dimulai_laporan_siap_eb2ec, Fmt.hm(run.endsAt)))
                onDone(true)
                return@launch
            }
            val ov = if (p.kind == ActionKind.limit) {
                val d = id.smartwimbox.domain.Units.parseRate(ui.downMbps)
                val u = id.smartwimbox.domain.Units.parseRate(ui.upMbps)
                if (d == null || u == null) { confirm.value = ui.copy(running = false, error = tr(R.string.s_batas_tidak_terbaca_contoh_30_b4c05)); return@launch }
                ActionExecutor.Override(d, u, ui.durationMin, clearDuration = ui.durationMin == null)
            } else null
            val out: Outcome = g.executor.execute(p.id, ov)
            if (p.kind == ActionKind.limit && out.ok && ov != null) {
                g.prefs.setLastAction(LastActionChoice((ov.downBps!! / 1_000_000).toInt().coerceAtLeast(1), (ov.upBps!! / 1_000_000).toInt().coerceAtLeast(1), ui.durationMin ?: 0))
            }
            confirm.value = null
            toast.value = Toast(out.message, out.ok, undoActionId = out.actionId.takeIf { out.undoAvailable })
            onDone(out.ok)
            // Tampilkan hasil di percakapan juga (ActionResult), tanpa model.
            active.value?.let { r ->
                g.chat.addLocal(
                    r, threadId.value, tr(R.string.s_terapkan_b53a5, p.title),
                    """
                    root = Answer([res])
                    res = ActionResult(${LocalScreens.q(out.actionId)}, ${out.ok}, ${LocalScreens.q(out.message)}, ${out.undoAvailable}, ${LocalScreens.q(out.command)})
                    """.trimIndent(),
                ) { threadId.value = it }
            }
        }
    }

    /** Batalkan = usulan pembalikan → ConfirmSheet (tetap satu jalur eksekusi). */
    fun undo(actionId: String) {
        viewModelScope.launch {
            val a = g.db.actions().get(actionId) ?: return@launch
            val info = g.planner.planUndo(a, g.json)
            if (!info.ok) { toast.value = Toast(info.error, false); return@launch }
            openConfirm(info.proposalId)
        }
    }

    /** "Pantau selama…" (Pantau, Tanya, chip, chat): lembar terisi → Mulai. Hanya membaca router. */
    fun openMonitor(minutes: Int? = 60, metrics: Set<String> = id.smartwimbox.domain.monitor.MonitorMetrics.DEFAULT, untilStopped: Boolean = false) {
        val r = active.value ?: return
        viewModelScope.launch {
            val info = g.planner.plan(r.id, ActionKind.monitor, "", "", (minutes ?: 60).toString())
            if (!info.ok) { toast.value = Toast(info.error, false); return@launch }
            val p = g.executor.proposal(info.proposalId) ?: return@launch
            confirm.value = ConfirmUi(p, durationMin = if (untilStopped) null else minutes ?: 60, metrics = metrics.ifEmpty { id.smartwimbox.domain.monitor.MonitorMetrics.DEFAULT }, untilStopped = untilStopped)
        }
    }

    fun stopMonitor(runId: String) {
        runCatching { MonitorService.stop(getApplication(), runId) }
        toast.value = Toast(tr(R.string.s_pantauan_dihentikan_laporan_disusun_bef3b))
    }

    // ---------------- Preferensi ----------------

    fun setTheme(v: String) = viewModelScope.launch { g.prefs.setTheme(v) }
    fun setAccent(v: id.smartwimbox.ui.theme.Accent) = viewModelScope.launch { g.prefs.setAccent(v) }
    fun setStartTab(v: Tab) = viewModelScope.launch { g.prefs.setStartTab(v.name) }
    fun setOnboarded() = viewModelScope.launch { g.prefs.setOnboarded() }
}
