package id.smartwimbox.ui

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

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
        CrudUi.Step.Armed -> tr(R.string.s_menunggu_ok_4f268)
        CrudUi.Step.Done -> tr(R.string.s_selesai_94388)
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
                ResultBox(Status.normal, tr(R.string.s_menerapkan_c6440), pr?.let { tr(R.string.s_dari_dibuat_3e827, it.first, it.second) } ?: tr(R.string.s_memasang_jadwal_pembatalan_lalu_menerapk_9d3bb))
            }
            CrudUi.Step.Armed -> ArmedBody(ui)
            CrudUi.Step.Done -> ResultBox(if (ui.ok) Status.ok else Status.crit, ui.message ?: tr(R.string.s_selesai_94388), ui.verified.ifBlank { null })
        }
        if (ui.step != CrudUi.Step.Done && ui.message != null && !ui.ok) {
            Spacer(Modifier.height(8.dp))
            ResultBox(Status.crit, ui.message, null)
        }
        if (ui.codes.isNotEmpty() && (ui.step == CrudUi.Step.Armed || ui.step == CrudUi.Step.Done)) {
            Spacer(Modifier.height(8.dp))
            VoucherButtons(vm, ui)
            Text(tr(R.string.s_voucher_hanya_ada_di_hp_a22d5), style = SwType.small, color = c.ink3)
        }
    }
}

@Composable
private fun Footer(vm: AppViewModel, ui: CrudUi, production: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when (ui.step) {
            CrudUi.Step.Form -> {
                SwButton(tr(R.string.s_batal_14335), { vm.closeCrud() }, Modifier.weight(1f))
                SwButton(tr(R.string.s_pratinjau_b062b), { vm.crudPreview() }, Modifier.weight(1.4f), kind = BtnKind.Primary, loading = ui.working, enabled = ui.options != null)
            }
            CrudUi.Step.Preview -> {
                val p = ui.preview
                SwButton(tr(R.string.s_ubah_0d4e8), { vm.editCrud { it } }, Modifier.weight(1f))
                SwButton(
                    if (p?.rollback?.safetyNet == false) tr(R.string.s_terapkan_tanpa_jaring_61c39) else tr(R.string.s_terapkan_aman_9d679), { vm.crudApply(safe = true) },
                    Modifier.weight(1.6f), kind = if (p?.rollback?.safetyNet == false || ui.form.op == CrudOp.Delete) BtnKind.Danger else BtnKind.Primary,
                    enabled = p?.canApply == true,
                )
            }
            CrudUi.Step.Applying -> {
                if (ui.form.op == CrudOp.Batch) SwButton(tr(R.string.s_batalkan_dbe47), { vm.crudStopBatch() }, Modifier.weight(1f), kind = BtnKind.Danger)
                else Text(tr(R.string.s_jangan_tutup_app_sampai_selesai_71622), style = SwType.small, color = Sw.c.ink3)
            }
            CrudUi.Step.Armed -> {
                SwButton(tr(R.string.s_urungkan_sekarang_e7901), { vm.crudUndo() }, Modifier.weight(1f), loading = ui.working)
                SwButton(tr(R.string.s_ok_permanenkan_39c55), { vm.crudConfirm() }, Modifier.weight(1.4f), kind = BtnKind.Primary, loading = ui.working)
            }
            CrudUi.Step.Done -> SwButton(tr(R.string.s_tutup_06cde), { vm.closeCrud() }, Modifier.weight(1f), kind = BtnKind.Primary)
        }
    }
}

@Composable
private fun FormBody(vm: AppViewModel, ui: CrudUi) {
    val c = Sw.c
    val f = ui.form
    val opts = ui.options
    if (ui.loading) { SkeletonRows(4); return }
    if (opts == null) { ResultBox(Status.crit, tr(R.string.s_data_router_tidak_terbaca_461cf), ui.loadError ?: tr(R.string.s_coba_lagi_c0c9c)); return }
    val errs = CrudValidator.errors(f, opts.rows.map { it.name }.toSet(), opts.profiles.takeIf { f.entity != CrudEntity.Queue }, opts.servers.takeIf { f.entity == CrudEntity.Hotspot && it.isNotEmpty() })
    // Pilihan operasi.
    FlowChips {
        val ops = if (f.entity == CrudEntity.Hotspot) CrudOp.entries else CrudOp.entries - CrudOp.Batch
        ops.forEach { o -> SelectChip(o.label, f.op == o) { vm.editCrud { it.copy(op = o) } } }
    }
    Spacer(Modifier.height(6.dp))
    if (f.op != CrudOp.Create && f.op != CrudOp.Batch) {
        SwField(tr(R.string.s_entri_3e9a5), f.target, { v -> vm.editCrud { it.copy(target = v) } }, mono = true, error = errs["target"],
            hint = tr(R.string.s_entri_di_router_d9c37, opts.rows.size))
        // Saran entri nyata (cocok sebagian), tidak menebak.
        val hits = if (f.target.length >= 2) opts.rows.filter { it.name.contains(f.target, true) && !it.name.equals(f.target, true) }.take(6) else emptyList()
        if (hits.isNotEmpty()) FlowChips { hits.forEach { h -> SelectChip(h.name, false) { vm.editCrud { it.copy(target = h.name, name = if (it.op == CrudOp.Update) h.name else it.name) } } } }
        opts.rows.firstOrNull { it.name.equals(f.target, true) }?.let { r ->
            KvRow(tr(R.string.s_sekarang_bfa13), listOfNotNull(r.profile?.let { "profil $it" }, r.maxLimit, r.target, if (r.disabled) "nonaktif" else "aktif").joinToString(" · "))
        }
    }
    when (f.op) {
        CrudOp.Create, CrudOp.Update -> {
            SwField(if (f.op == CrudOp.Update) tr(R.string.s_nama_baru_opsional_1df80) else tr(R.string.s_nama_79d12), f.name, { v -> vm.editCrud { it.copy(name = v) } }, mono = true, error = errs["name"])
            if (f.entity != CrudEntity.Queue) {
                SwField(if (f.op == CrudOp.Update) tr(R.string.s_sandi_baru_opsional_70e13) else tr(R.string.s_sandi_afe49), f.password, { v -> vm.editCrud { it.copy(password = v) } }, password = true, error = errs["password"],
                    hint = if (f.op == CrudOp.Update && f.password.isNotBlank()) tr(R.string.s_ubah_sandi_tidak_bisa_dibatalkan_09a41) else tr(R.string.s_tidak_dikirim_ke_ai_71ab2))
                ProfilePicker(vm, f, opts.profiles, errs["profile"])
            } else {
                SwField(tr(R.string.s_target_ip_dd020), f.queueTarget, { v -> vm.editCrud { it.copy(queueTarget = v.trim()) } }, mono = true, error = errs["queueTarget"], keyboard = KeyboardType.Uri, placeholder = "10.10.1.5/32")
                SwField(tr(R.string.s_max_limit_up_down_37ab5), f.maxLimit, { v -> vm.editCrud { it.copy(maxLimit = v.trim().uppercase()) } }, mono = true, error = errs["maxLimit"], placeholder = "10M/10M")
            }
            if (f.op == CrudOp.Create) SwField(tr(R.string.s_komentar_opsional_f1026), f.comment, { v -> vm.editCrud { it.copy(comment = v) } })
            if (f.entity == CrudEntity.Hotspot && f.op == CrudOp.Create && opts.servers.isNotEmpty()) ServerPicker(vm, f, opts.servers, errs["server"])
        }
        CrudOp.Batch -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SwField(tr(R.string.s_jumlah_755c9), f.count.toString(), { v -> vm.editCrud { it.copy(count = v.filter(Char::isDigit).take(3).toIntOrNull() ?: 0) } }, Modifier.weight(1f), keyboard = KeyboardType.Number, error = errs["count"], hint = tr(R.string.s_maks_500_fe0c9))
                SwField(tr(R.string.s_prefix_90ece), f.prefix, { v -> vm.editCrud { it.copy(prefix = v.trim()) } }, Modifier.weight(1f), mono = true, error = errs["prefix"])
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SwField(tr(R.string.s_panjang_user_b00d3), f.userLen.toString(), { v -> vm.editCrud { it.copy(userLen = v.filter(Char::isDigit).take(2).toIntOrNull() ?: 0) } }, Modifier.weight(1f), keyboard = KeyboardType.Number, error = errs["len"])
                SwField(tr(R.string.s_panjang_sandi_57b94), f.passLen.toString(), { v -> vm.editCrud { it.copy(passLen = v.filter(Char::isDigit).take(2).toIntOrNull() ?: 0) } }, Modifier.weight(1f), keyboard = KeyboardType.Number)
            }
            SectionLabel(tr(R.string.s_karakter_tanpa_0_o_1_49daf))
            FlowChips { Charset.entries.forEach { ch -> SelectChip(ch.label, f.charset == ch) { vm.editCrud { it.copy(charset = ch) } } } }
            SwToggle(tr(R.string.s_user_sandi_6f858), f.userIsPassword, { v -> vm.editCrud { it.copy(userIsPassword = v) } })
            ProfilePicker(vm, f, opts.profiles, errs["profile"])
            if (opts.servers.isNotEmpty()) ServerPicker(vm, f, opts.servers, errs["server"])
            SwField(tr(R.string.s_batas_waktu_opsional_2db1a), f.limitUptime, { v -> vm.editCrud { it.copy(limitUptime = v.trim().lowercase()) } }, mono = true, error = errs["limitUptime"], placeholder = "1h, 30m, 1d")
            SwField(tr(R.string.s_komentar_batch_opsional_af33f), f.comment, { v -> vm.editCrud { it.copy(comment = v) } })
        }
        else -> Text(
            when (f.op) {
                CrudOp.Delete -> tr(R.string.s_entri_dinonaktifkan_dulu_hapus_permanen_f058d)
                CrudOp.Disable -> tr(R.string.s_entri_dinonaktifkan_sesi_yang_sedang_e79f2)
                else -> tr(R.string.s_entri_diaktifkan_22ed4)
            }, style = SwType.small, color = c.ink2,
        )
    }
    errs["form"]?.let { Text(it, style = SwType.small, color = c.warn, modifier = Modifier.padding(top = 6.dp)) }
}

@Composable
private fun ProfilePicker(vm: AppViewModel, f: CrudForm, profiles: List<String>, error: String?) {
    SectionLabel(if (f.op == CrudOp.Update) tr(R.string.s_profil_baru_opsional_9cd14) else tr(R.string.s_profil_669fe))
    if (error != null) Text(error, style = SwType.small, color = Sw.c.crit)
    FlowChips {
        if (f.op == CrudOp.Update) SelectChip(tr(R.string.s_tetap_3619f), f.profile.isBlank()) { vm.editCrud { it.copy(profile = "") } }
        profiles.take(40).forEach { p -> SelectChip(p, f.profile == p || (f.profile.isBlank() && f.op != CrudOp.Update && p == "default")) { vm.editCrud { it.copy(profile = p) } } }
    }
}

@Composable
private fun ServerPicker(vm: AppViewModel, f: CrudForm, servers: List<String>, error: String?) {
    SectionLabel(tr(R.string.s_server_hotspot_a1129))
    if (error != null) Text(error, style = SwType.small, color = Sw.c.crit)
    FlowChips {
        SelectChip(tr(R.string.s_semua_42c76), f.server.isBlank()) { vm.editCrud { it.copy(server = "") } }
        servers.forEach { s -> SelectChip(s, f.server == s) { vm.editCrud { it.copy(server = s) } } }
    }
}

@Composable
private fun PreviewBody(vm: AppViewModel, ui: CrudUi, production: Boolean) {
    val c = Sw.c
    val p = ui.preview ?: return
    SectionLabel(tr(R.string.s_sebelum_sesudah_72f52))
    p.diffs.forEach { d ->
        KvRow(d.field, "${d.before ?: "—"}  →  ${d.after ?: "—"}", valueColor = if (d.changed) c.ok else c.ink)
    }
    KvRow(tr(R.string.s_dampak_6c07a), p.impact)
    SectionLabel(tr(R.string.s_perintah_dibangun_app_baca_saja_2a2c1))
    CodeBlock(if (ui.showPassword) RouterScripts.preview(p.form, p.id, showPassword = true) else p.command)
    if (p.form.password.isNotBlank()) SwButton(if (ui.showPassword) tr(R.string.s_sembunyikan_sandi_f649e) else tr(R.string.s_tampilkan_sandi_a7793), { vm.crudUi { it.copy(showPassword = !it.showPassword) } }, small = true)
    SectionLabel(tr(R.string.s_jaring_pengaman_e0969))
    if (p.rollback.safetyNet) {
        Text(tr(R.string.s_router_memasang_jadwal_yang_membatalkan_fbf54, id.smartwimbox.domain.crud.DeadMan.name(p.id), vm.prefs.value.safeCountdownSec), style = SwType.small, color = c.ink2)
        CodeBlock(p.rollback.commands.joinToString("\n"))
    } else {
        Tape(tr(R.string.s_tanpa_jaring_pengaman_64477), status = Status.warn)
        Text(p.rollback.note + tr(R.string.s_ketik_nama_entri_untuk_melanjutkan_8410a), style = SwType.small, color = c.warn)
    }
    if (p.backupReminder) Text(tr(R.string.s_batch_50_buat_backup_router_ea90a), style = SwType.small, color = c.warn, modifier = Modifier.padding(top = 4.dp))
    if (ui.needsTypedName(production)) {
        SwField(tr(R.string.s_ketik_3702a, ui.typedTarget()), ui.typedName, { v -> vm.crudUi { it.copy(typedName = v) } }, mono = true)
    }
    if (p.errors.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        ResultBox(Status.crit, tr(R.string.s_belum_bisa_diterapkan_80cd7), p.errors.values.joinToString("\n"))
    }
}

@Composable
private fun ArmedBody(ui: CrudUi) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(ui.deadlineAt) { while (true) { now = System.currentTimeMillis(); delay(500) } }
    val left = ((ui.deadlineAt - now) / 1000).coerceAtLeast(0)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(if (left > 0) "${left} dtk" else tr(R.string.s_waktu_habis_92ca1), style = SwType.hero, color = if (left > 10) Sw.c.ink else Sw.c.crit)
        Text(
            if (left > 0) tr(R.string.s_perubahan_sudah_diterapkan_bila_tidak_d5ee0)
            else tr(R.string.s_router_sudah_membatalkan_perubahan_riway_1192d),
            style = SwType.small, color = Sw.c.ink2,
        )
        ResultBox(Status.ok, tr(R.string.s_baca_ulang_cb0d6), ui.verified)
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
            vm.toast.value = Toast(if (ok) tr(R.string.s_csv_voucher_disimpan_2b3f2) else tr(R.string.s_gagal_menyimpan_csv_014ac), ok)
        }
    }
    val pdf = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) {
            val ok = id.smartwimbox.ui.report.VoucherExport.write(ctx, uri, id.smartwimbox.ui.report.VoucherExport.pdf(ui.codes, profile, router))
            vm.toast.value = Toast(if (ok) tr(R.string.s_pdf_voucher_disimpan_892a3) else tr(R.string.s_gagal_menyimpan_pdf_71d6e), ok)
        }
    }
    // Bagian 9.3: kode voucher = sandi user hotspot; ekspor hanya setelah konfirmasi.
    var agreed by remember { mutableStateOf(false) }
    if (!agreed) {
        Text(tr(R.string.s_file_berisi_kode_voucher_yang_f7056, ui.codes.size), style = SwType.small, color = Sw.c.warn)
        SwButton(tr(R.string.s_saya_paham_tampilkan_ekspor_d7ce5), { agreed = true }, Modifier.fillMaxWidth(), small = true)
        return
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SwButton(tr(R.string.s_csv_6f264, ui.codes.size), { csv.launch(id.smartwimbox.ui.report.VoucherExport.fileName(router, "csv")) }, Modifier.weight(1f))
        SwButton(tr(R.string.s_pdf_voucher_6a4b3), { pdf.launch(id.smartwimbox.ui.report.VoucherExport.fileName(router, "pdf")) }, Modifier.weight(1f))
    }
}
