package id.smartwimbox.ui.screens

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.smartwimbox.data.router.RouterPerf
import id.smartwimbox.data.router.RouterReads
import id.smartwimbox.ui.AppViewModel
import id.smartwimbox.ui.Toast
import id.smartwimbox.ui.components.Module
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Angka SW_PERF di HP (docs/PERF-ROUTER.md). "Uji kecepatan" menjalankan urutan yang sama dengan harness PC
 * (RouterHarnessTest) lewat SessionPool, jadi termasuk antre Mutex seperti pemakaian nyata.
 * Yang ditampilkan/disalin hanya nama operasi dan angka.
 */
@Composable
fun RouterPerfPanel(vm: AppViewModel) {
    val c = Sw.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var table by remember { mutableStateOf("") }
    var running by remember { mutableStateOf<String?>(null) }
    val active by vm.active.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        while (true) {
            table = withContext(Dispatchers.Default) { RouterPerf.table("HP") }
            delay(2_000)
        }
    }

    fun bench() {
        val r = active ?: return
        scope.launch {
            val pool = vm.g.pool
            try {
                RouterPerf.reset()
                running = "login"
                pool.use(r.id, op = "bench") { RouterReads.identity(it) }
                running = tr(R.string.s_request_ringan_30_b03fc)
                repeat(30) { pool.use(r.id, op = "bench") { RouterReads.identity(it) } }
                running = "/system resource 30×"
                repeat(30) { pool.use(r.id, op = "bench") { RouterReads.systemInfo(it) } }
                running = tr(R.string.s_ppp_aktif_10_99855)
                repeat(10) { pool.use(r.id, 30_000, op = "bench") { RouterReads.pppActive(it) } }
                running = tr(R.string.s_interface_10_2e006)
                repeat(10) { pool.use(r.id, 15_000, op = "bench") { RouterReads.interfaceRows(it) } }
                running = tr(R.string.s_log_5_301f2)
                repeat(5) { pool.use(r.id, 15_000, op = "bench") { RouterReads.logs(it) } }
                vm.toast.value = Toast(tr(R.string.s_uji_kecepatan_selesai_92e24))
            } catch (e: Exception) {
                vm.toast.value = Toast(tr(R.string.s_uji_kecepatan_berhenti_f9416, (e as? id.smartwimbox.data.router.RouterError)?.userText ?: e.javaClass.simpleName), ok = false)
            } finally {
                running = null
                table = withContext(Dispatchers.Default) { RouterPerf.table("HP") }
            }
        }
    }

    Module("DIAGNOSTIK KONEKSI", source = "SW_PERF · hanya angka", footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SwButton(if (running != null) tr(R.string.s_berjalan_3edcd) else tr(R.string.s_uji_kecepatan_8559d), { bench() }, small = true, enabled = running == null && active != null, loading = running != null)
            SwButton(tr(R.string.s_salin_angka_f8141), {
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("SW_PERF", table))
                vm.toast.value = Toast(tr(R.string.s_angka_disalin_62e5e))
            }, small = true)
            SwButton("Reset", { RouterPerf.reset(); table = RouterPerf.table("HP") }, small = true, enabled = running == null)
        }
    }) {
        Column(Modifier.padding(vertical = 8.dp)) {
            running?.let { Text(tr(R.string.s_mengukur_d0142, it), style = SwType.small, color = c.ink2) }
            Text(
                table.ifBlank { tr(R.string.s_belum_ada_angka_8f83d) }, style = SwType.monoSmall, color = c.ink,
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp),
            )
        }
    }
}
