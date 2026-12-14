package id.smartwimbox.ui.screens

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
    SwSheet("Contoh & pelajaran AI", onClose, footer = {
        SwButton("Hapus semua", { vm.clearAgentMemory() }, Modifier.fillMaxWidth(), kind = BtnKind.Danger, enabled = items.isNotEmpty(), fill = true)
    }) {
        if (items.isEmpty()) Text("Belum ada. Ketuk 👍 pada jawaban yang pas, atau \"Bukan ini maksud saya\" untuk mengoreksi.", style = SwType.body, color = c.ink2, modifier = Modifier.padding(vertical = 8.dp))
        listOf("example" to "Contoh (👍)", "lesson" to "Pelajaran (koreksi)").forEach { (kind, label) ->
            val list = items.filter { it.kind == kind }
            if (list.isNotEmpty()) {
                Text("$label · ${list.size}", style = SwType.label, color = c.ink3, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
                list.forEach { m ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(m.question, style = SwType.title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(m.content, style = SwType.small, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        SwButton("Hapus", { vm.deleteAgentMemory(m.id) }, small = true)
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
    SwSheet("Log permintaan AI", onClose) {
        Text("$perMin permintaan/menit terakhir · ${rows.size} terbaru · $n429 kali 429", style = SwType.mono, color = c.ink, modifier = Modifier.padding(vertical = 6.dp))
        Text("Tanpa isi pesan dan tanpa API key. Disimpan 3 hari.", style = SwType.small, color = c.ink3)
        rows.forEach { r ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Led(when { r.httpCode in 200..299 -> Status.ok; r.httpCode == 429 -> Status.warn; else -> Status.crit })
                Column(Modifier.weight(1f)) {
                    Text("${Fmt.hm(r.at)} · ${r.origin}#${r.round} · HTTP ${r.httpCode ?: "-"} · ${r.ms} ms", style = SwType.mono, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull("${r.provider}/${r.model}", "${r.promptChars} krkt", "${r.tools} tool".takeIf { r.tools > 0 }, r.retryAfterSec?.let { "Retry-After $it dtk" }, r.rateHeaders.takeIf { it.isNotBlank() }, r.error.takeIf { it.isNotBlank() }).joinToString(" · "),
                        style = SwType.monoSmall, color = c.ink2, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            HRule()
        }
    }
}
