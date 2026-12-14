package id.smartwimbox.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.smartwimbox.data.db.RouterEntity
import id.smartwimbox.data.router.ConnPhase
import id.smartwimbox.domain.Fmt
import id.smartwimbox.domain.login.LoginLogic
import id.smartwimbox.domain.login.RouterLabel
import id.smartwimbox.ui.AppViewModel
import id.smartwimbox.ui.DeviceAuthResult
import id.smartwimbox.ui.LoginUi
import id.smartwimbox.ui.SwField
import id.smartwimbox.ui.SwSheet
import id.smartwimbox.ui.components.BtnKind
import id.smartwimbox.ui.components.HRule
import id.smartwimbox.ui.components.IconTone
import id.smartwimbox.ui.components.Led
import id.smartwimbox.ui.components.Module
import id.smartwimbox.ui.components.ResultBox
import id.smartwimbox.ui.components.StepRow
import id.smartwimbox.ui.components.StepState
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.components.SwIcon
import id.smartwimbox.ui.components.SwIconView
import id.smartwimbox.ui.components.SwLogo
import id.smartwimbox.ui.components.Tape
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType

/**
 * Layar Login (Bagian 1): layar pertama app, seperti jendela login WinBox. Daftar router tersimpan (terakhir
 * dipakai, lalu favorit), ketuk = masuk (sesi hangat dipakai ulang), tahan = Ubah/Tes/Favorit/Hapus.
 */
@Composable
fun LoginScreen(vm: AppViewModel) {
    val c = Sw.c
    val routers by vm.routers.collectAsStateWithLifecycle()
    var formOpen by remember { mutableStateOf(false) }
    var form by remember { mutableStateOf<RouterEntity?>(null) }
    var menuFor by remember { mutableStateOf<RouterEntity?>(null) }

    Column(Modifier.fillMaxSize().background(c.paper).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SwLogo()
            Column(Modifier.weight(1f)) {
                Text("SmartWimbox", style = SwType.routerName, color = c.ink)
                Text("Pilih router untuk masuk", style = SwType.small, color = c.ink3)
            }
        }
        HRule(strong = true)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Module("Router", source = "${routers.size} tersimpan", contentPadding = false, icon = SwIcon.router) {
                if (routers.isEmpty()) {
                    Text(
                        "Belum ada router. Tambah router pertama: isi host, user, dan sandi, lalu Tes koneksi.",
                        style = SwType.body, color = c.ink2, modifier = Modifier.padding(12.dp),
                    )
                }
                RouterLoginList(vm, routers, onMenu = { menuFor = it })
            }
            SwButton("Tambah router", { form = null; formOpen = true }, Modifier.fillMaxWidth(), kind = BtnKind.Primary, icon = SwIcon.plus, fill = true)
            Text(
                "Tahan baris router untuk Ubah, Tes, Favorit, atau Hapus. Gunakan hanya pada router milikmu atau yang kamu berwenang kelola.",
                style = SwType.small, color = c.ink3,
            )
            Spacer(Modifier.height(24.dp).navigationBarsPadding())
        }
    }

    if (formOpen) RouterFormSheet(vm, form) { formOpen = false }
    menuFor?.let { r ->
        RouterMenuSheet(vm, r, onEdit = { form = r; formOpen = true }) { menuFor = null }
    }
    PasswordPrompt(vm)
}

/** Daftar router + progres login inline. Dipakai layar Login dan pemilih router di header. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RouterLoginList(vm: AppViewModel, routers: List<RouterEntity>, compact: Boolean = false, onMenu: (RouterEntity) -> Unit) {
    val c = Sw.c
    val conn by vm.conn.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val login by vm.login.collectAsStateWithLifecycle()
    val lastId by vm.lastRouterId.collectAsStateWithLifecycle()
    val sorted = remember(routers, lastId) { LoginLogic.sort(routers, lastId ?: active?.id) }
    sorted.forEach { r ->
        val phase = conn[r.id]?.phase
        val led = when {
            phase == ConnPhase.Warm -> Status.ok
            phase == ConnPhase.Connecting || login?.routerId == r.id && login?.running == true -> Status.warn
            phase == ConnPhase.Failed -> Status.crit
            else -> Status.off
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp)
                .combinedClickable(role = Role.Button, onClickLabel = "Masuk ke ${r.name}", onLongClickLabel = "Menu ${r.name}", onLongClick = { onMenu(r) }) { vm.loginTo(r) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val isLast = r.id == (lastId ?: active?.id)
            Box(Modifier.width(if (isLast) 4.dp else 3.dp).height(64.dp).background(if (isLast) c.accent else c.card))
            Row(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Led(led, blink = led == Status.warn)
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(r.name, style = SwType.title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (isLast && !compact) Tape("TERAKHIR")
                        if (r.favorite) SwIconView(SwIcon.pin, size = 14.dp, tone = IconTone.mute)
                        val label = RouterLabel.of(r)
                        Tape(label.text.uppercase(), status = when (label) { RouterLabel.ReadOnly -> Status.warn; RouterLabel.Production -> Status.crit; else -> null }, line = label == RouterLabel.Test)
                    }
                    Text(
                        listOfNotNull(r.groupName.takeIf { it.isNotBlank() }, "${r.host}:${r.port}", r.lastVersion?.let { "v$it" }).joinToString(" · "),
                        style = SwType.monoSmall, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (!compact) Text(
                        listOfNotNull(
                            r.lastSessionMode?.let { if (it.contains("MD5", true) || it.startsWith("legacy", true)) "MD5" else "ECSRP5" },
                            r.lastConnectedAt?.let { "terakhir ${Fmt.ago(it)}" } ?: "belum pernah masuk",
                        ).joinToString(" · "),
                        style = SwType.monoSmall, color = c.ink3, maxLines = 1,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(r.lastLatencyMs?.let { "$it ms" } ?: "–", style = SwType.mono, color = c.ink2)
                    Text(when (phase) { ConnPhase.Warm -> "hangat"; ConnPhase.Connecting -> "menyambung"; ConnPhase.Failed -> "gagal"; else -> "dingin" }, style = SwType.monoSmall, color = c.ink3)
                }
            }
        }
        login?.takeIf { it.routerId == r.id && !it.needPassword }?.let { LoginProgress(vm, r, it) }
        HRule()
    }
}

@Composable
private fun LoginProgress(vm: AppViewModel, r: RouterEntity, ui: LoginUi) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
        LoginLogic.Step.entries.forEachIndexed { i, s ->
            val st = when {
                ui.error != null && i == ui.step -> StepState.Fail
                i < ui.step || ui.step >= 3 -> StepState.Ok
                i == ui.step && ui.running -> StepState.Running
                else -> StepState.Idle
            }
            StepRow(s.label, st, if (i == 1 && st == StepState.Running) "EC-SRP5, lalu MD5 bila router lama" else null, null)
        }
        ui.error?.let { ResultBox(Status.crit, "Belum masuk", it, Modifier.padding(top = 6.dp)) }
        Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ui.running && ui.error == null) SwButton("Batal", { vm.cancelLogin() }, small = true)
            else {
                SwButton("Coba lagi", { vm.loginTo(r) }, small = true, kind = BtnKind.Primary, icon = SwIcon.refresh)
                SwButton("Tutup", { vm.cancelLogin() }, small = true)
            }
        }
    }
}

/** Sandi diminta saat login bila "Ingat sandi" mati (tidak disimpan) atau sandi tersimpan hilang. */
@Composable
private fun PasswordPrompt(vm: AppViewModel) {
    val c = Sw.c
    val login by vm.login.collectAsStateWithLifecycle()
    val routers by vm.routers.collectAsStateWithLifecycle()
    val ui = login?.takeIf { it.needPassword } ?: return
    val r = routers.firstOrNull { it.id == ui.routerId } ?: return
    var pass by remember(ui.routerId) { mutableStateOf("") }
    SwSheet("Sandi ${r.name}", { vm.cancelLogin() }, footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SwButton("Batal", { vm.cancelLogin() }, Modifier.weight(1f))
            SwButton("Masuk", { vm.loginTo(r, pass) }, Modifier.weight(1f), kind = BtnKind.Primary, enabled = pass.isNotEmpty())
        }
    }) {
        Text("${r.username}@${r.host}:${r.port}", style = SwType.mono, color = c.ink2)
        SwField("Sandi", pass, { pass = it }, password = true)
        Text(
            if (r.rememberPassword) "Sandi disimpan terenkripsi di HP (Keystore)." else "\"Ingat sandi\" mati: sandi hanya dipakai selama app terbuka dan tidak disimpan.",
            style = SwType.small, color = c.ink3,
        )
        ui.error?.let { ResultBox(Status.crit, "Belum masuk", it, Modifier.padding(top = 6.dp)) }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
fun RouterMenuSheet(vm: AppViewModel, r: RouterEntity, onEdit: () -> Unit, onClose: () -> Unit) {
    SwSheet(r.name, onClose) {
        SwButton("Masuk", { vm.loginTo(r); onClose() }, Modifier.fillMaxWidth(), kind = BtnKind.Primary)
        SwButton("Ubah / Tes koneksi", { onEdit(); onClose() }, Modifier.fillMaxWidth())
        SwButton(if (r.favorite) "Hapus dari favorit" else "Jadikan favorit", { vm.toggleFavorite(r); onClose() }, Modifier.fillMaxWidth())
        SwButton("Hapus", { vm.deleteRouter(r); onClose() }, Modifier.fillMaxWidth(), kind = BtnKind.Danger)
        Spacer(Modifier.height(12.dp))
    }
}

/** Layar terkunci (kunci app aktif): biometrik/PIN perangkat sebelum layar Login. */
@Composable
fun LockScreen(vm: AppViewModel) {
    val c = Sw.c
    fun ask() = vm.requestAuth("Buka SmartWimbox", "Biometrik atau PIN perangkat") { res ->
        if (res == DeviceAuthResult.Ok || res == DeviceAuthResult.NotSecure) vm.unlocked()
    }
    LaunchedEffect(Unit) { ask() }
    Column(Modifier.fillMaxSize().background(c.paper).statusBarsPadding().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        SwLogo()
        Spacer(Modifier.height(12.dp))
        Text("SmartWimbox terkunci", style = SwType.routerName, color = c.ink)
        Spacer(Modifier.height(16.dp))
        SwButton("Buka kunci", { ask() }, kind = BtnKind.Primary)
    }
}
