package id.smartwimbox.ui.screens

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.smartwimbox.data.db.RouterEntity
import id.smartwimbox.data.llm.Providers
import id.smartwimbox.data.router.ConnPhase
import id.smartwimbox.ui.AppViewModel
import id.smartwimbox.ui.FlowChips
import id.smartwimbox.ui.SectionLabel
import id.smartwimbox.ui.SelectChip
import id.smartwimbox.ui.SwSheet
import id.smartwimbox.ui.SwToggle
import id.smartwimbox.ui.Tab
import id.smartwimbox.ui.components.BtnKind
import id.smartwimbox.ui.components.HRule
import id.smartwimbox.ui.components.KvRow
import id.smartwimbox.ui.components.Led
import id.smartwimbox.ui.components.Module
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.components.Tape
import id.smartwimbox.domain.LocalScreens
import id.smartwimbox.ui.components.IconBox
import id.smartwimbox.ui.components.IconTone
import id.smartwimbox.ui.components.Lbl
import id.smartwimbox.ui.components.Pill
import id.smartwimbox.ui.components.SwIcon
import id.smartwimbox.ui.components.SwIconView
import id.smartwimbox.ui.components.cardShadow
import id.smartwimbox.ui.theme.Category
import id.smartwimbox.ui.theme.SwShapes
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.ui.draw.clip
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType

/** Tab Router: daftar router, model AI, tampilan (PRD §25.1, §25.2, §24.7). */
@Composable
fun RouterScreen(vm: AppViewModel) {
    val c = Sw.c
    val routers by vm.routers.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val conn by vm.conn.collectAsStateWithLifecycle()
    val model by vm.model.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    var form by remember { mutableStateOf<RouterEntity?>(null) }
    var formOpen by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<RouterEntity?>(null) }
    var modelOpen by remember { mutableStateOf(false) }
    var modelAutoTest by remember { mutableStateOf(false) }
    val openReq by vm.openModelSettings.collectAsStateWithLifecycle()
    LaunchedEffect(openReq) { if (openReq) { modelAutoTest = vm.consumeModelTestRequest(); modelOpen = true; vm.openModelSettings.value = false } }
    var memoryOpen by remember { mutableStateOf(false) }
    var llmLogOpen by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        active?.let { r ->
            RouterInfoCard(vm, r, conn[r.id]?.phase)
            // Interface: Query baca sekali (cache-first lewat tool cache), tanpa interval polling.
            id.smartwimbox.ui.AnswerView(vm, LocalScreens.routerInterfaces(), streaming = false, readOnly = true, keepKey = "router-if:${r.id}")
            Module(tr(R.string.s_kontrol_cepat_f6bd3), icon = SwIcon.settings) {
                Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SwButton(tr(R.string.s_ping_6b68e), { vm.tab.value = Tab.Tanya; vm.ask(tr(R.string.s_cek_latensi_683af)) }, Modifier.weight(1f), kind = BtnKind.Primary, icon = SwIcon.latency, fill = true)
                    SwButton("Uji", { form = r; formOpen = true }, Modifier.weight(1f), icon = SwIcon.refresh, fill = true)
                    SwButton(tr(R.string.s_ganti_0dfd0), { vm.pickerOpen.value = true }, Modifier.weight(1f), icon = SwIcon.router, fill = true)
                }
            }
        }
        Module(tr(R.string.s_router_6dcf1), source = "${routers.size} tersimpan", contentPadding = false, footer = {
            SwButton(tr(R.string.s_tambah_router_c00b3), { form = null; formOpen = true }, kind = BtnKind.Primary, icon = SwIcon.plus)
        }) {
            if (routers.isEmpty()) Text(tr(R.string.s_belum_ada_router_acb9f), style = SwType.body, color = c.ink2, modifier = Modifier.padding(12.dp))
            routers.forEach { r ->
                RouterRow(r, r.id == active?.id, conn[r.id]?.phase, onClick = { vm.setActive(r.id) }, onMenu = { menuFor = r })
                HRule()
            }
        }

        active?.let { r ->
            Module(tr(R.string.s_router_aktif_4e3ab), heading = r.name) {
                SwToggle(
                    tr(R.string.s_mode_hanya_baca_05de4), r.readOnly, { vm.setReadOnly(r, it) },
                    detail = tr(R.string.s_semua_tombol_tulis_disembunyikan_dan_5ed67),
                )
            }
        }

        RouterPerfPanel(vm)

        Module(tr(R.string.s_model_ai_01d7e), source = if (model.configured) "siap" else tr(R.string.s_belum_diatur_0b111), footer = {
            SwButton(if (model.configured) tr(R.string.s_ubah_model_fe54a) else tr(R.string.s_atur_model_33ba7), { modelOpen = true }, kind = if (model.configured) BtnKind.Default else BtnKind.Primary)
        }) {
            Column(Modifier.padding(vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Led(if (model.configured) (if (model.formatOk == false) Status.warn else Status.ok) else Status.off)
                    Text(
                        if (model.configured) tr(R.string.s_siap_791fd) + (model.ttftMs?.let { tr(R.string.s_respons_pertama_dtk_d6ac2, "%.1f".format(it / 1000.0)) } ?: "") else tr(R.string.s_pertanyaan_umum_tetap_dijawab_tanpa_73a84),
                        style = SwType.body, color = c.ink,
                    )
                }
                if (model.configured) {
                    KvRow(tr(R.string.s_penyedia_fb8f2), Providers.byId(model.provider)?.label ?: model.provider)
                    KvRow("Endpoint", model.endpoint.substringAfter("://"))
                    KvRow(tr(R.string.s_model_68c2c), model.model)
                    val masked by produceState("…", model) { value = withContext(Dispatchers.IO) { maskedKey(vm) } }
                    KvRow(tr(R.string.s_api_key_cf678), masked)
                    if (model.toolModel.isNotBlank()) KvRow(tr(R.string.s_model_putaran_alat_f94fd), model.toolModel)
                    KvRow(tr(R.string.s_agent_tool_calling_13bb3), when (model.toolsOk) { true -> "didukung"; false -> tr(R.string.s_tidak_didukung_mode_lama_3ccae); null -> tr(R.string.s_belum_diuji_b64fa) })
                    if (model.formatOk == false) Text(tr(R.string.s_format_jawaban_kurang_andal_dengan_e7dbc), style = SwType.small, color = c.warn)
                    if (model.toolsOk == false) Text(tr(R.string.s_model_ini_tidak_mendukung_tool_bdb27), style = SwType.small, color = c.warn)
                    SwButton(tr(R.string.s_log_permintaan_ai_53606), { llmLogOpen = true }, Modifier.padding(top = 8.dp), small = true, icon = SwIcon.log)
                }
            }
        }

        active?.let { KelolaSection(vm, it) }
        active?.let { ScriptLibrary(vm, it) }

        Module(tr(R.string.s_masuk_keamanan_4f7bb), icon = SwIcon.key) {
            SwToggle(
                tr(R.string.s_masuk_otomatis_ke_router_terakhir_c9d8e), prefs.autoLogin, { vm.setAutoLogin(it) },
                detail = tr(R.string.s_mati_bawaan_setiap_app_dibuka_b924d),
            )
            SwToggle(
                tr(R.string.s_kunci_app_78ace), prefs.appLock, { vm.setAppLock(it) },
                detail = tr(R.string.s_biometrik_pin_perangkat_sebelum_layar_9b317),
            )
            active?.let { r ->
                SwButton(tr(R.string.s_keluar_dari_router_457ec), { vm.logout() }, Modifier.fillMaxWidth().padding(vertical = 8.dp), kind = BtnKind.Danger, fill = true)
                Text(tr(R.string.s_menutup_sesi_menghentikan_pembacaan_dan_8cd78, r.name), style = SwType.small, color = c.ink3, modifier = Modifier.padding(bottom = 8.dp))
            }
        }

        Module(tr(R.string.s_percakapan_ai_1dc00), icon = SwIcon.tanya) {
            SectionLabel(tr(R.string.s_riwayat_chat_6d069))
            FlowChips {
                listOf("save" to tr(R.string.s_simpan_ringkas_bc0d5), "session" to tr(R.string.s_hapus_saat_app_ditutup_2b276), "off" to tr(R.string.s_jangan_simpan_6d517)).forEach { (k, l) ->
                    SelectChip(l, prefs.chatMode == k) { if (prefs.chatMode != k) vm.setChatMode(k) }
                }
            }
            Text(
                when (prefs.chatMode) {
                    "session" -> tr(R.string.s_percakapan_hanya_di_memori_hp_74fb5)
                    "off" -> tr(R.string.s_percakapan_tidak_disimpan_dan_riwayat_f22a5)
                    else -> tr(R.string.s_percakapan_disimpan_di_hp_percakapan_a3619)
                },
                style = SwType.small, color = c.ink3, modifier = Modifier.padding(vertical = 6.dp),
            )
            SwToggle(
                tr(R.string.s_privasi_ketat_38cf7), prefs.strictPrivacy, { vm.setStrictPrivacy(it) },
                detail = tr(R.string.s_nyala_nama_pelanggan_diganti_alias_6d636),
            )
            SwToggle(
                tr(R.string.s_mode_demo_4d3f6), prefs.demoMode, { vm.setDemoMode(it) },
                detail = tr(R.string.s_panel_proses_agent_maksud_rencana_af4be),
            )
            SwButton(tr(R.string.s_contoh_pelajaran_ai_d1f64), { memoryOpen = true }, Modifier.fillMaxWidth().padding(vertical = 8.dp))
            Text(tr(R.string.s_dari_tombol_di_jawaban_disimpan_a69a0), style = SwType.small, color = c.ink3)
            SwButton(tr(R.string.s_hapus_kebiasaan_untuk_saran_f464f), { vm.clearHabits() }, Modifier.fillMaxWidth().padding(vertical = 8.dp))
            Text(tr(R.string.s_saran_chip_dihitung_dari_kebiasaanmu_38580), style = SwType.small, color = c.ink3, modifier = Modifier.padding(bottom = 8.dp))
        }

        Module(tr(R.string.s_tampilan_9444c)) {
            SectionLabel(tr(R.string.s_tema_6ae1b))
            FlowChips {
                listOf("system" to tr(R.string.s_ikuti_sistem_035bb), "light" to tr(R.string.s_terang_3cb30), "dark" to tr(R.string.s_gelap_5920c)).forEach { (k, l) -> SelectChip(l, prefs.theme == k) { vm.setTheme(k) } }
            }
            SectionLabel(tr(R.string.s_tab_awal_15dd9))
            FlowChips { listOf(Tab.Pantau, Tab.Tanya).forEach { t -> SelectChip(t.label, prefs.startTab.equals(t.name, true)) { vm.setStartTab(t) } } }
            // T6: bahasa app (berlaku langsung) dan bahasa jawaban AI (terpisah).
            val appLang = remember { id.smartwimbox.i18n.L10n.pref(vm.g.context) }
            SectionLabel(tr(R.string.s_lang_app))
            FlowChips {
                listOf("" to tr(R.string.s_ikuti_sistem_035bb), "id" to "Bahasa Indonesia", "en" to "English").forEach { (k, l) -> SelectChip(l, appLang == k) { vm.setAppLang(k) } }
            }
            SectionLabel(tr(R.string.s_lang_ai))
            FlowChips {
                listOf("" to tr(R.string.s_lang_follow_message), "id" to "Bahasa Indonesia", "en" to "English").forEach { (k, l) -> SelectChip(l, prefs.aiLang == k) { vm.setAiLang(k) } }
            }
            Text(tr(R.string.s_lang_ai_hint), style = SwType.small, color = c.ink3)
            Spacer(Modifier.height(10.dp))
        }

        Text(
            tr(R.string.s_smartwimbox_memakai_protokol_winbox_tcp_d596c),
            style = SwType.small, color = c.ink3,
        )
        Spacer(Modifier.height(24.dp))
    }

    if (formOpen) RouterFormSheet(vm, form) { formOpen = false }
    if (modelOpen) ModelFormSheet(vm, modelAutoTest) { modelOpen = false; modelAutoTest = false }
    if (memoryOpen) AgentMemorySheet(vm) { memoryOpen = false }
    if (llmLogOpen) LlmLogSheet(vm) { llmLogOpen = false }
    menuFor?.let { r ->
        SwSheet(r.name, { menuFor = null }) {
            SwButton(tr(R.string.s_uji_koneksi_ubah_22568), { form = r; formOpen = true; menuFor = null }, Modifier.fillMaxWidth())
            SwButton(tr(R.string.s_jadikan_aktif_0c8f7), { vm.setActive(r.id); menuFor = null }, Modifier.fillMaxWidth())
            SwButton(tr(R.string.s_hapus_9d053), { vm.deleteRouter(r); menuFor = null }, Modifier.fillMaxWidth(), kind = BtnKind.Danger)
            Spacer(Modifier.height(12.dp))
        }
    }
}

private fun maskedKey(vm: AppViewModel): String {
    val k = vm.g.credStore.apiKey() ?: return tr(R.string.s_tidak_ada_7446f)
    return if (k.length <= 8) "••••" else k.take(3) + "…••••" + k.takeLast(4)
}

@Composable
fun RouterRow(r: RouterEntity, active: Boolean, phase: ConnPhase?, onClick: () -> Unit, onMenu: () -> Unit) {
    val c = Sw.c
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(3.dp).height(64.dp).background(if (active) c.ink else c.card))
        Row(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Led(
                when (phase) { ConnPhase.Warm -> Status.ok; ConnPhase.Connecting -> Status.warn; ConnPhase.Failed -> Status.crit; else -> Status.off },
                blink = phase == ConnPhase.Connecting,
            )
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(r.name, style = SwType.title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (active) Pill(tr(R.string.s_aktif_89f29), id.smartwimbox.ui.theme.Category.cpu)
                    if (r.groupName.isNotBlank()) Tape(r.groupName.uppercase(), line = true)
                    if (r.readOnly) Tape("BACA", status = Status.warn)
                }
                Text(
                    listOfNotNull("${r.host}:${r.port}", r.lastVersion, r.lastSessionMode).joinToString(" · "),
                    style = SwType.monoSmall, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(r.lastLatencyMs?.let { "$it ms" } ?: "–", style = SwType.mono, color = c.ink2)
                Text(when (phase) { ConnPhase.Warm -> "hangat"; ConnPhase.Connecting -> "menyambung"; ConnPhase.Failed -> "gagal"; else -> "dingin" }, style = SwType.monoSmall, color = c.ink3)
            }
        }
        Box(Modifier.heightIn(min = 48.dp).fillMaxHeight().clickable(role = Role.Button, onClick = onMenu).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            SwIconView(SwIcon.chevronRight, tone = IconTone.mute, description = tr(R.string.s_menu_e2869, r.name))
        }
    }
}

/** Pemilih router cepat dari header (PRD §25.5). */
@Composable
fun RouterPicker(vm: AppViewModel) {
    val routers by vm.routers.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val conn by vm.conn.collectAsStateWithLifecycle()
    // Bagian 1: sama dengan layar Login, ringkas. Ketuk = masuk (progres inline); pindah menghentikan poller lama.
    SwSheet(tr(R.string.s_ganti_router_5e1ed), { vm.cancelLogin(); vm.pickerOpen.value = false }) {
        RouterLoginList(vm, routers, compact = true, onMenu = { vm.loginTo(it) })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 10.dp)) {
            SwButton(tr(R.string.s_layar_login_92b95), { vm.pickerOpen.value = false; vm.openLogin() })
            SwButton(tr(R.string.s_kelola_router_208c8), { vm.pickerOpen.value = false; vm.tab.value = Tab.Router })
        }
    }
}

/**
 * Kartu info router V4: model, versi, alamat, status sesi, dan 3 angka dari overview TERSIMPAN
 * (routers.lastOverviewJson, ditulis saat Pantau/router_overview berjalan). Tidak membaca router sendiri.
 * Total RAM tidak tersedia di Wimb0x (UNMAPPED), jadi yang tampil "Mem bebas" bila suhu tidak ada.
 */
@Composable
private fun RouterInfoCard(vm: AppViewModel, r: RouterEntity, phase: ConnPhase?) {
    val c = Sw.c
    val ov = remember(r.id, r.lastOverviewJson) { vm.g.tools.cachedOverview(r) }
    fun stat(vararg labels: String) = ov?.stats?.firstOrNull { s -> labels.any { s.label.equals(it, true) } }
    Column(
        Modifier.fillMaxWidth().cardShadow(c.shadow).clip(SwShapes.module).background(c.card).border(1.dp, c.rule, SwShapes.module).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconBox(SwIcon.router, Category.router, box = 36.dp)
            Column(Modifier.weight(1f)) {
                Text(r.name + (r.lastBoard?.let { " · $it" } ?: ""), style = SwType.hero, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(r.lastVersion?.let { tr(R.string.s_routeros_95243, it) }, r.host).joinToString(" · "),
                    style = SwType.monoSmall, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            when (phase) {
                ConnPhase.Warm -> Tape(tr(R.string.s_online_c3e83), status = Status.ok)
                ConnPhase.Connecting -> Tape(tr(R.string.s_menyambung_6440b), status = Status.warn)
                ConnPhase.Failed -> Tape(tr(R.string.s_gagal_224bc), status = Status.crit)
                else -> Tape(tr(R.string.s_dingin_1a2bd), line = true)
            }
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(stat("CPU"), stat(tr(R.string.s_uptime_6aafa)), stat(tr(R.string.s_suhu_9337b), tr(R.string.s_mem_bebas_9e987))).forEachIndexed { i, s ->
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(SwShapes.inner).background(c.paper).border(1.dp, c.rule, SwShapes.inner).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Lbl(s?.label ?: listOf("CPU", tr(R.string.s_uptime_6aafa), tr(R.string.s_suhu_9337b))[i])
                    Text(s?.let { (it.value + " " + it.unit).trim() } ?: "–", style = SwType.title.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Text(
            r.lastOverviewAt?.let { tr(R.string.s_data_dari_router_diambil_ba6ed, id.smartwimbox.domain.Fmt.ago(it)) } ?: tr(R.string.s_belum_ada_data_buka_pantau_c8292),
            style = SwType.source, color = c.ink3,
        )
    }
}
