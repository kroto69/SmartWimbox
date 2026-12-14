package id.smartwimbox.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import id.smartwimbox.domain.Fmt
import id.smartwimbox.ui.components.BtnKind
import id.smartwimbox.ui.components.CodeBlock
import id.smartwimbox.ui.components.KvRow
import id.smartwimbox.ui.components.ResultBox
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.components.Tape
import id.smartwimbox.ui.components.ActionKind
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType

/**
 * ConfirmSheet native (PRD §9.1, §26.3). Satu-satunya tempat tombol yang memicu tulis ke router.
 * Menampilkan sebelum/sesudah, perintah RouterOS setara, dampak; batas dan durasi bisa diubah.
 */
@Composable
fun ConfirmSheet(vm: AppViewModel, ui: ConfirmUi) {
    val p = ui.proposal
    val c = Sw.c
    val view = LocalView.current
    val danger = p.kind == ActionKind.disconnect || p.kind == ActionKind.disable_secret
    SwSheet(
        title = p.title,
        onDismiss = { vm.dismissConfirm() },
        footer = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SwButton("Batal", { vm.dismissConfirm() }, Modifier.weight(1f), enabled = !ui.running)
                SwButton(
                    applyLabel(ui), {
                        vm.applyConfirmed { ok ->
                            view.performHapticFeedback(if (ok) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.REJECT)
                        }
                    },
                    Modifier.weight(1.4f), kind = if (danger) BtnKind.Danger else BtnKind.Primary, loading = ui.running,
                )
            }
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
            Tape(p.target.uppercase(), line = true)
            if (p.reversible) Tape("BISA DIBATALKAN", status = Status.ok) else Tape("TIDAK BISA DIBATALKAN", status = Status.warn)
        }
        Spacer(Modifier.height(8.dp))
        KvRow("Sebelum", p.before)
        KvRow("Sesudah", afterText(ui))
        if (p.kind == ActionKind.limit) {
            SectionLabel("Batas")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SwField("Download (Mbps)", ui.downMbps, { v -> vm.editConfirm { it.copy(downMbps = v) } }, Modifier.weight(1f), mono = true, keyboard = KeyboardType.Text)
                SwField("Upload (Mbps)", ui.upMbps, { v -> vm.editConfirm { it.copy(upMbps = v) } }, Modifier.weight(1f), mono = true, keyboard = KeyboardType.Text)
            }
        }
        if (p.kind == ActionKind.monitor) {
            // Bagian 2.6: durasi + apa yang dipantau. Berjalan sebagai Foreground Service, hanya membaca.
            val M = id.smartwimbox.domain.monitor.MonitorMetrics
            SectionLabel("Pantau selama")
            FlowChips {
                M.DURATIONS.forEach { m ->
                    val sel = if (m == null) ui.untilStopped else !ui.untilStopped && ui.durationMin == m
                    SelectChip(m?.let { Fmt.minutes(it) } ?: "Sampai dihentikan", sel) { vm.editConfirm { it.copy(durationMin = m, untilStopped = m == null) } }
                }
            }
            SectionLabel("Yang dipantau")
            FlowChips {
                M.ALL.forEach { k ->
                    SelectChip(M.label(k), k in ui.metrics) { vm.editConfirm { it.copy(metrics = if (k in it.metrics) it.metrics - k else it.metrics + k) } }
                }
            }
            Text(
                "Sampel tiap ${M.intervalSec(if (ui.untilStopped) null else ui.durationMin)} dtk, disimpan per menit. Peringatan dikirim bila ambang terlewati 2 kali berturut-turut (maks sekali per 15 menit per jenis). Laporan dibuat otomatis di Riwayat saat selesai.",
                style = SwType.small, color = c.ink2, modifier = Modifier.padding(top = 6.dp),
            )
        }
        if (p.kind == ActionKind.limit) {
            SectionLabel("Durasi")
            FlowChips {
                listOf(30, 60, 120, 240, null).forEach { m ->
                    SelectChip(m?.let { Fmt.minutes(it) } ?: "Sampai dibatalkan", ui.durationMin == m) { vm.editConfirm { it.copy(durationMin = m) } }
                }
            }
        }
        SectionLabel("Perintah RouterOS setara")
        CodeBlock(p.command)
        Text(p.impact, style = SwType.small, color = c.ink2, modifier = Modifier.padding(top = 8.dp))
        if (p.kind != ActionKind.monitor) {
            Text(
                "Gunakan hanya pada router milikmu atau yang kamu berwenang kelola.",
                style = SwType.small, color = c.ink3, modifier = Modifier.padding(top = 6.dp),
            )
        }
        ui.error?.let { ResultBox(Status.crit, "Belum bisa diterapkan", it, Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(8.dp))
    }
}

private fun applyLabel(ui: ConfirmUi): String = when (ui.proposal.kind) {
    ActionKind.limit -> "Batasi ${ui.downMbps.trim().removeSuffix("M").removeSuffix("m")} Mbps"
    ActionKind.remove_limit -> "Hapus batas"
    ActionKind.disconnect -> "Putuskan sesi"
    ActionKind.enable_secret -> "Aktifkan secret"
    ActionKind.disable_secret -> "Nonaktifkan secret"
    ActionKind.monitor -> "Mulai pantau"
}

private fun afterText(ui: ConfirmUi): String = when (ui.proposal.kind) {
    ActionKind.limit -> "${ui.downMbps.trim()} ↓ / ${ui.upMbps.trim()} ↑ (Mbps) · " + (ui.durationMin?.let { Fmt.minutes(it) } ?: "sampai dibatalkan")
    ActionKind.monitor -> ui.metrics.joinToString(", ") { id.smartwimbox.domain.monitor.MonitorMetrics.label(it) } + " · " +
        (if (ui.untilStopped) "sampai dihentikan" else Fmt.minutes(ui.durationMin ?: 60))
    else -> ui.proposal.after
}
