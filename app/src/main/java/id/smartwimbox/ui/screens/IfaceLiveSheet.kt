package id.smartwimbox.ui.screens

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import id.smartwimbox.domain.Fmt
import id.smartwimbox.ui.AppViewModel
import id.smartwimbox.ui.SwSheet
import id.smartwimbox.ui.components.Led
import id.smartwimbox.ui.components.Skeleton
import id.smartwimbox.ui.components.Sparkline
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * ADR-022: baris InterfaceList diketuk → grafik trafik live 60 dtk (titik tiap 2 dtk) untuk satu interface.
 * Membaca snapshot interface yang sama dengan Pantau (cache 1,5 dtk); berhenti begitu lembar ditutup.
 */
@Composable
fun IfaceLiveSheet(vm: AppViewModel, name: String, onClose: () -> Unit) {
    val c = Sw.c
    val rx = remember(name) { mutableStateListOf<Double>() }
    val tx = remember(name) { mutableStateListOf<Double>() }
    var state by remember(name) { mutableStateOf("") }
    var err by remember(name) { mutableStateOf<String?>(null) }
    vm.active.value?.let { id.smartwimbox.ui.screens.LivePush(vm, it.id, id.smartwimbox.data.router.RouterGateway.Live.Interface, id.smartwimbox.domain.datahub.DataHub.IFACE) }
    LaunchedEffect(name) {
        val r = vm.active.value ?: return@LaunchedEffect
        while (true) {
            val row = withContext(Dispatchers.IO) { runCatching { vm.g.repo.ifaceSnapshot(r.id, 1_500).ifaces.firstOrNull { it.info.name == name } } }
            row.onSuccess { i ->
                err = if (i == null) tr(R.string.s_interface_tidak_ditemukan_e0add) else null
                i?.let {
                    state = when { it.info.disabled -> "disabled"; it.info.running == false -> "down"; else -> "up" }
                    rx += (it.rxBps ?: 0).toDouble(); tx += (it.txBps ?: 0).toDouble()
                    while (rx.size > 30) rx.removeAt(0); while (tx.size > 30) tx.removeAt(0)
                }
            }.onFailure { err = tr(R.string.s_router_tidak_menjawab_26baa, it.message?.take(60)) }
            delay(2_000)
        }
    }
    SwSheet(tr(R.string.s_trafik_b14ad, name), onClose, footer = { SwButton(tr(R.string.s_tutup_06cde), onClose, Modifier.fillMaxWidth(), fill = true) }) {
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Led(when (state) { "up" -> Status.ok; "down" -> Status.crit; else -> Status.off }, blink = state.isEmpty())
                Text(state.ifBlank { "membaca…" } + tr(R.string.s_60_detik_terakhir_tiap_2_e66f2), style = SwType.small, color = c.ink2)
            }
            err?.let { Text(it, style = SwType.small, color = c.warn) }
            listOf(tr(R.string.s_unduh_rx_51a51) to rx, tr(R.string.s_unggah_tx_1b663) to tx).forEach { (label, pts) ->
                Row { Text(label, style = SwType.label, color = c.ink3, modifier = Modifier.weight(1f)); Text(pts.lastOrNull()?.let { Fmt.bps(it.toLong()) } ?: "–", style = SwType.mono, color = c.ink) }
                if (pts.size < 2) Skeleton(height = 48.dp) else Sparkline(pts.toList(), Modifier.fillMaxWidth().height(56.dp))
            }
        }
    }
}
