package id.smartwimbox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import id.smartwimbox.domain.crud.Charset
import id.smartwimbox.domain.crud.CrudEntity
import id.smartwimbox.domain.crud.CrudForm
import id.smartwimbox.domain.crud.CrudOp
import id.smartwimbox.domain.crud.CrudValidator
import id.smartwimbox.domain.crud.RouterScripts
import id.smartwimbox.domain.login.RouterLabel
import id.smartwimbox.ui.components.BtnKind
import id.smartwimbox.ui.components.CodeBlock
import id.smartwimbox.ui.components.KvRow
import id.smartwimbox.ui.components.ResultBox
import id.smartwimbox.ui.components.SkeletonRows
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.components.Tape
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType
import kotlinx.coroutines.delay

/**
 * Bagian 6: satu lembar untuk Buat/Ubah/Hapus/Aktif/Nonaktif/Batch: FORMULIR (dropdown dari data nyata, validasi)
 * → PRATINJAU (sebelum→sesudah, perintah yang dibangun app, dampak, pembatalan) → TERAPKAN (AMAN) → hitung mundur
 * dengan "OK, permanenkan" / "Urungkan sekarang". Satu-satunya tempat tombol tulis CRUD.
 */
@Composable
fun CrudSheet(vm: AppViewModel, ui: CrudUi) {
    val c = Sw.c
    val f = ui.form
    val router = vm.active.value
    val production = router?.let { RouterLabel.of(it) } == RouterLabel.Production
    val title = when (ui.step) {
        CrudUi.Step.Armed -> "Menunggu OK"
        CrudUi.Step.Done -> "Selesai"
        else -> "${f.op.label} ${f.entity.label}"
    }
    SwSheet(
        title, { vm.closeCrud() },
        footer = { Footer(vm, ui, production) },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
            router?.let { Tape(it.name.uppercase(), line = true) }
            router?.let { val l = RouterLabel.of(it); Tape(l.text.uppercase(), status = if (l == RouterLabel.Production) Status.warn else null) }
        }
        Spacer(Modifier.height(8.dp))
        when (ui.step) {
            CrudUi.Step.Form -> FormBody(vm, ui)
            CrudUi.Step.Preview -> PreviewBody(vm, ui, production)
            CrudUi.Step.Applying -> {
                val pr = ui.progress
                ResultBox(Status.normal, "Menerapkan…", pr?.let { "${it.first} dari ${it.second} dibuat" } ?: "Memasang jadwal pembatalan, lalu menerapkan dan membaca ulang.")
            }
            CrudUi.Step.Armed -> ArmedBody(ui)
            CrudUi.Step.Done -> ResultBox(if (ui.ok) Status.ok else Status.crit, ui.message ?: "Selesai", ui.verified.ifBlank { null })
        }
        if (ui.step != CrudUi.Step.Done && ui.message != null && !ui.ok) {
            Spacer(Modifier.height(8.dp))
            ResultBox(Status.crit, ui.message, null)
        }
        if (ui.codes.isNotEmpty() && (ui.step == CrudUi.Step.Armed || ui.step == CrudUi.Step.Done)) {
            Spacer(Modifier.height(8.dp))
            VoucherButtons(vm, ui)
            Text("Voucher hanya ada di HP ini sampai diekspor; tidak dikirim ke AI atau log.", style = SwType.small, color = c.ink3)
        }
    }
}

@Composable
private fun Footer(vm: AppViewModel, ui: CrudUi, production: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when (ui.step) {
            CrudUi.Step.Form -> {
                SwButton("Batal", { vm.closeCrud() }, Modifier.weight(1f))
                SwButton("Pratinjau", { vm.crudPreview() }, Modifier.weight(1.4f), kind = BtnKind.Primary, loading = ui.working, enabled = ui.options != null)
            }
            CrudUi.Step.Preview -> {
                val p = ui.preview
                SwButton("Ubah", { vm.editCrud { it } }, Modifier.weight(1f))
                SwButton(
                    if (p?.rollback?.safetyNet == false) "Terapkan (tanpa jaring)" else "Terapkan (Aman)", { vm.crudApply(safe = true) },
                    Modifier.weight(1.6f), kind = if (p?.rollback?.safetyNet == false || ui.form.op == CrudOp.Delete) BtnKind.Danger else BtnKind.Primary,
                    enabled = p?.canApply == true,
                )
            }
            CrudUi.Step.Applying -> {
                if (ui.form.op == CrudOp.Batch) SwButton("Batalkan", { vm.crudStopBatch() }, Modifier.weight(1f), kind = BtnKind.Danger)
                else Text("Jangan tutup app sampai selesai.", style = SwType.small, color = Sw.c.ink3)
            }
            CrudUi.Step.Armed -> {
                SwButton("Urungkan sekarang", { vm.crudUndo() }, Modifier.weight(1f), loading = ui.working)
                SwButton("OK, permanenkan", { vm.crudConfirm() }, Modifier.weight(1.4f), kind = BtnKind.Primary, loading = ui.working)
            }
            CrudUi.Step.Done -> SwButton("Tutup", { vm.closeCrud() }, Modifier.weight(1f), kind = BtnKind.Primary)
        }
    }
}

@Composable
private fun FormBody(vm: AppViewModel, ui: CrudUi) {
    val c = Sw.c
    val f = ui.form
    val opts = ui.options
    if (ui.loading) { SkeletonRows(4); return }
    if (opts == null) { ResultBox(Status.crit, "Data router tidak terbaca", ui.loadError ?: "Coba lagi."); return }
    val errs = CrudValidator.errors(f, opts.rows.map { it.name }.toSet(), opts.profiles.takeIf { f.entity != CrudEntity.Queue }, opts.servers.takeIf { f.entity == CrudEntity.Hotspot && it.isNotEmpty() })
    // Pilihan operasi.
    FlowChips {
        val ops = if (f.entity == CrudEntity.Hotspot) CrudOp.entries else CrudOp.entries - CrudOp.Batch
        ops.forEach { o -> SelectChip(o.label, f.op == o) { vm.editCrud { it.copy(op = o) } } }
    }
    Spacer(Modifier.height(6.dp))
    if (f.op != CrudOp.Create && f.op != CrudOp.Batch) {
        SwField("Entri", f.target, { v -> vm.editCrud { it.copy(target = v) } }, mono = true, error = errs["target"],
            hint = "${opts.rows.size} entri di router")
        // Saran entri nyata (cocok sebagian), tidak menebak.
        val hits = if (f.target.length >= 2) opts.rows.filter { it.name.contains(f.target, true) && !it.name.equals(f.target, true) }.take(6) else emptyList()
        if (hits.isNotEmpty()) FlowChips { hits.forEach { h -> SelectChip(h.name, false) { vm.editCrud { it.copy(target = h.name, name = if (it.op == CrudOp.Update) h.name else it.name) } } } }
        opts.rows.firstOrNull { it.name.equals(f.target, true) }?.let { r ->
            KvRow("Sekarang", listOfNotNull(r.profile?.let { "profil $it" }, r.maxLimit, r.target, if (r.disabled) "nonaktif" else "aktif").joinToString(" · "))
        }
    }
    when (f.op) {
        CrudOp.Create, CrudOp.Update -> {
            SwField(if (f.op == CrudOp.Update) "Nama baru (opsional)" else "Nama", f.name, { v -> vm.editCrud { it.copy(name = v) } }, mono = true, error = errs["name"])
            if (f.entity != CrudEntity.Queue) {
                SwField(if (f.op == CrudOp.Update) "Sandi baru (opsional)" else "Sandi", f.password, { v -> vm.editCrud { it.copy(password = v) } }, password = true, error = errs["password"],
                    hint = if (f.op == CrudOp.Update && f.password.isNotBlank()) "Ubah sandi TIDAK bisa dibatalkan otomatis." else "Tidak dikirim ke AI.")
                ProfilePicker(vm, f, opts.profiles, errs["profile"])
            } else {
                SwField("Target IP", f.queueTarget, { v -> vm.editCrud { it.copy(queueTarget = v.trim()) } }, mono = true, error = errs["queueTarget"], keyboard = KeyboardType.Uri, placeholder = "10.10.1.5/32")
                SwField("Max-limit (up/down)", f.maxLimit, { v -> vm.editCrud { it.copy(maxLimit = v.trim().uppercase()) } }, mono = true, error = errs["maxLimit"], placeholder = "10M/10M")
            }
            if (f.op == CrudOp.Create) SwField("Komentar (opsional)", f.comment, { v -> vm.editCrud { it.copy(comment = v) } })
            if (f.entity == CrudEntity.Hotspot && f.op == CrudOp.Create && opts.servers.isNotEmpty()) ServerPicker(vm, f, opts.servers, errs["server"])
        }
        CrudOp.Batch -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SwField("Jumlah", f.count.toString(), { v -> vm.editCrud { it.copy(count = v.filter(Char::isDigit).take(3).toIntOrNull() ?: 0) } }, Modifier.weight(1f), keyboard = KeyboardType.Number, error = errs["count"], hint = "maks 500")
                SwField("Prefix", f.prefix, { v -> vm.editCrud { it.copy(prefix = v.trim()) } }, Modifier.weight(1f), mono = true, error = errs["prefix"])
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SwField("Panjang user", f.userLen.toString(), { v -> vm.editCrud { it.copy(userLen = v.filter(Char::isDigit).take(2).toIntOrNull() ?: 0) } }, Modifier.weight(1f), keyboard = KeyboardType.Number, error = errs["len"])
                SwField("Panjang sandi", f.passLen.toString(), { v -> vm.editCrud { it.copy(passLen = v.filter(Char::isDigit).take(2).toIntOrNull() ?: 0) } }, Modifier.weight(1f), keyboard = KeyboardType.Number)
            }
            SectionLabel("Karakter (tanpa 0/O, 1/l)")
            FlowChips { Charset.entries.forEach { ch -> SelectChip(ch.label, f.charset == ch) { vm.editCrud { it.copy(charset = ch) } } } }
            SwToggle("User = sandi", f.userIsPassword, { v -> vm.editCrud { it.copy(userIsPassword = v) } })
            ProfilePicker(vm, f, opts.profiles, errs["profile"])
            if (opts.servers.isNotEmpty()) ServerPicker(vm, f, opts.servers, errs["server"])
            SwField("Batas waktu (opsional)", f.limitUptime, { v -> vm.editCrud { it.copy(limitUptime = v.trim().lowercase()) } }, mono = true, error = errs["limitUptime"], placeholder = "1h, 30m, 1d")
            SwField("Komentar batch (opsional)", f.comment, { v -> vm.editCrud { it.copy(comment = v) } })
        }
        else -> Text(
            when (f.op) {
                CrudOp.Delete -> "Entri dinonaktifkan dulu. Hapus permanen baru dilakukan saat kamu menekan OK."
                CrudOp.Disable -> "Entri dinonaktifkan. Sesi yang sedang terhubung tidak diputus."
                else -> "Entri diaktifkan."
            }, style = SwType.small, color = c.ink2,
        )
    }
    errs["form"]?.let { Text(it, style = SwType.small, color = c.warn, modifier = Modifier.padding(top = 6.dp)) }
}

@Composable
private fun ProfilePicker(vm: AppViewModel, f: CrudForm, profiles: List<String>, error: String?) {
    SectionLabel(if (f.op == CrudOp.Update) "Profil baru (opsional)" else "Profil")
    if (error != null) Text(error, style = SwType.small, color = Sw.c.crit)
    FlowChips {
        if (f.op == CrudOp.Update) SelectChip("Tetap", f.profile.isBlank()) { vm.editCrud { it.copy(profile = "") } }
        profiles.take(40).forEach { p -> SelectChip(p, f.profile == p || (f.profile.isBlank() && f.op != CrudOp.Update && p == "default")) { vm.editCrud { it.copy(profile = p) } } }
    }
}

@Composable
private fun ServerPicker(vm: AppViewModel, f: CrudForm, servers: List<String>, error: String?) {
    SectionLabel("Server hotspot")
    if (error != null) Text(error, style = SwType.small, color = Sw.c.crit)
    FlowChips {
        SelectChip("Semua", f.server.isBlank()) { vm.editCrud { it.copy(server = "") } }
        servers.forEach { s -> SelectChip(s, f.server == s) { vm.editCrud { it.copy(server = s) } } }
    }
}

@Composable
private fun PreviewBody(vm: AppViewModel, ui: CrudUi, production: Boolean) {
    val c = Sw.c
    val p = ui.preview ?: return
    SectionLabel("Sebelum → sesudah")
    p.diffs.forEach { d ->
        KvRow(d.field, "${d.before ?: "—"}  →  ${d.after ?: "—"}", valueColor = if (d.changed) c.ok else c.ink)
    }
    KvRow("Dampak", p.impact)
    SectionLabel("Perintah (dibangun app, baca saja)")
    CodeBlock(if (ui.showPassword) RouterScripts.preview(p.form, p.id, showPassword = true) else p.command)
    if (p.form.password.isNotBlank()) SwButton(if (ui.showPassword) "Sembunyikan sandi" else "Tampilkan sandi", { vm.crudUi { it.copy(showPassword = !it.showPassword) } }, small = true)
    SectionLabel("Jaring pengaman")
    if (p.rollback.safetyNet) {
        Text("Router memasang jadwal ${id.smartwimbox.domain.crud.DeadMan.name(p.id)} yang membatalkan perubahan ${vm.prefs.value.safeCountdownSec} dtk setelah diterapkan, kecuali kamu menekan OK. Tetap berlaku walau HP mati.", style = SwType.small, color = c.ink2)
        CodeBlock(p.rollback.commands.joinToString("\n"))
    } else {
        Tape("TANPA JARING PENGAMAN", status = Status.warn)
        Text(p.rollback.note + " Ketik nama entri untuk melanjutkan.", style = SwType.small, color = c.warn)
    }
    if (p.backupReminder) Text("Batch ≥ 50: buat backup router dulu (/system backup) bila belum.", style = SwType.small, color = c.warn, modifier = Modifier.padding(top = 4.dp))
    if (ui.needsTypedName(production)) {
        SwField("Ketik \"${ui.typedTarget()}\"", ui.typedName, { v -> vm.crudUi { it.copy(typedName = v) } }, mono = true)
    }
    if (p.errors.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        ResultBox(Status.crit, "Belum bisa diterapkan", p.errors.values.joinToString("\n"))
    }
}

@Composable
private fun ArmedBody(ui: CrudUi) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(ui.deadlineAt) { while (true) { now = System.currentTimeMillis(); delay(500) } }
    val left = ((ui.deadlineAt - now) / 1000).coerceAtLeast(0)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(if (left > 0) "${left} dtk" else "Waktu habis", style = SwType.hero, color = if (left > 10) Sw.c.ink else Sw.c.crit)
        Text(
            if (left > 0) "Perubahan sudah diterapkan. Bila tidak ada OK sebelum waktu habis, router membatalkannya sendiri."
            else "Router sudah membatalkan perubahan. Riwayat diperbarui saat login berikutnya.",
            style = SwType.small, color = Sw.c.ink2,
        )
        ResultBox(Status.ok, "Baca ulang", ui.verified)
    }
}

@Composable
private fun VoucherButtons(vm: AppViewModel, ui: CrudUi) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val router = vm.active.value?.name ?: "router"
    val profile = ui.form.profile.ifBlank { "default" }
    val csv = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            val ok = id.smartwimbox.ui.report.VoucherExport.write(ctx, uri, id.smartwimbox.domain.crud.Vouchers.csv(ui.codes, profile, ui.actionId ?: "").toByteArray())
            vm.toast.value = Toast(if (ok) "CSV voucher disimpan." else "Gagal menyimpan CSV.", ok)
        }
    }
    val pdf = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) {
            val ok = id.smartwimbox.ui.report.VoucherExport.write(ctx, uri, id.smartwimbox.ui.report.VoucherExport.pdf(ui.codes, profile, router))
            vm.toast.value = Toast(if (ok) "PDF voucher disimpan." else "Gagal menyimpan PDF.", ok)
        }
    }
    // Bagian 9.3: kode voucher = sandi user hotspot; ekspor hanya setelah konfirmasi.
    var agreed by remember { mutableStateOf(false) }
    if (!agreed) {
        Text("File berisi ${ui.codes.size} kode voucher yang berlaku sebagai sandi login hotspot. Simpan hanya di tempat aman.", style = SwType.small, color = Sw.c.warn)
        SwButton("Saya paham, tampilkan ekspor", { agreed = true }, Modifier.fillMaxWidth(), small = true)
        return
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SwButton("CSV (${ui.codes.size})", { csv.launch(id.smartwimbox.ui.report.VoucherExport.fileName(router, "csv")) }, Modifier.weight(1f))
        SwButton("PDF voucher", { pdf.launch(id.smartwimbox.ui.report.VoucherExport.fileName(router, "pdf")) }, Modifier.weight(1f))
    }
}
