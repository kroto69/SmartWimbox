package id.smartwimbox.ui.components

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.openui.annotations.OpenUIComponent
import id.smartwimbox.domain.script.ScriptAnalyzer
import id.smartwimbox.ui.status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType
import id.smartwimbox.ui.theme.text

/**
 * Usulan script RouterOS (Mode Script). Hanya USULAN: app mengurai, memeriksa, dan menilai risikonya; dijalankan hanya
 * setelah pengguna menyetujui di pratinjau. Pakai hanya bila formulir PppoeForm/QueueForm/HotspotBatchForm tidak cukup.
 *
 * @param title judul singkat, mis. "Anti brute force WinBox"
 * @param purpose satu kalimat tujuan dalam bahasa biasa
 * @param script baris-baris perintah RouterOS; tiap entri yang DIBUAT diberi comment="sw:<SCRIPT_ID>"; tanpa sandi (pakai {{PW1}})
 * @param rollbackHint catatan cara mengembalikan (informasi saja; rencana pembatalan dibangun app)
 * @param notes catatan tambahan untuk pengguna
 */
@OpenUIComponent
@Composable
fun ScriptProposal(title: String, purpose: String = "", script: String, rollbackHint: String = "", notes: String = "", modifier: Modifier = Modifier) {
    val host = LocalSwHost.current
    // Analisis cepat tanpa data router (risiko & DITOLAK); pemeriksaan lengkap di pratinjau.
    val a = remember(script) { ScriptAnalyzer.analyze(script, "preview") }
    Module(
        title = tr(R.string.s_usulan_script_c5774), heading = title, modifier = modifier,
        footer = { SwButton(tr(R.string.s_periksa_pratinjau_4900a), { host.openScript(title, purpose, script, rollbackHint, notes) }, kind = BtnKind.Primary, small = true) },
    ) {
        if (purpose.isNotBlank()) Text(purpose, style = SwType.body, color = Sw.c.ink2)
        KvRow(tr(R.string.s_perintah_ed2a2), "${a.lines.size}")
        KvRow(tr(R.string.s_risiko_awal_529f2), a.risk.label, valueColor = a.risk.status()?.let { Sw.c.text(it) } ?: Sw.c.ink)
        a.errors.firstOrNull()?.let { Text(it, style = SwType.small, color = Sw.c.crit, modifier = Modifier.padding(top = 4.dp)) }
        Text(tr(R.string.s_belum_ada_yang_dijalankan_pratinjau_22719), style = SwType.small, color = Sw.c.ink3, modifier = Modifier.padding(top = 4.dp))
    }
}
