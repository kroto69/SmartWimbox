package id.smartwimbox.ui

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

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
        ScriptUi.Step.Running -> tr(R.string.s_menjalankan_script_b1891)
        ScriptUi.Step.Armed -> tr(R.string.s_menunggu_ok_4f268)
        ScriptUi.Step.Done -> tr(R.string.s_selesai_94388)
        ScriptUi.Step.Failed -> tr(R.string.s_berhenti_33732)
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
                ResultBox(if (ui.ok) Status.ok else Status.crit, ui.message ?: tr(R.string.s_selesai_94388), ui.backup?.let { tr(R.string.s_backup_tetap_di_router_backup_49e34, it) })
            }
            ScriptUi.Step.Failed -> {
                ResultBox(Status.crit, tr(R.string.s_script_berhenti_99632), ui.message)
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
                SwButton(tr(R.string.s_batal_14335), { vm.closeScript() }, Modifier.weight(0.8f), small = true)
                SwButton(tr(R.string.s_simpan_draf_5f474), { vm.saveScriptDraft() }, Modifier.weight(1f), small = true, enabled = a != null)
                SwButton(tr(R.string.s_terapkan_aman_9d679), { vm.runScript() }, Modifier.weight(1.4f), small = true,
                    kind = if (a?.risk == Risk.Tinggi) BtnKind.Danger else BtnKind.Primary, enabled = block == null && !ui.analyzing)
            }
            ScriptUi.Step.Running -> Text(tr(R.string.s_jangan_tutup_app_sampai_selesai_334a8), style = SwType.small, color = Sw.c.ink3)
            ScriptUi.Step.Armed -> {
                SwButton(tr(R.string.s_urungkan_sekarang_e7901), { vm.scriptUndo() }, Modifier.weight(1f), loading = ui.working)
                SwButton(tr(R.string.s_ok_permanenkan_39c55), { vm.scriptConfirm() }, Modifier.weight(1.4f), kind = BtnKind.Primary, loading = ui.working)
            }
            ScriptUi.Step.Failed -> {
                if (ui.armedId != null && ui.executed > 0) SwButton(tr(R.string.s_urungkan_yang_sudah_jalan_97fd3), { vm.scriptUndo() }, Modifier.weight(1.4f), kind = BtnKind.Danger, loading = ui.working)
                SwButton(tr(R.string.s_tutup_06cde), { vm.closeScript() }, Modifier.weight(1f))
            }
            ScriptUi.Step.Done -> SwButton(tr(R.string.s_tutup_06cde), { vm.closeScript() }, Modifier.weight(1f), kind = BtnKind.Primary)
        }
    }
}

/** Alasan tombol Terapkan nonaktif (ditampilkan di pratinjau). */
fun blockReason(ui: ScriptUi, readOnly: Boolean): String? {
    val a = ui.analysis ?: return tr(R.string.s_menganalisis_dc617)
    return when {
        readOnly -> tr(R.string.s_router_dalam_mode_baca_saja_cbeaf)
        a.parseError != null -> a.parseError
        a.lines.any { it.risk == Risk.Ditolak } -> tr(R.string.s_ada_perintah_ditolak_hapus_baris_12ca2)
        a.errors.isNotEmpty() -> tr(R.string.s_perbaiki_galat_di_baris_yang_5c99e)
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
    blockReason(ui, vm.active.value?.readOnly == true)?.let { Spacer(Modifier.height(8.dp)); ResultBox(Status.crit, tr(R.string.s_belum_bisa_diterapkan_80cd7), it) }
    a.lines.firstNotNullOfOrNull { l -> l.warnings.firstOrNull { "memutus akses" in it } }?.let {
        Spacer(Modifier.height(8.dp)); ResultBox(Status.warn, tr(R.string.s_peringatan_anti_terkunci_7c100), it)
    }
    SectionLabel(tr(R.string.s_perintah_0d51c, a.lines.size))
    Lines(ui, showProgress = false)
    if (a.lines.isNotEmpty()) {
        SectionLabel(tr(R.string.s_yang_berubah_8f23e))
        a.changes().forEach { Text(it, style = SwType.mono, color = c.ink) }
        SectionLabel(tr(R.string.s_cara_mengembalikan_dibangun_app_420ff))
        val plan = ScriptAnalyzer.rollback(a.lines.map { it.cmd }, ui.id, emptyMap())
        val adds = a.lines.filter { it.cmd.verb == "add" }.map { it.cmd.path }.distinct()
        val sets = a.lines.count { it.cmd.verb in setOf("set", "enable", "disable") }
        val rms = a.lines.count { it.cmd.verb == "remove" }
        Text(buildList {
            adds.forEach { add(tr(R.string.s_entri_baru_di_dihapus_comment_becfd, it, ui.id)) }
            if (sets > 0) add(tr(R.string.s_perubahan_dikembalikan_ke_nilai_lama_95247, sets))
            if (rms > 0) add(tr(R.string.s_penghapusan_dijalankan_sebagai_nonaktifk_fa9a6, rms))
            if (a.risk.rank >= Risk.Sedang.rank) add(tr(R.string.s_backup_sw_pre_dibuat_sebelum_8efd6, ui.id))
            add(tr(R.string.s_jadwal_sw_rb_membatalkan_semuanya_48387, ui.id, maxOf(90, vm.prefs.value.safeCountdownSec)))
        }.joinToString("\n"), style = SwType.small, color = c.ink2)
        if (plan.commands.isEmpty() && adds.isEmpty() && sets == 0 && rms == 0) Text(tr(R.string.s_script_hanya_membaca_tidak_ada_04df2), style = SwType.small, color = c.ink3)
    }
    if (ui.rollbackHint.isNotBlank() || ui.notes.isNotBlank()) {
        SectionLabel(tr(R.string.s_catatan_ai_informasi_bukan_rencana_891f4))
        Text(listOf(ui.notes, ui.rollbackHint).filter { it.isNotBlank() }.joinToString("\n"), style = SwType.small, color = c.ink3)
    }
    SectionLabel(tr(R.string.s_script_ee6d6))
    if (ui.editing) ScriptEditor(ui.script) { vm.editScript(it) } else CodeBlock(ui.script)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
        SwButton(if (ui.editing) tr(R.string.s_selesai_menyunting_f9cc3) else tr(R.string.s_sunting_b7b0d), { vm.scriptUi { it.copy(editing = !it.editing) } }, small = true)
    }
    var instruction by remember { mutableStateOf("") }
    SwField(tr(R.string.s_minta_ai_merevisi_mis_tanpa_87c96), instruction, { instruction = it }, trailing = {
        Text("KIRIM", style = SwType.label, color = if (instruction.isBlank()) c.ink3 else c.ink,
            modifier = Modifier.clickable(enabled = instruction.isNotBlank()) { vm.reviseScript(instruction) }.padding(8.dp))
    })
    if (a.risk == Risk.Tinggi) {
        val r = vm.active.value
        SectionLabel(tr(R.string.s_risiko_tinggi_8f489))
        SwField(tr(R.string.s_ketik_3702a, r?.name.orEmpty()), ui.typedName, { v -> vm.scriptUi { it.copy(typedName = v) } }, mono = true)
        Row(Modifier.fillMaxWidth().clickable { vm.scriptUi { it.copy(understood = !it.understood) } }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (ui.understood) "[x]" else "[ ]", style = SwType.mono, color = c.ink)
            Spacer(Modifier.width(8.dp))
            Text(tr(R.string.s_saya_paham_script_ini_bisa_79f6f), style = SwType.small, color = c.ink)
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
                l.errors.forEach { Text(tr(R.string.s_galat_f6bb5, it), style = SwType.small, color = c.crit) }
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
        Text(if (left > 0) "$left dtk" else tr(R.string.s_waktu_habis_92ca1), style = SwType.hero, color = if (left > 10) Sw.c.ink else Sw.c.crit)
        Text(
            if (left > 0) tr(R.string.s_script_sudah_dijalankan_bila_tidak_d2292)
            else tr(R.string.s_router_sudah_membatalkan_script_riwayat_5b7c8),
            style = SwType.small, color = Sw.c.ink2,
        )
        ResultBox(if (ui.health.startsWith("PERINGATAN") || ui.health.startsWith("WARNING")) Status.crit else Status.ok, tr(R.string.s_cek_kesehatan), ui.health)
        ui.backup?.let { KvRow(tr(R.string.s_backup_dd969), "$it.backup") }
        Spacer(Modifier.height(4.dp))
    }
}

/** Ringkasan satu baris untuk pustaka (dipakai di RouterScreen). */
fun scriptCmdCount(script: String): Int = ScriptAnalyzer.parse(script).getOrNull()?.count { it.path != ":" } ?: 0
