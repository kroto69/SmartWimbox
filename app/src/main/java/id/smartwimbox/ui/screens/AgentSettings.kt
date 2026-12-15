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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.smartwimbox.domain.Fmt
import id.smartwimbox.ui.AppViewModel
import id.smartwimbox.ui.SwSheet
import id.smartwimbox.ui.components.BtnKind
import id.smartwimbox.ui.components.HRule
import id.smartwimbox.ui.components.Led
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType

/** Pengaturan → Contoh & pelajaran AI (ADR-019 §8): lihat dan hapus. */
@Composable
fun AgentMemorySheet(vm: AppViewModel, onClose: () -> Unit) {
    val c = Sw.c
    val items by vm.agentMemory.collectAsStateWithLifecycle()
    SwSheet(tr(R.string.s_contoh_pelajaran_ai_d1f64), onClose, footer = {
        SwButton(tr(R.string.s_hapus_semua_b0851), { vm.clearAgentMemory() }, Modifier.fillMaxWidth(), kind = BtnKind.Danger, enabled = items.isNotEmpty(), fill = true)
    }) {
        if (items.isEmpty()) Text(tr(R.string.s_belum_ada_ketuk_pada_jawaban_62fcf), style = SwType.body, color = c.ink2, modifier = Modifier.padding(vertical = 8.dp))
        listOf("example" to tr(R.string.s_contoh_607a1), "lesson" to tr(R.string.s_pelajaran_koreksi_77c62)).forEach { (kind, label) ->
            val list = items.filter { it.kind == kind }
            if (list.isNotEmpty()) {
                Text("$label · ${list.size}", style = SwType.label, color = c.ink3, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
                list.forEach { m ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(m.question, style = SwType.title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(m.content, style = SwType.small, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        SwButton(tr(R.string.s_hapus_9d053), { vm.deleteAgentMemory(m.id) }, small = true)
                    }
                    HRule()
                }
            }
        }
    }
}

/** Model AI → Log permintaan AI (ADR-021): asal, kode HTTP asli, Retry-After, header batas laju, permintaan/menit. */
@Composable
fun LlmLogSheet(vm: AppViewModel, onClose: () -> Unit) {
    val c = Sw.c
    val rows by vm.llmLog.collectAsStateWithLifecycle()
    val now = System.currentTimeMillis()
    val perMin = rows.count { now - it.at < 60_000 }
    val n429 = rows.count { it.httpCode == 429 }
    SwSheet(tr(R.string.s_log_permintaan_ai_53606), onClose) {
        Text(tr(R.string.s_permintaan_menit_terakhir_terbaru_kali_1cbe6, perMin, rows.size, n429), style = SwType.mono, color = c.ink, modifier = Modifier.padding(vertical = 6.dp))
        Text(tr(R.string.s_tanpa_isi_pesan_dan_tanpa_71440), style = SwType.small, color = c.ink3)
        rows.forEach { r ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Led(when { r.httpCode in 200..299 -> Status.ok; r.httpCode == 429 -> Status.warn; else -> Status.crit })
                Column(Modifier.weight(1f)) {
                    Text(tr(R.string.s_http_ms_3a046, Fmt.hm(r.at), r.origin, r.round, r.httpCode ?: "-", r.ms), style = SwType.mono, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull("${r.provider}/${r.model}", "${r.promptChars} krkt", "${r.tools} tool".takeIf { r.tools > 0 }, r.retryAfterSec?.let { tr(R.string.s_retry_after_dtk_06687, it) }, r.rateHeaders.takeIf { it.isNotBlank() }, r.error.takeIf { it.isNotBlank() }).joinToString(" · "),
                        style = SwType.monoSmall, color = c.ink2, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            HRule()
        }
    }
}
