package id.smartwimbox.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.smartwimbox.data.llm.LlmError
import id.smartwimbox.ui.AnswerView
import id.smartwimbox.ui.AppViewModel
import id.smartwimbox.ui.SelectChip
import id.smartwimbox.ui.SwField
import id.smartwimbox.ui.SwSheet
import id.smartwimbox.ui.Tab
import id.smartwimbox.ui.components.BtnKind
import id.smartwimbox.ui.components.Module
import id.smartwimbox.ui.components.ResultBox
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Tab Pantau: dashboard tersimpan per router (source OpenUI Lang, PRD §26.5). Query di dalamnya
 * menyegarkan sendiri selama layar terlihat. Tarik ke bawah = ambil ulang.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PantauScreen(vm: AppViewModel) {
    val c = Sw.c
    val active by vm.active.collectAsStateWithLifecycle()
    val dashboards by vm.dashboards.collectAsStateWithLifecycle()
    val r = active
    if (r == null) {
        EmptyRouter(vm)
        return
    }
    val cacheReady by vm.cacheReadyFor.collectAsStateWithLifecycle()
    var selected by rememberSaveable(r.id) { mutableStateOf<String?>(null) }
    val current = dashboards.firstOrNull { it.id == selected } ?: dashboards.firstOrNull()
    current?.let { HubSubscriptions(vm, r, it.source) }
    var refreshKey by rememberSaveable { mutableIntStateOf(0) }
    // "Coba lagi" / "Ping ulang" dari kartu: buat ulang sesi OpenUI dashboard supaya semua Query langsung jalan.
    val retry by vm.pantauRetry.collectAsStateWithLifecycle()
    LaunchedEffect(retry) { if (retry > 0) { current?.let { vm.kept.drop("dash:${it.id}:") }; refreshKey++ } }
    var refreshing by remember { mutableStateOf(false) }
    var editOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        LazyRow(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(dashboards, key = { it.id }) { d -> SelectChip(d.name, d.id == current?.id) { selected = d.id } }
            item { SelectChip("+ Buat", false) { vm.tab.value = Tab.Tanya } }
        }
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                vm.g.repo.invalidate(r.id)
                current?.let { vm.kept.drop("dash:${it.id}:") }
                refreshKey++
                scope.launch { delay(600); refreshing = false }
            },
            modifier = Modifier.weight(1f),
        ) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Tunggu cache hasil tool dari Room (beberapa ms) supaya frame pertama sudah berisi angka.
                if (current != null && cacheReady == r.id) {
                    item(key = current.id + refreshKey) {
                        key(current.id, current.source, refreshKey) {
                            AnswerView(
                                vm, current.source, streaming = false,
                                savedState = current.stateJson,
                                onState = { vm.saveDashboardState(current.id, it) },
                                dashboardMode = true, readOnly = r.readOnly,
                                keepKey = "dash:${current.id}:$refreshKey",
                            )
                        }
                    }
                    item(key = "tools") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                            SwButton("Pantau selama…", { vm.openMonitor() }, small = true, icon = id.smartwimbox.ui.components.SwIcon.gauge)
                            SwButton("Minta AI ubah", { editOpen = true }, small = true)
                            if (current.previousSource != null) SwButton("Kembalikan", { vm.revertDashboard(current) }, small = true)
                            if (!current.isDefault) SwButton("Hapus", { vm.deleteDashboard(current); selected = null }, small = true, kind = BtnKind.Danger)
                        }
                    }
                }
                item(key = "spacer") { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
    if (editOpen && current != null) EditDashboardSheet(vm, current) { editOpen = false }
}

@Composable
private fun EditDashboardSheet(vm: AppViewModel, d: id.smartwimbox.data.db.DashboardEntity, onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val r = vm.active.value ?: return
    SwSheet(
        "Ubah ${d.name}", onClose,
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (preview == null) {
                    SwButton("Batal", onClose, Modifier.weight(1f))
                    SwButton("Buat pratinjau", {
                        running = true; error = null
                        scope.launch {
                            vm.g.chat.editDashboard(r, d.source, text) { }.onSuccess { preview = it }.onFailure { e -> error = (e as? LlmError)?.userText ?: (e.message ?: "Gagal") }
                            running = false
                        }
                    }, Modifier.weight(1.4f), kind = BtnKind.Primary, enabled = text.isNotBlank(), loading = running)
                } else {
                    SwButton("Buang", { preview = null }, Modifier.weight(1f))
                    SwButton("Simpan", { vm.updateDashboard(d, preview!!); onClose() }, Modifier.weight(1.4f), kind = BtnKind.Primary)
                }
            }
        },
    ) {
        SwField("Perubahan", text, { text = it }, placeholder = "mis. tambahkan ping ke 9.9.9.9, hapus log")
        error?.let { ResultBox(Status.crit, "Tidak bisa mengubah", it) }
        preview?.let { p ->
            Text("Pratinjau", style = SwType.title, color = Sw.c.ink, modifier = Modifier.padding(vertical = 8.dp))
            Box { AnswerView(vm, p, streaming = false, dashboardMode = true, readOnly = true) }
        }
    }
}

@Composable
fun EmptyRouter(vm: AppViewModel) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Module("MULAI") {
            Column(Modifier.padding(vertical = 10.dp)) {
                Text("Tambah router pertamamu", style = SwType.hero, color = Sw.c.ink)
                Text(
                    "Isi IP router atau cari di LAN. App memakai protokol WinBox (port 8291). Gunakan hanya pada router milikmu atau yang kamu berwenang kelola.",
                    style = SwType.body, color = Sw.c.ink2, modifier = Modifier.padding(top = 6.dp),
                )
                SwButton("Tambah router", { vm.tab.value = Tab.Router }, Modifier.padding(top = 12.dp), kind = BtnKind.Primary)
            }
        }
    }
    LaunchedEffect(Unit) { }
}


/**
 * Bagian 2: selama Pantau TERLIHAT, berlangganan sumber DataHub yang dipakai dashboard ini. collectAsStateWithLifecycle
 * berhenti mengumpulkan di bawah STARTED; poller berhenti 5 dtk setelah pelanggan terakhir pergi. Kartu OpenUI
 * (Query) membaca nilai terakhir hub, jadi tiga kartu satu sumber = satu panggilan router per tick.
 */
@Composable
private fun HubSubscriptions(vm: AppViewModel, r: id.smartwimbox.data.db.RouterEntity, source: String) {
    val g = vm.g
    val H = id.smartwimbox.domain.datahub.DataHub
    if ("system_info" in source) {
        val f = remember(r.id) { g.hub.source(r.id, H.SYSTEM) { g.repo.systemInfo(r.id) } }
        f.collectAsStateWithLifecycle()
    }
    if ("traffic_live" in source || "network_summary" in source) {
        val f = remember(r.id) { g.hub.source(r.id, H.IFACE) { g.tools.live.loadIface(r.id) } }
        f.collectAsStateWithLifecycle()
    }
    if ("ping_live" in source) {
        val f = remember(r.id) { g.hub.source(r.id, H.PING) { g.pingLive.tick(r.id, false) } }
        f.collectAsStateWithLifecycle()
    }
}
