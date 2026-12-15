package id.smartwimbox.ui.screens

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.smartwimbox.data.db.RouterEntity
import id.smartwimbox.data.db.ScriptEntity
import id.smartwimbox.domain.script.Risk
import id.smartwimbox.ui.AppViewModel
import id.smartwimbox.domain.Fmt
import id.smartwimbox.ui.components.HRule
import id.smartwimbox.ui.components.Module
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.components.Tape
import id.smartwimbox.ui.report.ScriptExport
import id.smartwimbox.ui.status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType

/**
 * Bagian 10.6: Pustaka script di tab Router. Draf & script yang pernah dijalankan; Jalankan = pratinjau + analisis
 * ulang di router aktif; ekspor .rsc (penanda {{PWn}} tetap, tanpa sandi).
 */
@Composable
fun ScriptLibrary(vm: AppViewModel, r: RouterEntity) {
    val c = Sw.c
    val all by vm.scriptLibrary.collectAsStateWithLifecycle()
    val routers by vm.routers.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var exporting by remember { mutableStateOf<ScriptEntity?>(null) }
    val saver = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val s = exporting ?: return@rememberLauncherForActivityResult
        if (uri != null) vm.showToast(if (ScriptExport.write(ctx, uri, ScriptExport.rsc(s, routers.firstOrNull { it.id == s.routerId }?.name ?: "?"))) tr(R.string.s_script_diekspor_42d3b) else tr(R.string.s_gagal_menyimpan_file_51cd6))
        exporting = null
    }
    Module(tr(R.string.s_pustaka_script_a79bf), heading = tr(R.string.s_mode_script_cf1e0)) {
        Text(
            tr(R.string.s_minta_di_tanya_mis_buatkan_56ffe),
            style = SwType.small, color = c.ink2, modifier = Modifier.padding(vertical = 4.dp),
        )
        if (all.isEmpty()) Text(tr(R.string.s_belum_ada_script_4295e), style = SwType.small, color = c.ink3)
        all.take(20).forEachIndexed { i, s ->
            if (i > 0) HRule()
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(s.title, style = SwType.title, color = c.ink, modifier = Modifier.weight(1f))
                    Risk.entries.firstOrNull { it.label == s.risk }?.let { Tape(it.label, status = it.status()) }
                }
                if (s.purpose.isNotBlank()) Text(s.purpose, style = SwType.small, color = c.ink2)
                val rn = routers.firstOrNull { it.id == s.routerId }?.name ?: tr(R.string.s_router_lain_84e8c)
                Text("$rn · ${Fmt.dayHm(s.createdAt)} · ${statusText(s)}", style = SwType.monoSmall, color = c.ink3)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                    SwButton(tr(R.string.s_pratinjau_di_c5635, r.name), { vm.openScript(s.title, s.purpose, s.script, reuseId = s.id.takeIf { s.status == "draft" }) }, small = true)
                    SwButton(".rsc", { exporting = s; saver.launch(ScriptExport.fileName(rn, s.title)) }, small = true)
                    if (s.status == "draft") SwButton(tr(R.string.s_hapus_9d053), { vm.deleteScript(s.id) }, small = true)
                }
            }
        }
    }
}

private fun statusText(s: ScriptEntity) = when (s.status) {
    "draft" -> "draf"; "applied" -> "dijalankan" + (s.lastResult.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""); "undone" -> "diurungkan"; "failed" -> "gagal"; else -> s.status
} + (s.backupName?.let { tr(R.string.s_backup_7ec0e, it) } ?: "")
