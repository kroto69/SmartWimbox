package id.smartwimbox.ui.screens

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import id.smartwimbox.data.db.RouterEntity
import id.smartwimbox.domain.ClientSearch
import id.smartwimbox.domain.crud.CrudEntity
import id.smartwimbox.domain.crud.CrudExecutor
import id.smartwimbox.domain.crud.CrudForm
import id.smartwimbox.domain.crud.CrudOp
import id.smartwimbox.ui.AppViewModel
import id.smartwimbox.ui.FlowChips
import id.smartwimbox.ui.SelectChip
import id.smartwimbox.ui.SwField
import id.smartwimbox.ui.SwSheet
import id.smartwimbox.ui.components.BtnKind
import id.smartwimbox.ui.components.HRule
import id.smartwimbox.ui.components.Led
import id.smartwimbox.ui.components.Module
import id.smartwimbox.ui.components.SkeletonRows
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Bagian 6.1: "Kelola" di tab Router (tanpa tab baru): PPPoE, Queue, Hotspot dengan daftar + cari + "+ Tambah".
 * Daftar dibaca hanya saat bagian dibuka (tidak ada polling). Semua perubahan lewat CrudSheet.
 */
@Composable
fun KelolaSection(vm: AppViewModel, r: RouterEntity) {
    val c = Sw.c
    var open by remember(r.id) { mutableStateOf<CrudEntity?>(null) }
    Module(tr(R.string.s_kelola_59b6f), heading = tr(R.string.s_akun_antrian_3c10e)) {
        if (r.readOnly) Text(tr(R.string.s_dalam_mode_baca_saja_daftar_f4709, r.name), style = SwType.small, color = c.warn, modifier = Modifier.padding(vertical = 4.dp))
        CrudEntity.entries.forEach { e ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) { open = e }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(when (e) { CrudEntity.Pppoe -> tr(R.string.s_pppoe_secret_164a4); CrudEntity.Queue -> tr(R.string.s_simple_queue_cffe7); CrudEntity.Hotspot -> tr(R.string.s_hotspot_user_ab621) }, style = SwType.body, color = c.ink, modifier = Modifier.weight(1f))
                if (!r.readOnly) SwButton(tr(R.string.s_tambah_56df0), { vm.openCrud(CrudForm(e, if (e == CrudEntity.Hotspot) CrudOp.Create else CrudOp.Create)) }, small = true)
            }
            HRule()
        }
        if (!r.readOnly) {
            Spacer(Modifier.padding(4.dp))
            SwButton(tr(R.string.s_buat_voucher_hotspot_6d967), { vm.openCrud(CrudForm(CrudEntity.Hotspot, CrudOp.Batch)) }, Modifier.fillMaxWidth())
        }
    }
    open?.let { e -> EntityListSheet(vm, r, e) { open = null } }
}

@Composable
private fun EntityListSheet(vm: AppViewModel, r: RouterEntity, e: CrudEntity, onClose: () -> Unit) {
    val c = Sw.c
    var opts by remember { mutableStateOf<CrudExecutor.Options?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var q by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf<CrudExecutor.Row?>(null) }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(reload) {
        err = null
        runCatching { withContext(Dispatchers.IO) { withTimeout(20_000) { vm.g.crud.options(r.id, e) } } }
            .onSuccess { opts = it }.onFailure { err = id.smartwimbox.data.router.RouterError.from(it).userText }
    }
    SwSheet(e.label, onClose, footer = if (r.readOnly) null else ({
        SwButton(tr(R.string.s_tambah_56df0), { onClose(); vm.openCrud(CrudForm(e, CrudOp.Create)) }, Modifier.fillMaxWidth(), kind = BtnKind.Primary)
    })) {
        SwField(tr(R.string.s_cari_nama_atau_komentar_14269), q, { q = it })
        val o = opts
        when {
            err != null -> { Text(err!!, style = SwType.small, color = c.crit); SwButton(tr(R.string.s_coba_lagi_3a4d2), { reload++ }, small = true) }
            o == null -> SkeletonRows(5)
            else -> {
                // Pencarian yang sama dengan "cek budi": substring, AND, abaikan pemisah.
                val shown = if (q.isBlank()) o.rows.take(60) else {
                    val res = ClientSearch.search(q, o.rows.map { ClientSearch.Entry(it.name, comment = it.comment, disabled = it.disabled) }, limit = 60)
                    val byName = o.rows.associateBy { it.name }
                    res.rows.mapNotNull { byName[it.name] }
                }
                Text("${o.rows.size} entri" + if (q.isNotBlank()) tr(R.string.s_cocok_86952, shown.size) else "", style = SwType.monoSmall, color = c.ink3, modifier = Modifier.padding(vertical = 4.dp))
                shown.forEach { row ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !r.readOnly, role = Role.Button) { menu = row }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Led(if (row.disabled) Status.off else Status.ok)
                        Spacer(Modifier.width(10.dp))
                        Text(row.name, style = SwType.mono, color = c.ink, modifier = Modifier.weight(1f), maxLines = 1)
                        Text(listOfNotNull(row.profile, row.maxLimit).joinToString(" · "), style = SwType.monoSmall, color = c.ink3, maxLines = 1)
                    }
                    HRule()
                }
                if (q.isBlank() && o.rows.size > 60) Text(tr(R.string.s_ketik_untuk_mencari_di_entri_325be, o.rows.size), style = SwType.small, color = c.ink3)
            }
        }
    }
    menu?.let { row ->
        SwSheet(row.name, { menu = null }) {
            fun go(op: CrudOp) { menu = null; onClose(); vm.openCrud(CrudForm(e, op, target = row.name, name = if (op == CrudOp.Update) row.name else "")) }
            SwButton(tr(R.string.s_ubah_0d4e8), { go(CrudOp.Update) }, Modifier.fillMaxWidth())
            if (row.disabled) SwButton(tr(R.string.s_aktifkan_b2fe9), { go(CrudOp.Enable) }, Modifier.fillMaxWidth())
            else SwButton(tr(R.string.s_nonaktifkan_42191), { go(CrudOp.Disable) }, Modifier.fillMaxWidth())
            SwButton(tr(R.string.s_hapus_9d053), { go(CrudOp.Delete) }, Modifier.fillMaxWidth(), kind = BtnKind.Danger)
        }
    }
}
