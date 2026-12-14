package id.smartwimbox.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import id.smartwimbox.domain.crud.CrudEntity
import id.smartwimbox.domain.crud.CrudForm
import id.smartwimbox.domain.crud.CrudOp
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType
import com.openui.annotations.OpenUIComponent

/*
 * Bagian 6: formulir yang boleh ditulis model. Model HANYA mengisi nilai yang disebut pengguna; tombol membuka
 * formulir native (dropdown dari data router nyata, validasi, pratinjau, Terapkan (Aman)). Model tidak pernah menulis
 * perintah RouterOS dan tidak menjalankan apa pun. Sandi dari pengguna sudah berupa penanda {{PW1}}.
 */

@Composable
private fun FormCard(heading: String, rows: List<Pair<String, String>>, form: CrudForm, modifier: Modifier) {
    val host = LocalSwHost.current
    Module(
        title = "Formulir", heading = heading, modifier = modifier,
        footer = if (host.readOnly) ({ Text("Router dalam mode hanya baca.", style = SwType.small, color = Sw.c.ink2) })
        else ({ SwButton("Buka formulir", { host.openCrud(form) }, kind = BtnKind.Primary, small = true) }),
    ) {
        rows.filter { it.second.isNotBlank() }.forEach { (k, v) -> KvRow(k, if (k == "Sandi") "••••" else v) }
        Text("Periksa di formulir: pilihan diambil dari router, lalu pratinjau sebelum diterapkan.", style = SwType.small, color = Sw.c.ink3, modifier = Modifier.padding(top = 4.dp))
    }
}

private fun opOf(s: String) = CrudOp.entries.firstOrNull { it.name.equals(s, true) } ?: CrudOp.Create

/**
 * Formulir akun PPPoE (/ppp secret). Isi hanya nilai yang disebut pengguna; kosongkan sisanya.
 *
 * @param op "create" | "update" | "delete" | "enable" | "disable"
 * @param target nama akun yang diubah/dihapus (kosong untuk create)
 * @param name nama akun baru
 * @param password penanda sandi persis seperti di pesan pengguna, mis. "{{PW1}}"; jangan mengarang sandi
 * @param profile nama profil PPP dari konteks
 */
@OpenUIComponent
@Composable
fun PppoeForm(op: String = "create", target: String = "", name: String = "", password: String = "", profile: String = "", modifier: Modifier = Modifier) {
    val o = opOf(op)
    FormCard("${o.label} PPPoE ${target.ifBlank { name }}".trim(), listOf("Nama" to name, "Sandi" to password, "Profil" to profile, "Entri" to target),
        CrudForm(CrudEntity.Pppoe, o, name = name, target = target, password = password, profile = profile), modifier)
}

/**
 * Formulir simple queue (/queue simple).
 *
 * @param op "create" | "update" | "delete" | "enable" | "disable"
 * @param target nama queue yang diubah/dihapus
 * @param name nama queue baru
 * @param address IP target, mis. "10.10.1.5/32"
 * @param maxLimit "upload/download", mis. "10M/10M"
 */
@OpenUIComponent
@Composable
fun QueueForm(op: String = "create", target: String = "", name: String = "", address: String = "", maxLimit: String = "", modifier: Modifier = Modifier) {
    val o = opOf(op)
    FormCard("${o.label} queue ${target.ifBlank { name }}".trim(), listOf("Nama" to name, "Target" to address, "Max-limit" to maxLimit, "Entri" to target),
        CrudForm(CrudEntity.Queue, o, name = name, target = target, queueTarget = address, maxLimit = maxLimit.uppercase()), modifier)
}

/**
 * Formulir buat banyak user hotspot (voucher). Kode dibuat app (acak aman), bukan oleh model.
 *
 * @param count jumlah user, 1–500 (bawaan 10)
 * @param profile nama profil user hotspot dari konteks
 * @param prefix awalan nama user
 * @param limitUptime batas waktu, mis. "1h", "1d" (kosong = tanpa batas)
 */
@OpenUIComponent
@Composable
fun HotspotBatchForm(count: Int = 10, profile: String = "", prefix: String = "", limitUptime: String = "", modifier: Modifier = Modifier) {
    FormCard("Buat $count user hotspot", listOf("Jumlah" to count.toString(), "Profil" to profile, "Prefix" to prefix, "Batas waktu" to limitUptime),
        CrudForm(CrudEntity.Hotspot, CrudOp.Batch, count = count.coerceIn(1, 500), profile = profile, prefix = prefix, limitUptime = limitUptime), modifier)
}
