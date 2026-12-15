package id.smartwimbox.ui

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.smartwimbox.data.router.ConnPhase
import id.smartwimbox.ui.components.HRule
import id.smartwimbox.ui.components.IconTone
import id.smartwimbox.ui.components.SwIcon
import id.smartwimbox.ui.components.SwIconView
import id.smartwimbox.ui.components.SwLogo
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import id.smartwimbox.ui.components.Led
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.components.Tape
import id.smartwimbox.ui.screens.PantauScreen
import id.smartwimbox.ui.screens.RiwayatScreen
import id.smartwimbox.ui.screens.RouterPicker
import id.smartwimbox.ui.screens.RouterScreen
import id.smartwimbox.ui.screens.TanyaScreen
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwShapes
import id.smartwimbox.ui.theme.SwType
import kotlinx.coroutines.delay

@Composable
fun AppShell(vm: AppViewModel) {
    val c = Sw.c
    val confirm by vm.confirm.collectAsStateWithLifecycle()
    val picker by vm.pickerOpen.collectAsStateWithLifecycle()
    val screen by vm.screen.collectAsStateWithLifecycle()

    Box(Modifier.fillMaxSize().background(c.paper)) {
        // Bagian 1: layar terkunci → Login → aplikasi. Null = memutuskan (frame pertama, kertas kosong).
        when (screen) {
            null -> Unit
            Screen.Locked -> id.smartwimbox.ui.screens.LockScreen(vm)
            Screen.Login -> id.smartwimbox.ui.screens.LoginScreen(vm)
            Screen.Main -> MainContent(vm)
        }
        ToastHost(vm, Modifier.align(Alignment.BottomCenter))
    }

    if (screen == Screen.Main) {
        if (picker) RouterPicker(vm)
        confirm?.let { ConfirmSheet(vm, it) }
        val pingTargets by vm.pingTargetsOpen.collectAsStateWithLifecycle()
        if (pingTargets) id.smartwimbox.ui.screens.PingTargetsSheet(vm) { vm.pingTargetsOpen.value = false }
        val ifaceSheet by vm.ifaceSheet.collectAsStateWithLifecycle()
        ifaceSheet?.let { n -> id.smartwimbox.ui.screens.IfaceLiveSheet(vm, n) { vm.ifaceSheet.value = null } }
        val export by vm.export.collectAsStateWithLifecycle()
        export?.let { ex -> id.smartwimbox.ui.report.ReportExportSheet(vm, ex) { vm.export.value = null } }
        MainOverlays(vm)
    }
}

/** Lembar tambahan aplikasi utama (Bagian 6/10 menambah di sini). */
@Composable
private fun MainOverlays(vm: AppViewModel) {
    val crud by vm.crud.collectAsStateWithLifecycle()
    crud?.let { CrudSheet(vm, it) }
    val scriptUi by vm.script.collectAsStateWithLifecycle()
    scriptUi?.let { ScriptSheet(vm, it) }
    val pending by vm.pendingSafe.collectAsStateWithLifecycle()
    pending?.let { PendingSafeSheet(vm, it) }
}

/** Bagian 6.6d: jadwal sw-rb-* yang ditemukan saat login. Tidak ada jadwal yang tertinggal diam-diam. */
@Composable
private fun PendingSafeSheet(vm: AppViewModel, c: id.smartwimbox.domain.crud.DeadMan.Check) {
    SwSheet(tr(R.string.s_perubahan_menunggu_konfirmasi_55c3e), { vm.pendingSafe.value = null }) {
        c.pending.forEach { aid ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(id.smartwimbox.domain.crud.DeadMan.name(aid), style = SwType.mono, color = Sw.c.ink, modifier = Modifier.weight(1f))
                SwButton(tr(R.string.s_buka_a82a3), { vm.pendingSafe.value = null; vm.resumeSafe(aid) }, small = true, kind = id.smartwimbox.ui.components.BtnKind.Primary)
            }
        }
        if (c.unknown.isNotEmpty()) {
            Text(tr(R.string.s_jadwal_pembatalan_dari_hp_sesi_12332), style = SwType.small, color = Sw.c.ink2, modifier = Modifier.padding(vertical = 6.dp))
            c.unknown.forEach { aid ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(id.smartwimbox.domain.crud.DeadMan.name(aid), style = SwType.mono, color = Sw.c.ink, modifier = Modifier.weight(1f))
                    SwButton(tr(R.string.s_hapus_jadwal_de0e6), { vm.removeUnknownSchedule(aid) }, small = true, kind = id.smartwimbox.ui.components.BtnKind.Danger)
                }
            }
        }
    }
}

@Composable
private fun MainContent(vm: AppViewModel) {
    val c = Sw.c
    val tab by vm.tab.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val conn by vm.conn.collectAsStateWithLifecycle()
        Column(Modifier.fillMaxSize()) {
            // Header V4: logo + nama + pill router (Led + nama + chevron). Ketuk pill = bottom sheet router.
            Row(
                Modifier.fillMaxWidth().background(c.paper).statusBarsPadding().padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val r = active
                val st = r?.let { conn[it.id] }
                val ledStatus = when (st?.phase) {
                    ConnPhase.Warm -> Status.ok; ConnPhase.Connecting -> Status.warn; ConnPhase.Failed -> Status.crit; else -> Status.off
                }
                SwLogo()
                Text("SmartWimbox", style = SwType.routerName, color = c.ink, maxLines = 1)
                Spacer(Modifier.weight(1f))
                if (r?.readOnly == true) Tape(tr(R.string.s_baca_d293f), status = Status.warn)
                Box(
                    Modifier.heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClickLabel = tr(R.string.s_pilih_router_6a30b)) { vm.pickerOpen.value = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        Modifier.height(36.dp).clip(SwShapes.button).background(c.card).border(1.dp, c.rule, SwShapes.button)
                            .padding(start = 10.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Led(ledStatus, blink = st?.phase == ConnPhase.Connecting)
                        Text(
                            r?.name ?: tr(R.string.s_tambah_router_c00b3), style = SwType.title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 140.dp),
                        )
                        SwIconView(SwIcon.chevron, size = 18.dp)
                    }
                }
            }
            HRule(strong = true)
            // State tiap tab (posisi scroll, dashboard terpilih, input) dipertahankan saat berpindah tab.
            val tabs = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            Box(Modifier.weight(1f)) {
                tabs.SaveableStateProvider(tab.name) {
                    when (tab) {
                        Tab.Pantau -> PantauScreen(vm)
                        Tab.Tanya -> TanyaScreen(vm)
                        Tab.Riwayat -> RiwayatScreen(vm)
                        Tab.Router -> RouterScreen(vm)
                    }
                }
            }
            // Bottom nav V4: 4 tab, ikon 24 + label, garis aktif 3dp di atas.
            HRule(strong = true)
            Row(Modifier.fillMaxWidth().background(c.paper).navigationBarsPadding()) {
                Tab.entries.forEach { t ->
                    val sel = t == tab
                    Column(
                        Modifier.weight(1f).height(64.dp)
                            .clickable(role = Role.Tab) { id.smartwimbox.util.UiPerf.tabTapped(t.name); vm.tab.value = t }
                            .semantics { selected = sel },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.fillMaxWidth().height(3.dp).background(if (sel) c.ink else c.paper))
                        Spacer(Modifier.weight(1f))
                        SwIconView(t.icon, size = 24.dp, tone = if (sel) IconTone.normal else IconTone.mute)
                        Spacer(Modifier.height(4.dp))
                        Text(t.label, style = SwType.nav, color = if (sel) c.ink else c.ink3)
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

}

/** Toast dengan Batalkan (PRD §25.5); tampil di semua layar (juga Login: hapus router + Urungkan). */
@Composable
private fun ToastHost(vm: AppViewModel, modifier: Modifier) {
    val c = Sw.c
    val toast by vm.toast.collectAsStateWithLifecycle()
        AnimatedVisibility(toast != null, enter = fadeIn(), exit = fadeOut(), modifier = modifier.padding(bottom = 80.dp).navigationBarsPadding()) {
            val t = toast ?: return@AnimatedVisibility
            LaunchedEffect(t.id) { delay(t.durationMs ?: if (t.undoActionId != null || t.undoRouter != null || t.undo != null) 6_000 else 3_500); if (vm.toast.value?.id == t.id) vm.toast.value = null }
            Row(
                Modifier.padding(horizontal = 14.dp).fillMaxWidth().clip(SwShapes.module).background(c.tapeBg)
                    .border(1.dp, c.tapeBg, SwShapes.module).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Led(if (t.ok) Status.ok else Status.crit)
                Text(t.text, style = SwType.small, color = c.tapeInk, modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 10.dp), maxLines = 3, overflow = TextOverflow.Ellipsis)
                t.undoActionId?.let { id -> SwButton(tr(R.string.s_batalkan_dbe47), { vm.toast.value = null; vm.undo(id) }, small = true) }
                t.undoRouter?.let { r -> SwButton(tr(R.string.s_urungkan_1b8cf), { vm.restoreRouter(r) }, small = true) }
                t.undo?.let { u -> SwButton(t.undoLabel ?: tr(R.string.s_urungkan_1b8cf), { vm.toast.value = null; u() }, small = true) }
            }
        }
}

