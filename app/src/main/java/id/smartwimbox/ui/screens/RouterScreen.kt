package id.smartwimbox.ui.screens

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
            Module("Kontrol cepat", icon = SwIcon.settings) {
                Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SwButton("Ping", { vm.tab.value = Tab.Tanya; vm.ask("cek latensi") }, Modifier.weight(1f), kind = BtnKind.Primary, icon = SwIcon.latency, fill = true)
                    SwButton("Uji", { form = r; formOpen = true }, Modifier.weight(1f), icon = SwIcon.refresh, fill = true)
                    SwButton("Ganti", { vm.pickerOpen.value = true }, Modifier.weight(1f), icon = SwIcon.router, fill = true)
                }
            }
        }
        Module("Router", source = "${routers.size} tersimpan", contentPadding = false, footer = {
            SwButton("Tambah router", { form = null; formOpen = true }, kind = BtnKind.Primary, icon = SwIcon.plus)
        }) {
            if (routers.isEmpty()) Text("Belum ada router.", style = SwType.body, color = c.ink2, modifier = Modifier.padding(12.dp))
            routers.forEach { r ->
                RouterRow(r, r.id == active?.id, conn[r.id]?.phase, onClick = { vm.setActive(r.id) }, onMenu = { menuFor = r })
                HRule()
            }
        }

        active?.let { r ->
            Module("Router aktif", heading = r.name) {
                SwToggle(
                    "Mode hanya baca", r.readOnly, { vm.setReadOnly(r, it) },
                    detail = "Semua tombol tulis disembunyikan dan aksi ditolak. Disarankan untuk router produksi saat awal pakai.",
                )
            }
        }

        RouterPerfPanel(vm)

        Module("Model AI", source = if (model.configured) "siap" else "belum diatur", footer = {
            SwButton(if (model.configured) "Ubah model" else "Atur model", { modelOpen = true }, kind = if (model.configured) BtnKind.Default else BtnKind.Primary)
        }) {
            Column(Modifier.padding(vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Led(if (model.configured) (if (model.formatOk == false) Status.warn else Status.ok) else Status.off)
                    Text(
                        if (model.configured) "Siap" + (model.ttftMs?.let { " · respons pertama ${"%.1f".format(it / 1000.0)} dtk" } ?: "") else "Pertanyaan umum tetap dijawab tanpa model.",
                        style = SwType.body, color = c.ink,
                    )
                }
                if (model.configured) {
                    KvRow("Penyedia", Providers.byId(model.provider)?.label ?: model.provider)
                    KvRow("Endpoint", model.endpoint.substringAfter("://"))
                    KvRow("Model", model.model)
                    val masked by produceState("…", model) { value = withContext(Dispatchers.IO) { maskedKey(vm) } }
                    KvRow("API key", masked)
                    if (model.toolModel.isNotBlank()) KvRow("Model putaran alat", model.toolModel)
                    KvRow("Agent (tool calling)", when (model.toolsOk) { true -> "didukung"; false -> "tidak didukung · mode lama"; null -> "belum diuji" })
                    if (model.formatOk == false) Text("Format jawaban kurang andal dengan model ini.", style = SwType.small, color = c.warn)
                    if (model.toolsOk == false) Text("Model ini tidak mendukung tool calling: jawaban memakai mode lama. Pilih model lain untuk diagnosis yang lebih pintar.", style = SwType.small, color = c.warn)
                    SwButton("Log permintaan AI", { llmLogOpen = true }, Modifier.padding(top = 8.dp), small = true, icon = SwIcon.log)
                }
            }
        }

        active?.let { KelolaSection(vm, it) }
        active?.let { ScriptLibrary(vm, it) }

        Module("Masuk & keamanan", icon = SwIcon.key) {
            SwToggle(
                "Masuk otomatis ke router terakhir", prefs.autoLogin, { vm.setAutoLogin(it) },
                detail = "Mati (bawaan): setiap app dibuka, layar Login tampil dengan router terakhir paling atas, satu ketukan untuk masuk. Nyala: langsung ke Pantau dari cache.",
            )
            SwToggle(
                "Kunci app", prefs.appLock, { vm.setAppLock(it) },
                detail = "Biometrik/PIN perangkat sebelum layar Login. Tanpa server atau akun.",
            )
            active?.let { r ->
                SwButton("Keluar dari router", { vm.logout() }, Modifier.fillMaxWidth().padding(vertical = 8.dp), kind = BtnKind.Danger, fill = true)
                Text("Menutup sesi ${r.name}, menghentikan pembacaan, dan kembali ke layar Login.", style = SwType.small, color = c.ink3, modifier = Modifier.padding(bottom = 8.dp))
            }
        }

        Module("Percakapan & AI", icon = SwIcon.tanya) {
            SectionLabel("Riwayat chat")
            FlowChips {
                listOf("save" to "Simpan + ringkas", "session" to "Hapus saat app ditutup", "off" to "Jangan simpan").forEach { (k, l) ->
                    SelectChip(l, prefs.chatMode == k) { if (prefs.chatMode != k) vm.setChatMode(k) }
                }
            }
            Text(
                when (prefs.chatMode) {
                    "session" -> "Percakapan hanya di memori HP dan hilang saat app ditutup. Percakapan lama yang tersimpan tetap ada sampai dihapus."
                    "off" -> "Percakapan tidak disimpan dan Riwayat disembunyikan. Pesan hanya ada selama layar ini terbuka."
                    else -> "Percakapan disimpan di HP. Percakapan panjang diringkas otomatis supaya AI tetap ingat dengan biaya kecil."
                },
                style = SwType.small, color = c.ink3, modifier = Modifier.padding(vertical = 6.dp),
            )
            SwToggle(
                "Privasi ketat", prefs.strictPrivacy, { vm.setStrictPrivacy(it) },
                detail = "Nyala: nama pelanggan diganti alias (pelanggan-1, …) sebelum dikirim ke AI dan dikembalikan di layar. Selalu: sandi, API key, daftar pelanggan lengkap, log mentah, dan IP pelanggan (kecuali client yang ditanyakan) tidak pernah dikirim.",
            )
            SwButton("Contoh & pelajaran AI", { memoryOpen = true }, Modifier.fillMaxWidth().padding(vertical = 8.dp))
            Text("Dari tombol 👍/👎 di jawaban. Disimpan di HP saja, tanpa angka dan nama pelanggan.", style = SwType.small, color = c.ink3)
            SwButton("Hapus kebiasaan untuk saran", { vm.clearHabits() }, Modifier.fillMaxWidth().padding(vertical = 8.dp))
            Text("Saran chip dihitung dari kebiasaanmu di HP ini saja (jenis pertanyaan dan jam, tanpa data router).", style = SwType.small, color = c.ink3, modifier = Modifier.padding(bottom = 8.dp))
        }

        Module("Tampilan") {
            SectionLabel("Tema")
            FlowChips {
                listOf("system" to "Ikuti sistem", "light" to "Terang", "dark" to "Gelap").forEach { (k, l) -> SelectChip(l, prefs.theme == k) { vm.setTheme(k) } }
            }
            SectionLabel("Tab awal")
            FlowChips { listOf(Tab.Pantau, Tab.Tanya).forEach { t -> SelectChip(t.name, prefs.startTab.equals(t.name, true)) { vm.setStartTab(t) } } }
            Spacer(Modifier.height(10.dp))
        }

        Text(
            "SmartWimbox memakai protokol WinBox (TCP 8291). Gunakan hanya pada router milikmu atau yang kamu berwenang kelola. Password router dan API key disimpan terenkripsi di HP dan tidak pernah dikirim ke model AI.",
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
            SwButton("Uji koneksi / ubah", { form = r; formOpen = true; menuFor = null }, Modifier.fillMaxWidth())
            SwButton("Jadikan aktif", { vm.setActive(r.id); menuFor = null }, Modifier.fillMaxWidth())
            SwButton("Hapus", { vm.deleteRouter(r); menuFor = null }, Modifier.fillMaxWidth(), kind = BtnKind.Danger)
            Spacer(Modifier.height(12.dp))
        }
    }
}

private fun maskedKey(vm: AppViewModel): String {
    val k = vm.g.credStore.apiKey() ?: return "tidak ada"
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
                    if (active) Pill("Aktif", id.smartwimbox.ui.theme.Category.cpu)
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
            SwIconView(SwIcon.chevronRight, tone = IconTone.mute, description = "Menu ${r.name}")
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
    SwSheet("Ganti router", { vm.cancelLogin(); vm.pickerOpen.value = false }) {
        RouterLoginList(vm, routers, compact = true, onMenu = { vm.loginTo(it) })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 10.dp)) {
            SwButton("Layar login", { vm.pickerOpen.value = false; vm.openLogin() })
            SwButton("Kelola router", { vm.pickerOpen.value = false; vm.tab.value = Tab.Router })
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
                    listOfNotNull(r.lastVersion?.let { "RouterOS $it" }, r.host).joinToString(" · "),
                    style = SwType.monoSmall, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            when (phase) {
                ConnPhase.Warm -> Tape("Online", status = Status.ok)
                ConnPhase.Connecting -> Tape("Menyambung", status = Status.warn)
                ConnPhase.Failed -> Tape("Gagal", status = Status.crit)
                else -> Tape("Dingin", line = true)
            }
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(stat("CPU"), stat("Uptime"), stat("Suhu", "Mem bebas")).forEachIndexed { i, s ->
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(SwShapes.inner).background(c.paper).border(1.dp, c.rule, SwShapes.inner).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Lbl(s?.label ?: listOf("CPU", "Uptime", "Suhu")[i])
                    Text(s?.let { (it.value + " " + it.unit).trim() } ?: "–", style = SwType.title.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Text(
            r.lastOverviewAt?.let { "Data dari router, diambil ${id.smartwimbox.domain.Fmt.ago(it)}" } ?: "Belum ada data. Buka Pantau untuk membaca router.",
            style = SwType.source, color = c.ink3,
        )
    }
}
