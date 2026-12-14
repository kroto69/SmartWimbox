package id.smartwimbox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import id.smartwimbox.domain.login.RouterLabel
import id.smartwimbox.domain.script.Risk
import id.smartwimbox.domain.script.ScriptAnalyzer
import id.smartwimbox.ui.components.BtnKind
import id.smartwimbox.ui.components.CodeBlock
import id.smartwimbox.ui.components.KvRow
import id.smartwimbox.ui.components.ResultBox
import id.smartwimbox.ui.components.SkeletonRows
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.components.Tape
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwShapes
import id.smartwimbox.ui.theme.SwType
import kotlinx.coroutines.delay

fun Risk.status(): Status? = when (this) { Risk.Rendah -> Status.ok; Risk.Sedang -> Status.warn; Risk.Tinggi, Risk.Ditolak -> Status.crit }

/**
 * Bagian 10.4: ScriptPreviewSheet. Perintah bernomor + badge risiko + terjemahan; "Yang berubah"; "Cara mengembalikan"
 * (dibangun app); editor mono dengan analisis ulang; Batal / Simpan draf / Terapkan (Aman). Satu-satunya tempat
 * script dijalankan.
 */
@Composable
fun ScriptSheet(vm: AppViewModel, ui: ScriptUi) {
    val router = vm.active.value
    val title = when (ui.step) {
        ScriptUi.Step.Running -> "Menjalankan script"
        ScriptUi.Step.Armed -> "Menunggu OK"
        ScriptUi.Step.Done -> "Selesai"
        ScriptUi.Step.Failed -> "Berhenti"
        else -> ui.title
    }
    SwSheet(title, { vm.closeScript() }, footer = { Footer(vm, ui) }) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
            router?.let { Tape(it.name.uppercase(), line = true) }
            router?.let { val l = RouterLabel.of(it); Tape(l.text.uppercase(), status = if (l == RouterLabel.Production) Status.warn else null) }
            ui.analysis?.let { Tape("RISIKO ${it.risk.label}", status = it.risk.status()) }
        }
        Spacer(Modifier.height(8.dp))
        when (ui.step) {
            ScriptUi.Step.Preview -> PreviewBody(vm, ui)
            ScriptUi.Step.Running -> Lines(ui, showProgress = true)
            ScriptUi.Step.Armed -> {
                ArmedBody(ui)
                Lines(ui, showProgress = true)
            }
            ScriptUi.Step.Done -> {
                ResultBox(if (ui.ok) Status.ok else Status.crit, ui.message ?: "Selesai", ui.backup?.let { "Backup tetap di router: $it.backup" })
            }
            ScriptUi.Step.Failed -> {
                ResultBox(Status.crit, "Script berhenti", ui.message)
                Spacer(Modifier.height(8.dp))
                Lines(ui, showProgress = true)
            }
        }
        if (ui.step == ScriptUi.Step.Preview && ui.message != null && !ui.ok) {
            Spacer(Modifier.height(8.dp)); ResultBox(Status.crit, ui.message, null)
        }
    }
}

@Composable
private fun Footer(vm: AppViewModel, ui: ScriptUi) {
    val r = vm.active.value
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when (ui.step) {
            ScriptUi.Step.Preview -> {
                val a = ui.analysis
                val block = blockReason(ui, r?.readOnly == true)
                SwButton("Batal", { vm.closeScript() }, Modifier.weight(0.8f), small = true)
                SwButton("Simpan draf", { vm.saveScriptDraft() }, Modifier.weight(1f), small = true, enabled = a != null)
                SwButton("Terapkan (Aman)", { vm.runScript() }, Modifier.weight(1.4f), small = true,
                    kind = if (a?.risk == Risk.Tinggi) BtnKind.Danger else BtnKind.Primary, enabled = block == null && !ui.analyzing)
            }
            ScriptUi.Step.Running -> Text("Jangan tutup app sampai selesai. Berhenti di galat pertama.", style = SwType.small, color = Sw.c.ink3)
            ScriptUi.Step.Armed -> {
                SwButton("Urungkan sekarang", { vm.scriptUndo() }, Modifier.weight(1f), loading = ui.working)
                SwButton("OK, permanenkan", { vm.scriptConfirm() }, Modifier.weight(1.4f), kind = BtnKind.Primary, loading = ui.working)
            }
            ScriptUi.Step.Failed -> {
                if (ui.armedId != null && ui.executed > 0) SwButton("Urungkan yang sudah jalan", { vm.scriptUndo() }, Modifier.weight(1.4f), kind = BtnKind.Danger, loading = ui.working)
                SwButton("Tutup", { vm.closeScript() }, Modifier.weight(1f))
            }
            ScriptUi.Step.Done -> SwButton("Tutup", { vm.closeScript() }, Modifier.weight(1f), kind = BtnKind.Primary)
        }
    }
}

/** Alasan tombol Terapkan nonaktif (ditampilkan di pratinjau). */
fun blockReason(ui: ScriptUi, readOnly: Boolean): String? {
    val a = ui.analysis ?: return "Menganalisis…"
    return when {
        readOnly -> "Router dalam mode baca saja: hanya bisa disimpan sebagai draf."
        a.parseError != null -> a.parseError
        a.lines.any { it.risk == Risk.Ditolak } -> "Ada perintah DITOLAK. Hapus baris itu atau minta AI merevisi."
        a.errors.isNotEmpty() -> "Perbaiki galat di baris yang ditandai."
        ui.capsError != null -> ui.capsError
        else -> ui.caps?.blockReason()
    }
}

@Composable
private fun PreviewBody(vm: AppViewModel, ui: ScriptUi) {
    val c = Sw.c
    if (ui.purpose.isNotBlank()) Text(ui.purpose, style = SwType.body, color = c.ink2)
    val a = ui.analysis
    if (ui.analyzing && a == null) { Spacer(Modifier.height(8.dp)); SkeletonRows(3); return }
    a ?: return
    blockReason(ui, vm.active.value?.readOnly == true)?.let { Spacer(Modifier.height(8.dp)); ResultBox(Status.crit, "Belum bisa diterapkan", it) }
    a.lines.firstNotNullOfOrNull { l -> l.warnings.firstOrNull { "memutus akses" in it } }?.let {
        Spacer(Modifier.height(8.dp)); ResultBox(Status.warn, "Peringatan anti-terkunci", it)
    }
    SectionLabel("Perintah (${a.lines.size})")
    Lines(ui, showProgress = false)
    if (a.lines.isNotEmpty()) {
        SectionLabel("Yang berubah")
        a.changes().forEach { Text(it, style = SwType.mono, color = c.ink) }
        SectionLabel("Cara mengembalikan (dibangun app)")
        val plan = ScriptAnalyzer.rollback(a.lines.map { it.cmd }, ui.id, emptyMap())
        val adds = a.lines.filter { it.cmd.verb == "add" }.map { it.cmd.path }.distinct()
        val sets = a.lines.count { it.cmd.verb in setOf("set", "enable", "disable") }
        val rms = a.lines.count { it.cmd.verb == "remove" }
        Text(buildList {
            adds.forEach { add("Entri baru di $it dihapus (comment sw:${ui.id}).") }
            if (sets > 0) add("$sets perubahan dikembalikan ke nilai lama yang dibaca tepat sebelum dijalankan.")
            if (rms > 0) add("$rms penghapusan dijalankan sebagai NONAKTIFKAN dulu; dihapus permanen saat kamu menekan OK.")
            if (a.risk.rank >= Risk.Sedang.rank) add("Backup sw-pre-${ui.id} dibuat sebelum dijalankan.")
            add("Jadwal sw-rb-${ui.id} membatalkan semuanya ${maxOf(90, vm.prefs.value.safeCountdownSec)} dtk setelah selesai, kecuali kamu menekan OK.")
        }.joinToString("\n"), style = SwType.small, color = c.ink2)
        if (plan.commands.isEmpty() && adds.isEmpty() && sets == 0 && rms == 0) Text("Script hanya membaca; tidak ada yang perlu dibatalkan.", style = SwType.small, color = c.ink3)
    }
    if (ui.rollbackHint.isNotBlank() || ui.notes.isNotBlank()) {
        SectionLabel("Catatan AI (informasi, bukan rencana pembatalan)")
        Text(listOf(ui.notes, ui.rollbackHint).filter { it.isNotBlank() }.joinToString("\n"), style = SwType.small, color = c.ink3)
    }
    SectionLabel("Script")
    if (ui.editing) ScriptEditor(ui.script) { vm.editScript(it) } else CodeBlock(ui.script)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
        SwButton(if (ui.editing) "Selesai menyunting" else "Sunting", { vm.scriptUi { it.copy(editing = !it.editing) } }, small = true)
    }
    var instruction by remember { mutableStateOf("") }
    SwField("Minta AI merevisi (mis. \"tanpa baris 3\")", instruction, { instruction = it }, trailing = {
        Text("KIRIM", style = SwType.label, color = if (instruction.isBlank()) c.ink3 else c.ink,
            modifier = Modifier.clickable(enabled = instruction.isNotBlank()) { vm.reviseScript(instruction) }.padding(8.dp))
    })
    if (a.risk == Risk.Tinggi) {
        val r = vm.active.value
        SectionLabel("Risiko TINGGI")
        SwField("Ketik \"${r?.name.orEmpty()}\"", ui.typedName, { v -> vm.scriptUi { it.copy(typedName = v) } }, mono = true)
        Row(Modifier.fillMaxWidth().clickable { vm.scriptUi { it.copy(understood = !it.understood) } }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (ui.understood) "[x]" else "[ ]", style = SwType.mono, color = c.ink)
            Spacer(Modifier.width(8.dp))
            Text("Saya paham script ini bisa memutus akses atau layanan.", style = SwType.small, color = c.ink)
        }
    }
}

@Composable
private fun ScriptEditor(text: String, onChange: (String) -> Unit) {
    val c = Sw.c
    var v by remember { mutableStateOf(text) }
    BasicTextField(
        v, { v = it; onChange(it) },
        Modifier.fillMaxWidth().heightIn(min = 120.dp).background(c.code, SwShapes.button).border(1.dp, c.rule, SwShapes.button).padding(10.dp),
        textStyle = SwType.code.copy(color = c.codeInk),
        cursorBrush = SolidColor(c.codeInk),
    )
}

@Composable
private fun Lines(ui: ScriptUi, showProgress: Boolean) {
    val c = Sw.c
    val a = ui.analysis ?: return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        a.lines.forEachIndexed { i, l ->
            val pr = ui.progress[i]
            Column(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${l.cmd.line}".padStart(2), style = SwType.mono, color = c.ink3)
                    Tape(l.risk.label, status = l.risk.status())
                    Text(l.cmd.path, style = SwType.monoSmall, color = c.ink2)
                    if (showProgress) Text(
                        when { pr == null -> "…"; pr.first -> "OK"; else -> "GAGAL" }, style = SwType.label,
                        color = when { pr == null -> c.ink3; pr.first -> c.ok; else -> c.crit },
                    )
                }
                Text(l.text, style = SwType.body, color = c.ink)
                if (showProgress && pr != null && !pr.first) Text(pr.second, style = SwType.small, color = c.crit)
                l.errors.forEach { Text("Galat: $it", style = SwType.small, color = c.crit) }
                if (!showProgress) l.warnings.forEach { Text(it, style = SwType.small, color = c.warn) }
            }
        }
    }
}

@Composable
private fun ArmedBody(ui: ScriptUi) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(ui.deadlineAt) { while (true) { now = System.currentTimeMillis(); delay(500) } }
    val left = ((ui.deadlineAt - now) / 1000).coerceAtLeast(0)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(if (left > 0) "$left dtk" else "Waktu habis", style = SwType.hero, color = if (left > 10) Sw.c.ink else Sw.c.crit)
        Text(
            if (left > 0) "Script sudah dijalankan. Bila tidak ada OK sebelum waktu habis, router membatalkannya sendiri."
            else "Router sudah membatalkan script. Riwayat diperbarui saat login berikutnya.",
            style = SwType.small, color = Sw.c.ink2,
        )
        ResultBox(if (ui.health.startsWith("PERINGATAN")) Status.crit else Status.ok, "Cek kesehatan", ui.health)
        ui.backup?.let { KvRow("Backup", "$it.backup") }
        Spacer(Modifier.height(4.dp))
    }
}

/** Ringkasan satu baris untuk pustaka (dipakai di RouterScreen). */
fun scriptCmdCount(script: String): Int = ScriptAnalyzer.parse(script).getOrNull()?.count { it.path != ":" } ?: 0
