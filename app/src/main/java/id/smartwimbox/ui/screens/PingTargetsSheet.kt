package id.smartwimbox.ui.screens

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import id.smartwimbox.domain.live.PingLive
import id.smartwimbox.ui.AppViewModel
import id.smartwimbox.ui.SwField
import id.smartwimbox.ui.SwSheet
import id.smartwimbox.ui.components.BtnKind
import id.smartwimbox.ui.components.HRule
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.components.SwIcon
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType
import kotlinx.coroutines.launch

/**
 * Atur target ping (Prompt C): tambah/hapus, maks 6, tersimpan per router di Room. Validasi ketat di
 * [id.smartwimbox.data.router.PingParser.safeTarget]. Target hanya dari input pengguna, bukan dari model.
 */
@Composable
fun PingTargetsSheet(vm: AppViewModel, onClose: () -> Unit) {
    val c = Sw.c
    val scope = rememberCoroutineScope()
    var targets by remember { mutableStateOf<List<String>>(emptyList()) }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { targets = vm.pingTargets() }
    fun reload() = scope.launch { targets = vm.pingTargets() }
    SwSheet(
        tr(R.string.s_target_ping_764f4), onClose,
        footer = { SwButton(tr(R.string.s_selesai_94388), { vm.pingNow(); onClose() }, Modifier.fillMaxWidth(), kind = BtnKind.Primary) },
    ) {
        Text(
            tr(R.string.s_ping_dijalankan_dari_router_ke_98d46, PingLive.MAX_TARGETS),
            style = SwType.small, color = c.ink2, modifier = Modifier.padding(bottom = 8.dp),
        )
        targets.forEachIndexed { i, t ->
            if (i > 0) HRule()
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t, style = SwType.mono, color = c.ink, modifier = Modifier.weight(1f))
                SwButton(tr(R.string.s_hapus_9d053), {
                    scope.launch { error = vm.removePingTarget(t); reload() }
                }, small = true, kind = BtnKind.Danger, icon = SwIcon.close, enabled = targets.size > 1)
            }
        }
        Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SwField(tr(R.string.s_tambah_target_4d45a), input, { input = it; error = null }, placeholder = tr(R.string.s_mis_9_9_9_9_45ab8), error = error)
            SwButton(tr(R.string.s_tambah_a44eb), {
                scope.launch {
                    val e = vm.addPingTarget(input)
                    if (e == null) { input = ""; reload() } else error = e
                }
            }, enabled = input.isNotBlank() && targets.size < PingLive.MAX_TARGETS, icon = SwIcon.plus)
        }
    }
}
