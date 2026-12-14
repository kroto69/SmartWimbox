package id.smartwimbox.ui.screens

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
        "Target ping", onClose,
        footer = { SwButton("Selesai", { vm.pingNow(); onClose() }, Modifier.fillMaxWidth(), kind = BtnKind.Primary) },
    ) {
        Text(
            "Ping dijalankan dari router ke target ini tiap 10 detik selama Pantau terbuka. Maksimal ${PingLive.MAX_TARGETS} target.",
            style = SwType.small, color = c.ink2, modifier = Modifier.padding(bottom = 8.dp),
        )
        targets.forEachIndexed { i, t ->
            if (i > 0) HRule()
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t, style = SwType.mono, color = c.ink, modifier = Modifier.weight(1f))
                SwButton("Hapus", {
                    scope.launch { error = vm.removePingTarget(t); reload() }
                }, small = true, kind = BtnKind.Danger, icon = SwIcon.close, enabled = targets.size > 1)
            }
        }
        Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SwField("Tambah target", input, { input = it; error = null }, placeholder = "mis. 9.9.9.9 atau youtube.com", error = error)
            SwButton("Tambah", {
                scope.launch {
                    val e = vm.addPingTarget(input)
                    if (e == null) { input = ""; reload() } else error = e
                }
            }, enabled = input.isNotBlank() && targets.size < PingLive.MAX_TARGETS, icon = SwIcon.plus)
        }
    }
}
