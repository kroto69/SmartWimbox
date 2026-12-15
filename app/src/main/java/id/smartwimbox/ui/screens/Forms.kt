package id.smartwimbox.ui.screens

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import id.smartwimbox.domain.login.RouterLabel
import android.content.ClipboardManager
import android.content.Context
import android.net.wifi.WifiManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import id.smartwimbox.data.db.RouterEntity
import id.smartwimbox.data.llm.EndpointPolicy
import id.smartwimbox.data.llm.LlmError
import id.smartwimbox.data.llm.LlmEvent
import id.smartwimbox.data.llm.LlmFactory
import id.smartwimbox.data.llm.LlmMessage
import id.smartwimbox.data.llm.Providers
import id.smartwimbox.data.prefs.ModelProfile
import id.smartwimbox.data.router.RouterError
import id.smartwimbox.domain.Fmt
import id.smartwimbox.ui.AppViewModel
import id.smartwimbox.ui.FlowChips
import id.smartwimbox.ui.SectionLabel
import id.smartwimbox.ui.SelectChip
import id.smartwimbox.ui.SwField
import id.smartwimbox.ui.SwSheet
import id.smartwimbox.ui.SwToggle
import id.smartwimbox.ui.components.BtnKind
import id.smartwimbox.ui.components.ResultBox
import id.smartwimbox.ui.components.StepRow
import id.smartwimbox.ui.components.StepState
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.openui.OpenUIValidator
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType
import id.smartwimbox.data.router.RouterProbe
import id.smartwimbox.data.router.Timeouts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tik.foundation.discovery.MndpDiscovery
import tik.foundation.discovery.Neighbor
import java.util.UUID

data class Step(val label: String, val state: StepState = StepState.Idle, val detail: String? = null, val ms: Long? = null)

private val ipv4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
private val hostname = Regex("""^[A-Za-z0-9]([A-Za-z0-9-]{0,62})(\.[A-Za-z0-9]([A-Za-z0-9-]{0,62}))*$""")

/** Galat inline host: IPv4 harus benar, hostname boleh (PRD §25.1). */
fun hostError(h: String): String? {
    val t = h.trim()
    if (t.isEmpty()) return null
    if (t.all { it.isDigit() || it == '.' }) {
        val m = ipv4.matchEntire(t) ?: return tr(R.string.s_ipv4_tidak_lengkap_contoh_192_4b693)
        return if (m.groupValues.drop(1).all { (it.toIntOrNull() ?: 999) in 0..255 }) null else tr(R.string.s_setiap_bagian_ipv4_harus_0_41a7f)
    }
    return if (hostname.matches(t)) null else tr(R.string.s_host_tidak_valid_24236)
}

@Composable
fun RouterFormSheet(vm: AppViewModel, existing: RouterEntity?, onClose: () -> Unit) {
    val c = Sw.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var host by remember { mutableStateOf(existing?.host ?: "") }
    var port by remember { mutableStateOf((existing?.port ?: 8291).toString()) }
    var user by remember { mutableStateOf(existing?.username ?: "admin") }
    var pass by remember { mutableStateOf("") }
    var group by remember { mutableStateOf(existing?.groupName ?: "") }
    var readOnly by remember { mutableStateOf(existing?.readOnly ?: false) }
    var label by remember { mutableStateOf(existing?.let { RouterLabel.of(it) } ?: RouterLabel.Test) }
    var rememberPw by remember { mutableStateOf(existing?.rememberPassword ?: true) }
    var wan by remember { mutableStateOf(existing?.wanInterface) }
    var capacity by remember { mutableStateOf(existing?.wanCapacityMbps?.toString() ?: "") }
    val ifaces = remember { mutableStateListOf<String>() }
    val steps = remember { mutableStateListOf(Step(tr(R.string.s_tcp_terjangkau_90bcf)), Step(tr(R.string.s_login_4e5a2)), Step(tr(R.string.s_baca_info_sistem_4e7e1))) }
    var testing by remember { mutableStateOf(false) }
    var tested by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Status, String>?>(null) }
    var info by remember { mutableStateOf<Triple<String?, String?, String?>?>(null) } // version, board, identity
    var mode by remember { mutableStateOf<String?>(null) }
    var latency by remember { mutableStateOf<Long?>(null) }
    val found = remember { mutableStateListOf<Neighbor>() }
    var scanning by remember { mutableStateOf(false) }
    val credsChanged = existing == null || pass.isNotEmpty() || host != existing.host || user != existing.username || port != existing.port.toString()
    val hErr = hostError(host)
    val pErr = if (port.toIntOrNull() in 1..65535) null else tr(R.string.s_port_1_65535_6c1e7)
    val canTest = host.isNotBlank() && hErr == null && pErr == null && user.isNotBlank() && (pass.isNotEmpty() || existing != null) && !testing
    val canSave = !testing && (if (credsChanged) tested else true) && host.isNotBlank()

    fun setStep(i: Int, s: Step) { steps[i] = s }

    // Satu job uji per form; dibatalkan saat sheet ditutup atau tombol Batalkan ditekan.
    var testJob by remember { mutableStateOf<Job?>(null) }
    var probe by remember { mutableStateOf<RouterProbe?>(null) }
    var saving by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            testJob?.cancel()
            probe?.let { p -> vm.g.scope.launch(Dispatchers.IO) { p.close() } }
        }
    }

    fun cancelTest() {
        testJob?.cancel()
    }

    /** Agent inti §1: "Tes & simpan" = uji lalu simpan otomatis bila lolos (nama/versi/mode dibaca dari router). */
    var saveAfterTest by remember { mutableStateOf(false) }
    var saveFn by remember { mutableStateOf<(() -> Unit)?>(null) }

    fun test() {
        testJob?.cancel()
        testing = true; tested = false; result = null
        for (i in steps.indices) steps[i] = steps[i].copy(state = StepState.Idle, detail = null, ms = null)
        val h = host.trim()
        val p = port.toInt()
        val u = user.trim()
        testJob = scope.launch {
            var idx = 0
            var t = System.currentTimeMillis()
            val pr = RouterProbe(h, p).also { probe = it }
            try {
                val password = pass.ifEmpty { existing?.let { e -> withContext(Dispatchers.IO) { vm.g.credStore.routerPassword(e.id) } } ?: "" }
                // 1. TCP
                setStep(0, steps[0].copy(state = StepState.Running, detail = tr(R.string.s_maks_dtk_b9b1b, Timeouts.TCP_MS / 1000)))
                pr.tcp()
                val tcpMs = System.currentTimeMillis() - t
                latency = tcpMs
                setStep(0, steps[0].copy(state = StepState.Ok, ms = tcpMs, detail = null))
                // 2. Login
                idx = 1; t = System.currentTimeMillis()
                setStep(1, steps[1].copy(state = StepState.Running, detail = tr(R.string.s_ec_srp5_lalu_md5_bila_8b75e)))
                pr.login(u, password)
                mode = pr.sessionMode
                setStep(1, steps[1].copy(state = StepState.Ok, ms = System.currentTimeMillis() - t, detail = pr.sessionMode + if (pr.sessionMode.contains("MD5")) " · login lama, beberapa detik itu wajar" else ""))
                // 3. Info sistem + interface
                idx = 2; t = System.currentTimeMillis()
                setStep(2, steps[2].copy(state = StepState.Running))
                val inf = pr.readInfo()
                val sys = inf.sys
                ifaces.clear(); ifaces.addAll(inf.interfaces)
                if (wan == null) wan = inf.wanGuess
                info = Triple(sys.version, sys.board, sys.identity)
                if (name.isBlank()) name = sys.identity ?: h
                setStep(2, steps[2].copy(state = StepState.Ok, ms = System.currentTimeMillis() - t, detail = listOfNotNull(sys.board, sys.version?.let { tr(R.string.s_routeros_95243, it) }).joinToString(" · ")))
                tested = true
                if (saveAfterTest) { saveAfterTest = false; saveFn?.invoke() }
                result = Status.ok to tr(R.string.s_tersambung_ke_2c4a7, sys.identity ?: h) + (inf.wanGuess?.let { tr(R.string.s_wan_ditebak_ubah_di_bawah_153f4, it) } ?: tr(R.string.s_pilih_interface_wan_di_bawah_f93e6))
            } catch (e: CancellationException) {
                setStep(idx, steps[idx].copy(state = StepState.Idle, ms = null, detail = "dibatalkan"))
                result = Status.warn to tr(R.string.s_uji_koneksi_dibatalkan_4ad22)
                throw e
            } catch (e: Exception) {
                val err = RouterError.from(e)
                setStep(idx, steps[idx].copy(state = StepState.Fail, ms = System.currentTimeMillis() - t, detail = if (idx == 0) tr(R.string.s_tidak_terjangkau_ca575) else err.kind.name))
                result = Status.crit to when {
                    idx == 0 -> tr(R.string.s_router_tidak_terjangkau_di_cek_5f3a7, h, p, p)
                    err.kind == RouterError.Kind.Auth -> tr(R.string.s_username_atau_password_salah_atau_106df)
                    else -> err.userText
                }
            } finally {
                // Sesi uji selalu ditutup, juga saat dibatalkan (NonCancellable supaya tetap jalan).
                // Status UI direset dulu: kembali dari withContext di job yang dibatalkan melempar ulang
                // CancellationException, jadi baris setelahnya tidak akan jalan.
                if (probe === pr) probe = null
                testing = false
                withContext(NonCancellable + Dispatchers.IO) { pr.close() }
            }
        }
    }

    fun scan() {
        scanning = true; found.clear()
        scope.launch {
            val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val lock = wifi?.createMulticastLock("mndp")?.apply { setReferenceCounted(false); runCatching { acquire() } }
            try {
                withContext(Dispatchers.IO) {
                    runCatching {
                        MndpDiscovery().use { d ->
                            d.start()
                            repeat(3) { runCatching { d.solicit() }; Thread.sleep(1500) }
                            d.neighbors()
                        }
                    }.getOrDefault(emptyList())
                }.let { found.addAll(it) }
            } finally {
                runCatching { lock?.release() }
                scanning = false
            }
        }
    }

    SwSheet(
        if (existing == null) tr(R.string.s_tambah_router_c00b3) else tr(R.string.s_ubah_89946, existing.name), onClose,
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val save: () -> Unit = {
                    saving = true
                    scope.launch {
                        val id = existing?.id ?: UUID.randomUUID().toString()
                        val v = info
                        val r = (existing ?: RouterEntity(id, name, host, 8291, user)).copy(
                            name = name.ifBlank { v?.third ?: host.trim() }, host = host.trim(), port = port.toInt(), username = user.trim(),
                            groupName = group, wanInterface = wan, wanCapacityMbps = capacity.toIntOrNull(),
                            readOnly = label == RouterLabel.ReadOnly,
                            label = if (label == RouterLabel.Production) "produksi" else "uji",
                            rememberPassword = rememberPw,
                            lastVersion = v?.first ?: existing?.lastVersion, lastBoard = v?.second ?: existing?.lastBoard,
                            lastIdentity = v?.third ?: existing?.lastIdentity, lastSessionMode = mode ?: existing?.lastSessionMode,
                            lastLatencyMs = latency ?: existing?.lastLatencyMs, sortOrder = existing?.sortOrder ?: vm.routers.value.size,
                        )
                        try {
                            // "Ingat sandi" mati: sandi hanya di memori proses (Bagian 1); yang tersimpan dihapus.
                            withContext(Dispatchers.IO) {
                                if (rememberPw && pass.isNotEmpty()) vm.g.credStore.setRouterPassword(id, pass)
                                if (!rememberPw) vm.g.credStore.setRouterPassword(id, null)
                            }
                            if (!rememberPw && pass.isNotEmpty()) vm.g.sessionPasswords[id] = pass
                            if (rememberPw) vm.g.sessionPasswords.remove(id)
                            vm.g.db.routers().upsert(r)
                            // Tutup sesi lama di latar; Simpan tidak menunggu Mutex pool (lihat SessionPool.close).
                            if (credsChanged) vm.g.scope.launch { vm.g.pool.close(id) }
                            // Router baru atau belum ada router aktif: langsung masuk (Tes koneksi sudah lolos).
                            if (existing == null || vm.active.value == null) vm.loginTo(r)
                            onClose()
                        } finally {
                            saving = false
                        }
                    }
                }
                saveFn = save
                if (testing) SwButton(tr(R.string.s_batalkan_uji_618c2), { saveAfterTest = false; cancelTest() }, Modifier.weight(1f))
                else if (existing != null) SwButton(tr(R.string.s_uji_koneksi_2890f), { test() }, Modifier.weight(1f), enabled = canTest)
                if (canSave) SwButton(tr(R.string.s_simpan_87dd9), save, Modifier.weight(1f), kind = BtnKind.Primary, enabled = !saving, loading = saving)
                else SwButton(tr(R.string.s_tes_simpan_d0640), { saveAfterTest = true; test() }, Modifier.weight(1f), kind = BtnKind.Primary, enabled = canTest && !saving, loading = testing || saving)
            }
        },
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SwButton(if (scanning) tr(R.string.s_mencari_2fbab) else tr(R.string.s_cari_di_lan_1b31a), { scan() }, small = true, loading = scanning)
        }
        if (found.isNotEmpty()) FlowChips {
            found.forEach { n -> SelectChip("${n.displayName} · ${n.address}", host == n.address) { host = n.address; if (name.isBlank()) name = n.identity } }
        } else if (!scanning && found.isEmpty() && steps[0].state == StepState.Idle) {
            Text(tr(R.string.s_mndp_mencari_router_mikrotik_di_a0035), style = SwType.small, color = c.ink3)
        }
        SwField(tr(R.string.s_nama_79d12), name, { name = it }, placeholder = tr(R.string.s_diisi_dari_identity_bila_kosong_cc6b5))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SwField(tr(R.string.s_ip_atau_host_29ecf), host, { host = it; tested = false }, Modifier.weight(2f), placeholder = "192.168.88.1", error = hErr, mono = true, keyboard = KeyboardType.Uri)
            SwField(tr(R.string.s_port_fe035), port, { port = it.filter(Char::isDigit).take(5); tested = false }, Modifier.weight(1f), error = pErr, mono = true, keyboard = KeyboardType.Number)
        }
        SwField(tr(R.string.s_username_84c29), user, { user = it; tested = false }, mono = true)
        SwField(tr(R.string.s_password_8be3c), pass, { pass = it; tested = false }, password = true, placeholder = if (existing != null) tr(R.string.s_biarkan_kosong_bila_tidak_diubah_ce3a5) else "")
        SectionLabel(tr(R.string.s_grup_281f4))
        FlowChips { listOf(tr(R.string.s_core_68836), "POP", "Lab", tr(R.string.s_klien_be397)).forEach { g -> SelectChip(g, group == g) { group = if (group == g) "" else g } } }

        SectionLabel(tr(R.string.s_uji_koneksi_2890f))
        steps.forEach { s -> StepRow(s.label, s.state, s.detail, s.ms?.let { "${it} ms" }) }
        result?.let { (st, t) -> ResultBox(st, if (st == Status.ok) tr(R.string.s_tersambung_e20fc) else tr(R.string.s_belum_tersambung_8b208), t, Modifier.padding(top = 8.dp)) }

        if (ifaces.isNotEmpty() || existing?.wanInterface != null) {
            SectionLabel(tr(R.string.s_interface_wan_95da0))
            FlowChips { (ifaces.ifEmpty { listOfNotNull(existing?.wanInterface) }).forEach { i -> SelectChip(i, wan == i) { wan = i } } }
            SwField(tr(R.string.s_kapasitas_wan_mbps_ef11c), capacity, { capacity = it.filter(Char::isDigit).take(6) }, hint = tr(R.string.s_opsional_dipakai_untuk_persentase_beban_2eef9), mono = true, keyboard = KeyboardType.Number)
        }
        SectionLabel(tr(R.string.s_label_74341))
        FlowChips {
            RouterLabel.entries.forEach { l -> SelectChip(l.text, label == l) { label = l } }
        }
        Text(
            when (label) {
                RouterLabel.ReadOnly -> tr(R.string.s_baca_saja_semua_aksi_tulis_672ff)
                RouterLabel.Production -> tr(R.string.s_produksi_terapkan_selalu_dengan_jaring_0249b)
                else -> tr(R.string.s_uji_router_untuk_mencoba_aksi_bbe3d)
            },
            style = SwType.small, color = c.ink3,
        )
        SwToggle(tr(R.string.s_ingat_sandi_f16b8), rememberPw, { rememberPw = it }, detail = tr(R.string.s_nyala_sandi_disimpan_terenkripsi_keystor_163e8))
        Text(tr(R.string.s_gunakan_hanya_pada_router_milikmu_ddba8), style = SwType.small, color = c.ink3, modifier = Modifier.padding(vertical = 8.dp))
    }
}

@Composable
fun ModelFormSheet(vm: AppViewModel, autoTest: Boolean = false, onClose: () -> Unit) {
    val c = Sw.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cur = vm.model.value
    var provider by remember { mutableStateOf(cur.provider.ifBlank { "openai" }) }
    var endpoint by remember { mutableStateOf(cur.endpoint.ifBlank { Providers.byId("openai")!!.endpoint }) }
    var protocol by remember { mutableStateOf(cur.protocol) }
    var key by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { vm.g.credStore.apiKey() }?.let { if (key.isEmpty()) key = it } }
    var model by remember { mutableStateOf(cur.model) }
    var toolModel by remember { mutableStateOf(cur.toolModel) }
    var toolsOk by remember { mutableStateOf(cur.toolsOk) }
    val suggestions = remember { mutableStateListOf<String>() }
    var listing by remember { mutableStateOf(false) }
    var listErr by remember { mutableStateOf<String?>(null) }
    val steps = remember { mutableStateListOf(Step(tr(R.string.s_endpoint_terjangkau_83932)), Step(tr(R.string.s_key_diterima_94a66)), Step(tr(R.string.s_model_merespons_streaming_89b7b)), Step(tr(R.string.s_format_openui_valid_8f867)), Step(tr(R.string.s_mendukung_tool_calling_agent_825ea))) }
    var testing by remember { mutableStateOf(false) }
    var passed by remember { mutableStateOf(false) }
    var ttft by remember { mutableStateOf<Long?>(null) }
    var formatOk by remember { mutableStateOf<Boolean?>(null) }
    var result by remember { mutableStateOf<Pair<Status, String>?>(null) }
    val needsKey = Providers.byId(provider)?.needsKey != false
    val eErr = EndpointPolicy.validate(endpoint)

    fun client() = run {
        vm.g.llmHost = endpoint.toHttpUrlOrNull()?.host
        LlmFactory.create(vm.g.http, protocol, endpoint.trim(), key.trim().ifBlank { null }, model.trim())
    }

    fun fetchModels() {
        listing = true; listErr = null
        scope.launch {
            runCatching { client().listModels() }
                .onSuccess { suggestions.clear(); suggestions.addAll(it.take(40)); if (it.isEmpty()) listErr = tr(R.string.s_endpoint_tidak_mengembalikan_daftar_keti_c7c94) }
                .onFailure { e -> listErr = ((e as? LlmError)?.userText ?: tr(R.string.s_gagal_mengambil_daftar_8e633)) + tr(R.string.s_ketik_nama_model_manual_a097d) }
            listing = false
        }
    }

    fun test() {
        testing = true; passed = false; result = null; ttft = null; formatOk = null
        for (i in steps.indices) steps[i] = steps[i].copy(state = StepState.Idle, detail = null, ms = null)
        scope.launch {
            // 1
            steps[0] = steps[0].copy(state = StepState.Running)
            val t0 = System.currentTimeMillis()
            val reach = withContext(Dispatchers.IO) { LlmFactory.reachable(endpoint.trim()) }
            steps[0] = steps[0].copy(state = if (reach) StepState.Ok else StepState.Fail, ms = System.currentTimeMillis() - t0)
            if (!reach) { result = Status.crit to tr(R.string.s_endpoint_tidak_terjangkau_periksa_url_ba45e); testing = false; return@launch }
            // 2
            steps[1] = steps[1].copy(state = StepState.Running)
            val t1 = System.currentTimeMillis()
            val keyRes = runCatching { client().listModels() }
            val kErr = keyRes.exceptionOrNull() as? LlmError
            when {
                keyRes.isSuccess -> steps[1] = steps[1].copy(state = StepState.Ok, ms = System.currentTimeMillis() - t1, detail = "200")
                kErr?.kind == LlmError.Kind.Auth -> {
                    steps[1] = steps[1].copy(state = StepState.Fail, ms = System.currentTimeMillis() - t1, detail = "${kErr.code}")
                    result = Status.crit to tr(R.string.s_api_key_ditolak_48b25); testing = false; return@launch
                }
                // /models tidak ada di sebagian endpoint: diverifikasi lewat langkah 3.
                else -> steps[1] = steps[1].copy(state = StepState.Warn, ms = System.currentTimeMillis() - t1, detail = tr(R.string.s_daftar_model_tidak_tersedia_dicek_5e924))
            }
            // 3 + 4
            steps[2] = steps[2].copy(state = StepState.Running)
            val t2 = System.currentTimeMillis()
            val sb = StringBuilder()
            var first: Long? = null
            try {
                val sys = vm.g.context.assets.open("openui-system-prompt.txt").bufferedReader().use { it.readText() }
                client().stream(sys, listOf(LlmMessage("user", "Tes: tampilkan satu Notice berstatus ok berisi \"Model siap\".")), 400).collect { ev ->
                    if (ev is LlmEvent.Delta) { if (first == null) first = System.currentTimeMillis() - t2; sb.append(ev.text) }
                }
                ttft = first
                if (sb.isBlank()) throw LlmError(LlmError.Kind.Server, null, tr(R.string.s_jawaban_kosong_04d6a))
                steps[2] = steps[2].copy(state = StepState.Ok, ms = System.currentTimeMillis() - t2, detail = first?.let { tr(R.string.s_token_pertama_ms_dc250, it) })
                passed = true
                steps[3] = steps[3].copy(state = StepState.Running)
                val check = OpenUIValidator.check(vm.g.chat.stripFences(sb.toString()))
                formatOk = check.ok
                steps[3] = steps[3].copy(state = if (check.ok) StepState.Ok else StepState.Warn, detail = if (check.ok) null else check.errors.firstOrNull())
                // 5: tool calling (agent). Gagal ≠ tidak bisa dipakai: app memakai mode lama (Query saja).
                steps[4] = steps[4].copy(state = StepState.Running)
                val t4 = System.currentTimeMillis()
                val tool = runCatching { id.smartwimbox.domain.agent.ToolSupportProbe.run(client()) }
                toolsOk = tool.getOrNull()
                steps[4] = steps[4].copy(
                    state = if (toolsOk == true) StepState.Ok else StepState.Warn, ms = System.currentTimeMillis() - t4,
                    detail = when { toolsOk == true -> tr(R.string.s_panggilan_tool_diterima_f72d5); tool.isFailure -> (tool.exceptionOrNull() as? LlmError)?.userText ?: tr(R.string.s_gagal_diuji_4ed57); else -> tr(R.string.s_model_tidak_memanggil_tool_54e8c) },
                )
                result = when {
                    !check.ok -> Status.warn to tr(R.string.s_bisa_dipakai_tapi_kurang_andal_0743a)
                    toolsOk != true -> Status.warn to tr(R.string.s_bisa_dipakai_dalam_mode_lama_35439)
                    else -> Status.ok to tr(R.string.s_model_siap_untuk_agent_respons_6abc4, "%.1f".format((first ?: 0) / 1000.0))
                }
            } catch (e: LlmError) {
                steps[2] = steps[2].copy(state = StepState.Fail, ms = System.currentTimeMillis() - t2, detail = e.message?.take(80))
                result = Status.crit to e.userText
            } finally {
                testing = false
            }
        }
    }

    SwSheet(
        tr(R.string.s_model_ai_01d7e), onClose,
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SwButton(tr(R.string.s_uji_model_e68b7), { test() }, Modifier.weight(1f), enabled = eErr == null && model.isNotBlank() && (!needsKey || key.isNotBlank()) && !testing, loading = testing)
                SwButton(tr(R.string.s_simpan_87dd9), {
                    scope.launch {
                        withContext(Dispatchers.IO) { vm.g.credStore.setApiKey(if (needsKey) key.trim() else null) }
                        vm.g.prefs.setModel(ModelProfile(provider, endpoint.trim(), model.trim(), protocol, ttft, formatOk, System.currentTimeMillis(), toolsOk, toolModel.trim()))
                        onClose()
                    }
                }, Modifier.weight(1f), kind = BtnKind.Primary, enabled = passed && !testing)
            }
        },
    ) {
        SectionLabel(tr(R.string.s_penyedia_fb8f2))
        FlowChips {
            Providers.all.forEach { p ->
                SelectChip(p.label, provider == p.id) {
                    provider = p.id; protocol = p.protocol; passed = false
                    if (p.endpoint.isNotBlank() || p.id == "other") endpoint = p.endpoint
                    suggestions.clear()
                }
            }
        }
        SwField(tr(R.string.s_endpoint_92ec6), endpoint, { endpoint = it; passed = false }, error = if (endpoint.isBlank()) null else eErr, mono = true, keyboard = KeyboardType.Uri, placeholder = "https://…")
        SwField(
            tr(R.string.s_api_key_cf678), key, { key = it; passed = false }, password = true, enabled = needsKey, mono = true,
            placeholder = if (needsKey) "" else tr(R.string.s_tidak_perlu_untuk_penyedia_ini_c4c8b),
            hint = tr(R.string.s_hanya_dikirim_ke_endpoint_di_21bc7),
            trailing = {
                Text("TEMPEL", style = SwType.label, color = c.ink2, modifier = Modifier.clickable(role = Role.Button) {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim()?.let { key = it; passed = false }
                }.padding(8.dp))
            },
        )
        SwField(tr(R.string.s_model_68c2c), model, { model = it; passed = false }, mono = true, placeholder = tr(R.string.s_ketik_atau_ambil_daftar_f73e1))
        Text(
            if (listing) tr(R.string.s_mengambil_daftar_1a6e2) else tr(R.string.s_ambil_daftar_dari_endpoint_dbb88), style = SwType.buttonSm.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline), color = c.ink,
            modifier = Modifier.clickable(enabled = !listing && eErr == null, role = Role.Button) { fetchModels() }.padding(vertical = 10.dp),
        )
        listErr?.let { Text(it, style = SwType.small, color = c.warn) }
        if (suggestions.isNotEmpty()) FlowChips {
            suggestions.filter { model.isBlank() || it.contains(model, true) }.take(12).forEach { m -> SelectChip(m, model == m) { model = m; passed = false } }
        }
        SwField(tr(R.string.s_model_cepat_untuk_putaran_alat_590fb), toolModel, { toolModel = it }, mono = true, placeholder = "kosong = model utama",
            hint = tr(R.string.s_model_kedua_yang_lebih_murah_ccb68))
        LaunchedEffect(Unit) { if (autoTest && model.isNotBlank() && eErr == null && (!needsKey || key.isNotBlank() || vm.g.credStore.apiKey() != null)) { delay(300); test() } }
        SectionLabel(tr(R.string.s_uji_model_e68b7))
        steps.forEach { s -> StepRow(s.label, s.state, s.detail, s.ms?.let { "${it} ms" }) }
        result?.let { (st, t) -> ResultBox(st, if (st == Status.crit) tr(R.string.s_belum_bisa_dipakai_8f26b) else tr(R.string.s_hasil_uji_f1cdc), t, Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(10.dp))
    }
}

